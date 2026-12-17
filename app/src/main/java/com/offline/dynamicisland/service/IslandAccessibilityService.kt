package com.offline.dynamicisland.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.offline.dynamicisland.R
import com.offline.dynamicisland.bridge.IslandEvent
import com.offline.dynamicisland.bridge.IslandEventBus
import com.offline.dynamicisland.data.IslandPreferences
import com.offline.dynamicisland.ui.MainActivity
import kotlin.math.abs

class IslandAccessibilityService : AccessibilityService() {

    private lateinit var prefs: IslandPreferences
    private lateinit var windowManager: WindowManager

    private var overlayRoot: View? = null
    private var capsuleView: View? = null
    private var ivIcon: ImageView? = null
    private var tvTitle: TextView? = null
    private var tvSubtitle: TextView? = null
    private var tvBadge: TextView? = null
    private var ivTrailing: ImageView? = null

    private var layoutParams: WindowManager.LayoutParams? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentPackageName: String? = null
    private var currentContentIntent: PendingIntent? = null
    private var isExpanded = false

    private var widthAnim: SpringAnimation? = null
    private var heightAnim: SpringAnimation? = null
    private var scaleXAnim: SpringAnimation? = null
    private var scaleYAnim: SpringAnimation? = null
    private var alphaAnim: SpringAnimation? = null
    private var translateYAnim: SpringAnimation? = null

    private var isBoundToListener = false

    private val listenerConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            // Bound to IslandNotificationListenerService so the system keeps both alive
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // Rebind happens naturally when service restarts
        }
    }

    private val chargingReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_POWER_CONNECTED) return
            if (!prefs.chargingEnabled) return

            val batteryStatus = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val percent = if (level >= 0 && scale > 0) (level * 100) / scale else 100

            val plugged = batteryStatus?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            val isFast = plugged == BatteryManager.BATTERY_PLUGGED_AC

            IslandEventBus.post(
                IslandEvent.ChargingAlert(
                    batteryPercent = percent,
                    isFastCharging = isFast
                )
            )
        }
    }

    private val autoCollapseRunnable = Runnable {
        collapseIsland()
    }

    private val eventListener: (IslandEvent) -> Unit = { event ->
        when (event) {
            is IslandEvent.NotificationAlert -> showNotification(event)
            is IslandEvent.MusicAlert -> showMusic(event)
            is IslandEvent.ChargingAlert -> showCharging(event)
            is IslandEvent.GeometryChanged -> applyOverlayGeometry()
            is IslandEvent.PreviewAlert -> showPreview()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = IslandPreferences(applicationContext)
        prefs.ensureDefaultsInitialized(applicationContext)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        IslandEventBus.isAccessibilityConnected = true
        createOverlay()
        bindNotificationListener()
        registerChargingReceiver()
        IslandEventBus.register(eventListener)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Window content retrieval is strictly disabled (canRetrieveWindowContent="false").
    }

    override fun onInterrupt() {
        collapseIsland()
    }

    override fun onDestroy() {
        IslandEventBus.isAccessibilityConnected = false
        IslandEventBus.unregister(eventListener)
        mainHandler.removeCallbacks(autoCollapseRunnable)
        cancelAnimations()

        try {
            unregisterReceiver(chargingReceiver)
        } catch (_: Exception) {
        }

        if (isBoundToListener) {
            try {
                unbindService(listenerConnection)
            } catch (_: Exception) {
            }
            isBoundToListener = false
        }

        overlayRoot?.let {
            try {
                windowManager.removeViewImmediate(it)
            } catch (_: Exception) {
            }
        }
        overlayRoot = null
        capsuleView = null
        super.onDestroy()
    }

    private fun bindNotificationListener() {
        try {
            val intent = Intent(this, IslandNotificationListenerService::class.java).apply {
                action = IslandNotificationListenerService.ACTION_INTERNAL_BIND
            }
            isBoundToListener = bindService(intent, listenerConnection, Context.BIND_AUTO_CREATE)
        } catch (_: Exception) {
            isBoundToListener = false
        }
    }

    private fun registerChargingReceiver() {
        try {
            ContextCompat.registerReceiver(
                this,
                chargingReceiver,
                IntentFilter(Intent.ACTION_POWER_CONNECTED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {
        }
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun createOverlay() {
        val inflater = LayoutInflater.from(this)
        val root = inflater.inflate(R.layout.layout_dynamic_island, null)
        val capsule = root.findViewById<View>(R.id.islandCapsule)

        overlayRoot = root
        capsuleView = capsule
        ivIcon = root.findViewById(R.id.ivIslandIcon)
        tvTitle = root.findViewById(R.id.tvIslandTitle)
        tvSubtitle = root.findViewById(R.id.tvIslandSubtitle)
        tvBadge = root.findViewById(R.id.tvIslandBadge)
        ivTrailing = root.findViewById(R.id.ivIslandTrailingIcon)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = dpToPx(prefs.xOffsetDp)
            y = dpToPx(prefs.yOffsetDp)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        layoutParams = params

        // Idle state: completely hidden (View.GONE) so no black notch sits on screen
        root.visibility = View.GONE
        capsule.visibility = View.GONE

        setupTouchInteractions(capsule)

        try {
            windowManager.addView(root, params)
        } catch (_: Exception) {
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouchInteractions(capsule: View) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val swipeDismissThreshold = dpToPx(28f).toFloat()
        var downX = 0f
        var downY = 0f
        var handledSwipe = false

        capsule.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    handledSwipe = false
                    mainHandler.removeCallbacks(autoCollapseRunnable)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (dy < 0f) {
                        view.translationY = (dy * 0.45f).coerceAtLeast(-dpToPx(40f).toFloat())
                    }
                    if (dy < -swipeDismissThreshold && !handledSwipe) {
                        handledSwipe = true
                        // Swipe up dismisses popup without removing system notification
                        collapseIsland()
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!handledSwipe) {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (abs(dx) <= touchSlop && abs(dy) <= touchSlop) {
                            launchSourceApp()
                            collapseIsland()
                        } else {
                            springTranslationBack(view)
                            scheduleAutoCollapse()
                        }
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (!handledSwipe) {
                        springTranslationBack(view)
                        scheduleAutoCollapse()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun showNotification(event: IslandEvent.NotificationAlert) {
        currentPackageName = event.packageName
        currentContentIntent = event.contentIntent

        tvTitle?.text = event.title
        tvSubtitle?.text = event.subtitle

        val icon = event.iconBitmap
        if (icon != null) {
            ivIcon?.setImageBitmap(roundBitmap(icon))
        } else {
            ivIcon?.setImageResource(R.drawable.ic_notifications)
        }

        if (event.isCall) {
            tvBadge?.visibility = View.VISIBLE
            tvBadge?.text = "CALL"
            tvBadge?.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
            ivTrailing?.visibility = View.VISIBLE
            ivTrailing?.setImageResource(R.drawable.ic_call)
        } else {
            tvBadge?.visibility = View.GONE
            ivTrailing?.visibility = View.GONE
        }

        expandIsland()
    }

    private fun showMusic(event: IslandEvent.MusicAlert) {
        currentPackageName = event.packageName
        currentContentIntent = null

        tvTitle?.text = event.trackTitle
        tvSubtitle?.text = event.artistName

        val art = event.albumArt
        if (art != null) {
            ivIcon?.setImageBitmap(roundBitmap(art))
        } else {
            ivIcon?.setImageResource(R.drawable.ic_music)
        }

        tvBadge?.visibility = View.VISIBLE
        tvBadge?.text = "MUSIC"
        tvBadge?.setTextColor(ContextCompat.getColor(this, R.color.accent_blue))
        ivTrailing?.visibility = View.VISIBLE
        ivTrailing?.setImageResource(R.drawable.ic_music)

        expandIsland()
    }

    private fun showCharging(event: IslandEvent.ChargingAlert) {
        currentPackageName = null
        currentContentIntent = null

        tvTitle?.text = if (event.isFastCharging) {
            getString(R.string.fast_charging_title)
        } else {
            getString(R.string.charging_title)
        }
        tvSubtitle?.text = "${event.batteryPercent}% Battery"
        ivIcon?.setImageResource(R.drawable.ic_bolt)

        tvBadge?.visibility = View.VISIBLE
        tvBadge?.text = "${event.batteryPercent}%"
        tvBadge?.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
        ivTrailing?.visibility = View.GONE

        expandIsland()
    }

    private fun showPreview() {
        currentPackageName = packageName
        currentContentIntent = null

        tvTitle?.text = getString(R.string.test_island_title)
        tvSubtitle?.text = getString(R.string.test_island_subtitle)
        ivIcon?.setImageResource(R.drawable.ic_notifications)

        tvBadge?.visibility = View.VISIBLE
        tvBadge?.text = "100%"
        tvBadge?.setTextColor(ContextCompat.getColor(this, R.color.accent_blue))
        ivTrailing?.visibility = View.GONE

        expandIsland()
    }

    private fun applyOverlayGeometry() {
        val root = overlayRoot ?: return
        val params = layoutParams ?: return
        val capsule = capsuleView ?: return

        params.x = dpToPx(prefs.xOffsetDp)
        params.y = dpToPx(prefs.yOffsetDp)

        if (isExpanded) {
            val lp = capsule.layoutParams
            lp.width = dpToPx(prefs.widthDp)
            lp.height = dpToPx(prefs.heightDp)
            capsule.layoutParams = lp
        }

        try {
            windowManager.updateViewLayout(root, params)
        } catch (_: Exception) {
        }
    }

    private fun expandIsland() {
        val root = overlayRoot ?: return
        val capsule = capsuleView ?: return

        mainHandler.removeCallbacks(autoCollapseRunnable)
        cancelAnimations()
        applyOverlayGeometry()

        val wasHidden = !isExpanded || capsule.visibility != View.VISIBLE
        isExpanded = true

        val targetW = dpToPx(prefs.widthDp).toFloat()
        val targetH = dpToPx(prefs.heightDp).toFloat()

        val startW = if (wasHidden) dpToPx(72f).toFloat() else capsule.width.toFloat().coerceAtLeast(dpToPx(72f).toFloat())
        val startH = if (wasHidden) dpToPx(28f).toFloat() else capsule.height.toFloat().coerceAtLeast(dpToPx(28f).toFloat())

        if (wasHidden) {
            capsule.translationY = 0f
            capsule.scaleX = 0.72f
            capsule.scaleY = 0.72f
            capsule.alpha = 0f
            val lp = capsule.layoutParams
            lp.width = startW.toInt()
            lp.height = startH.toInt()
            capsule.layoutParams = lp
        }

        root.visibility = View.VISIBLE
        capsule.visibility = View.VISIBLE

        widthAnim = SpringAnimation(FloatValueHolder(startW)).apply {
            spring = SpringForce(targetW).apply {
                dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                stiffness = SpringForce.STIFFNESS_LOW
            }
            addUpdateListener { _, value, _ ->
                val lp = capsule.layoutParams
                lp.width = value.toInt().coerceAtLeast(1)
                capsule.layoutParams = lp
            }
            start()
        }

        heightAnim = SpringAnimation(FloatValueHolder(startH)).apply {
            spring = SpringForce(targetH).apply {
                dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                stiffness = SpringForce.STIFFNESS_LOW
            }
            addUpdateListener { _, value, _ ->
                val lp = capsule.layoutParams
                lp.height = value.toInt().coerceAtLeast(1)
                capsule.layoutParams = lp
            }
            start()
        }

        scaleXAnim = SpringAnimation(capsule, DynamicAnimation.SCALE_X, 1f).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_LOW
            start()
        }

        scaleYAnim = SpringAnimation(capsule, DynamicAnimation.SCALE_Y, 1f).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_LOW
            start()
        }

        alphaAnim = SpringAnimation(capsule, DynamicAnimation.ALPHA, 1f).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            start()
        }

        scheduleAutoCollapse()
    }

    private fun collapseIsland() {
        val root = overlayRoot ?: return
        val capsule = capsuleView ?: return
        if (!isExpanded && capsule.visibility == View.GONE) return

        mainHandler.removeCallbacks(autoCollapseRunnable)
        cancelAnimations()
        isExpanded = false

        val startW = capsule.width.toFloat().coerceAtLeast(dpToPx(72f).toFloat())
        val startH = capsule.height.toFloat().coerceAtLeast(dpToPx(28f).toFloat())
        val targetW = dpToPx(64f).toFloat()
        val targetH = dpToPx(26f).toFloat()

        widthAnim = SpringAnimation(FloatValueHolder(startW)).apply {
            spring = SpringForce(targetW).apply {
                dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
                stiffness = SpringForce.STIFFNESS_MEDIUM
            }
            addUpdateListener { _, value, _ ->
                val lp = capsule.layoutParams
                lp.width = value.toInt().coerceAtLeast(1)
                capsule.layoutParams = lp
            }
            start()
        }

        heightAnim = SpringAnimation(FloatValueHolder(startH)).apply {
            spring = SpringForce(targetH).apply {
                dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
                stiffness = SpringForce.STIFFNESS_MEDIUM
            }
            addUpdateListener { _, value, _ ->
                val lp = capsule.layoutParams
                lp.height = value.toInt().coerceAtLeast(1)
                capsule.layoutParams = lp
            }
            start()
        }

        scaleXAnim = SpringAnimation(capsule, DynamicAnimation.SCALE_X, 0.7f).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            start()
        }

        scaleYAnim = SpringAnimation(capsule, DynamicAnimation.SCALE_Y, 0.7f).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            start()
        }

        alphaAnim = SpringAnimation(capsule, DynamicAnimation.ALPHA, 0f).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            addEndListener { _, canceled, _, _ ->
                if (!canceled && !isExpanded) {
                    capsule.translationY = 0f
                    capsule.visibility = View.GONE
                    root.visibility = View.GONE
                }
            }
            start()
        }
    }

    private fun springTranslationBack(view: View) {
        translateYAnim?.cancel()
        translateYAnim = SpringAnimation(view, DynamicAnimation.TRANSLATION_Y, 0f).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_LOW
            start()
        }
    }

    private fun scheduleAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        mainHandler.postDelayed(autoCollapseRunnable, AUTO_COLLAPSE_MS)
    }

    private fun cancelAnimations() {
        widthAnim?.cancel()
        heightAnim?.cancel()
        scaleXAnim?.cancel()
        scaleYAnim?.cancel()
        alphaAnim?.cancel()
        translateYAnim?.cancel()
    }

    private fun launchSourceApp() {
        val intentToSend = currentContentIntent
        if (intentToSend != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val options = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                        .toBundle()
                    intentToSend.send(this, 0, null, null, null, null, options)
                } else {
                    intentToSend.send()
                }
                return
            } catch (_: Exception) {
                // Fall back to package launch intent below
            }
        }

        val pkg = currentPackageName ?: return
        if (pkg == packageName) {
            val mainIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(mainIntent)
            return
        }

        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (launchIntent != null) {
            try {
                startActivity(launchIntent)
            } catch (_: Exception) {
            }
        }
    }

    private fun roundBitmap(source: Bitmap): Bitmap {
        val size = minOf(source.width, source.height).coerceAtLeast(1)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val rect = RectF(0f, 0f, size.toFloat(), size.toFloat())
        val radius = size / 2f
        canvas.drawRoundRect(rect, radius, radius, paint)
        return output
    }

    private fun dpToPx(dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        private const val AUTO_COLLAPSE_MS = 4000L
    }
}

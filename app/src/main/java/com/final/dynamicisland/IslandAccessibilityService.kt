package com.final.dynamicisland

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Outline
import android.graphics.PixelFormat
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class IslandAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: IslandPrefs
    private var windowManager: WindowManager? = null
    private var overlayRoot: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isOverlayAttached = false

    private var pillContainer: LinearLayout? = null
    private var ivIcon: ImageView? = null
    private var tvTitle: TextView? = null
    private var tvSubtitle: TextView? = null
    private var tvBadge: TextView? = null
    private var ivRightAction: ImageView? = null
    private var expandedRow: LinearLayout? = null
    private var tvExpandedBody: TextView? = null
    private var btnPrev: ImageButton? = null
    private var btnPlayPause: ImageButton? = null
    private var btnNext: ImageButton? = null
    private var btnOpenApp: TextView? = null
    private var btnDismiss: ImageButton? = null

    private var isTestPopupActive = false
    private var isExpanded = false
    private var currentDisplayMode = DisplayMode.NONE
    private var suppressedMusicTrackKey: String? = null
    private var suppressedCallKey: String? = null

    private val testPopupHideRunnable = Runnable {
        isTestPopupActive = false
        isExpanded = false
        renderCurrentState()
    }

    private val notificationHideRunnable = Runnable {
        isExpanded = false
        IslandStateHolder.clearNotification()
    }

    private enum class DisplayMode {
        NONE, TEST, NOTIFICATION, CALL, MUSIC
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = IslandPrefs(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        mainHandler.post {
            ensureOverlayAttached()
            renderCurrentState()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: canRetrieveWindowContent="false", zero CPU wakeup on UI events.
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        detachOverlay()
        instance = null
        super.onDestroy()
    }

    fun showTestPopup() {
        mainHandler.post {
            if (!isOverlayAttached) {
                ensureOverlayAttached()
            }
            mainHandler.removeCallbacks(testPopupHideRunnable)
            isTestPopupActive = true
            isExpanded = false
            renderCurrentState()
            mainHandler.postDelayed(testPopupHideRunnable, TEST_POPUP_DURATION_MS)
        }
    }

    fun applyLayoutFromPrefs() {
        mainHandler.post {
            val lp = layoutParams ?: return@post
            val root = overlayRoot ?: return@post
            lp.x = prefs.offsetX
            lp.y = prefs.offsetY
            applyContainerSize()
            if (isOverlayAttached) {
                try {
                    windowManager?.updateViewLayout(root, lp)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun onNotificationArrived() {
        mainHandler.post {
            isExpanded = false
            scheduleNotificationTimer()
            renderCurrentState()
        }
    }

    fun onBehaviorPrefsChanged() {
        mainHandler.post {
            if (IslandStateHolder.activeNotification != null) {
                scheduleNotificationTimer()
            }
        }
    }

    fun onStateChanged() {
        mainHandler.post {
            // Clear suppression if the underlying media track or call changed
            val media = IslandStateHolder.activeMedia
            if (media == null || !media.isPlaying) {
                suppressedMusicTrackKey = null
            } else {
                val trackKey = "${media.packageName}|${media.title}|${media.subtitle}"
                if (suppressedMusicTrackKey != null && suppressedMusicTrackKey != trackKey) {
                    suppressedMusicTrackKey = null
                }
            }
            val call = IslandStateHolder.activeCall
            if (call == null || (suppressedCallKey != null && suppressedCallKey != call.key)) {
                suppressedCallKey = null
            }

            if (IslandStateHolder.activeNotification == null) {
                mainHandler.removeCallbacks(notificationHideRunnable)
            }
            renderCurrentState()
        }
    }

    private fun scheduleNotificationTimer() {
        mainHandler.removeCallbacks(notificationHideRunnable)
        if (!prefs.keepUntilSwiped) {
            val delayMs = prefs.notificationDurationSec * 1000L
            mainHandler.postDelayed(notificationHideRunnable, delayMs)
        }
    }

    @SuppressLint("InflateParams")
    private fun ensureOverlayAttached() {
        if (isOverlayAttached && overlayRoot != null) return
        val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager).also {
            windowManager = it
        }

        val root = LayoutInflater.from(this).inflate(R.layout.island_overlay, null)
        bindOverlayViews(root)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = prefs.offsetX
            y = prefs.offsetY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        root.visibility = View.GONE
        try {
            wm.addView(root, params)
            overlayRoot = root
            layoutParams = params
            isOverlayAttached = true
            applyContainerSize()
        } catch (_: Exception) {
            isOverlayAttached = false
        }
    }

    private fun detachOverlay() {
        val root = overlayRoot
        if (isOverlayAttached && root != null) {
            try {
                windowManager?.removeViewImmediate(root)
            } catch (_: Exception) {
                try {
                    windowManager?.removeView(root)
                } catch (_: Exception) {
                }
            }
        }
        overlayRoot = null
        layoutParams = null
        isOverlayAttached = false
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindOverlayViews(root: View) {
        pillContainer = root.findViewById(R.id.pillContainer)
        ivIcon = root.findViewById(R.id.ivIcon)
        tvTitle = root.findViewById(R.id.tvTitle)
        tvSubtitle = root.findViewById(R.id.tvSubtitle)
        tvBadge = root.findViewById(R.id.tvBadge)
        ivRightAction = root.findViewById(R.id.ivRightAction)
        expandedRow = root.findViewById(R.id.expandedRow)
        tvExpandedBody = root.findViewById(R.id.tvExpandedBody)
        btnPrev = root.findViewById(R.id.btnPrev)
        btnPlayPause = root.findViewById(R.id.btnPlayPause)
        btnNext = root.findViewById(R.id.btnNext)
        btnOpenApp = root.findViewById(R.id.btnOpenApp)
        btnDismiss = root.findViewById(R.id.btnDismiss)

        ivIcon?.apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        val swipeThreshold = dpToPx(28).toFloat()
        var downX = 0f
        var downY = 0f

        pillContainer?.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    view.animate().cancel()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (dy < 0f) {
                        val clamped = dy.coerceAtLeast(-dpToPx(48).toFloat())
                        view.translationY = clamped
                        view.alpha = (1f + clamped / dpToPx(64).toFloat()).coerceIn(0.35f, 1f)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (dy < -swipeThreshold) {
                        handleSwipeUpDismiss()
                    } else {
                        view.animate().translationY(0f).alpha(1f).setDuration(140).start()
                        if (abs(dx) < touchSlop && abs(dy) < touchSlop) {
                            toggleExpanded()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.animate().translationY(0f).alpha(1f).setDuration(140).start()
                    true
                }
                else -> false
            }
        }

        btnPrev?.setOnClickListener {
            sendMediaAction { it.transportControls.skipToPrevious() }
        }
        btnPlayPause?.setOnClickListener {
            sendMediaAction { controller ->
                val state = controller.playbackState?.state
                if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                    controller.transportControls.pause()
                } else {
                    controller.transportControls.play()
                }
            }
        }
        btnNext?.setOnClickListener {
            sendMediaAction { it.transportControls.skipToNext() }
        }
        ivRightAction?.setOnClickListener {
            if (currentDisplayMode == DisplayMode.MUSIC) {
                sendMediaAction { controller ->
                    val state = controller.playbackState?.state
                    if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                        controller.transportControls.pause()
                    } else {
                        controller.transportControls.play()
                    }
                }
            }
        }
        btnOpenApp?.setOnClickListener {
            openActiveContentIntent()
        }
        btnDismiss?.setOnClickListener {
            handleExplicitDismiss()
        }
    }

    private fun toggleExpanded() {
        if (currentDisplayMode == DisplayMode.NONE) return
        isExpanded = !isExpanded
        renderCurrentState()
    }

    private fun handleSwipeUpDismiss() {
        val pill = pillContainer
        pill?.translationY = 0f
        pill?.alpha = 1f

        when (currentDisplayMode) {
            DisplayMode.TEST -> {
                mainHandler.removeCallbacks(testPopupHideRunnable)
                isTestPopupActive = false
                isExpanded = false
                renderCurrentState()
            }
            DisplayMode.NOTIFICATION -> {
                mainHandler.removeCallbacks(notificationHideRunnable)
                isExpanded = false
                IslandStateHolder.clearNotification()
            }
            DisplayMode.CALL, DisplayMode.MUSIC -> {
                if (isExpanded) {
                    isExpanded = false
                    renderCurrentState()
                } else {
                    suppressCurrentCallOrMusic()
                }
            }
            DisplayMode.NONE -> Unit
        }
    }

    private fun handleExplicitDismiss() {
        isExpanded = false
        when (currentDisplayMode) {
            DisplayMode.TEST -> {
                mainHandler.removeCallbacks(testPopupHideRunnable)
                isTestPopupActive = false
                renderCurrentState()
            }
            DisplayMode.NOTIFICATION -> {
                mainHandler.removeCallbacks(notificationHideRunnable)
                IslandStateHolder.clearNotification()
            }
            DisplayMode.CALL, DisplayMode.MUSIC -> suppressCurrentCallOrMusic()
            DisplayMode.NONE -> Unit
        }
    }

    private fun suppressCurrentCallOrMusic() {
        when (currentDisplayMode) {
            DisplayMode.CALL -> suppressedCallKey = IslandStateHolder.activeCall?.key
            DisplayMode.MUSIC -> {
                val m = IslandStateHolder.activeMedia
                if (m != null) {
                    suppressedMusicTrackKey = "${m.packageName}|${m.title}|${m.subtitle}"
                }
            }
            else -> Unit
        }
        renderCurrentState()
    }

    private fun renderCurrentState() {
        if (!isOverlayAttached) ensureOverlayAttached()
        val root = overlayRoot ?: return
        val pill = pillContainer ?: return

        val notification = IslandStateHolder.activeNotification
        val call = IslandStateHolder.activeCall?.takeIf { it.key != suppressedCallKey }
        val media = IslandStateHolder.activeMedia?.takeIf { m ->
            m.isPlaying && "${m.packageName}|${m.title}|${m.subtitle}" != suppressedMusicTrackKey
        }

        val targetMode = when {
            isTestPopupActive -> DisplayMode.TEST
            notification != null -> DisplayMode.NOTIFICATION
            call != null -> DisplayMode.CALL
            media != null -> DisplayMode.MUSIC
            else -> DisplayMode.NONE
        }

        if (targetMode == DisplayMode.NONE) {
            currentDisplayMode = DisplayMode.NONE
            isExpanded = false
            pill.animate().cancel()
            pill.translationY = 0f
            pill.alpha = 1f
            pill.scaleX = 1f
            pill.scaleY = 1f
            if (root.visibility != View.GONE) {
                root.visibility = View.GONE
            }
            return
        }

        val wasHidden = root.visibility != View.VISIBLE || currentDisplayMode == DisplayMode.NONE
        currentDisplayMode = targetMode

        when (targetMode) {
            DisplayMode.TEST -> bindTestPopup()
            DisplayMode.NOTIFICATION -> bindNotification(notification!!)
            DisplayMode.CALL -> bindCall(call!!)
            DisplayMode.MUSIC -> bindMusic(media!!)
            DisplayMode.NONE -> Unit
        }

        applyContainerSize()

        if (wasHidden) {
            pill.animate().cancel()
            pill.translationY = 0f
            pill.alpha = 1f
            pill.scaleX = 0.92f
            pill.scaleY = 0.92f
            root.visibility = View.VISIBLE
            pill.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180)
                .start()
        } else {
            pill.translationY = 0f
            pill.alpha = 1f
            pill.scaleX = 1f
            pill.scaleY = 1f
            root.visibility = View.VISIBLE
        }

        layoutParams?.let { lp ->
            try {
                windowManager?.updateViewLayout(root, lp)
            } catch (_: Exception) {
            }
        }
    }

    private fun bindTestPopup() {
        ivIcon?.setImageResource(R.drawable.ic_island_spark)
        tvTitle?.text = getString(R.string.test_popup_title)
        tvSubtitle?.apply {
            text = getString(R.string.test_popup_subtitle)
            visibility = View.VISIBLE
        }
        tvBadge?.apply {
            text = "TEST"
            setTextColor(getColor(R.color.accent_blue))
            visibility = View.VISIBLE
        }
        ivRightAction?.visibility = View.GONE

        expandedRow?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        tvExpandedBody?.apply {
            text = "Overlay is connected and rendering cleanly above all apps."
            visibility = if (isExpanded) View.VISIBLE else View.GONE
        }
        setMediaButtonsVisible(false)
        btnOpenApp?.visibility = View.GONE
    }

    private fun bindNotification(state: IslandNotificationState) {
        if (state.icon != null) {
            ivIcon?.setImageBitmap(state.icon)
        } else {
            ivIcon?.setImageResource(R.drawable.ic_island_spark)
        }
        tvTitle?.text = state.title
        tvSubtitle?.apply {
            text = state.body.ifBlank { state.packageName }
            visibility = if (state.body.isNotBlank()) View.VISIBLE else View.GONE
        }
        tvBadge?.visibility = View.GONE
        ivRightAction?.visibility = View.GONE

        expandedRow?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        tvExpandedBody?.apply {
            text = state.body
            visibility = if (isExpanded && state.body.isNotBlank()) View.VISIBLE else View.GONE
        }
        setMediaButtonsVisible(false)
        btnOpenApp?.visibility =
            if (isExpanded && (state.contentIntent != null || canLaunchPackage(state.packageName))) {
                View.VISIBLE
            } else {
                View.GONE
            }
    }

    private fun bindCall(state: IslandCallState) {
        if (state.icon != null) {
            ivIcon?.setImageBitmap(state.icon)
        } else {
            ivIcon?.setImageResource(R.drawable.ic_call)
        }
        tvTitle?.text = state.title
        tvSubtitle?.apply {
            text = state.subtitle
            visibility = if (state.subtitle.isNotBlank()) View.VISIBLE else View.GONE
        }
        tvBadge?.apply {
            text = "CALL"
            setTextColor(getColor(R.color.accent_green))
            visibility = View.VISIBLE
        }
        ivRightAction?.visibility = View.GONE

        expandedRow?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        tvExpandedBody?.visibility = View.GONE
        setMediaButtonsVisible(false)
        btnOpenApp?.visibility =
            if (isExpanded && (state.contentIntent != null || canLaunchPackage(state.packageName))) {
                View.VISIBLE
            } else {
                View.GONE
            }
    }

    private fun bindMusic(state: IslandMediaState) {
        if (state.albumArt != null) {
            ivIcon?.setImageBitmap(state.albumArt)
        } else {
            ivIcon?.setImageResource(R.drawable.ic_music)
        }
        tvTitle?.text = state.title
        tvSubtitle?.apply {
            text = state.subtitle
            visibility = if (state.subtitle.isNotBlank()) View.VISIBLE else View.GONE
        }
        tvBadge?.visibility = View.GONE
        ivRightAction?.apply {
            setImageResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            visibility = View.VISIBLE
        }

        expandedRow?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        tvExpandedBody?.visibility = View.GONE
        setMediaButtonsVisible(isExpanded)
        btnPlayPause?.setImageResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        btnOpenApp?.visibility =
            if (isExpanded && (state.launchIntent != null || canLaunchPackage(state.packageName))) {
                View.VISIBLE
            } else {
                View.GONE
            }
    }

    private fun setMediaButtonsVisible(visible: Boolean) {
        val vis = if (visible) View.VISIBLE else View.GONE
        btnPrev?.visibility = vis
        btnPlayPause?.visibility = vis
        btnNext?.visibility = vis
    }

    private fun applyContainerSize() {
        val pill = pillContainer ?: return
        val compactW = dpToPx(prefs.widthDp)
        val compactH = dpToPx(prefs.heightDp)
        val lp = pill.layoutParams ?: ViewGroup.LayoutParams(compactW, compactH)

        if (isExpanded) {
            val screenWidth = resources.displayMetrics.widthPixels
            val maxAllowed = max(dpToPx(200), screenWidth - dpToPx(24))
            lp.width = min(max(compactW, dpToPx(300)), maxAllowed)
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            pill.setPadding(dpToPx(14), dpToPx(10), dpToPx(14), dpToPx(8))
        } else {
            lp.width = compactW
            lp.height = compactH
            val vertPad = if (prefs.heightDp <= 34) dpToPx(2) else dpToPx(4)
            pill.setPadding(dpToPx(12), vertPad, dpToPx(12), vertPad)
        }
        pill.layoutParams = lp
    }

    private fun sendMediaAction(action: (MediaController) -> Unit) {
        val token = IslandStateHolder.activeMedia?.token ?: return
        try {
            val controller = MediaController(this, token)
            action(controller)
        } catch (_: Exception) {
        }
    }

    private fun openActiveContentIntent() {
        val pendingIntent: PendingIntent?
        val pkgName: String?
        when (currentDisplayMode) {
            DisplayMode.NOTIFICATION -> {
                pendingIntent = IslandStateHolder.activeNotification?.contentIntent
                pkgName = IslandStateHolder.activeNotification?.packageName
            }
            DisplayMode.CALL -> {
                pendingIntent = IslandStateHolder.activeCall?.contentIntent
                pkgName = IslandStateHolder.activeCall?.packageName
            }
            DisplayMode.MUSIC -> {
                pendingIntent = IslandStateHolder.activeMedia?.launchIntent
                pkgName = IslandStateHolder.activeMedia?.packageName
            }
            else -> {
                pendingIntent = null
                pkgName = null
            }
        }

        var launched = false
        if (pendingIntent != null) {
            try {
                pendingIntent.send()
                launched = true
            } catch (_: Exception) {
            }
        }
        if (!launched && pkgName != null) {
            val launch = packageManager.getLaunchIntentForPackage(pkgName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    startActivity(launch)
                    launched = true
                } catch (_: Exception) {
                }
            }
        }

        if (launched) {
            isExpanded = false
            if (currentDisplayMode == DisplayMode.NOTIFICATION) {
                mainHandler.removeCallbacks(notificationHideRunnable)
                IslandStateHolder.clearNotification()
            } else {
                renderCurrentState()
            }
        }
    }

    private fun canLaunchPackage(packageName: String): Boolean {
        return packageManager.getLaunchIntentForPackage(packageName) != null
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    companion object {
        @Volatile
        var instance: IslandAccessibilityService? = null

        private const val TEST_POPUP_DURATION_MS = 6000L
    }
}

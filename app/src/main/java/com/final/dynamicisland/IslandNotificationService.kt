package com.final.dynamicisland

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

class IslandNotificationService : NotificationListenerService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: IslandPrefs
    private var mediaSessionManager: MediaSessionManager? = null
    private lateinit var listenerComponent: ComponentName

    private val registeredControllers = mutableListOf<Pair<MediaController, MediaController.Callback>>()
    private val activeCalls = LinkedHashMap<String, IslandCallState>()

    private var lastNotificationSignature: String? = null
    private var lastNotificationTimeMs: Long = 0L

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            mainHandler.post {
                bindMediaControllers(controllers.orEmpty())
            }
        }

    override fun onCreate() {
        super.onCreate()
        prefs = IslandPrefs(this)
        listenerComponent = ComponentName(this, IslandNotificationService::class.java)
        startForegroundSilent()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSilent()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep foreground service alive when user swipes app from Recents.
        startForegroundSilent()
        super.onTaskRemoved(rootIntent)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        startForegroundSilent()
        mainHandler.post {
            setupMediaSessionListener()
            syncExistingNotifications()
        }
    }

    override fun onListenerDisconnected() {
        mainHandler.post {
            teardownMediaSessionListener()
            activeCalls.clear()
            IslandStateHolder.updateCall(null)
            IslandStateHolder.updateMedia(null)
        }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        mainHandler.post {
            teardownMediaSessionListener()
        }
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        // NEVER call cancelNotification(): system shade & app badges stay untouched.
        if (isCallNotification(notification)) {
            val callState = extractCallState(sbn, notification)
            mainHandler.post {
                activeCalls[sbn.key] = callState
                IslandStateHolder.updateCall(activeCalls.values.lastOrNull())
            }
            return
        }

        // Ignore background ongoing/progress notifications to avoid spamming the island
        val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        if (isOngoing) return

        if (!prefs.isAppAllowed(sbn.packageName)) return

        val state = extractNotificationState(sbn, notification) ?: return
        val signature = "${state.packageName}|${state.title}|${state.body}"
        val now = System.currentTimeMillis()
        if (signature == lastNotificationSignature && now - lastNotificationTimeMs < 1200L) {
            return
        }
        lastNotificationSignature = signature
        lastNotificationTimeMs = now

        IslandStateHolder.postNotification(state)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        mainHandler.post {
            if (activeCalls.remove(sbn.key) != null) {
                IslandStateHolder.updateCall(activeCalls.values.lastOrNull())
            }
        }
        IslandStateHolder.clearNotification(sbn.key)
    }

    private fun startForegroundSilent() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.fgs_channel_name),
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            manager.createNotificationChannel(channel)
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_island_spark)
            .setContentTitle(getString(R.string.fgs_notification_title))
            .setContentText(getString(R.string.fgs_notification_text))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(contentPendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                FOREGROUND_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(FOREGROUND_ID, notification)
        }
    }

    private fun syncExistingNotifications() {
        val current = try {
            activeNotifications
        } catch (_: Exception) {
            null
        } ?: return

        activeCalls.clear()
        for (sbn in current) {
            val notif = sbn.notification ?: continue
            if (isCallNotification(notif)) {
                activeCalls[sbn.key] = extractCallState(sbn, notif)
            }
        }
        IslandStateHolder.updateCall(activeCalls.values.lastOrNull())
    }

    private fun setupMediaSessionListener() {
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        mediaSessionManager = msm
        try {
            msm.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            msm.addOnActiveSessionsChangedListener(sessionsChangedListener, listenerComponent, mainHandler)
            val controllers = msm.getActiveSessions(listenerComponent)
            bindMediaControllers(controllers)
        } catch (_: SecurityException) {
        }
    }

    private fun teardownMediaSessionListener() {
        clearRegisteredControllers()
        try {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (_: Exception) {
        }
    }

    private fun clearRegisteredControllers() {
        for ((controller, callback) in registeredControllers) {
            try {
                controller.unregisterCallback(callback)
            } catch (_: Exception) {
            }
        }
        registeredControllers.clear()
    }

    private fun bindMediaControllers(controllers: List<MediaController>) {
        clearRegisteredControllers()
        for (controller in controllers) {
            if (controller.packageName == packageName) continue
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    mainHandler.post { evaluateActiveMedia(controllers) }
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    mainHandler.post { evaluateActiveMedia(controllers) }
                }

                override fun onSessionDestroyed() {
                    mainHandler.post { evaluateActiveMedia(controllers) }
                }
            }
            try {
                controller.registerCallback(callback, mainHandler)
                registeredControllers.add(controller to callback)
            } catch (_: Exception) {
            }
        }
        evaluateActiveMedia(controllers)
    }

    private fun evaluateActiveMedia(controllers: List<MediaController>) {
        val playingController = controllers.firstOrNull { controller ->
            if (controller.packageName == packageName) return@firstOrNull false
            val st = controller.playbackState?.state
            st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        }

        if (playingController == null) {
            IslandStateHolder.updateMedia(null)
            return
        }

        val metadata = playingController.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: getAppLabel(playingController.packageName)
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: getAppLabel(playingController.packageName)

        val rawArt = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val scaledArt = rawArt?.let { scaleBitmap(it, MAX_ICON_PX) }
            ?: loadScaledAppIcon(playingController.packageName)

        IslandStateHolder.updateMedia(
            IslandMediaState(
                packageName = playingController.packageName,
                title = title,
                subtitle = artist,
                albumArt = scaledArt,
                isPlaying = true,
                token = playingController.sessionToken,
                launchIntent = playingController.sessionActivity
            )
        )
    }

    private fun isCallNotification(notification: Notification): Boolean {
        if (notification.category == Notification.CATEGORY_CALL) return true
        val template = notification.extras?.getString(Notification.EXTRA_TEMPLATE)
        return template == "android.app.Notification\$CallStyle"
    }

    private fun extractCallState(sbn: StatusBarNotification, notification: Notification): IslandCallState {
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() } ?: getAppLabel(sbn.packageName)
        val subtitle = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() } ?: "Ongoing call"
        val icon = extractNotificationBitmap(sbn.packageName, notification)

        return IslandCallState(
            key = sbn.key,
            packageName = sbn.packageName,
            title = title,
            subtitle = subtitle,
            icon = icon,
            contentIntent = notification.contentIntent
        )
    }

    private fun extractNotificationState(
        sbn: StatusBarNotification,
        notification: Notification
    ): IslandNotificationState? {
        val extras = notification.extras ?: return null
        val title = (extras.getCharSequence(Notification.EXTRA_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG))
            ?.toString()?.trim().orEmpty()

        val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
            ?.toString()?.trim().orEmpty()

        if (title.isEmpty() && body.isEmpty()) return null

        val resolvedTitle = title.ifEmpty { getAppLabel(sbn.packageName) }
        val icon = extractNotificationBitmap(sbn.packageName, notification)

        return IslandNotificationState(
            key = sbn.key,
            packageName = sbn.packageName,
            title = resolvedTitle,
            body = body,
            icon = icon,
            contentIntent = notification.contentIntent,
            postedAt = sbn.postTime
        )
    }

    private fun extractNotificationBitmap(pkg: String, notification: Notification): Bitmap? {
        val largeIcon: Icon? = notification.getLargeIcon()
        if (largeIcon != null) {
            val drawable = try {
                largeIcon.loadDrawable(this)
            } catch (_: Exception) {
                null
            }
            if (drawable != null) {
                return drawableToScaledBitmap(drawable, MAX_ICON_PX)
            }
        }
        return loadScaledAppIcon(pkg)
    }

    private fun loadScaledAppIcon(pkg: String): Bitmap? {
        return try {
            val drawable = packageManager.getApplicationIcon(pkg)
            drawableToScaledBitmap(drawable, MAX_ICON_PX)
        } catch (_: Exception) {
            null
        }
    }

    private fun drawableToScaledBitmap(drawable: Drawable, maxPx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return scaleBitmap(drawable.bitmap, maxPx)
        }
        val bitmap = Bitmap.createBitmap(maxPx, maxPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    private fun scaleBitmap(src: Bitmap, maxPx: Int): Bitmap {
        val safeSrc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            src.config == Bitmap.Config.HARDWARE
        ) {
            src.copy(Bitmap.Config.ARGB_8888, false) ?: return src
        } else {
            src
        }
        val w = safeSrc.width
        val h = safeSrc.height
        if (w <= maxPx && h <= maxPx) return safeSrc
        val ratio = minOf(maxPx.toFloat() / w, maxPx.toFloat() / h)
        val targetW = (w * ratio).toInt().coerceAtLeast(1)
        val targetH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(safeSrc, targetW, targetH, true)
    }

    private fun getAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    companion object {
        private const val CHANNEL_ID = "dynamic_island_keepalive"
        private const val FOREGROUND_ID = 1001
        private const val MAX_ICON_PX = 72
    }
}

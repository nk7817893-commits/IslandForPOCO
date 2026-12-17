package com.offline.dynamicisland.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.offline.dynamicisland.R
import com.offline.dynamicisland.bridge.IslandEvent
import com.offline.dynamicisland.bridge.IslandEventBus
import com.offline.dynamicisland.data.IslandPreferences
import java.util.concurrent.ConcurrentHashMap

class IslandNotificationListenerService : NotificationListenerService() {

    inner class LocalBinder : Binder() {
        fun getService(): IslandNotificationListenerService =
            this@IslandNotificationListenerService
    }

    private val localBinder = LocalBinder()
    private lateinit var prefs: IslandPreferences

    private var mediaSessionManager: MediaSessionManager? = null
    private val trackedControllers = ConcurrentHashMap<String, Pair<MediaController, MediaController.Callback>>()

    private var lastNotifSignature: String = ""
    private var lastNotifTimeMs: Long = 0L

    private var lastTrackSignature: String = ""
    private var lastTrackPlaying: Boolean = false

    private val activeSessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            updateMediaControllers(controllers.orEmpty())
        }

    override fun onCreate() {
        super.onCreate()
        prefs = IslandPreferences(applicationContext)
    }

    override fun onBind(intent: Intent?): IBinder? {
        return if (intent?.action == ACTION_INTERNAL_BIND) {
            localBinder
        } else {
            super.onBind(intent)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        IslandEventBus.isNotificationListenerConnected = true
        prefs.ensureDefaultsInitialized(applicationContext)
        setupMediaSessionTracking()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        IslandEventBus.isNotificationListenerConnected = false
        clearMediaControllers()
        try {
            requestRebind(ComponentName(this, IslandNotificationListenerService::class.java))
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        IslandEventBus.isNotificationListenerConnected = false
        clearMediaControllers()
        try {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(activeSessionsListener)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // NEVER call cancelNotification() or cancelAllNotifications() — system shade & badges stay untouched.
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return

        val notification = sbn.notification ?: return

        // Ignore group summary duplicates so only actual alerts pop up
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        // Respect user's Allowed Apps filter
        if (!prefs.isPackageAllowed(pkg)) return

        val isCall = isCallNotification(notification)
        if (isCall && !prefs.callsEnabled) return

        // Media notifications are handled cleanly via MediaSessionManager to avoid progress-bar spam
        if (!isCall && isMediaStyleNotification(notification)) {
            return
        }

        // Skip persistent non-call ongoing notifications (e.g., silent background service status)
        if (!isCall && (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) {
            return
        }

        val extras = notification.extras ?: Bundle.EMPTY
        val title = extractString(extras, Notification.EXTRA_CONVERSATION_TITLE)
            ?: extractString(extras, Notification.EXTRA_TITLE)
            ?: getAppLabel(pkg)

        val subtitle = extractString(extras, Notification.EXTRA_BIG_TEXT)
            ?: extractString(extras, Notification.EXTRA_TEXT)
            ?: extractString(extras, Notification.EXTRA_SUB_TEXT)
            ?: if (isCall) getString(R.string.incoming_call_fallback) else getAppLabel(pkg)

        if (title.isBlank() && subtitle.isBlank()) return

        val now = System.currentTimeMillis()
        val signature = "${sbn.key}|$title|$subtitle"
        if (!isCall && signature == lastNotifSignature && (now - lastNotifTimeMs) < DEDUP_WINDOW_MS) {
            return
        }
        lastNotifSignature = signature
        lastNotifTimeMs = now

        val iconBitmap = extractNotificationIcon(pkg, notification, extras)

        IslandEventBus.post(
            IslandEvent.NotificationAlert(
                packageName = pkg,
                title = title,
                subtitle = subtitle,
                iconBitmap = iconBitmap,
                contentIntent = notification.contentIntent,
                isCall = isCall
            )
        )
    }

    private fun setupMediaSessionTracking() {
        try {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            mediaSessionManager = msm
            val component = ComponentName(this, IslandNotificationListenerService::class.java)
            msm.addOnActiveSessionsChangedListener(activeSessionsListener, component)
            updateMediaControllers(msm.getActiveSessions(component))
        } catch (e: SecurityException) {
            Log.w(TAG, "MediaSession access unavailable: ${e.message}")
        } catch (_: Exception) {
        }
    }

    private fun updateMediaControllers(controllers: List<MediaController>) {
        val activePackages = controllers.map { it.packageName }.toSet()

        // Remove stale controllers
        val iterator = trackedControllers.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!activePackages.contains(entry.key)) {
                try {
                    entry.value.first.unregisterCallback(entry.value.second)
                } catch (_: Exception) {
                }
                iterator.remove()
            }
        }

        // Register new controllers
        for (controller in controllers) {
            val pkg = controller.packageName ?: continue
            if (pkg == packageName) continue
            if (trackedControllers.containsKey(pkg)) continue

            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    handleMediaUpdate(controller, metadata, controller.playbackState)
                }

                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    handleMediaUpdate(controller, controller.metadata, state)
                }
            }
            try {
                controller.registerCallback(callback)
                trackedControllers[pkg] = controller to callback
            } catch (_: Exception) {
            }
        }
    }

    private fun handleMediaUpdate(
        controller: MediaController,
        metadata: MediaMetadata?,
        state: PlaybackState?
    ) {
        if (!prefs.musicEnabled) return
        val pkg = controller.packageName ?: return
        if (!prefs.isPackageAllowed(pkg)) return

        val isPlaying = state?.state == PlaybackState.STATE_PLAYING
        if (!isPlaying) {
            lastTrackPlaying = false
            return
        }

        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        if (title.isEmpty()) return

        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()
            ?: getAppLabel(pkg)

        val signature = "$pkg|$title|$artist"
        if (lastTrackPlaying && signature == lastTrackSignature) {
            return
        }
        lastTrackSignature = signature
        lastTrackPlaying = true

        val rawArt = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val artBitmap = if (rawArt != null) {
            scaleBitmap(rawArt, MAX_ICON_PX)
        } else {
            loadAppIconBitmap(pkg)
        }

        IslandEventBus.post(
            IslandEvent.MusicAlert(
                packageName = pkg,
                trackTitle = title,
                artistName = artist,
                albumArt = artBitmap
            )
        )
    }

    private fun clearMediaControllers() {
        for ((_, pair) in trackedControllers) {
            try {
                pair.first.unregisterCallback(pair.second)
            } catch (_: Exception) {
            }
        }
        trackedControllers.clear()
    }

    private fun isCallNotification(notification: Notification): Boolean {
        if (notification.category == Notification.CATEGORY_CALL) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val template = notification.extras?.getString(Notification.EXTRA_TEMPLATE)
            if (template == Notification.CallStyle::class.java.name) return true
        }
        return false
    }

    private fun isMediaStyleNotification(notification: Notification): Boolean {
        if (notification.category == Notification.CATEGORY_TRANSPORT) return true
        val template = notification.extras?.getString(Notification.EXTRA_TEMPLATE)
        return template == Notification.MediaStyle::class.java.name
    }

    private fun extractString(extras: Bundle, key: String): String? {
        return extras.getCharSequence(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractNotificationIcon(
        pkg: String,
        notification: Notification,
        extras: Bundle
    ): Bitmap? {
        val largeBitmap = compatGetBitmap(extras, Notification.EXTRA_LARGE_ICON)
        if (largeBitmap != null) {
            return scaleBitmap(largeBitmap, MAX_ICON_PX)
        }
        val largeIcon = notification.getLargeIcon()
        if (largeIcon != null) {
            try {
                val drawable = largeIcon.loadDrawable(this)
                if (drawable != null) {
                    return drawableToScaledBitmap(drawable, MAX_ICON_PX)
                }
            } catch (_: Exception) {
            }
        }
        return loadAppIconBitmap(pkg)
    }

    @Suppress("DEPRECATION")
    private fun compatGetBitmap(extras: Bundle, key: String): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(key, Bitmap::class.java)
        } else {
            extras.getParcelable(key) as? Bitmap
        }
    }

    private fun loadAppIconBitmap(pkg: String): Bitmap? {
        return try {
            val drawable = packageManager.getApplicationIcon(pkg)
            drawableToScaledBitmap(drawable, MAX_ICON_PX)
        } catch (_: Exception) {
            null
        }
    }

    private fun getAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    private fun drawableToScaledBitmap(drawable: Drawable, maxPx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return scaleBitmap(drawable.bitmap, maxPx)
        }
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: maxPx
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: maxPx
        val targetW = w.coerceAtMost(maxPx)
        val targetH = h.coerceAtMost(maxPx)
        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, targetW, targetH)
        drawable.draw(canvas)
        return bitmap
    }

    private fun scaleBitmap(source: Bitmap, maxPx: Int): Bitmap {
        val maxDim = maxOf(source.width, source.height)
        if (maxDim <= maxPx) return source
        val ratio = maxPx.toFloat() / maxDim.toFloat()
        val w = (source.width * ratio).toInt().coerceAtLeast(1)
        val h = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    companion object {
        const val ACTION_INTERNAL_BIND = "com.offline.dynamicisland.INTERNAL_BIND"
        private const val TAG = "IslandNotifService"
        private const val DEDUP_WINDOW_MS = 2000L
        private const val MAX_ICON_PX = 96
    }
}

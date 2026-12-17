package com.offline.dynamicisland.bridge

import android.app.PendingIntent
import android.graphics.Bitmap

sealed class IslandEvent {
    data class NotificationAlert(
        val packageName: String,
        val title: String,
        val subtitle: String,
        val iconBitmap: Bitmap?,
        val contentIntent: PendingIntent?,
        val isCall: Boolean
    ) : IslandEvent()

    data class MusicAlert(
        val packageName: String,
        val trackTitle: String,
        val artistName: String,
        val albumArt: Bitmap?
    ) : IslandEvent()

    data class ChargingAlert(
        val batteryPercent: Int,
        val isFastCharging: Boolean
    ) : IslandEvent()

    data object GeometryChanged : IslandEvent()

    data object PreviewAlert : IslandEvent()
}

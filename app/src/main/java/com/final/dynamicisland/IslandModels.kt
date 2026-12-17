package com.final.dynamicisland

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.session.MediaSession

data class IslandMediaState(
    val packageName: String,
    val title: String,
    val subtitle: String,
    val albumArt: Bitmap?,
    val isPlaying: Boolean,
    val token: MediaSession.Token?,
    val launchIntent: PendingIntent?
)

data class IslandCallState(
    val key: String,
    val packageName: String,
    val title: String,
    val subtitle: String,
    val icon: Bitmap?,
    val contentIntent: PendingIntent?
)

data class IslandNotificationState(
    val key: String,
    val packageName: String,
    val title: String,
    val body: String,
    val icon: Bitmap?,
    val contentIntent: PendingIntent?,
    val postedAt: Long
)

data class AppEntry(
    val appName: String,
    val packageName: String,
    val icon: Drawable?,
    val isSystem: Boolean
)

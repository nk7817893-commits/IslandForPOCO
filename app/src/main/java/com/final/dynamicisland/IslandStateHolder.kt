package com.final.dynamicisland

object IslandStateHolder {
    @Volatile
    var activeMedia: IslandMediaState? = null
        private set

    @Volatile
    var activeCall: IslandCallState? = null
        private set

    @Volatile
    var activeNotification: IslandNotificationState? = null
        private set

    fun updateMedia(media: IslandMediaState?) {
        activeMedia = media
        IslandAccessibilityService.instance?.onStateChanged()
    }

    fun updateCall(call: IslandCallState?) {
        activeCall = call
        IslandAccessibilityService.instance?.onStateChanged()
    }

    fun postNotification(notification: IslandNotificationState) {
        activeNotification = notification
        IslandAccessibilityService.instance?.onNotificationArrived()
    }

    fun clearNotification(key: String? = null) {
        val current = activeNotification ?: return
        if (key == null || current.key == key) {
            activeNotification = null
            IslandAccessibilityService.instance?.onStateChanged()
        }
    }
}

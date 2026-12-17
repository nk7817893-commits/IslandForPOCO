package com.offline.dynamicisland.bridge

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

object IslandEventBus {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(IslandEvent) -> Unit>()

    @Volatile
    var isAccessibilityConnected: Boolean = false

    @Volatile
    var isNotificationListenerConnected: Boolean = false

    fun register(listener: (IslandEvent) -> Unit) {
        listeners.add(listener)
    }

    fun unregister(listener: (IslandEvent) -> Unit) {
        listeners.remove(listener)
    }

    fun post(event: IslandEvent) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatch(event)
        } else {
            mainHandler.post { dispatch(event) }
        }
    }

    private fun dispatch(event: IslandEvent) {
        for (listener in listeners) {
            listener(event)
        }
    }
}

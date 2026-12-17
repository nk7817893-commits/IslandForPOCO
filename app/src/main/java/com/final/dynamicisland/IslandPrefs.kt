package com.final.dynamicisland

import android.content.Context
import android.content.SharedPreferences

class IslandPrefs(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var offsetX: Int
        get() = prefs.getInt(KEY_OFFSET_X, DEFAULT_OFFSET_X)
        set(value) = prefs.edit().putInt(KEY_OFFSET_X, value.coerceIn(MIN_OFFSET_X, MAX_OFFSET_X)).apply()

    var offsetY: Int
        get() = prefs.getInt(KEY_OFFSET_Y, DEFAULT_OFFSET_Y)
        set(value) = prefs.edit().putInt(KEY_OFFSET_Y, value.coerceIn(MIN_OFFSET_Y, MAX_OFFSET_Y)).apply()

    var widthDp: Int
        get() = prefs.getInt(KEY_WIDTH_DP, DEFAULT_WIDTH_DP)
        set(value) = prefs.edit().putInt(KEY_WIDTH_DP, value.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP)).apply()

    var heightDp: Int
        get() = prefs.getInt(KEY_HEIGHT_DP, DEFAULT_HEIGHT_DP)
        set(value) = prefs.edit().putInt(KEY_HEIGHT_DP, value.coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)).apply()

    var notificationDurationSec: Int
        get() = prefs.getInt(KEY_DURATION_SEC, DEFAULT_DURATION_SEC)
        set(value) = prefs.edit().putInt(KEY_DURATION_SEC, value.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)).apply()

    var keepUntilSwiped: Boolean
        get() = prefs.getBoolean(KEY_KEEP_UNTIL_SWIPED, false)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_UNTIL_SWIPED, value).apply()

    var defaultAllowAll: Boolean
        get() = prefs.getBoolean(KEY_DEFAULT_ALLOW_ALL, true)
        private set(value) = prefs.edit().putBoolean(KEY_DEFAULT_ALLOW_ALL, value).apply()

    fun resetGeometry() {
        prefs.edit()
            .putInt(KEY_OFFSET_X, DEFAULT_OFFSET_X)
            .putInt(KEY_OFFSET_Y, DEFAULT_OFFSET_Y)
            .putInt(KEY_WIDTH_DP, DEFAULT_WIDTH_DP)
            .putInt(KEY_HEIGHT_DP, DEFAULT_HEIGHT_DP)
            .apply()
    }

    fun isAppAllowed(packageName: String): Boolean {
        return if (defaultAllowAll) {
            !getSet(KEY_BLOCKED_PACKAGES).contains(packageName)
        } else {
            getSet(KEY_ALLOWED_PACKAGES).contains(packageName)
        }
    }

    fun setAppAllowed(packageName: String, allowed: Boolean) {
        if (defaultAllowAll) {
            val blocked = getSet(KEY_BLOCKED_PACKAGES).toMutableSet()
            if (allowed) blocked.remove(packageName) else blocked.add(packageName)
            prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, blocked).apply()
        } else {
            val allowedSet = getSet(KEY_ALLOWED_PACKAGES).toMutableSet()
            if (allowed) allowedSet.add(packageName) else allowedSet.remove(packageName)
            prefs.edit().putStringSet(KEY_ALLOWED_PACKAGES, allowedSet).apply()
        }
    }

    fun allowAllApps() {
        prefs.edit()
            .putBoolean(KEY_DEFAULT_ALLOW_ALL, true)
            .putStringSet(KEY_BLOCKED_PACKAGES, emptySet())
            .apply()
    }

    fun disallowAllApps() {
        prefs.edit()
            .putBoolean(KEY_DEFAULT_ALLOW_ALL, false)
            .putStringSet(KEY_ALLOWED_PACKAGES, emptySet())
            .apply()
    }

    fun getFilterSummary(): String {
        return if (defaultAllowAll) {
            val blockedCount = getSet(KEY_BLOCKED_PACKAGES).size
            if (blockedCount == 0) "All apps enabled" else "All apps enabled ($blockedCount blocked)"
        } else {
            val allowedCount = getSet(KEY_ALLOWED_PACKAGES).size
            "$allowedCount apps enabled"
        }
    }

    private fun getSet(key: String): Set<String> {
        val stored = prefs.getStringSet(key, emptySet()) ?: emptySet()
        return HashSet(stored)
    }

    companion object {
        private const val PREFS_NAME = "dynamic_island_prefs"

        private const val KEY_OFFSET_X = "offset_x"
        private const val KEY_OFFSET_Y = "offset_y"
        private const val KEY_WIDTH_DP = "width_dp"
        private const val KEY_HEIGHT_DP = "height_dp"
        private const val KEY_DURATION_SEC = "duration_sec"
        private const val KEY_KEEP_UNTIL_SWIPED = "keep_until_swiped"
        private const val KEY_DEFAULT_ALLOW_ALL = "default_allow_all"
        private const val KEY_ALLOWED_PACKAGES = "allowed_packages"
        private const val KEY_BLOCKED_PACKAGES = "blocked_packages"

        const val MIN_OFFSET_X = -250
        const val MAX_OFFSET_X = 250
        const val DEFAULT_OFFSET_X = 0

        const val MIN_OFFSET_Y = 0
        const val MAX_OFFSET_Y = 250
        const val DEFAULT_OFFSET_Y = 35

        const val MIN_WIDTH_DP = 140
        const val MAX_WIDTH_DP = 360
        const val DEFAULT_WIDTH_DP = 220

        const val MIN_HEIGHT_DP = 30
        const val MAX_HEIGHT_DP = 72
        const val DEFAULT_HEIGHT_DP = 42

        const val MIN_DURATION_SEC = 5
        const val MAX_DURATION_SEC = 60
        const val DEFAULT_DURATION_SEC = 15
    }
}

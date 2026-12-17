package com.offline.dynamicisland.data

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

class IslandPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var xOffsetDp: Float
        get() = prefs.getFloat(KEY_X_OFFSET, DEFAULT_X_OFFSET_DP)
        set(value) = prefs.edit().putFloat(KEY_X_OFFSET, value).apply()

    var yOffsetDp: Float
        get() = prefs.getFloat(KEY_Y_OFFSET, DEFAULT_Y_OFFSET_DP)
        set(value) = prefs.edit().putFloat(KEY_Y_OFFSET, value).apply()

    var widthDp: Float
        get() = prefs.getFloat(KEY_WIDTH, DEFAULT_WIDTH_DP)
        set(value) = prefs.edit().putFloat(KEY_WIDTH, value).apply()

    var heightDp: Float
        get() = prefs.getFloat(KEY_HEIGHT, DEFAULT_HEIGHT_DP)
        set(value) = prefs.edit().putFloat(KEY_HEIGHT, value).apply()

    var callsEnabled: Boolean
        get() = prefs.getBoolean(KEY_CALLS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_CALLS_ENABLED, value).apply()

    var musicEnabled: Boolean
        get() = prefs.getBoolean(KEY_MUSIC_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MUSIC_ENABLED, value).apply()

    var chargingEnabled: Boolean
        get() = prefs.getBoolean(KEY_CHARGING_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_CHARGING_ENABLED, value).apply()

    fun resetGeometry() {
        prefs.edit()
            .putFloat(KEY_X_OFFSET, DEFAULT_X_OFFSET_DP)
            .putFloat(KEY_Y_OFFSET, DEFAULT_Y_OFFSET_DP)
            .putFloat(KEY_WIDTH, DEFAULT_WIDTH_DP)
            .putFloat(KEY_HEIGHT, DEFAULT_HEIGHT_DP)
            .apply()
    }

    fun getAllowedPackages(): Set<String> {
        val stored = prefs.getStringSet(KEY_ALLOWED_PACKAGES, null)
        return if (stored != null) HashSet(stored) else emptySet()
    }

    fun setAllowedPackages(packages: Set<String>) {
        prefs.edit()
            .putStringSet(KEY_ALLOWED_PACKAGES, HashSet(packages))
            .putBoolean(KEY_ALLOWED_INITIALIZED, true)
            .apply()
    }

    fun setPackageAllowed(packageName: String, allowed: Boolean) {
        val updated = HashSet(getAllowedPackages())
        if (allowed) {
            updated.add(packageName)
        } else {
            updated.remove(packageName)
        }
        setAllowedPackages(updated)
    }

    fun isPackageAllowed(packageName: String): Boolean {
        return getAllowedPackages().contains(packageName)
    }

    fun ensureDefaultsInitialized(context: Context) {
        if (prefs.getBoolean(KEY_ALLOWED_INITIALIZED, false)) return
        val pm = context.packageManager
        val installed = try {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
        } catch (_: Exception) {
            emptyList()
        }
        val defaults = HashSet<String>()
        val ownPackage = context.packageName
        for (app in installed) {
            if (app.packageName == ownPackage) continue
            val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            if (!isSystem || isDefaultAllowedSystemApp(app.packageName)) {
                defaults.add(app.packageName)
            }
        }
        setAllowedPackages(defaults)
    }

    private fun isDefaultAllowedSystemApp(packageName: String): Boolean {
        val lower = packageName.lowercase()
        return DEFAULT_SYSTEM_KEYWORDS.any { lower.contains(it) }
    }

    companion object {
        private const val PREFS_NAME = "dynamic_island_prefs"
        private const val KEY_X_OFFSET = "x_offset_dp"
        private const val KEY_Y_OFFSET = "y_offset_dp"
        private const val KEY_WIDTH = "width_dp"
        private const val KEY_HEIGHT = "height_dp"
        private const val KEY_CALLS_ENABLED = "calls_enabled"
        private const val KEY_MUSIC_ENABLED = "music_enabled"
        private const val KEY_CHARGING_ENABLED = "charging_enabled"
        private const val KEY_ALLOWED_PACKAGES = "allowed_packages"
        private const val KEY_ALLOWED_INITIALIZED = "allowed_initialized"

        const val DEFAULT_X_OFFSET_DP = 0f
        const val DEFAULT_Y_OFFSET_DP = 12f
        const val DEFAULT_WIDTH_DP = 296f
        const val DEFAULT_HEIGHT_DP = 64f

        private val DEFAULT_SYSTEM_KEYWORDS = listOf(
            "dialer", "telecom", "phone", "messaging", "mms", "sms",
            "music", "audio", "deskclock", "clock", "calendar", "gallery"
        )
    }
}

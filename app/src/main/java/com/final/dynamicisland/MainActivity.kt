package com.final.dynamicisland

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.final.dynamicisland.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: IslandPrefs
    private var isUpdatingUi = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = IslandPrefs(this)
        setupClickListeners()
        setupSlidersAndSwitches()
        syncControlsFromPrefs()
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
        if (isNotificationAccessEnabled()) {
            try {
                NotificationListenerService.requestRebind(
                    ComponentName(this, IslandNotificationService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun setupClickListeners() {
        binding.btnTestPopup.setOnClickListener {
            val service = IslandAccessibilityService.instance
            if (service != null) {
                service.showTestPopup()
            } else {
                Toast.makeText(this, R.string.enable_accessibility_toast, Toast.LENGTH_SHORT).show()
                openAccessibilitySettings()
            }
        }

        binding.btnAccessibility.setOnClickListener {
            openAccessibilitySettings()
        }

        binding.btnNotificationAccess.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {
                openAppDetailsFallback()
            }
        }

        binding.btnBatteryOpt.setOnClickListener {
            requestIgnoreBatteryOptimization()
        }

        binding.btnAutostart.setOnClickListener {
            openMiuiHyperOsAutostart()
        }

        binding.btnAllowedApps.setOnClickListener {
            startActivity(Intent(this, AllowedAppsActivity::class.java))
        }

        binding.btnResetGeometry.setOnClickListener {
            prefs.resetGeometry()
            syncControlsFromPrefs()
            IslandAccessibilityService.instance?.applyLayoutFromPrefs()
        }
    }

    private fun setupSlidersAndSwitches() {
        binding.seekX.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            if (isUpdatingUi) return@simpleSeekListener
            val value = progress + IslandPrefs.MIN_OFFSET_X
            prefs.offsetX = value
            binding.tvXValue.text = "$value px"
            IslandAccessibilityService.instance?.applyLayoutFromPrefs()
        })

        binding.seekY.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            if (isUpdatingUi) return@simpleSeekListener
            val value = progress + IslandPrefs.MIN_OFFSET_Y
            prefs.offsetY = value
            binding.tvYValue.text = "$value px"
            IslandAccessibilityService.instance?.applyLayoutFromPrefs()
        })

        binding.seekWidth.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            if (isUpdatingUi) return@simpleSeekListener
            val value = progress + IslandPrefs.MIN_WIDTH_DP
            prefs.widthDp = value
            binding.tvWidthValue.text = "$value dp"
            IslandAccessibilityService.instance?.applyLayoutFromPrefs()
        })

        binding.seekHeight.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            if (isUpdatingUi) return@simpleSeekListener
            val value = progress + IslandPrefs.MIN_HEIGHT_DP
            prefs.heightDp = value
            binding.tvHeightValue.text = "$value dp"
            IslandAccessibilityService.instance?.applyLayoutFromPrefs()
        })

        binding.seekDuration.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            if (isUpdatingUi) return@simpleSeekListener
            val value = progress + IslandPrefs.MIN_DURATION_SEC
            prefs.notificationDurationSec = value
            binding.tvDurationValue.text = "${value}s"
            IslandAccessibilityService.instance?.onBehaviorPrefsChanged()
        })

        binding.switchKeepUntilSwiped.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            prefs.keepUntilSwiped = isChecked
            binding.seekDuration.isEnabled = !isChecked
            IslandAccessibilityService.instance?.onBehaviorPrefsChanged()
        }
    }

    private fun syncControlsFromPrefs() {
        isUpdatingUi = true
        binding.seekX.progress = prefs.offsetX - IslandPrefs.MIN_OFFSET_X
        binding.tvXValue.text = "${prefs.offsetX} px"

        binding.seekY.progress = prefs.offsetY - IslandPrefs.MIN_OFFSET_Y
        binding.tvYValue.text = "${prefs.offsetY} px"

        binding.seekWidth.progress = prefs.widthDp - IslandPrefs.MIN_WIDTH_DP
        binding.tvWidthValue.text = "${prefs.widthDp} dp"

        binding.seekHeight.progress = prefs.heightDp - IslandPrefs.MIN_HEIGHT_DP
        binding.tvHeightValue.text = "${prefs.heightDp} dp"

        binding.seekDuration.progress = prefs.notificationDurationSec - IslandPrefs.MIN_DURATION_SEC
        binding.tvDurationValue.text = "${prefs.notificationDurationSec}s"

        val keepUntilSwiped = prefs.keepUntilSwiped
        binding.switchKeepUntilSwiped.isChecked = keepUntilSwiped
        binding.seekDuration.isEnabled = !keepUntilSwiped
        isUpdatingUi = false
    }

    private fun refreshStatuses() {
        val accEnabled = isAccessibilityServiceEnabled()
        binding.tvAccessibilityStatus.text =
            getString(if (accEnabled) R.string.status_enabled else R.string.status_disabled)
        binding.tvAccessibilityStatus.setTextColor(
            getColor(if (accEnabled) R.color.accent_green else R.color.accent_amber)
        )

        val notifEnabled = isNotificationAccessEnabled()
        binding.tvNotificationStatus.text =
            getString(if (notifEnabled) R.string.status_enabled else R.string.status_disabled)
        binding.tvNotificationStatus.setTextColor(
            getColor(if (notifEnabled) R.color.accent_green else R.color.accent_amber)
        )

        val batteryUnrestricted = isBatteryOptimizationIgnored()
        binding.tvBatteryStatus.text =
            getString(if (batteryUnrestricted) R.string.status_unrestricted else R.string.status_restricted)
        binding.tvBatteryStatus.setTextColor(
            getColor(if (batteryUnrestricted) R.color.accent_green else R.color.accent_amber)
        )

        binding.tvAllowedAppsSummary.text = prefs.getFilterSummary()
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        if (IslandAccessibilityService.instance != null) return true
        val expectedFull = "$packageName/${IslandAccessibilityService::class.java.name}"
        val expectedShort = "$packageName/.${IslandAccessibilityService::class.java.simpleName}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.split(':').any {
            it.equals(expectedFull, ignoreCase = true) ||
                it.equals(expectedShort, ignoreCase = true)
        }
    }

    private fun isNotificationAccessEnabled(): Boolean {
        val flat = ComponentName(this, IslandNotificationService::class.java).flattenToString()
        val shortFlat = ComponentName(this, IslandNotificationService::class.java).flattenToShortString()
        val enabled = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return enabled.split(':').any {
            it.equals(flat, ignoreCase = true) || it.equals(shortFlat, ignoreCase = true)
        }
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {
            openAppDetailsFallback()
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimization() {
        if (isBatteryOptimizationIgnored()) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                openAppDetailsFallback()
            }
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                Toast.makeText(this, R.string.battery_fallback_toast, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                openAppDetailsFallback()
            }
        }
    }

    private fun openMiuiHyperOsAutostart() {
        val candidates = listOf(
            Intent().setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            ),
            Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity"
                )
                putExtra("extra_pkgname", packageName)
            },
            Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT)
        )

        for (intent in candidates) {
            try {
                if (intent.resolveActivity(packageManager) != null) {
                    startActivity(intent)
                    return
                }
            } catch (_: Exception) {
            }
        }

        Toast.makeText(this, R.string.autostart_fallback_toast, Toast.LENGTH_SHORT).show()
        openAppDetailsFallback()
    }

    private fun openAppDetailsFallback() {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun simpleSeekListener(onChange: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                onChange(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
    }
}

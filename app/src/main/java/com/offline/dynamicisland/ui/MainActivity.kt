package com.offline.dynamicisland.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.slider.Slider
import com.google.android.material.tabs.TabLayout
import com.offline.dynamicisland.R
import com.offline.dynamicisland.bridge.IslandEvent
import com.offline.dynamicisland.bridge.IslandEventBus
import com.offline.dynamicisland.data.AppInfo
import com.offline.dynamicisland.data.IslandPreferences
import com.offline.dynamicisland.databinding.ActivityMainBinding
import com.offline.dynamicisland.service.IslandAccessibilityService
import com.offline.dynamicisland.service.IslandNotificationListenerService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: IslandPreferences
    private lateinit var appsAdapter: AllowedAppsAdapter

    private val backgroundExecutor = Executors.newFixedThreadPool(2)
    private var allInstalledApps: List<AppInfo> = emptyList()
    private var currentQuery: String = ""
    private var appsLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = IslandPreferences(this)
        prefs.ensureDefaultsInitialized(this)

        setupTabs()
        setupPermissionButtons()
        setupSliders()
        setupTriggerSwitches()
        setupAllowedAppsScreen()
        loadInstalledAppsAsync()
    }

    override fun onResume() {
        super.onResume()
        refreshServiceStatuses()
    }

    override fun onDestroy() {
        backgroundExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun setupTabs() {
        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                if (tab.position == 0) {
                    binding.containerControls.visibility = View.VISIBLE
                    binding.containerAllowedApps.visibility = View.GONE
                } else {
                    binding.containerControls.visibility = View.GONE
                    binding.containerAllowedApps.visibility = View.VISIBLE
                    if (!appsLoaded) {
                        loadInstalledAppsAsync()
                    }
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    private fun setupPermissionButtons() {
        binding.btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnNotificationAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        binding.btnBatteryOptimization.setOnClickListener {
            openBatteryOptimizationSettings()
        }
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationSettings() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Open device Settings > Apps > Dynamic Island > Battery",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun refreshServiceStatuses() {
        val accessibilityEnabled = isAccessibilityServiceEnabled()
        binding.tvAccessibilityStatus.text = getString(
            if (accessibilityEnabled) R.string.status_enabled else R.string.status_disabled
        )
        binding.tvAccessibilityStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (accessibilityEnabled) R.color.accent_green else R.color.accent_red
            )
        )
        binding.btnAccessibility.text = getString(
            if (accessibilityEnabled) R.string.btn_configure else R.string.btn_enable
        )

        val notifEnabled = isNotificationListenerEnabled()
        binding.tvNotifAccessStatus.text = getString(
            if (notifEnabled) R.string.status_enabled else R.string.status_disabled
        )
        binding.tvNotifAccessStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (notifEnabled) R.color.accent_green else R.color.accent_red
            )
        )
        binding.btnNotificationAccess.text = getString(
            if (notifEnabled) R.string.btn_configure else R.string.btn_enable
        )

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringBatteryOpt = pm?.isIgnoringBatteryOptimizations(packageName) == true
        binding.tvBatteryStatus.text = getString(
            if (ignoringBatteryOpt) R.string.battery_unrestricted else R.string.battery_restricted
        )
        binding.tvBatteryStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (ignoringBatteryOpt) R.color.accent_green else R.color.accent_amber
            )
        )
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        if (IslandEventBus.isAccessibilityConnected) return true
        val expected = ComponentName(this, IslandAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        if (IslandEventBus.isNotificationListenerConnected) return true
        val expected = ComponentName(this, IslandNotificationListenerService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun setupSliders() {
        syncSlidersFromPrefs()

        val previewTouchListener = object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                if (isAccessibilityServiceEnabled()) {
                    IslandEventBus.post(IslandEvent.PreviewAlert)
                }
            }

            override fun onStopTrackingTouch(slider: Slider) = Unit
        }

        binding.sliderXOffset.addOnSliderTouchListener(previewTouchListener)
        binding.sliderYOffset.addOnSliderTouchListener(previewTouchListener)
        binding.sliderWidth.addOnSliderTouchListener(previewTouchListener)
        binding.sliderHeight.addOnSliderTouchListener(previewTouchListener)

        binding.sliderXOffset.addOnChangeListener { _, value, fromUser ->
            binding.tvXOffsetVal.text = "${value.toInt()} dp"
            if (fromUser) {
                prefs.xOffsetDp = value
                IslandEventBus.post(IslandEvent.GeometryChanged)
            }
        }

        binding.sliderYOffset.addOnChangeListener { _, value, fromUser ->
            binding.tvYOffsetVal.text = "${value.toInt()} dp"
            if (fromUser) {
                prefs.yOffsetDp = value
                IslandEventBus.post(IslandEvent.GeometryChanged)
            }
        }

        binding.sliderWidth.addOnChangeListener { _, value, fromUser ->
            binding.tvWidthVal.text = "${value.toInt()} dp"
            if (fromUser) {
                prefs.widthDp = value
                IslandEventBus.post(IslandEvent.GeometryChanged)
            }
        }

        binding.sliderHeight.addOnChangeListener { _, value, fromUser ->
            binding.tvHeightVal.text = "${value.toInt()} dp"
            if (fromUser) {
                prefs.heightDp = value
                IslandEventBus.post(IslandEvent.GeometryChanged)
            }
        }

        binding.btnPreviewIsland.setOnClickListener {
            if (!isAccessibilityServiceEnabled()) {
                Toast.makeText(
                    this,
                    "Please enable Accessibility Overlay Service first.",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                IslandEventBus.post(IslandEvent.PreviewAlert)
            }
        }

        binding.btnResetGeometry.setOnClickListener {
            prefs.resetGeometry()
            syncSlidersFromPrefs()
            IslandEventBus.post(IslandEvent.GeometryChanged)
            if (isAccessibilityServiceEnabled()) {
                IslandEventBus.post(IslandEvent.PreviewAlert)
            }
        }
    }

    private fun syncSlidersFromPrefs() {
        val x = snapToStep(prefs.xOffsetDp, -150f, 150f, 2f)
        val y = snapToStep(prefs.yOffsetDp, -20f, 160f, 2f)
        val w = snapToStep(prefs.widthDp, 180f, 380f, 4f)
        val h = snapToStep(prefs.heightDp, 44f, 120f, 2f)

        binding.sliderXOffset.value = x
        binding.sliderYOffset.value = y
        binding.sliderWidth.value = w
        binding.sliderHeight.value = h

        binding.tvXOffsetVal.text = "${x.toInt()} dp"
        binding.tvYOffsetVal.text = "${y.toInt()} dp"
        binding.tvWidthVal.text = "${w.toInt()} dp"
        binding.tvHeightVal.text = "${h.toInt()} dp"
    }

    private fun snapToStep(value: Float, min: Float, max: Float, step: Float): Float {
        val clamped = value.coerceIn(min, max)
        val steps = kotlin.math.round((clamped - min) / step)
        return (min + steps * step).coerceIn(min, max)
    }

    private fun setupTriggerSwitches() {
        binding.switchCalls.isChecked = prefs.callsEnabled
        binding.switchMusic.isChecked = prefs.musicEnabled
        binding.switchCharging.isChecked = prefs.chargingEnabled

        binding.switchCalls.setOnCheckedChangeListener { _, isChecked ->
            prefs.callsEnabled = isChecked
        }
        binding.switchMusic.setOnCheckedChangeListener { _, isChecked ->
            prefs.musicEnabled = isChecked
        }
        binding.switchCharging.setOnCheckedChangeListener { _, isChecked ->
            prefs.chargingEnabled = isChecked
        }
    }

    private fun setupAllowedAppsScreen() {
        appsAdapter = AllowedAppsAdapter(
            packageManager = packageManager,
            iconExecutor = backgroundExecutor
        ) { app, isAllowed ->
            prefs.setPackageAllowed(app.packageName, isAllowed)
            allInstalledApps = allInstalledApps.map {
                if (it.packageName == app.packageName) it.copy(isAllowed = isAllowed) else it
            }
            updateAllowedCountLabel()
            applySearchFilter(currentQuery)
        }

        binding.rvAllowedApps.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = appsAdapter
            addItemDecoration(
                DividerItemDecoration(this@MainActivity, DividerItemDecoration.VERTICAL)
            )
        }

        binding.etSearchApps.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentQuery = s?.toString().orEmpty()
                applySearchFilter(currentQuery)
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnEnableAll.setOnClickListener {
            val allPackages = allInstalledApps.map { it.packageName }.toSet()
            prefs.setAllowedPackages(allPackages)
            allInstalledApps = allInstalledApps.map { it.copy(isAllowed = true) }
            updateAllowedCountLabel()
            applySearchFilter(currentQuery)
        }

        binding.btnUserAppsOnly.setOnClickListener {
            val userPackages = allInstalledApps
                .filter { !it.isSystemApp }
                .map { it.packageName }
                .toSet()
            prefs.setAllowedPackages(userPackages)
            allInstalledApps = allInstalledApps.map { it.copy(isAllowed = !it.isSystemApp) }
            updateAllowedCountLabel()
            applySearchFilter(currentQuery)
        }

        binding.btnClearAll.setOnClickListener {
            prefs.setAllowedPackages(emptySet())
            allInstalledApps = allInstalledApps.map { it.copy(isAllowed = false) }
            updateAllowedCountLabel()
            applySearchFilter(currentQuery)
        }
    }

    private fun loadInstalledAppsAsync() {
        binding.layoutLoadingApps.visibility = View.VISIBLE
        binding.tvEmptyApps.visibility = View.GONE

        backgroundExecutor.execute {
            val allowedSet = prefs.getAllowedPackages()
            val apps = try {
                packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
            } catch (_: Exception) {
                emptyList()
            }

            val ownPkg = packageName
            val list = apps
                .asSequence()
                .filter { it.packageName != ownPkg }
                .map { appInfo ->
                    val label = try {
                        packageManager.getApplicationLabel(appInfo).toString().trim()
                    } catch (_: Exception) {
                        appInfo.packageName
                    }.ifEmpty { appInfo.packageName }

                    val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

                    AppInfo(
                        packageName = appInfo.packageName,
                        appName = label,
                        isSystemApp = isSystem,
                        isAllowed = allowedSet.contains(appInfo.packageName)
                    )
                }
                .sortedWith(
                    compareBy<AppInfo> { it.isSystemApp }
                        .thenBy { it.appName.lowercase() }
                )
                .toList()

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                appsLoaded = true
                allInstalledApps = list
                binding.layoutLoadingApps.visibility = View.GONE
                updateAllowedCountLabel()
                applySearchFilter(currentQuery)
            }
        }
    }

    private fun applySearchFilter(query: String) {
        val trimmed = query.trim().lowercase()
        val filtered = if (trimmed.isEmpty()) {
            allInstalledApps
        } else {
            allInstalledApps.filter {
                it.appName.lowercase().contains(trimmed) ||
                    it.packageName.lowercase().contains(trimmed)
            }
        }
        appsAdapter.submitList(filtered)
        binding.tvEmptyApps.visibility =
            if (appsLoaded && filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateAllowedCountLabel() {
        val enabledCount = allInstalledApps.count { it.isAllowed }
        binding.tvAllowedCount.text = "$enabledCount / ${allInstalledApps.size}"
    }
}

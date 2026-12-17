package com.final.dynamicisland

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.final.dynamicisland.databinding.ActivityAllowedAppsBinding
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class AllowedAppsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAllowedAppsBinding
    private lateinit var prefs: IslandPrefs
    private lateinit var adapter: AllowedAppsAdapter
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    private var allApps: List<AppEntry> = emptyList()
    private var currentQuery: String = ""
    private var showSystemApps: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAllowedAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = IslandPrefs(this)
        adapter = AllowedAppsAdapter(prefs)

        binding.rvApps.layoutManager = LinearLayoutManager(this)
        binding.rvApps.adapter = adapter

        binding.btnBack.setOnClickListener { finish() }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentQuery = s?.toString()?.trim().orEmpty()
                applyFilter()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.cbSystemApps.setOnCheckedChangeListener { _, isChecked ->
            showSystemApps = isChecked
            applyFilter()
        }

        binding.btnAllowAll.setOnClickListener {
            prefs.allowAllApps()
            adapter.notifyDataSetChanged()
        }

        binding.btnDisableAll.setOnClickListener {
            prefs.disallowAllApps()
            adapter.notifyDataSetChanged()
        }

        loadInstalledApps()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun loadInstalledApps() {
        binding.progressApps.visibility = View.VISIBLE
        executor.execute {
            val pm = packageManager
            val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }

            val loaded = packages
                .asSequence()
                .filter { it.packageName != packageName }
                .map { info ->
                    val isPureSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                    val label = try {
                        pm.getApplicationLabel(info).toString()
                    } catch (_: Exception) {
                        info.packageName
                    }
                    val icon = try {
                        pm.getApplicationIcon(info)
                    } catch (_: Exception) {
                        null
                    }
                    AppEntry(
                        appName = label,
                        packageName = info.packageName,
                        icon = icon,
                        isSystem = isPureSystem
                    )
                }
                .sortedBy { it.appName.lowercase() }
                .toList()

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = loaded
                binding.progressApps.visibility = View.GONE
                applyFilter()
            }
        }
    }

    private fun applyFilter() {
        val q = currentQuery.lowercase()
        val filtered = allApps.filter { app ->
            val matchesSystem = showSystemApps || !app.isSystem
            val matchesQuery = q.isEmpty() ||
                app.appName.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            matchesSystem && matchesQuery
        }
        adapter.submitList(filtered)
    }
}

package com.offline.dynamicisland.ui

import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.offline.dynamicisland.data.AppInfo
import com.offline.dynamicisland.databinding.ItemAllowedAppBinding
import java.util.concurrent.ExecutorService

class AllowedAppsAdapter(
    private val packageManager: PackageManager,
    private val iconExecutor: ExecutorService,
    private val onToggleApp: (AppInfo, Boolean) -> Unit
) : ListAdapter<AppInfo, AllowedAppsAdapter.AppViewHolder>(DiffCallback) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val iconCache = LruCache<String, Drawable>(80)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val binding = ItemAllowedAppBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return AppViewHolder(binding)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class AppViewHolder(
        private val binding: ItemAllowedAppBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private var boundPackage: String? = null

        fun bind(item: AppInfo) {
            boundPackage = item.packageName
            binding.tvAppName.text = item.appName
            binding.tvPackageName.text = item.packageName
            binding.tvSystemBadge.visibility = if (item.isSystemApp) View.VISIBLE else View.GONE

            binding.switchAllowed.setOnCheckedChangeListener(null)
            binding.switchAllowed.isChecked = item.isAllowed
            binding.switchAllowed.setOnCheckedChangeListener { _, isChecked ->
                onToggleApp(item, isChecked)
            }

            binding.root.setOnClickListener {
                binding.switchAllowed.toggle()
            }

            val cached = iconCache.get(item.packageName)
            if (cached != null) {
                binding.ivAppIcon.setImageDrawable(cached)
            } else {
                binding.ivAppIcon.setImageDrawable(null)
                val pkg = item.packageName
                iconExecutor.execute {
                    val icon = try {
                        packageManager.getApplicationIcon(pkg)
                    } catch (_: Exception) {
                        null
                    }
                    if (icon != null) {
                        iconCache.put(pkg, icon)
                        mainHandler.post {
                            if (boundPackage == pkg) {
                                binding.ivAppIcon.setImageDrawable(icon)
                            }
                        }
                    }
                }
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<AppInfo>() {
        override fun areItemsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean {
            return oldItem.packageName == newItem.packageName
        }

        override fun areContentsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean {
            return oldItem == newItem
        }
    }
}

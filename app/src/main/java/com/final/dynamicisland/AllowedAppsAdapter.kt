package com.final.dynamicisland

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.final.dynamicisland.databinding.ItemAllowedAppBinding

class AllowedAppsAdapter(
    private val prefs: IslandPrefs
) : RecyclerView.Adapter<AllowedAppsAdapter.AppViewHolder>() {

    private var items: List<AppEntry> = emptyList()

    fun submitList(newItems: List<AppEntry>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val binding = ItemAllowedAppBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return AppViewHolder(binding)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class AppViewHolder(
        private val binding: ItemAllowedAppBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: AppEntry) {
            binding.tvAppName.text = entry.appName
            binding.tvPackageName.text = entry.packageName
            binding.ivAppIcon.setImageDrawable(entry.icon)

            binding.switchAllowed.setOnCheckedChangeListener(null)
            binding.switchAllowed.isChecked = prefs.isAppAllowed(entry.packageName)
            binding.switchAllowed.setOnCheckedChangeListener { _, isChecked ->
                prefs.setAppAllowed(entry.packageName, isChecked)
            }

            binding.root.setOnClickListener {
                binding.switchAllowed.toggle()
            }
        }
    }
}

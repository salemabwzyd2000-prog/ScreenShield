package com.screenshield.privacy.ui

import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.screenshield.privacy.databinding.ItemAppPickerBinding

data class AppEntry(
    val packageName: String,
    val label: String,
    val icon: Drawable,
    var isSelected: Boolean
)

class AppPickerAdapter(
    private val onSelectionChanged: (AppEntry, Boolean) -> Unit
) : RecyclerView.Adapter<AppPickerAdapter.AppViewHolder>() {

    private val items = mutableListOf<AppEntry>()

    fun submitList(newItems: List<AppEntry>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val binding = ItemAppPickerBinding.inflate(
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
        private val binding: ItemAppPickerBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: AppEntry) {
            binding.ivAppIcon.setImageDrawable(entry.icon)
            binding.tvAppName.text = entry.label
            binding.tvPackageName.text = entry.packageName

            binding.switchAppSelected.setOnCheckedChangeListener(null)
            binding.switchAppSelected.isChecked = entry.isSelected

            binding.switchAppSelected.setOnCheckedChangeListener { _, checked ->
                entry.isSelected = checked
                onSelectionChanged(entry, checked)
            }
            binding.root.setOnClickListener {
                binding.switchAppSelected.isChecked = !binding.switchAppSelected.isChecked
            }
        }
    }
}

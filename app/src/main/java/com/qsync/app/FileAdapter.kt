package com.qsync.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class FileAdapter(
    private val onSelectionChanged: () -> Unit
) : RecyclerView.Adapter<FileAdapter.VH>() {

    private val items = mutableListOf<LocalFileItem>()
    private var syncedKeys: Set<String> = emptySet()

    fun submit(list: List<LocalFileItem>, synced: Set<String>) {
        items.clear()
        items.addAll(list)
        syncedKeys = synced
        notifyDataSetChanged()
    }

    fun getItems(): List<LocalFileItem> = items.toList()

    fun selectedItems(): List<LocalFileItem> = items.filter { it.selected && !syncedKeys.contains(it.localKey) }

    fun setAllSelected(selected: Boolean) {
        items.forEach { item ->
            if (!syncedKeys.contains(item.localKey)) {
                item.selected = selected
            }
        }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_file, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val alreadySynced = syncedKeys.contains(item.localKey)
        holder.name.text = item.displayName
        holder.meta.text = "${item.category.label} • ${item.sizeLabel} • -> ${item.remotePath}"
        holder.badge.text = when {
            alreadySynced -> "Synced"
            item.category == FileCategory.VIDEO || item.category == FileCategory.AUDIO -> "Media"
            item.sizeBytes > LocalFileItem.MAX_DEFAULT_SIZE -> "Large"
            else -> ""
        }

        holder.check.setOnCheckedChangeListener(null)
        holder.check.isChecked = alreadySynced || item.selected
        holder.check.isEnabled = !alreadySynced
        holder.check.alpha = if (alreadySynced) 0.5f else 1f
        holder.name.alpha = if (alreadySynced) 0.6f else 1f

        holder.check.setOnCheckedChangeListener { _, isChecked ->
            if (!alreadySynced) {
                item.selected = isChecked
                onSelectionChanged()
            }
        }

        holder.itemView.setOnClickListener {
            if (!alreadySynced) {
                holder.check.isChecked = !holder.check.isChecked
            }
        }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val check: CheckBox = v.findViewById(R.id.checkSelect)
        val name: TextView = v.findViewById(R.id.textName)
        val meta: TextView = v.findViewById(R.id.textMeta)
        val badge: TextView = v.findViewById(R.id.textBadge)
    }
}

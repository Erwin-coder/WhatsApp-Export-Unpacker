package com.erwincoder.whatsappunpacker.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.erwincoder.whatsappunpacker.databinding.ItemLibraryBinding
import com.erwincoder.whatsappunpacker.model.LibraryEntry

class LibraryAdapter(
    private val onOpenClick: (LibraryEntry) -> Unit,
    private val onDeleteClick: (LibraryEntry) -> Unit
) : RecyclerView.Adapter<LibraryAdapter.VH>() {

    private val items = mutableListOf<LibraryEntry>()

    fun submitList(entries: List<LibraryEntry>) {
        items.clear()
        items.addAll(entries)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemLibraryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val entry = items[position]
        holder.bind(entry)
        holder.binding.btnLibOpen.setOnClickListener { onOpenClick(entry) }
        holder.binding.btnLibDelete.setOnClickListener { onDeleteClick(entry) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemLibraryBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(entry: LibraryEntry) {
            binding.tvLibName.text = entry.chatName
            val dateFormatted = entry.createdAt.replace("T", " ").take(16)
            binding.tvLibMeta.text = "${entry.messageCount} messages • ${entry.participantCount} participants • $dateFormatted"
        }
    }
}

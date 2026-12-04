package com.erwincoder.whatsappunpacker.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.erwincoder.whatsappunpacker.databinding.ItemFileBinding
import com.erwincoder.whatsappunpacker.model.GeneratedFile
import java.util.Locale

class FilesAdapter(
    private val onSaveClick: (GeneratedFile) -> Unit,
    private val onShareClick: (GeneratedFile) -> Unit
) : RecyclerView.Adapter<FilesAdapter.VH>() {

    private val items = mutableListOf<GeneratedFile>()

    fun submitList(files: List<GeneratedFile>) {
        items.clear()
        items.addAll(files)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemFileBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val fileItem = items[position]
        holder.bind(fileItem)
        holder.binding.btnSaveFile.setOnClickListener { onSaveClick(fileItem) }
        holder.binding.btnShareFile.setOnClickListener { onShareClick(fileItem) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemFileBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: GeneratedFile) {
            binding.tvFileIcon.text = when (item.type.lowercase(Locale.ROOT)) {
                "pdf" -> "\uD83D\uDCC4"
                "html" -> "\uD83C\uDF10"
                "csv" -> "\uD83D\uDCCA"
                "json" -> "\uD83D\uDDC2\uFE0F"
                else -> "\uD83D\uDCDD"
            }
            binding.tvFileName.text = item.name
            val kb = (item.file.length() / 1024.0)
            val sizeLabel = if (kb >= 1024) {
                String.format(Locale.US, "%.1f MB", kb / 1024.0)
            } else {
                String.format(Locale.US, "%.1f KB", kb.coerceAtLeast(0.1))
            }
            binding.tvFileMeta.text = "${item.type.uppercase(Locale.ROOT)} • $sizeLabel"
        }
    }
}

package com.erwincoder.whatsappunpacker.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.erwincoder.whatsappunpacker.databinding.ItemTranscriptionBinding
import com.erwincoder.whatsappunpacker.model.TranscriptionEntry
import java.util.Locale

class TranscriptionsAdapter(
    private val onCopyClick: (String) -> Unit
) : RecyclerView.Adapter<TranscriptionsAdapter.VH>() {

    private val allItems = mutableListOf<TranscriptionEntry>()
    private val filteredItems = mutableListOf<TranscriptionEntry>()

    fun submitList(entries: List<TranscriptionEntry>) {
        allItems.clear()
        allItems.addAll(entries)
        filter("")
    }

    fun filter(query: String) {
        filteredItems.clear()
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) {
            filteredItems.addAll(allItems)
        } else {
            filteredItems.addAll(allItems.filter {
                it.transcription.lowercase(Locale.ROOT).contains(q) ||
                    it.sender.lowercase(Locale.ROOT).contains(q)
            })
        }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemTranscriptionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = filteredItems[position]
        holder.bind(item)
        holder.binding.btnCopyTr.setOnClickListener {
            onCopyClick(item.transcription)
        }
    }

    override fun getItemCount(): Int = filteredItems.size

    class VH(val binding: ItemTranscriptionBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(entry: TranscriptionEntry) {
            binding.tvTrMeta.text = "${entry.sender} • ${entry.timestamp}"
            binding.tvTrType.text = (entry.type ?: "audio").uppercase(Locale.ROOT)
            binding.tvTrText.text = entry.transcription
        }
    }
}

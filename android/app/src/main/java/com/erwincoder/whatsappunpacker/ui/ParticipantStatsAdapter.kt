package com.erwincoder.whatsappunpacker.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.erwincoder.whatsappunpacker.databinding.ItemParticipantStatBinding
import com.erwincoder.whatsappunpacker.model.ParticipantStat
import java.util.Locale
import kotlin.math.roundToInt

class ParticipantStatsAdapter : RecyclerView.Adapter<ParticipantStatsAdapter.VH>() {

    private val items = mutableListOf<ParticipantStat>()
    private var totalMessages: Int = 0

    fun submitList(stats: List<ParticipantStat>) {
        items.clear()
        items.addAll(stats.sortedByDescending { it.messageCount })
        totalMessages = items.sumOf { it.messageCount }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemParticipantStatBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(position + 1, items[position], totalMessages)
    }

    override fun getItemCount(): Int = items.size

    class VH(private val binding: ItemParticipantStatBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(rank: Int, stat: ParticipantStat, total: Int) {
            binding.tvStatRank.text = "#$rank"
            binding.tvStatSender.text = stat.name
            binding.tvStatPct.text = String.format(Locale.US, "%.1f%%", stat.percentage)
            binding.progressStatShare.progress = stat.percentage.roundToInt().coerceIn(0, 100)

            val voicePart = if (stat.voiceCount > 0) " • ${stat.voiceCount} voice" else ""
            binding.tvStatDetails.text = "${stat.messageCount} of $total messages$voicePart"
        }
    }
}

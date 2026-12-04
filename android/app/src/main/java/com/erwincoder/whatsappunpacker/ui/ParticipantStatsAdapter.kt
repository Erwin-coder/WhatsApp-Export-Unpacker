package com.erwincoder.whatsappunpacker.ui

import android.view.LayoutInflater
import android.view.View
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

            binding.tvStatDetails.text = "${stat.messageCount} of $total messages"
            binding.tvStatWords.text = String.format(
                Locale.US,
                "%d words • avg %.1f words/msg (%.0f chars)",
                stat.wordCount,
                stat.avgWordsPerMessage,
                stat.avgCharsPerMessage
            )

            val mediaParts = mutableListOf<String>()
            if (stat.voiceCount > 0) mediaParts.add("Voice: ${stat.voiceCount}")
            if (stat.imageCount > 0) mediaParts.add("Images: ${stat.imageCount}")
            if (stat.videoCount > 0) mediaParts.add("Videos: ${stat.videoCount}")
            if (stat.otherCount > 0) mediaParts.add("Files: ${stat.otherCount}")
            if (stat.linksCount > 0) mediaParts.add("Links: ${stat.linksCount}")
            if (mediaParts.isEmpty()) {
                binding.tvStatMedia.text = "Media & Links: None"
            } else {
                binding.tvStatMedia.text = mediaParts.joinToString(" • ")
            }

            if (stat.topEmojis.isNotEmpty()) {
                binding.tvStatTopEmojis.visibility = View.VISIBLE
                binding.tvStatTopEmojis.text = "Top emojis: " + stat.topEmojis.joinToString("  ") {
                    "${it.emoji}×${it.count}"
                }
            } else {
                binding.tvStatTopEmojis.visibility = View.GONE
            }

            if (stat.topWords.isNotEmpty()) {
                binding.tvStatTopWords.visibility = View.VISIBLE
                binding.tvStatTopWords.text = "Top words: " + stat.topWords.joinToString(", ") {
                    "${it.word} (${it.count})"
                }
            } else {
                binding.tvStatTopWords.visibility = View.GONE
            }
        }
    }
}

package com.erwincoder.whatsappunpacker.ui

import android.media.MediaPlayer
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.erwincoder.whatsappunpacker.databinding.ItemAudioBinding
import com.erwincoder.whatsappunpacker.model.AudioEntry
import java.io.File

class AudioAdapter(
    private val onCopyClick: (String) -> Unit
) : RecyclerView.Adapter<AudioAdapter.VH>() {

    private val items = mutableListOf<AudioEntry>()
    private var mediaDir: File? = null
    private var mediaPlayer: MediaPlayer? = null
    private var playingPosition: Int = -1

    fun submitList(entries: List<AudioEntry>, extractedDir: File?) {
        stopPlayback()
        items.clear()
        items.addAll(entries.filter { it.type == "voice" })
        mediaDir = extractedDir
        notifyDataSetChanged()
    }

    fun stopPlayback() {
        val oldPos = playingPosition
        playingPosition = -1
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        if (oldPos >= 0 && oldPos < items.size) {
            notifyItemChanged(oldPos)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemAudioBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val entry = items[position]
        val isPlaying = position == playingPosition
        holder.bind(entry, isPlaying)

        holder.binding.btnPlayAudio.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnClickListener

            if (playingPosition == pos) {
                stopPlayback()
                return@setOnClickListener
            }

            stopPlayback()
            val dir = mediaDir
            val audioFile = if (dir != null) File(dir, entry.filename) else null
            if (audioFile == null || !audioFile.exists()) {
                Toast.makeText(holder.itemView.context, "Audio file not found", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            try {
                val mp = MediaPlayer().apply {
                    setDataSource(audioFile.absolutePath)
                    prepare()
                    setOnCompletionListener {
                        stopPlayback()
                    }
                    start()
                }
                mediaPlayer = mp
                playingPosition = pos
                notifyItemChanged(pos)
            } catch (e: Exception) {
                Toast.makeText(holder.itemView.context, "Cannot play audio: ${e.message}", Toast.LENGTH_SHORT).show()
                stopPlayback()
            }
        }

        holder.binding.btnCopyAudioText.setOnClickListener {
            entry.transcription?.let { onCopyClick(it) }
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemAudioBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(entry: AudioEntry, isPlaying: Boolean) {
            binding.tvAudioSender.text = entry.sender
            binding.tvAudioTimestamp.text = entry.timestamp
            binding.tvAudioFilename.text = entry.filename
            binding.btnPlayAudio.text = if (isPlaying) "Stop" else "Play"

            val tr = entry.transcription
            if (!tr.isNullOrBlank()) {
                binding.tvAudioTranscription.text = "\"$tr\""
                binding.btnCopyAudioText.visibility = View.VISIBLE
            } else {
                binding.tvAudioTranscription.text = "No transcription available"
                binding.btnCopyAudioText.visibility = View.GONE
            }
        }
    }
}

package com.erwincoder.whatsappunpacker.ui

import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.erwincoder.whatsappunpacker.R
import com.erwincoder.whatsappunpacker.databinding.ItemParticipantBinding
import com.erwincoder.whatsappunpacker.model.ParticipantAction
import com.erwincoder.whatsappunpacker.model.ParticipantRule
import java.util.Locale

class ParticipantsAdapter : RecyclerView.Adapter<ParticipantsAdapter.VH>() {

    private val participants = mutableListOf<String>()
    private var messageCounts: Map<String, Int> = emptyMap()
    private var totalMessages: Int = 0
    private val rules = linkedMapOf<String, ParticipantRule>()

    fun submitData(
        list: List<String>,
        counts: Map<String, Int>,
        total: Int = counts.values.sum(),
        preserveRules: Boolean = false
    ) {
        participants.clear()
        participants.addAll(list.sortedByDescending { counts[it] ?: 0 })
        messageCounts = counts
        totalMessages = total
        if (!preserveRules) {
            rules.clear()
        }
        list.forEach { rules.getOrPut(it) { ParticipantRule() } }
        notifyDataSetChanged()
    }

    fun getRules(): Map<String, ParticipantRule> = rules

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemParticipantBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val name = participants[position]
        val count = messageCounts[name] ?: 0
        val pct = if (totalMessages > 0) (count * 100.0) / totalMessages else 0.0
        val rule = rules.getOrPut(name) { ParticipantRule() }
        holder.bind(name, count, pct, rule)
    }

    override fun getItemCount(): Int = participants.size

    class VH(private val binding: ItemParticipantBinding) : RecyclerView.ViewHolder(binding.root) {
        private var watcher: TextWatcher? = null

        fun bind(name: String, count: Int, percentage: Double, rule: ParticipantRule) {
            binding.tvParticipantName.text = name
            binding.tvParticipantCount.text = String.format(Locale.US, "%d msgs (%.1f%%)", count, percentage)

            binding.rgAction.setOnCheckedChangeListener(null)
            when (rule.action) {
                ParticipantAction.KEEP -> binding.rbKeep.isChecked = true
                ParticipantAction.RANDOM -> binding.rbRandom.isChecked = true
                ParticipantAction.CUSTOM -> binding.rbCustom.isChecked = true
            }

            watcher?.let { binding.etCustomName.removeTextChangedListener(it) }
            binding.etCustomName.setText(rule.customName)
            binding.etCustomName.isEnabled = rule.action == ParticipantAction.CUSTOM

            val newWatcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    rule.customName = s?.toString().orEmpty()
                }
            }
            binding.etCustomName.addTextChangedListener(newWatcher)
            watcher = newWatcher

            binding.rgAction.setOnCheckedChangeListener { _, checkedId ->
                when (checkedId) {
                    R.id.rb_keep -> {
                        rule.action = ParticipantAction.KEEP
                        binding.etCustomName.isEnabled = false
                    }
                    R.id.rb_random -> {
                        rule.action = ParticipantAction.RANDOM
                        binding.etCustomName.isEnabled = false
                    }
                    R.id.rb_custom -> {
                        rule.action = ParticipantAction.CUSTOM
                        binding.etCustomName.isEnabled = true
                        binding.etCustomName.requestFocus()
                    }
                }
            }
        }
    }
}

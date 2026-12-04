package com.erwincoder.whatsappunpacker.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.erwincoder.whatsappunpacker.MainActivity
import com.erwincoder.whatsappunpacker.databinding.FragmentSettingsBinding
import com.erwincoder.whatsappunpacker.util.SettingsManager

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var settings: SettingsManager

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        settings = SettingsManager(requireContext())

        binding.etApiKey.setText(settings.openAiApiKey)
        binding.swLibraryEnabled.isChecked = settings.libraryEnabled
        updateKeyStatus()

        binding.btnSaveKey.setOnClickListener {
            val key = binding.etApiKey.text?.toString().orEmpty().trim()
            settings.openAiApiKey = key
            updateKeyStatus()
            Toast.makeText(requireContext(), "API key saved", Toast.LENGTH_SHORT).show()
        }

        binding.btnClearKey.setOnClickListener {
            settings.openAiApiKey = ""
            binding.etApiKey.setText("")
            updateKeyStatus()
            Toast.makeText(requireContext(), "API key cleared", Toast.LENGTH_SHORT).show()
        }

        binding.swLibraryEnabled.setOnCheckedChangeListener { _, isChecked ->
            settings.libraryEnabled = isChecked
            (activity as? MainActivity)?.refreshLibraryTabVisibility()
        }
    }

    private fun updateKeyStatus() {
        val key = settings.openAiApiKey
        binding.tvKeyStatus.text = if (key.isNotBlank()) {
            "Status: Configured (${key.take(6)}...)"
        } else {
            "Status: Not configured (transcription disabled)"
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

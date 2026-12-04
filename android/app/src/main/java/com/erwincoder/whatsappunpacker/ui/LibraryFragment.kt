package com.erwincoder.whatsappunpacker.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.erwincoder.whatsappunpacker.MainActivity
import com.erwincoder.whatsappunpacker.databinding.FragmentLibraryBinding
import com.erwincoder.whatsappunpacker.library.ExportLibraryManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class LibraryFragment : Fragment() {

    private var _binding: FragmentLibraryBinding? = null
    private val binding get() = _binding!!

    private lateinit var libraryManager: ExportLibraryManager
    private lateinit var adapter: LibraryAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLibraryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        libraryManager = ExportLibraryManager(requireContext())

        adapter = LibraryAdapter(
            onOpenClick = { entry ->
                (activity as? MainActivity)?.openExportFromLibrary(entry.slug, entry.chatName)
            },
            onDeleteClick = { entry ->
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Delete Export")
                    .setMessage("Delete \"${entry.chatName}\" from your library? This cannot be undone.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        libraryManager.deleteExport(entry.slug)
                        loadExports()
                    }
                    .show()
            }
        )

        binding.rvLibrary.layoutManager = LinearLayoutManager(requireContext())
        binding.rvLibrary.adapter = adapter

        binding.btnRefreshLibrary.setOnClickListener {
            loadExports()
        }
    }

    override fun onResume() {
        super.onResume()
        loadExports()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    fun loadExports() {
        if (_binding == null) return
        val exports = libraryManager.listExports()
        adapter.submitList(exports)
        binding.rvLibrary.visibility = if (exports.isEmpty()) View.GONE else View.VISIBLE
        binding.tvLibraryEmpty.visibility = if (exports.isEmpty()) View.VISIBLE else View.GONE
    }
}

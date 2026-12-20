package com.erwincoder.whatsappunpacker.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.view.Gravity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.erwincoder.whatsappunpacker.R
import com.erwincoder.whatsappunpacker.databinding.FragmentUnpackBinding
import com.erwincoder.whatsappunpacker.library.ExportLibraryManager
import com.erwincoder.whatsappunpacker.model.AliasStyle
import com.erwincoder.whatsappunpacker.model.AudioEntry
import com.erwincoder.whatsappunpacker.model.ChatAnalytics
import com.erwincoder.whatsappunpacker.model.ChatDaySummary
import com.erwincoder.whatsappunpacker.model.ChatExport
import com.erwincoder.whatsappunpacker.model.DateFilterConfig
import com.erwincoder.whatsappunpacker.model.DateFilterMode
import com.erwincoder.whatsappunpacker.model.GeneratedFile
import com.erwincoder.whatsappunpacker.model.ParticipantStat
import com.erwincoder.whatsappunpacker.model.ProcessingOptions
import com.erwincoder.whatsappunpacker.model.TimeBucketUnit
import com.erwincoder.whatsappunpacker.model.TranscriptionEntry
import com.erwincoder.whatsappunpacker.processor.ChatDateUtils
import com.erwincoder.whatsappunpacker.processor.ChatParser
import com.erwincoder.whatsappunpacker.processor.ChatProcessor
import com.erwincoder.whatsappunpacker.util.SettingsManager
import com.google.android.material.chip.Chip
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.net.URLDecoder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

class UnpackFragment : Fragment() {

    private var _binding: FragmentUnpackBinding? = null
    private val binding get() = _binding!!

    private lateinit var settings: SettingsManager
    private lateinit var libraryManager: ExportLibraryManager

    private val participantsAdapter = ParticipantsAdapter()
    private val participantStatsAdapter = ParticipantStatsAdapter()
    private lateinit var audioAdapter: AudioAdapter
    private lateinit var transcriptionsAdapter: TranscriptionsAdapter
    private lateinit var filesAdapter: FilesAdapter

    private var currentJobRootDir: File? = null
    private var currentExport: ChatExport? = null
    private var currentRootForWebView: File? = null
    private var currentTranscriptions: List<TranscriptionEntry> = emptyList()
    private var currentAnalytics: ChatAnalytics = ChatAnalytics()
    private var selectedRateUnit: TimeBucketUnit = TimeBucketUnit.DAY
    private var pendingSaveFile: GeneratedFile? = null
    private var pendingIncomingUri: Uri? = null

    private var availableDays: List<ChatDaySummary> = emptyList()
    private var filterMode: DateFilterMode = DateFilterMode.ALL
    private var filterStartDate: LocalDate? = null
    private var filterEndDate: LocalDate? = null
    private var filterStartTime: LocalTime = LocalTime.MIN
    private var filterEndTime: LocalTime = LocalTime.of(23, 59)
    private val selectedSpecificDates = linkedSetOf<LocalDate>()
    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    private val openZipLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            handleIncomingZipUri(uri)
        }
    }

    private val saveFileLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val src = pendingSaveFile?.file
        pendingSaveFile = null
        if (uri != null && src != null && src.exists()) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(src).use { input ->
                            input.copyTo(out)
                        }
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(requireContext(), "Saved ${src.name}", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(requireContext(), "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentUnpackBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        settings = SettingsManager(requireContext())
        libraryManager = ExportLibraryManager(requireContext())

        setupAdapters()
        setupAliasSpinner()
        setupWebView()
        setupListeners()

        pendingIncomingUri?.let { uri ->
            pendingIncomingUri = null
            handleIncomingZipUri(uri)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshApiKeyWarning()
        binding.swSaveLibrary.visibility = if (settings.libraryEnabled) View.VISIBLE else View.GONE
        if (!settings.libraryEnabled) {
            binding.swSaveLibrary.isChecked = false
        }
    }

    override fun onDestroyView() {
        audioAdapter.stopPlayback()
        _binding = null
        super.onDestroyView()
    }

    private fun setupAdapters() {
        audioAdapter = AudioAdapter { text -> copyToClipboard(text, "Transcription copied") }
        transcriptionsAdapter = TranscriptionsAdapter { text -> copyToClipboard(text, "Transcription copied") }
        filesAdapter = FilesAdapter(
            onSaveClick = { fileItem ->
                pendingSaveFile = fileItem
                saveFileLauncher.launch(fileItem.name)
            },
            onShareClick = { fileItem ->
                shareGeneratedFile(fileItem)
            }
        )

        binding.rvParticipants.layoutManager = LinearLayoutManager(requireContext())
        binding.rvParticipants.adapter = participantsAdapter

        binding.rvParticipantStats.layoutManager = LinearLayoutManager(requireContext())
        binding.rvParticipantStats.adapter = participantStatsAdapter

        binding.rvAudio.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAudio.adapter = audioAdapter

        binding.rvTranscriptions.layoutManager = LinearLayoutManager(requireContext())
        binding.rvTranscriptions.adapter = transcriptionsAdapter

        binding.rvFiles.layoutManager = LinearLayoutManager(requireContext())
        binding.rvFiles.adapter = filesAdapter
    }

    private fun setupAliasSpinner() {
        val labels = AliasStyle.entries.map { it.label }
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        binding.spinnerAliasStyle.adapter = adapter
    }

    private fun setupWebView() {
        binding.webviewChat.settings.apply {
            javaScriptEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
        }
        binding.webviewChat.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url ?: return null
                if (url.host == ASSET_HOST && url.path?.startsWith("/unpacker/") == true) {
                    val root = currentRootForWebView ?: return null
                    val relEncoded = url.path!!.removePrefix("/unpacker/")
                    val relDecoded = URLDecoder.decode(relEncoded, "UTF-8")
                    val target = File(root, relDecoded).canonicalFile
                    val canonicalRoot = root.canonicalFile
                    if (!target.path.startsWith(canonicalRoot.path) || !target.exists() || !target.isFile) {
                        return null
                    }
                    val mime = guessMimeType(target.name)
                    return try {
                        WebResourceResponse(mime, "UTF-8", FileInputStream(target))
                    } catch (_: Exception) {
                        null
                    }
                }
                return null
            }
        }
    }

    private fun guessMimeType(filename: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "html", "htm" -> "text/html"
            "csv" -> "text/csv"
            "opus", "ogg", "oga" -> "audio/ogg"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    private fun setupListeners() {
        val pickAction = View.OnClickListener {
            openZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
        }
        binding.uploadZone.setOnClickListener(pickAction)
        binding.btnPickZip.setOnClickListener(pickAction)

        binding.btnCancelUpload.setOnClickListener {
            resetToUpload()
        }

        binding.btnProcessExport.setOnClickListener {
            startProcessing()
        }

        binding.btnProcessAnother.setOnClickListener {
            resetToUpload()
        }

        binding.resultsTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                showResultTab(tab?.position ?: 0)
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        binding.etSearchTranscriptions.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                transcriptionsAdapter.filter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnCopyAll.setOnClickListener {
            if (currentTranscriptions.isEmpty()) return@setOnClickListener
            val allText = currentTranscriptions.joinToString("\n\n") { t ->
                "[${t.timestamp}] ${t.sender} (${t.type ?: "audio"}):\n${t.transcription}"
            }
            copyToClipboard(allText, "All transcriptions copied")
        }

        binding.rgDateFilterMode.setOnCheckedChangeListener { _, checkedId ->
            filterMode = when (checkedId) {
                R.id.rb_filter_range -> DateFilterMode.RANGE
                R.id.rb_filter_days -> DateFilterMode.SPECIFIC_DAYS
                else -> DateFilterMode.ALL
            }
            binding.layoutDateRangePanel.visibility =
                if (filterMode == DateFilterMode.RANGE) View.VISIBLE else View.GONE
            binding.layoutSpecificDaysPanel.visibility =
                if (filterMode == DateFilterMode.SPECIFIC_DAYS) View.VISIBLE else View.GONE
            updateDateFilterPreview()
        }

        binding.btnStartDate.setOnClickListener {
            pickDate(isStart = true)
        }

        binding.btnEndDate.setOnClickListener {
            pickDate(isStart = false)
        }

        binding.btnStartTime.setOnClickListener {
            pickTime(isStart = true)
        }

        binding.btnEndTime.setOnClickListener {
            pickTime(isStart = false)
        }

        binding.btnDaysSelectAll.setOnClickListener {
            for (i in 0 until binding.chipGroupDays.childCount) {
                (binding.chipGroupDays.getChildAt(i) as? Chip)?.isChecked = true
            }
        }

        binding.btnDaysClear.setOnClickListener {
            for (i in 0 until binding.chipGroupDays.childCount) {
                (binding.chipGroupDays.getChildAt(i) as? Chip)?.isChecked = false
            }
        }

        binding.chipGroupRateUnit.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull()
            selectedRateUnit = when (checkedId) {
                R.id.chip_unit_hour -> TimeBucketUnit.HOUR
                R.id.chip_unit_week -> TimeBucketUnit.WEEK
                R.id.chip_unit_month -> TimeBucketUnit.MONTH
                else -> TimeBucketUnit.DAY
            }
            updateRateChart()
        }

        binding.chartMessageRate.onPointSelected = { pt ->
            if (_binding != null) {
                binding.tvRateSelectedPoint.text = if (pt != null) {
                    "${pt.key} • ${pt.count} ${selectedRateUnit.rateUnit}"
                } else {
                    "Tap or drag on the graph to inspect a date/time"
                }
            }
        }
    }

    fun handleIncomingZipUri(uri: Uri) {
        if (_binding == null) {
            pendingIncomingUri = uri
            return
        }

        val displayName = resolveDisplayName(uri) ?: "whatsapp-export.zip"
        if (!displayName.lowercase(Locale.ROOT).endsWith(".zip")) {
            // Still check ZIP magic bytes below if extension isn't explicit
        }

        binding.tvUploadTitle.text = "Extracting $displayName..."
        binding.tvUploadSubtitle.text = "Please wait..."
        binding.btnPickZip.isEnabled = false

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // Clean up any previous temporary job
                currentJobRootDir?.deleteRecursively()

                val jobRoot = File(requireContext().cacheDir, "unpack-${UUID.randomUUID()}")
                val extractedDir = File(jobRoot, "extracted")
                val inputStream = requireContext().contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open selected file")

                val export = inputStream.use { stream ->
                    ChatProcessor.extractWhatsappExport(stream, extractedDir, displayName)
                }
                val stats = ChatParser.getChatStatistics(export)

                withContext(Dispatchers.Main) {
                    currentJobRootDir = jobRoot
                    currentExport = export
                    showOptionsStage(export, stats)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    resetUploadCardText()
                    Toast.makeText(
                        requireContext(),
                        "Failed to unpack ZIP: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "content") {
            requireContext().contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    return cursor.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun refreshApiKeyWarning() {
        if (_binding == null) return
        val hasKey = settings.openAiApiKey.isNotBlank()
        binding.tvApiKeyWarning.visibility = if (hasKey) View.GONE else View.VISIBLE
    }

    private fun showOptionsStage(export: ChatExport, stats: com.erwincoder.whatsappunpacker.model.ChatStatistics) {
        binding.cardUpload.visibility = View.GONE
        binding.resultsContainer.visibility = View.GONE
        binding.workflowScroll.visibility = View.VISIBLE
        binding.cardOptions.visibility = View.VISIBLE
        binding.cardDateFilter.visibility = View.VISIBLE
        binding.cardAnonymize.visibility = View.VISIBLE
        binding.cardProcessing.visibility = View.GONE

        binding.tvChatName.text = export.chatName
        binding.tvStatMessages.text = stats.totalMessages.toString()
        binding.tvStatParticipants.text = stats.participantCount.toString()
        binding.tvStatVoice.text = stats.voiceMessages.toString()
        binding.tvStatVideos.text = stats.videos.toString()
        binding.tvStatImages.text = stats.images.toString()

        if (!stats.firstMessage.isNullOrBlank() && !stats.lastMessage.isNullOrBlank()) {
            binding.tvDateRange.visibility = View.VISIBLE
            binding.tvDateRange.text = "${stats.firstMessage} to ${stats.lastMessage}"
        } else {
            binding.tvDateRange.visibility = View.GONE
        }

        val hasKey = settings.openAiApiKey.isNotBlank()
        binding.swTranscribeVoice.isChecked = hasKey && stats.voiceMessages > 0
        binding.swTranscribeVideos.isChecked = false
        binding.swSaveLibrary.isChecked = settings.libraryEnabled
        refreshApiKeyWarning()

        setupDateFilterForExport(export)
        participantsAdapter.submitData(stats.participants, stats.messageCounts)
    }

    private fun setupDateFilterForExport(export: ChatExport) {
        availableDays = ChatDateUtils.getAvailableDays(export)
        filterMode = DateFilterMode.ALL
        filterStartTime = LocalTime.MIN
        filterEndTime = LocalTime.of(23, 59)
        selectedSpecificDates.clear()

        if (availableDays.isNotEmpty()) {
            filterStartDate = availableDays.first().date
            filterEndDate = availableDays.last().date
            binding.tvAvailableDaysHint.text =
                "Chat spans ${availableDays.size} day(s): ${filterStartDate!!.format(dateFormatter)} to ${filterEndDate!!.format(dateFormatter)}"
            binding.btnStartDate.text = filterStartDate!!.format(dateFormatter)
            binding.btnEndDate.text = filterEndDate!!.format(dateFormatter)
        } else {
            filterStartDate = null
            filterEndDate = null
            binding.tvAvailableDaysHint.text = "No parseable message dates found"
            binding.btnStartDate.text = "Start Date"
            binding.btnEndDate.text = "End Date"
        }
        binding.btnStartTime.text = filterStartTime.format(timeFormatter)
        binding.btnEndTime.text = filterEndTime.format(timeFormatter)

        binding.rgDateFilterMode.check(R.id.rb_filter_all)
        binding.layoutDateRangePanel.visibility = View.GONE
        binding.layoutSpecificDaysPanel.visibility = View.GONE

        binding.chipGroupDays.removeAllViews()
        for (day in availableDays) {
            val chip = Chip(requireContext()).apply {
                text = "Day ${day.dayNumber} (${day.date.format(dateFormatter)}) • ${day.messageCount}"
                isCheckable = true
                isChecked = true
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) {
                        selectedSpecificDates.add(day.date)
                    } else {
                        selectedSpecificDates.remove(day.date)
                    }
                    if (filterMode == DateFilterMode.SPECIFIC_DAYS) {
                        updateDateFilterPreview()
                    }
                }
            }
            selectedSpecificDates.add(day.date)
            binding.chipGroupDays.addView(chip)
        }

        updateDateFilterPreview()
    }

    private fun pickDate(isStart: Boolean) {
        val current = (if (isStart) filterStartDate else filterEndDate)
            ?: availableDays.firstOrNull()?.date
            ?: LocalDate.now()

        val dialog = DatePickerDialog(
            requireContext(),
            { _, year, month, dayOfMonth ->
                val chosen = LocalDate.of(year, month + 1, dayOfMonth)
                if (isStart) {
                    filterStartDate = chosen
                    binding.btnStartDate.text = chosen.format(dateFormatter)
                    if (filterEndDate != null && chosen.isAfter(filterEndDate)) {
                        filterEndDate = chosen
                        binding.btnEndDate.text = chosen.format(dateFormatter)
                    }
                } else {
                    filterEndDate = chosen
                    binding.btnEndDate.text = chosen.format(dateFormatter)
                    if (filterStartDate != null && chosen.isBefore(filterStartDate)) {
                        filterStartDate = chosen
                        binding.btnStartDate.text = chosen.format(dateFormatter)
                    }
                }
                updateDateFilterPreview()
            },
            current.year,
            current.monthValue - 1,
            current.dayOfMonth
        )

        if (availableDays.isNotEmpty()) {
            val zone = ZoneId.systemDefault()
            val minMillis = availableDays.first().date.atStartOfDay(zone).toInstant().toEpochMilli()
            val maxMillis = availableDays.last().date.atTime(23, 59, 59).atZone(zone).toInstant().toEpochMilli()
            dialog.datePicker.minDate = minMillis
            dialog.datePicker.maxDate = maxMillis
        }
        dialog.show()
    }

    private fun pickTime(isStart: Boolean) {
        val current = if (isStart) filterStartTime else filterEndTime
        TimePickerDialog(
            requireContext(),
            { _, hourOfDay, minute ->
                val chosen = LocalTime.of(hourOfDay, minute)
                if (isStart) {
                    filterStartTime = chosen
                    binding.btnStartTime.text = chosen.format(timeFormatter)
                } else {
                    filterEndTime = chosen
                    binding.btnEndTime.text = chosen.format(timeFormatter)
                }
                updateDateFilterPreview()
            },
            current.hour,
            current.minute,
            true
        ).show()
    }

    private fun currentDateFilterConfig(): DateFilterConfig {
        return DateFilterConfig(
            mode = filterMode,
            startDate = filterStartDate,
            endDate = filterEndDate,
            startTime = filterStartTime,
            endTime = LocalTime.of(filterEndTime.hour, filterEndTime.minute, 59),
            selectedDates = selectedSpecificDates.toSet()
        )
    }

    private fun updateDateFilterPreview() {
        val export = currentExport ?: return
        val cfg = currentDateFilterConfig()
        val filtered = ChatDateUtils.filterExportByDate(export, cfg)
        val total = export.messages.size
        val matched = filtered.messages.size

        val filteredStats = ChatParser.getChatStatistics(filtered)
        participantsAdapter.submitData(
            filteredStats.participants,
            filteredStats.messageCounts,
            filteredStats.totalMessages,
            preserveRules = true
        )

        if (filterMode == DateFilterMode.ALL) {
            binding.tvFilterSummary.setTextColor(ContextCompat.getColor(requireContext(), R.color.whatsapp_green))
            binding.tvFilterSummary.text = "All $total messages across ${availableDays.size} day(s) will be exported."
            binding.btnProcessExport.isEnabled = total > 0
        } else if (matched == 0) {
            binding.tvFilterSummary.setTextColor(ContextCompat.getColor(requireContext(), R.color.danger_red))
            binding.tvFilterSummary.text = "0 of $total messages match the current filter. Adjust dates or days."
            binding.btnProcessExport.isEnabled = false
        } else {
            binding.tvFilterSummary.setTextColor(ContextCompat.getColor(requireContext(), R.color.whatsapp_green))
            binding.tvFilterSummary.text =
                "Selected: $matched of $total messages (${filtered.voiceMessages.size} voice, ${filtered.images.size} images, ${filtered.videos.size} videos)"
            binding.btnProcessExport.isEnabled = true
        }
    }

    private fun startProcessing() {
        val export = currentExport ?: return
        val jobRoot = currentJobRootDir ?: return
        val apiKey = settings.openAiApiKey

        val transcribeVoice = binding.swTranscribeVoice.isChecked
        val transcribeVideos = binding.swTranscribeVideos.isChecked
        if ((transcribeVoice || transcribeVideos) && apiKey.isBlank()) {
            Toast.makeText(
                requireContext(),
                "Tip: Add an OpenAI API key in Settings to transcribe audio/video.",
                Toast.LENGTH_LONG
            ).show()
        }

        val selectedStyle = AliasStyle.entries.getOrElse(binding.spinnerAliasStyle.selectedItemPosition) {
            AliasStyle.HUMAN
        }
        val options = ProcessingOptions(
            transcribeVoice = transcribeVoice,
            transcribeVideos = transcribeVideos,
            generatePdf = binding.swPdf.isChecked,
            generateHtml = binding.swHtml.isChecked,
            saveToLibrary = settings.libraryEnabled && binding.swSaveLibrary.isChecked,
            dateFilter = currentDateFilterConfig(),
            aliasStyle = selectedStyle,
            participantRules = participantsAdapter.getRules().toMap()
        )

        binding.cardOptions.visibility = View.GONE
        binding.cardDateFilter.visibility = View.GONE
        binding.cardAnonymize.visibility = View.GONE
        binding.cardProcessing.visibility = View.VISIBLE
        binding.progressBar.progress = 5
        binding.tvProgressStatus.text = "Starting..."

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val outputDir = File(jobRoot, "output")
                val result = ChatProcessor.processExport(
                    export = export,
                    outputDir = outputDir,
                    options = options,
                    openAiApiKey = apiKey
                ) { pct, msg ->
                    lifecycleScope.launch(Dispatchers.Main) {
                        if (_binding != null) {
                            binding.progressBar.progress = pct
                            binding.tvProgressStatus.text = msg
                        }
                    }
                }

                var savedSlug: String? = null
                if (options.saveToLibrary) {
                    val stats = ChatParser.getChatStatistics(result.export)
                    savedSlug = libraryManager.saveExport(
                        chatName = result.export.chatName,
                        jobOutputDir = outputDir,
                        extractedDir = result.extractedDir,
                        options = options,
                        stats = stats
                    )
                }

                withContext(Dispatchers.Main) {
                    if (_binding == null) return@withContext
                    if (savedSlug != null) {
                        openLibraryExport(savedSlug, result.export.chatName)
                    } else {
                        showResults(
                            title = result.export.chatName,
                            rootForWebView = jobRoot,
                            htmlRelativePath = "output/elements/chat.html",
                            hasHtml = options.generateHtml,
                            files = result.files,
                            audioEntries = result.audioEntries,
                            extractedDir = result.extractedDir,
                            transcriptions = result.transcriptionEntries,
                            analytics = result.analytics
                        )
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (_binding == null) return@withContext
                    binding.cardProcessing.visibility = View.GONE
                    binding.cardOptions.visibility = View.VISIBLE
                    binding.cardDateFilter.visibility = View.VISIBLE
                    binding.cardAnonymize.visibility = View.VISIBLE
                    Toast.makeText(requireContext(), "Processing error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun openLibraryExport(slug: String, titleOverride: String? = null) {
        if (_binding == null) return
        val exportDir = libraryManager.getExportDir(slug)
        if (exportDir == null) {
            Toast.makeText(requireContext(), "Export not found in library", Toast.LENGTH_SHORT).show()
            return
        }

        val files = libraryManager.getGeneratedFiles(slug)
        val audio = libraryManager.getAudioIndex(slug)
        val transcriptions = libraryManager.getTranscriptions(slug)
        val analytics = libraryManager.getChatAnalytics(slug)
        val hasHtml = File(exportDir, "elements/chat.html").exists()

        showResults(
            title = titleOverride ?: slug,
            rootForWebView = exportDir,
            htmlRelativePath = "elements/chat.html",
            hasHtml = hasHtml,
            files = files,
            audioEntries = audio,
            extractedDir = File(exportDir, "extracted"),
            transcriptions = transcriptions,
            analytics = analytics
        )
    }

    private fun showResults(
        title: String,
        rootForWebView: File,
        htmlRelativePath: String,
        hasHtml: Boolean,
        files: List<GeneratedFile>,
        audioEntries: List<AudioEntry>,
        extractedDir: File,
        transcriptions: List<TranscriptionEntry>,
        analytics: ChatAnalytics
    ) {
        audioAdapter.stopPlayback()
        currentRootForWebView = rootForWebView
        currentTranscriptions = transcriptions

        binding.workflowScroll.visibility = View.GONE
        binding.resultsContainer.visibility = View.VISIBLE
        binding.tvResultsTitle.text = title

        if (hasHtml && File(rootForWebView, htmlRelativePath).exists()) {
            binding.webviewChat.visibility = View.VISIBLE
            binding.tvNoHtml.visibility = View.GONE
            binding.webviewChat.loadUrl("https://$ASSET_HOST/unpacker/$htmlRelativePath")
        } else {
            binding.webviewChat.visibility = View.GONE
            binding.tvNoHtml.visibility = View.VISIBLE
        }

        renderAnalyticsTab(analytics)

        val voiceList = audioEntries.filter { it.type == "voice" }
        audioAdapter.submitList(voiceList, extractedDir)
        binding.rvAudio.visibility = if (voiceList.isEmpty()) View.GONE else View.VISIBLE
        binding.tvNoAudio.visibility = if (voiceList.isEmpty()) View.VISIBLE else View.GONE

        binding.etSearchTranscriptions.setText("")
        transcriptionsAdapter.submitList(transcriptions)
        binding.rvTranscriptions.visibility = if (transcriptions.isEmpty()) View.GONE else View.VISIBLE
        binding.tvNoTranscriptions.visibility = if (transcriptions.isEmpty()) View.VISIBLE else View.GONE

        filesAdapter.submitList(files)

        binding.resultsTabs.getTabAt(0)?.select()
        showResultTab(0)
    }

    private fun renderAnalyticsTab(analytics: ChatAnalytics) {
        currentAnalytics = analytics
        val participantStats = analytics.participantStats
        val totalMsgs = analytics.totalMessages.takeIf { it > 0 } ?: participantStats.sumOf { it.messageCount }
        val timeline = analytics.activityTimeline

        binding.tvStatsOverview.text = buildString {
            append("$totalMsgs messages • ${analytics.totalWords} words • ${analytics.totalLinks} links")
            if (timeline.activeDaysCount > 0) {
                val avgPerDay = totalMsgs.toDouble() / timeline.activeDaysCount
                append(String.format(Locale.US, " • %d active days (%.1f/day)", timeline.activeDaysCount, avgPerDay))
            }
        }

        updateRateChart()

        // Activity Timeline
        if (timeline.daysOfWeek.isNotEmpty() || timeline.hoursOfDay.isNotEmpty()) {
            binding.cardActivityTimeline.visibility = View.VISIBLE
            val highlights = mutableListOf<String>()
            timeline.busiestDay?.let { highlights.add("Busiest day: $it (${timeline.busiestDayCount})") }
            timeline.busiestHourLabel?.let { highlights.add("Peak hour: $it (${timeline.busiestHourCount})") }
            timeline.busiestDate?.let { highlights.add("Top date: $it (${timeline.busiestDateCount})") }
            binding.tvTimelineHighlights.text = highlights.joinToString(" • ")

            val density = resources.displayMetrics.density
            binding.layoutDaysBars.removeAllViews()
            val maxDayCount = (timeline.daysOfWeek.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)
            for (d in timeline.daysOfWeek) {
                val row = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (3 * density).toInt(), 0, (3 * density).toInt())
                }
                val label = TextView(requireContext()).apply {
                    text = d.shortName
                    textSize = 11.5f
                    setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
                    layoutParams = LinearLayout.LayoutParams((36 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                val track = LinearLayout(requireContext()).apply {
                    setBackgroundColor(0xFFEAEAEA.toInt())
                    layoutParams = LinearLayout.LayoutParams(0, (10 * density).toInt(), 1f).apply {
                        marginEnd = (8 * density).toInt()
                    }
                }
                val fraction = d.count.toFloat() / maxDayCount.toFloat()
                val fillWidthWeight = fraction.coerceIn(0f, 1f)
                if (fillWidthWeight > 0f) {
                    val fill = View(requireContext()).apply {
                        val colorRes = if (d.dayName == timeline.busiestDay) R.color.whatsapp_green else R.color.whatsapp_light
                        setBackgroundColor(ContextCompat.getColor(requireContext(), colorRes))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, fillWidthWeight)
                    }
                    track.addView(fill)
                }
                if (fillWidthWeight < 1f) {
                    val spacer = View(requireContext()).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f - fillWidthWeight)
                    }
                    track.addView(spacer)
                }
                val countTv = TextView(requireContext()).apply {
                    text = String.format(Locale.US, "%d (%.0f%%)", d.count, d.percentage)
                    textSize = 11f
                    setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams((64 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                row.addView(label)
                row.addView(track)
                row.addView(countTv)
                binding.layoutDaysBars.addView(row)
            }

            binding.layoutHoursBars.removeAllViews()
            val maxHourCount = (timeline.hoursOfDay.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)
            val maxBarHeightPx = (62 * density).toInt()
            for (h in timeline.hoursOfDay) {
                val ratio = h.count.toFloat() / maxHourCount.toFloat()
                val barHeightPx = if (h.count == 0) (3 * density).toInt() else ((ratio * maxBarHeightPx).toInt()).coerceAtLeast((6 * density).toInt())
                val isPeak = h.count > 0 && h.count == maxHourCount
                val bar = View(requireContext()).apply {
                    val color = when {
                        h.count == 0 -> 0xFFE5E5E5.toInt()
                        isPeak -> ContextCompat.getColor(requireContext(), R.color.whatsapp_green)
                        else -> ContextCompat.getColor(requireContext(), R.color.whatsapp_light)
                    }
                    setBackgroundColor(color)
                    layoutParams = LinearLayout.LayoutParams(0, barHeightPx, 1f).apply {
                        setMargins((1 * density).toInt(), 0, (1 * density).toInt(), 0)
                    }
                }
                binding.layoutHoursBars.addView(bar)
            }
        } else {
            binding.cardActivityTimeline.visibility = View.GONE
        }

        // Global Top Emojis & Words
        if (analytics.topEmojis.isNotEmpty() || analytics.topWords.isNotEmpty()) {
            binding.cardGlobalWordsEmojis.visibility = View.VISIBLE
            if (analytics.topEmojis.isNotEmpty()) {
                binding.tvGlobalTopEmojis.visibility = View.VISIBLE
                binding.tvGlobalTopEmojis.text = "Emojis: " + analytics.topEmojis.joinToString("  ") {
                    "${it.emoji}×${it.count}"
                }
            } else {
                binding.tvGlobalTopEmojis.visibility = View.GONE
            }
            if (analytics.topWords.isNotEmpty()) {
                binding.tvGlobalTopWords.visibility = View.VISIBLE
                binding.tvGlobalTopWords.text = "Words: " + analytics.topWords.joinToString(", ") {
                    "${it.word} (${it.count})"
                }
            } else {
                binding.tvGlobalTopWords.visibility = View.GONE
            }
        } else {
            binding.cardGlobalWordsEmojis.visibility = View.GONE
        }

        participantStatsAdapter.submitList(participantStats)
    }

    private fun updateRateChart() {
        if (_binding == null) return
        val series = currentAnalytics.timeSeries.forUnit(selectedRateUnit)
        if (series.isEmpty()) {
            binding.cardRateChart.visibility = View.GONE
            return
        }
        binding.cardRateChart.visibility = View.VISIBLE
        val avg = series.map { it.count }.average()
        val peak = series.maxByOrNull { it.count }
        val min = series.minByOrNull { it.count }
        binding.tvRateChartSummary.text = String.format(
            Locale.US,
            "Avg: %.1f %s • Peak: %d (%s) • Min: %d • %d bucket(s)",
            avg,
            selectedRateUnit.rateUnit,
            peak?.count ?: 0,
            peak?.key ?: "-",
            min?.count ?: 0,
            series.size
        )
        binding.chartMessageRate.setData(series, selectedRateUnit.rateUnit)
    }

    private fun showResultTab(index: Int) {
        binding.tabHtml.visibility = if (index == 0) View.VISIBLE else View.GONE
        binding.tabStats.visibility = if (index == 1) View.VISIBLE else View.GONE
        binding.tabAudio.visibility = if (index == 2) View.VISIBLE else View.GONE
        binding.tabTranscriptions.visibility = if (index == 3) View.VISIBLE else View.GONE
        binding.rvFiles.visibility = if (index == 4) View.VISIBLE else View.GONE
    }

    private fun resetToUpload() {
        audioAdapter.stopPlayback()
        currentJobRootDir?.deleteRecursively()
        currentJobRootDir = null
        currentExport = null
        currentRootForWebView = null
        currentTranscriptions = emptyList()

        binding.resultsContainer.visibility = View.GONE
        binding.workflowScroll.visibility = View.VISIBLE
        binding.cardUpload.visibility = View.VISIBLE
        binding.cardOptions.visibility = View.GONE
        binding.cardDateFilter.visibility = View.GONE
        binding.cardAnonymize.visibility = View.GONE
        binding.cardProcessing.visibility = View.GONE
        resetUploadCardText()
    }

    private fun resetUploadCardText() {
        binding.tvUploadTitle.text = "Tap to select a WhatsApp export ZIP"
        binding.tvUploadSubtitle.text = "Or share directly from WhatsApp -> Export Chat"
        binding.btnPickZip.isEnabled = true
    }

    private fun shareGeneratedFile(item: GeneratedFile) {
        try {
            val uri = FileProvider.getUriForFile(
                requireContext(),
                "${requireContext().packageName}.fileprovider",
                item.file
            )
            val mime = guessMimeType(item.name)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share ${item.name}"))
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Unable to share: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyToClipboard(text: String, toastMessage: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Transcription", text))
        Toast.makeText(requireContext(), toastMessage, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val ASSET_HOST = "appassets.androidplatform.net"
    }
}

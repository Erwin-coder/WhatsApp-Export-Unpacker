package com.erwincoder.whatsappunpacker.processor

import com.erwincoder.whatsappunpacker.model.AudioEntry
import com.erwincoder.whatsappunpacker.model.ChatExport
import com.erwincoder.whatsappunpacker.model.GeneratedFile
import com.erwincoder.whatsappunpacker.model.ParticipantAction
import com.erwincoder.whatsappunpacker.model.ProcessingOptions
import com.erwincoder.whatsappunpacker.model.ProcessingResult
import com.erwincoder.whatsappunpacker.model.TranscriptionEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

object ChatProcessor {

    fun extractWhatsappExport(
        zipInputStream: InputStream,
        extractedDir: File,
        chatNameHint: String = "WhatsApp Chat"
    ): ChatExport {
        if (extractedDir.exists()) {
            extractedDir.deleteRecursively()
        }
        extractedDir.mkdirs()
        val canonicalBase = extractedDir.canonicalFile

        var chatText: String? = null
        var txtFilename: String? = null
        val extractedFiles = mutableListOf<String>()

        ZipInputStream(BufferedInputStream(zipInputStream)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val outFile = File(extractedDir, entry.name)
                    val canonicalOut = outFile.canonicalFile
                    // Zip Slip protection
                    if (!canonicalOut.path.startsWith(canonicalBase.path + File.separator)) {
                        throw SecurityException("Invalid ZIP entry path: ${entry.name}")
                    }
                    canonicalOut.parentFile?.mkdirs()
                    FileOutputStream(canonicalOut).use { fos ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = zis.read(buffer)
                            if (count == -1) break
                            fos.write(buffer, 0, count)
                        }
                    }

                    val relPath = canonicalOut.relativeTo(canonicalBase).path.replace("\\", "/")
                    extractedFiles.add(relPath)

                    if (relPath.lowercase(Locale.ROOT).endsWith(".txt")) {
                        // Prefer _chat.txt or WhatsApp Chat*.txt if multiple .txt exist
                        val isPrimaryChatTxt = relPath.equals("_chat.txt", true) ||
                            relPath.lowercase(Locale.ROOT).contains("whatsapp chat")
                        if (chatText == null || isPrimaryChatTxt) {
                            chatText = canonicalOut.readText(Charsets.UTF_8)
                            txtFilename = File(relPath).nameWithoutExtension
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val text = chatText ?: throw IllegalArgumentException("No chat text (.txt) file found in ZIP archive")
        val export = ChatParser.parseChatText(text)
        export.extractedDir = canonicalBase
        export.chatName = chatNameHint.removeSuffix(".zip").ifBlank { txtFilename ?: "WhatsApp Chat" }
        ChatParser.categorizeFiles(export, extractedFiles)
        return export
    }

    fun processExport(
        export: ChatExport,
        outputDir: File,
        options: ProcessingOptions,
        openAiApiKey: String,
        onProgress: (percent: Int, message: String) -> Unit
    ): ProcessingResult {
        onProgress(10, "Filtering messages & preparing export...")

        val workingExport = ChatDateUtils.filterExportByDate(export, options.dateFilter)
        if (workingExport.messages.isEmpty()) {
            throw IllegalArgumentException("No messages match the selected date/time filter.")
        }

        // Apply anonymization
        if (options.participantRules.isNotEmpty()) {
            val mapping = mutableMapOf<String, String>()
            val usedAliases = mutableSetOf<String>()
            for (participant in workingExport.participants.toList()) {
                val rule = options.participantRules[participant]
                when (rule?.action ?: ParticipantAction.KEEP) {
                    ParticipantAction.KEEP -> mapping[participant] = participant
                    ParticipantAction.RANDOM -> {
                        val alias = ChatParser.generateRandomAlias(options.aliasStyle, usedAliases)
                        usedAliases.add(alias)
                        mapping[participant] = alias
                    }
                    ParticipantAction.CUSTOM -> {
                        val custom = rule?.customName?.trim().orEmpty()
                        mapping[participant] = custom.ifEmpty { participant }
                    }
                }
            }
            ChatParser.applyAnonymization(workingExport, mapping)
        }

        val elementsDir = File(outputDir, "elements").apply { mkdirs() }
        val analysisDir = File(outputDir, "analysis").apply { mkdirs() }
        val generatedFiles = mutableListOf<GeneratedFile>()

        // Transcribe voice & videos if enabled
        if ((options.transcribeVoice || options.transcribeVideos) && openAiApiKey.isNotBlank()) {
            val transcriber = WhisperTranscriber(openAiApiKey)
            if (options.transcribeVoice && workingExport.voiceMessages.isNotEmpty()) {
                transcriber.transcribeAllVoiceMessages(workingExport) { current, total, filename ->
                    val pct = 15 + ((current.toFloat() / total) * 35).toInt()
                    onProgress(pct, "Transcribing voice $current/$total: $filename")
                }
            }
            if (options.transcribeVideos && workingExport.videos.isNotEmpty()) {
                transcriber.transcribeAllVideos(workingExport) { current, total, filename ->
                    val pct = 50 + ((current.toFloat() / total) * 20).toInt()
                    onProgress(pct, "Transcribing video $current/$total: $filename")
                }
            }
        }

        onProgress(75, "Generating analysis files...")

        val participantsFile = File(analysisDir, "participants.json")
        generateParticipantsJson(workingExport, participantsFile)
        generatedFiles.add(GeneratedFile("participants.json", "analysis/participants.json", "json", participantsFile))

        val audioIndexFile = File(analysisDir, "audio-index.json")
        val audioEntries = generateAudioIndex(workingExport, audioIndexFile)
        generatedFiles.add(GeneratedFile("audio-index.json", "analysis/audio-index.json", "json", audioIndexFile))

        val transcriptionsFile = File(analysisDir, "transcriptions.json")
        val transcriptionEntries = generateTranscriptionsJson(workingExport, transcriptionsFile)
        generatedFiles.add(GeneratedFile("transcriptions.json", "analysis/transcriptions.json", "json", transcriptionsFile))

        onProgress(82, "Generating constructed chat & CSV...")
        val constructedFile = File(elementsDir, "constructed-chat.txt")
        generateConstructedChat(workingExport, constructedFile)
        generatedFiles.add(GeneratedFile("constructed-chat.txt", "elements/constructed-chat.txt", "text", constructedFile))

        val csvFile = File(elementsDir, "messages.csv")
        CsvGenerator.generateCsv(workingExport, csvFile)
        generatedFiles.add(GeneratedFile("messages.csv", "elements/messages.csv", "csv", csvFile))

        if (options.generatePdf) {
            onProgress(88, "Generating PDF document...")
            val pdfFile = File(elementsDir, "chat.pdf")
            if (PdfGenerator.generatePdf(workingExport, pdfFile)) {
                generatedFiles.add(GeneratedFile("chat.pdf", "elements/chat.pdf", "pdf", pdfFile))
            }
        }

        if (options.generateHtml) {
            onProgress(94, "Generating HTML viewer...")
            val htmlFile = File(elementsDir, "chat.html")
            HtmlGenerator.generateHtmlChat(workingExport, htmlFile, "../../extracted")
            generatedFiles.add(GeneratedFile("chat.html", "elements/chat.html", "html", htmlFile, isPreview = true))
        }

        val stats = ChatParser.getChatStatistics(workingExport)
        onProgress(100, "Complete!")
        return ProcessingResult(
            export = workingExport,
            outputDir = outputDir,
            extractedDir = workingExport.extractedDir ?: File(outputDir.parentFile, "extracted"),
            files = generatedFiles,
            audioEntries = audioEntries,
            transcriptionEntries = transcriptionEntries,
            participantStats = stats.participantStats,
            analytics = stats.analytics
        )
    }

    fun generateParticipantsJson(export: ChatExport, outputFile: File) {
        val stats = ChatParser.getChatStatistics(export)
        val analytics = stats.analytics
        val timeline = analytics.activityTimeline

        val root = JSONObject().apply {
            put("participants", JSONArray(stats.participants))
            put("message_counts", JSONObject(stats.messageCounts))
            put("message_percentages", JSONObject(stats.messagePercentages))
            val voiceCounts = JSONObject()
            val statsArr = JSONArray()
            for (pStat in stats.participantStats) {
                voiceCounts.put(pStat.name, pStat.voiceCount)
                statsArr.put(JSONObject().apply {
                    put("name", pStat.name)
                    put("message_count", pStat.messageCount)
                    put("percentage", pStat.percentage)
                    put("voice_count", pStat.voiceCount)
                    put("image_count", pStat.imageCount)
                    put("video_count", pStat.videoCount)
                    put("other_count", pStat.otherCount)
                    put("links_count", pStat.linksCount)
                    put("word_count", pStat.wordCount)
                    put("text_message_count", pStat.textMessageCount)
                    put("avg_words_per_message", pStat.avgWordsPerMessage)
                    put("avg_chars_per_message", pStat.avgCharsPerMessage)
                    put("top_words", JSONArray().apply {
                        pStat.topWords.forEach { w ->
                            put(JSONObject().apply {
                                put("word", w.word)
                                put("count", w.count)
                            })
                        }
                    })
                    put("top_emojis", JSONArray().apply {
                        pStat.topEmojis.forEach { e ->
                            put(JSONObject().apply {
                                put("emoji", e.emoji)
                                put("count", e.count)
                            })
                        }
                    })
                })
            }
            put("voice_message_counts", voiceCounts)
            put("participant_stats", statsArr)
            put("total_messages", stats.totalMessages)
            put("total_words", analytics.totalWords)
            put("total_links", analytics.totalLinks)
            put("top_words", JSONArray().apply {
                analytics.topWords.forEach { w ->
                    put(JSONObject().apply {
                        put("word", w.word)
                        put("count", w.count)
                    })
                }
            })
            put("top_emojis", JSONArray().apply {
                analytics.topEmojis.forEach { e ->
                    put(JSONObject().apply {
                        put("emoji", e.emoji)
                        put("count", e.count)
                    })
                }
            })
            put("activity_timeline", JSONObject().apply {
                put("busiest_day", timeline.busiestDay ?: JSONObject.NULL)
                put("busiest_day_count", timeline.busiestDayCount)
                put("busiest_hour_label", timeline.busiestHourLabel ?: JSONObject.NULL)
                put("busiest_hour_count", timeline.busiestHourCount)
                put("active_days_count", timeline.activeDaysCount)
                put("busiest_date", timeline.busiestDate ?: JSONObject.NULL)
                put("busiest_date_count", timeline.busiestDateCount)
                put("days_of_week", JSONArray().apply {
                    timeline.daysOfWeek.forEach { d ->
                        put(JSONObject().apply {
                            put("day_name", d.dayName)
                            put("short_name", d.shortName)
                            put("count", d.count)
                            put("percentage", d.percentage)
                        })
                    }
                })
                put("hours_of_day", JSONArray().apply {
                    timeline.hoursOfDay.forEach { h ->
                        put(JSONObject().apply {
                            put("hour", h.hour)
                            put("label", h.label)
                            put("count", h.count)
                            put("percentage", h.percentage)
                        })
                    }
                })
            })
            put("time_series", JSONObject().apply {
                fun toJsonArr(list: List<com.erwincoder.whatsappunpacker.model.TimeSeriesPoint>): JSONArray {
                    return JSONArray().apply {
                        list.forEach { pt ->
                            put(JSONObject().apply {
                                put("key", pt.key)
                                put("label", pt.label)
                                put("count", pt.count)
                            })
                        }
                    }
                }
                put("hourly", toJsonArr(analytics.timeSeries.hourly))
                put("daily", toJsonArr(analytics.timeSeries.daily))
                put("weekly", toJsonArr(analytics.timeSeries.weekly))
                put("monthly", toJsonArr(analytics.timeSeries.monthly))
            })
            put("date_range", JSONObject().apply {
                put("first", stats.firstMessage ?: JSONObject.NULL)
                put("last", stats.lastMessage ?: JSONObject.NULL)
            })
            put("media_counts", JSONObject().apply {
                put("voice", stats.voiceMessages)
                put("images", stats.images)
                put("videos", stats.videos)
                put("other", stats.otherFiles)
            })
        }
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(root.toString(2), Charsets.UTF_8)
    }

    fun generateAudioIndex(export: ChatExport, outputFile: File): List<AudioEntry> {
        val entries = mutableListOf<AudioEntry>()
        val arr = JSONArray()

        for (msg in export.messages) {
            val attName = msg.attachmentName ?: continue
            if (msg.attachmentType == "voice" || msg.attachmentType == "video") {
                val entry = AudioEntry(
                    filename = attName,
                    sender = msg.sender,
                    timestamp = msg.timestamp,
                    transcription = msg.transcription,
                    type = msg.attachmentType
                )
                entries.add(entry)
                arr.put(JSONObject().apply {
                    put("filename", entry.filename)
                    put("sender", entry.sender)
                    put("timestamp", entry.timestamp)
                    put("transcription", entry.transcription ?: JSONObject.NULL)
                    put("type", entry.type)
                })
            }
        }
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(arr.toString(2), Charsets.UTF_8)
        return entries
    }

    fun generateTranscriptionsJson(export: ChatExport, outputFile: File): List<TranscriptionEntry> {
        val entries = mutableListOf<TranscriptionEntry>()
        val arr = JSONArray()

        for (msg in export.messages) {
            val tr = msg.transcription ?: continue
            if (tr.isNotBlank()) {
                val entry = TranscriptionEntry(
                    filename = msg.attachmentName,
                    sender = msg.sender,
                    timestamp = msg.timestamp,
                    transcription = tr,
                    type = msg.attachmentType
                )
                entries.add(entry)
                arr.put(JSONObject().apply {
                    put("filename", entry.filename ?: JSONObject.NULL)
                    put("sender", entry.sender)
                    put("timestamp", entry.timestamp)
                    put("transcription", entry.transcription)
                    put("type", entry.type ?: JSONObject.NULL)
                })
            }
        }
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(arr.toString(2), Charsets.UTF_8)
        return entries
    }

    fun generateConstructedChat(export: ChatExport, outputFile: File) {
        val lines = mutableListOf<String>()
        lines.add("# ${export.chatName}")
        lines.add("# Participants: ${export.participants.sorted().joinToString(", ")}")
        lines.add("")

        for (msg in export.messages) {
            if (msg.isAttachment) {
                when (msg.attachmentType) {
                    "voice" -> {
                        if (!msg.transcription.isNullOrBlank()) {
                            lines.add("[${msg.timestamp}] ${msg.sender} (voice message):")
                            lines.add("  \"${msg.transcription}\"")
                        } else {
                            lines.add("[${msg.timestamp}] ${msg.sender}: [Voice: ${msg.attachmentName}]")
                        }
                    }
                    "video" -> {
                        if (!msg.transcription.isNullOrBlank()) {
                            lines.add("[${msg.timestamp}] ${msg.sender} (video):")
                            lines.add("  \"${msg.transcription}\"")
                        } else {
                            lines.add("[${msg.timestamp}] ${msg.sender}: [Video: ${msg.attachmentName}]")
                        }
                    }
                    "image" -> lines.add("[${msg.timestamp}] ${msg.sender}: [Image: ${msg.attachmentName}]")
                    else -> lines.add("[${msg.timestamp}] ${msg.sender}: [Attachment: ${msg.attachmentName}]")
                }
            } else {
                lines.add("[${msg.timestamp}] ${msg.sender}: ${msg.content}")
            }
        }

        outputFile.parentFile?.mkdirs()
        outputFile.writeText(lines.joinToString("\n"), Charsets.UTF_8)
    }
}

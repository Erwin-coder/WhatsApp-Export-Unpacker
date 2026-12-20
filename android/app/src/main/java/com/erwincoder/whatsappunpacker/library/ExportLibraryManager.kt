package com.erwincoder.whatsappunpacker.library

import android.content.Context
import com.erwincoder.whatsappunpacker.model.ActivityTimeline
import com.erwincoder.whatsappunpacker.model.AudioEntry
import com.erwincoder.whatsappunpacker.model.ChatAnalytics
import com.erwincoder.whatsappunpacker.model.ChatStatistics
import com.erwincoder.whatsappunpacker.model.DayOfWeekStat
import com.erwincoder.whatsappunpacker.model.EmojiCount
import com.erwincoder.whatsappunpacker.model.GeneratedFile
import com.erwincoder.whatsappunpacker.model.HourOfDayStat
import com.erwincoder.whatsappunpacker.model.LibraryEntry
import com.erwincoder.whatsappunpacker.model.ParticipantStat
import com.erwincoder.whatsappunpacker.model.ProcessingOptions
import com.erwincoder.whatsappunpacker.model.TimeSeriesData
import com.erwincoder.whatsappunpacker.model.TimeSeriesPoint
import com.erwincoder.whatsappunpacker.model.TranscriptionEntry
import com.erwincoder.whatsappunpacker.model.WordCount
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ExportLibraryManager(context: Context) {

    private val baseDir = File(context.filesDir, "whatsapp-exports")
    private val indexFile = File(baseDir, "index.json")
    private val random = SecureRandom()

    private fun ensureInitialized() {
        baseDir.mkdirs()
        if (!indexFile.exists()) {
            indexFile.writeText("[]", Charsets.UTF_8)
        }
    }

    private fun loadIndexArray(): JSONArray {
        if (!indexFile.exists()) return JSONArray()
        return try {
            JSONArray(indexFile.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun saveIndexArray(arr: JSONArray) {
        baseDir.mkdirs()
        indexFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    fun generateSlug(chatName: String): String {
        val safe = chatName
            .replace(Regex("[^a-zA-Z0-9\\s-]"), "")
            .trim()
            .replace(Regex("\\s+"), "-")
            .lowercase(Locale.ROOT)
            .take(30)
            .ifEmpty { "export" }
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val bytes = ByteArray(3).also { random.nextBytes(it) }
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return "$safe-$dateStr-$hex"
    }

    fun listExports(): List<LibraryEntry> {
        val arr = loadIndexArray()
        val list = mutableListOf<LibraryEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            list.add(
                LibraryEntry(
                    slug = obj.optString("slug"),
                    chatName = obj.optString("chat_name", "WhatsApp Chat"),
                    createdAt = obj.optString("created_at"),
                    messageCount = obj.optInt("message_count", 0),
                    participantCount = obj.optInt("participant_count", 0)
                )
            )
        }
        return list
    }

    fun saveExport(
        chatName: String,
        jobOutputDir: File,
        extractedDir: File,
        options: ProcessingOptions,
        stats: ChatStatistics
    ): String {
        ensureInitialized()
        val slug = generateSlug(chatName)
        val exportDir = File(baseDir, slug)

        val destExtracted = File(exportDir, "extracted").apply { mkdirs() }
        val destElements = File(exportDir, "elements").apply { mkdirs() }
        val destAnalysis = File(exportDir, "analysis").apply { mkdirs() }

        val srcElements = File(jobOutputDir, "elements")
        if (srcElements.exists()) {
            srcElements.copyRecursively(destElements, overwrite = true)
        }
        val srcAnalysis = File(jobOutputDir, "analysis")
        if (srcAnalysis.exists()) {
            srcAnalysis.copyRecursively(destAnalysis, overwrite = true)
        }
        if (extractedDir.exists()) {
            extractedDir.copyRecursively(destExtracted, overwrite = true)
        }

        // Update relative media path inside saved chat.html so ../extracted works in library folder too
        val savedHtml = File(destElements, "chat.html")
        if (savedHtml.exists()) {
            val updated = savedHtml.readText(Charsets.UTF_8).replace("../../extracted/", "../extracted/")
            savedHtml.writeText(updated, Charsets.UTF_8)
        }

        val createdAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date())
        val metadata = JSONObject().apply {
            put("slug", slug)
            put("chat_name", chatName)
            put("created_at", createdAt)
            put("options", JSONObject().apply {
                put("transcribe_voice", options.transcribeVoice)
                put("transcribe_videos", options.transcribeVideos)
                put("generate_pdf", options.generatePdf)
                put("generate_html", options.generateHtml)
            })
            put("stats", JSONObject().apply {
                put("total_messages", stats.totalMessages)
                put("participant_count", stats.participantCount)
                put("voice_messages", stats.voiceMessages)
                put("images", stats.images)
                put("videos", stats.videos)
            })
        }
        File(exportDir, "metadata.json").writeText(metadata.toString(2), Charsets.UTF_8)

        val current = loadIndexArray()
        val updatedArr = JSONArray()
        updatedArr.put(JSONObject().apply {
            put("slug", slug)
            put("chat_name", chatName)
            put("created_at", createdAt)
            put("message_count", stats.totalMessages)
            put("participant_count", stats.participantCount)
        })
        for (i in 0 until current.length()) {
            updatedArr.put(current.get(i))
        }
        saveIndexArray(updatedArr)
        return slug
    }

    fun deleteExport(slug: String): Boolean {
        val current = loadIndexArray()
        val updated = JSONArray()
        var found = false
        for (i in 0 until current.length()) {
            val obj = current.optJSONObject(i) ?: continue
            if (obj.optString("slug") == slug) {
                found = true
            } else {
                updated.put(obj)
            }
        }
        if (!found) return false
        saveIndexArray(updated)
        val dir = File(baseDir, slug)
        if (dir.exists()) dir.deleteRecursively()
        return true
    }

    fun getExportDir(slug: String): File? {
        val dir = File(baseDir, slug)
        return if (dir.exists()) dir else null
    }

    fun getGeneratedFiles(slug: String): List<GeneratedFile> {
        val dir = getExportDir(slug) ?: return emptyList()
        val files = mutableListOf<GeneratedFile>()
        val elementsDir = File(dir, "elements")
        if (elementsDir.exists()) {
            elementsDir.listFiles()?.filter { it.isFile }?.forEach { f ->
                val type = when (f.extension.lowercase(Locale.ROOT)) {
                    "txt" -> "text"
                    else -> f.extension.lowercase(Locale.ROOT).ifEmpty { "file" }
                }
                files.add(
                    GeneratedFile(
                        name = f.name,
                        relativePath = "elements/${f.name}",
                        type = type,
                        file = f,
                        isPreview = f.name == "chat.html"
                    )
                )
            }
        }
        val analysisDir = File(dir, "analysis")
        if (analysisDir.exists()) {
            analysisDir.listFiles()?.filter { it.isFile }?.forEach { f ->
                files.add(
                    GeneratedFile(
                        name = f.name,
                        relativePath = "analysis/${f.name}",
                        type = "json",
                        file = f
                    )
                )
            }
        }
        return files
    }

    fun getAudioIndex(slug: String): List<AudioEntry> {
        val dir = getExportDir(slug) ?: return emptyList()
        val file = File(dir, "analysis/audio-index.json")
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                AudioEntry(
                    filename = obj.optString("filename"),
                    sender = obj.optString("sender"),
                    timestamp = obj.optString("timestamp"),
                    transcription = if (obj.isNull("transcription")) null else obj.optString("transcription"),
                    type = obj.optString("type", "voice")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getTranscriptions(slug: String): List<TranscriptionEntry> {
        val dir = getExportDir(slug) ?: return emptyList()
        val file = File(dir, "analysis/transcriptions.json")
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                TranscriptionEntry(
                    filename = if (obj.isNull("filename")) null else obj.optString("filename"),
                    sender = obj.optString("sender"),
                    timestamp = obj.optString("timestamp"),
                    transcription = obj.optString("transcription"),
                    type = if (obj.isNull("type")) null else obj.optString("type")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getParticipantStats(slug: String): List<ParticipantStat> {
        return getChatAnalytics(slug).participantStats
    }

    fun getChatAnalytics(slug: String): ChatAnalytics {
        val dir = getExportDir(slug) ?: return ChatAnalytics()
        val file = File(dir, "analysis/participants.json")
        if (!file.exists()) return ChatAnalytics()
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val totalMessages = root.optInt("total_messages", 0).coerceAtLeast(0)
            val totalWords = root.optInt("total_words", 0)
            val totalLinks = root.optInt("total_links", 0)

            fun parseWords(arr: JSONArray?): List<WordCount> {
                if (arr == null) return emptyList()
                return (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    WordCount(o.optString("word"), o.optInt("count", 0))
                }
            }

            fun parseEmojis(arr: JSONArray?): List<EmojiCount> {
                if (arr == null) return emptyList()
                return (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    EmojiCount(o.optString("emoji"), o.optInt("count", 0))
                }
            }

            val arr = root.optJSONArray("participant_stats")
            val participantStats = if (arr != null && arr.length() > 0) {
                (0 until arr.length()).mapNotNull { i ->
                    val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                    ParticipantStat(
                        name = obj.optString("name"),
                        messageCount = obj.optInt("message_count", 0),
                        percentage = obj.optDouble("percentage", 0.0),
                        voiceCount = obj.optInt("voice_count", 0),
                        imageCount = obj.optInt("image_count", 0),
                        videoCount = obj.optInt("video_count", 0),
                        otherCount = obj.optInt("other_count", 0),
                        linksCount = obj.optInt("links_count", 0),
                        wordCount = obj.optInt("word_count", 0),
                        textMessageCount = obj.optInt("text_message_count", 0),
                        avgWordsPerMessage = obj.optDouble("avg_words_per_message", 0.0),
                        avgCharsPerMessage = obj.optDouble("avg_chars_per_message", 0.0),
                        topWords = parseWords(obj.optJSONArray("top_words")),
                        topEmojis = parseEmojis(obj.optJSONArray("top_emojis"))
                    )
                }.sortedByDescending { it.messageCount }
            } else {
                val countsObj = root.optJSONObject("message_counts")
                val voiceObj = root.optJSONObject("voice_message_counts")
                val list = mutableListOf<ParticipantStat>()
                if (countsObj != null) {
                    val keys = countsObj.keys()
                    while (keys.hasNext()) {
                        val name = keys.next()
                        val cnt = countsObj.optInt(name, 0)
                        val pct = if (totalMessages > 0) kotlin.math.round((cnt * 10000.0) / totalMessages) / 100.0 else 0.0
                        val voiceCnt = voiceObj?.optInt(name, 0) ?: 0
                        list.add(ParticipantStat(name = name, messageCount = cnt, percentage = pct, voiceCount = voiceCnt))
                    }
                }
                list.sortedByDescending { it.messageCount }
            }

            val tlObj = root.optJSONObject("activity_timeline")
            val timeline = if (tlObj != null) {
                val dowArr = tlObj.optJSONArray("days_of_week")
                val dowList = if (dowArr != null) {
                    (0 until dowArr.length()).mapNotNull { i ->
                        val o = dowArr.optJSONObject(i) ?: return@mapNotNull null
                        DayOfWeekStat(
                            dayName = o.optString("day_name"),
                            shortName = o.optString("short_name"),
                            count = o.optInt("count", 0),
                            percentage = o.optDouble("percentage", 0.0)
                        )
                    }
                } else emptyList()

                val hrArr = tlObj.optJSONArray("hours_of_day")
                val hrList = if (hrArr != null) {
                    (0 until hrArr.length()).mapNotNull { i ->
                        val o = hrArr.optJSONObject(i) ?: return@mapNotNull null
                        HourOfDayStat(
                            hour = o.optInt("hour", 0),
                            label = o.optString("label"),
                            count = o.optInt("count", 0),
                            percentage = o.optDouble("percentage", 0.0)
                        )
                    }
                } else emptyList()

                ActivityTimeline(
                    daysOfWeek = dowList,
                    hoursOfDay = hrList,
                    busiestDay = if (tlObj.isNull("busiest_day")) null else tlObj.optString("busiest_day"),
                    busiestDayCount = tlObj.optInt("busiest_day_count", 0),
                    busiestHourLabel = if (tlObj.isNull("busiest_hour_label")) null else tlObj.optString("busiest_hour_label"),
                    busiestHourCount = tlObj.optInt("busiest_hour_count", 0),
                    activeDaysCount = tlObj.optInt("active_days_count", 0),
                    busiestDate = if (tlObj.isNull("busiest_date")) null else tlObj.optString("busiest_date"),
                    busiestDateCount = tlObj.optInt("busiest_date_count", 0)
                )
            } else {
                ActivityTimeline()
            }

            val tsObj = root.optJSONObject("time_series")
            val timeSeries = if (tsObj != null) {
                fun parseSeries(arr: JSONArray?): List<TimeSeriesPoint> {
                    if (arr == null) return emptyList()
                    return (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        TimeSeriesPoint(
                            key = o.optString("key"),
                            label = o.optString("label"),
                            count = o.optInt("count", 0)
                        )
                    }
                }
                TimeSeriesData(
                    hourly = parseSeries(tsObj.optJSONArray("hourly")),
                    daily = parseSeries(tsObj.optJSONArray("daily")),
                    weekly = parseSeries(tsObj.optJSONArray("weekly")),
                    monthly = parseSeries(tsObj.optJSONArray("monthly"))
                )
            } else {
                TimeSeriesData()
            }

            ChatAnalytics(
                totalMessages = totalMessages,
                totalWords = totalWords,
                totalLinks = totalLinks,
                participantStats = participantStats,
                activityTimeline = timeline,
                timeSeries = timeSeries,
                topWords = parseWords(root.optJSONArray("top_words")),
                topEmojis = parseEmojis(root.optJSONArray("top_emojis"))
            )
        } catch (_: Exception) {
            ChatAnalytics()
        }
    }
}

package com.erwincoder.whatsappunpacker.library

import android.content.Context
import com.erwincoder.whatsappunpacker.model.AudioEntry
import com.erwincoder.whatsappunpacker.model.ChatStatistics
import com.erwincoder.whatsappunpacker.model.GeneratedFile
import com.erwincoder.whatsappunpacker.model.LibraryEntry
import com.erwincoder.whatsappunpacker.model.ParticipantStat
import com.erwincoder.whatsappunpacker.model.ProcessingOptions
import com.erwincoder.whatsappunpacker.model.TranscriptionEntry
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
        val dir = getExportDir(slug) ?: return emptyList()
        val file = File(dir, "analysis/participants.json")
        if (!file.exists()) return emptyList()
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("participant_stats")
            if (arr != null && arr.length() > 0) {
                (0 until arr.length()).mapNotNull { i ->
                    val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                    ParticipantStat(
                        name = obj.optString("name"),
                        messageCount = obj.optInt("message_count", 0),
                        percentage = obj.optDouble("percentage", 0.0),
                        voiceCount = obj.optInt("voice_count", 0)
                    )
                }.sortedByDescending { it.messageCount }
            } else {
                val countsObj = root.optJSONObject("message_counts") ?: return emptyList()
                val voiceObj = root.optJSONObject("voice_message_counts")
                val total = root.optInt("total_messages", 0).coerceAtLeast(0)
                val list = mutableListOf<ParticipantStat>()
                val keys = countsObj.keys()
                while (keys.hasNext()) {
                    val name = keys.next()
                    val cnt = countsObj.optInt(name, 0)
                    val pct = if (total > 0) kotlin.math.round((cnt * 10000.0) / total) / 100.0 else 0.0
                    val voiceCnt = voiceObj?.optInt(name, 0) ?: 0
                    list.add(ParticipantStat(name, cnt, pct, voiceCnt))
                }
                list.sortedByDescending { it.messageCount }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

package com.erwincoder.whatsappunpacker.processor

import com.erwincoder.whatsappunpacker.model.ChatExport
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class WhisperTranscriber(private val apiKey: String) {

    companion object {
        private const val WHISPER_ENDPOINT = "https://api.openai.com/v1/audio/transcriptions"
        private const val MAX_DIRECT_BYTES = 24L * 1024L * 1024L
    }

    fun transcribeAllVoiceMessages(
        export: ChatExport,
        onProgress: ((current: Int, total: Int, filename: String) -> Unit)? = null
    ) {
        val extractedDir = export.extractedDir ?: return
        val total = export.voiceMessages.size

        export.voiceMessages.forEachIndexed { idx, voiceFile ->
            val audioFile = File(extractedDir, voiceFile)
            if (audioFile.exists()) {
                onProgress?.invoke(idx + 1, total, voiceFile)
                val transcription = transcribeVoiceMessage(audioFile)
                export.transcriptions[voiceFile] = transcription
                for (msg in export.messages) {
                    if (msg.attachmentName == voiceFile) {
                        msg.transcription = transcription
                    }
                }
            }
        }
    }

    fun transcribeAllVideos(
        export: ChatExport,
        onProgress: ((current: Int, total: Int, filename: String) -> Unit)? = null
    ) {
        val extractedDir = export.extractedDir ?: return
        val total = export.videos.size

        export.videos.forEachIndexed { idx, videoFile ->
            val file = File(extractedDir, videoFile)
            if (file.exists()) {
                onProgress?.invoke(idx + 1, total, videoFile)
                val transcription = transcribeVideo(file)
                export.videoTranscriptions[videoFile] = transcription
                for (msg in export.messages) {
                    if (msg.attachmentName == videoFile) {
                        msg.transcription = transcription
                    }
                }
            }
        }
    }

    fun transcribeVoiceMessage(audioFile: File): String {
        val lower = audioFile.name.lowercase(Locale.ROOT)
        // WhatsApp .opus files are Ogg Opus containers; OpenAI Whisper accepts .ogg filename
        val uploadName = if (lower.endsWith(".opus")) {
            audioFile.nameWithoutExtension + ".ogg"
        } else {
            audioFile.name
        }
        val mimeType = when {
            lower.endsWith(".opus") || lower.endsWith(".ogg") || lower.endsWith(".oga") -> "audio/ogg"
            lower.endsWith(".m4a") -> "audio/mp4"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".wav") -> "audio/wav"
            lower.endsWith(".webm") -> "audio/webm"
            else -> "audio/ogg"
        }
        return uploadToWhisper(audioFile, uploadName, mimeType)
    }

    fun transcribeVideo(videoFile: File): String {
        val tempAudio = File(videoFile.parentFile, "${videoFile.nameWithoutExtension}.extracted.m4a")
        val extracted = VideoAudioExtractor.extractAudioToM4a(videoFile, tempAudio)
        return try {
            if (extracted != null) {
                uploadToWhisper(extracted, extracted.name, "audio/mp4")
            } else if (videoFile.length() <= MAX_DIRECT_BYTES &&
                (videoFile.extension.equals("mp4", true) || videoFile.extension.equals("webm", true))
            ) {
                val mime = if (videoFile.extension.equals("webm", true)) "video/webm" else "video/mp4"
                uploadToWhisper(videoFile, videoFile.name, mime)
            } else {
                "[Transcription failed: Could not extract audio track from video.]"
            }
        } finally {
            if (tempAudio.exists()) {
                tempAudio.delete()
            }
        }
    }

    private fun uploadToWhisper(file: File, uploadFilename: String, mimeType: String): String {
        if (apiKey.isBlank()) {
            return "[Transcription skipped: OpenAI API key not set in Settings]"
        }
        val boundary = "----WhatsAppUnpackerBoundary${System.currentTimeMillis()}"
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(WHISPER_ENDPOINT)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                doInput = true
                useCaches = false
                connectTimeout = 30_000
                readTimeout = 180_000
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }

            DataOutputStream(connection.outputStream).use { out ->
                // model field
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"model\"\r\n\r\n")
                out.writeBytes("whisper-1\r\n")

                // response_format field
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"response_format\"\r\n\r\n")
                out.writeBytes("text\r\n")

                // file field
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"$uploadFilename\"\r\n")
                out.writeBytes("Content-Type: $mimeType\r\n\r\n")

                BufferedInputStream(FileInputStream(file)).use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                    }
                }
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""

            if (status in 200..299) {
                body.trim()
            } else {
                val errMsg = try {
                    JSONObject(body).optJSONObject("error")?.optString("message") ?: body
                } catch (_: Exception) {
                    body
                }
                "[Transcription failed ($status): $errMsg]"
            }
        } catch (e: Exception) {
            "[Transcription failed: ${e.message ?: "Network error"}]"
        } finally {
            connection?.disconnect()
        }
    }
}

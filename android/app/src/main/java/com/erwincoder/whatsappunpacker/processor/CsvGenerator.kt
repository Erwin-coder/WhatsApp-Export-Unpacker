package com.erwincoder.whatsappunpacker.processor

import com.erwincoder.whatsappunpacker.model.ChatExport
import java.io.File
import java.util.Locale

object CsvGenerator {

    private fun escapeCsv(value: String): String {
        val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
        if (!needsQuotes) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    fun generateCsv(export: ChatExport, outputFile: File) {
        val order = ChatDateUtils.detectDateOrder(export.messages.map { it.timestamp })
        val sb = StringBuilder()
        // UTF-8 BOM for Excel compatibility with emojis and Unicode
        sb.append('\uFEFF')
        sb.append("Message #,Timestamp,Date,Time,Day of Week,Sender,Type,Content,Attachment,Link Count,Word Count,Transcription\n")

        export.messages.forEachIndexed { idx, msg ->
            val dt = ChatDateUtils.parseTimestamp(msg.timestamp, order)
            val dateStr = dt?.toLocalDate()?.toString() ?: ""
            val timeStr = dt?.toLocalTime()?.let {
                String.format(Locale.US, "%02d:%02d:%02d", it.hour, it.minute, it.second)
            } ?: ""
            val dowStr = dt?.dayOfWeek?.name?.lowercase(Locale.ROOT)
                ?.replaceFirstChar { it.uppercase(Locale.ROOT) } ?: ""

            val msgType = if (msg.isAttachment) (msg.attachmentType ?: "other") else "text"
            val contentText = if (msg.isAttachment) "" else msg.content
            val attachmentName = msg.attachmentName ?: ""
            val linkCount = if (msg.isAttachment) 0 else ChatAnalyticsCalculator.extractUrls(msg.content).size
            val wordCount = if (msg.isAttachment) 0 else ChatAnalyticsCalculator.countAllWords(msg.content)
            val transcription = msg.transcription ?: ""

            val row = listOf(
                (idx + 1).toString(),
                escapeCsv(msg.timestamp),
                escapeCsv(dateStr),
                escapeCsv(timeStr),
                escapeCsv(dowStr),
                escapeCsv(msg.sender),
                escapeCsv(msgType),
                escapeCsv(contentText),
                escapeCsv(attachmentName),
                linkCount.toString(),
                wordCount.toString(),
                escapeCsv(transcription)
            ).joinToString(",")
            sb.append(row).append('\n')
        }

        outputFile.parentFile?.mkdirs()
        outputFile.writeText(sb.toString(), Charsets.UTF_8)
    }
}

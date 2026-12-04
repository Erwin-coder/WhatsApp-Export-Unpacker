package com.erwincoder.whatsappunpacker.processor

import com.erwincoder.whatsappunpacker.model.AliasStyle
import com.erwincoder.whatsappunpacker.model.ChatExport
import com.erwincoder.whatsappunpacker.model.ChatStatistics
import com.erwincoder.whatsappunpacker.model.Message
import java.util.Locale
import kotlin.random.Random

object ChatParser {

    val ALIAS_POOLS: Map<AliasStyle, List<String>> = mapOf(
        AliasStyle.HUMAN to listOf(
            "Alice", "Bob", "Carol", "David", "Eve", "Frank",
            "Grace", "Henry", "Ivy", "Jack", "Kate", "Leo",
            "Maria", "Nathan", "Olivia", "Paul", "Quinn", "Rachel",
            "Sam", "Tina", "Uma", "Victor", "Wendy", "Xavier"
        ),
        AliasStyle.GENERIC to (0 until 26).map { "Participant ${'A' + it}" },
        AliasStyle.CODENAME to listOf(
            "Alpha", "Bravo", "Charlie", "Delta", "Echo",
            "Foxtrot", "Golf", "Hotel", "India", "Juliet",
            "Kilo", "Lima", "Mike", "November", "Oscar",
            "Papa", "Quebec", "Romeo", "Sierra", "Tango"
        )
    )

    // Standard Android WhatsApp format: 12/31/2024, 10:30 PM - Sender: Message
    private val ANDROID_MESSAGE_PATTERN = Regex(
        """^(\d{1,2}/\d{1,2}/\d{2,4}, \d{1,2}:\d{2}(?::\d{2})?(?:\s*[APap][Mm])?) - ([^:]+): (.+)$"""
    )

    // iOS WhatsApp format: [12/31/2024, 10:30:15 PM] Sender: Message
    private val IOS_MESSAGE_PATTERN = Regex(
        """^\[(\d{1,2}[./-]\d{1,2}[./-]\d{2,4}, \d{1,2}:\d{2}(?::\d{2})?(?:\s*[APap][Mm])?)\] ([^:]+): (.+)$"""
    )

    private val CONTINUATION_PATTERN = Regex(
        """^\[?\d{1,2}[./-]\d{1,2}[./-]\d{2,4}, \d{1,2}:\d{2}"""
    )

    private val ANDROID_ATTACHMENT_PATTERN = Regex("""^(.+) \(file attached\)$""")
    private val IOS_ATTACHMENT_PATTERN = Regex("""^<attached:\s*(.+)>$""")

    fun getAttachmentType(filename: String): String {
        val lower = filename.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("ptt-") || lower.endsWith(".opus") ||
                lower.endsWith(".ogg") || lower.endsWith(".m4a") || lower.endsWith(".mp3") -> "voice"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                lower.endsWith(".png") || lower.endsWith(".gif") || lower.endsWith(".webp") -> "image"
            lower.endsWith(".mp4") || lower.endsWith(".mov") ||
                lower.endsWith(".avi") || lower.endsWith(".mkv") || lower.endsWith(".webm") -> "video"
            else -> "other"
        }
    }

    fun parseChatText(rawText: String): ChatExport {
        val export = ChatExport()
        // Strip UTF-8 BOM and invisible LTR/RTL marks common in WhatsApp exports
        val cleanText = rawText
            .removePrefix("\uFEFF")
            .replace("\u200E", "")
            .replace("\u200F", "")
            .replace("\r\n", "\n")
            .replace("\r", "\n")

        val lines = cleanText.trim().split("\n")
        var currentMessage: Message? = null

        for (line in lines) {
            if (CONTINUATION_PATTERN.containsMatchIn(line)) {
                val match = ANDROID_MESSAGE_PATTERN.matchEntire(line) ?: IOS_MESSAGE_PATTERN.matchEntire(line)
                if (match != null) {
                    currentMessage?.let {
                        export.messages.add(it)
                        export.participants.add(it.sender)
                    }

                    val timestamp = match.groupValues[1]
                    val sender = match.groupValues[2].trim()
                    val content = match.groupValues[3]

                    val attachMatch = ANDROID_ATTACHMENT_PATTERN.matchEntire(content)
                        ?: IOS_ATTACHMENT_PATTERN.matchEntire(content)

                    currentMessage = if (attachMatch != null) {
                        val filename = attachMatch.groupValues[1].trim()
                        val attType = getAttachmentType(filename)
                        Message(
                            timestamp = timestamp,
                            sender = sender,
                            content = content,
                            isAttachment = true,
                            attachmentName = filename,
                            attachmentType = attType
                        )
                    } else {
                        Message(
                            timestamp = timestamp,
                            sender = sender,
                            content = content
                        )
                    }
                } else if (currentMessage != null) {
                    currentMessage.content += "\n$line"
                }
            } else if (currentMessage != null && line.isNotEmpty()) {
                currentMessage.content += "\n$line"
            }
        }

        currentMessage?.let {
            export.messages.add(it)
            export.participants.add(it.sender)
        }

        return export
    }

    fun categorizeFiles(export: ChatExport, filenames: List<String>) {
        for (filename in filenames) {
            val lower = filename.lowercase(Locale.ROOT)
            when {
                lower.endsWith(".txt") -> continue
                lower.startsWith("ptt-") || lower.endsWith(".opus") -> export.voiceMessages.add(filename)
                lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                    lower.endsWith(".png") || lower.endsWith(".gif") || lower.endsWith(".webp") -> export.images.add(filename)
                lower.endsWith(".mp4") || lower.endsWith(".mov") ||
                    lower.endsWith(".avi") || lower.endsWith(".mkv") || lower.endsWith(".webm") -> export.videos.add(filename)
                else -> export.otherFiles.add(filename)
            }
        }
    }

    fun generateRandomAlias(style: AliasStyle, used: Set<String>): String {
        val pool = ALIAS_POOLS[style] ?: ALIAS_POOLS[AliasStyle.HUMAN]!!
        val available = pool.filter { it !in used }
        if (available.isNotEmpty()) {
            return available[Random.nextInt(available.size)]
        }

        val base = pool.firstOrNull() ?: "User"
        var counter = 1
        while ("$base$counter" in used) {
            counter++
        }
        return "$base$counter"
    }

    fun applyAnonymization(export: ChatExport, mapping: Map<String, String>) {
        val newParticipants = linkedSetOf<String>()
        for (p in export.participants) {
            newParticipants.add(mapping[p] ?: p)
        }
        export.participants.clear()
        export.participants.addAll(newParticipants)

        for (msg in export.messages) {
            val mapped = mapping[msg.sender]
            if (mapped != null) {
                msg.sender = mapped
            }
        }
    }

    fun getChatStatistics(export: ChatExport): ChatStatistics {
        val sortedParticipants = export.participants.sorted()
        val total = export.messages.size
        val counts = linkedMapOf<String, Int>()
        val percentages = linkedMapOf<String, Double>()
        val statsList = mutableListOf<com.erwincoder.whatsappunpacker.model.ParticipantStat>()

        for (p in sortedParticipants) {
            val count = export.messages.count { it.sender == p }
            val voiceCount = export.messages.count { it.sender == p && it.attachmentType == "voice" }
            val pct = if (total > 0) kotlin.math.round((count * 10000.0) / total) / 100.0 else 0.0
            counts[p] = count
            percentages[p] = pct
            statsList.add(
                com.erwincoder.whatsappunpacker.model.ParticipantStat(
                    name = p,
                    messageCount = count,
                    percentage = pct,
                    voiceCount = voiceCount
                )
            )
        }
        statsList.sortByDescending { it.messageCount }

        return ChatStatistics(
            totalMessages = total,
            participants = sortedParticipants,
            participantCount = export.participants.size,
            voiceMessages = export.voiceMessages.size,
            images = export.images.size,
            videos = export.videos.size,
            otherFiles = export.otherFiles.size,
            firstMessage = export.messages.firstOrNull()?.timestamp,
            lastMessage = export.messages.lastOrNull()?.timestamp,
            messageCounts = counts,
            messagePercentages = percentages,
            participantStats = statsList
        )
    }
}

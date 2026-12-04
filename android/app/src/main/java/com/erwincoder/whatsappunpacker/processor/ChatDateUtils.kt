package com.erwincoder.whatsappunpacker.processor

import com.erwincoder.whatsappunpacker.model.ChatDaySummary
import com.erwincoder.whatsappunpacker.model.ChatExport
import com.erwincoder.whatsappunpacker.model.DateFilterConfig
import com.erwincoder.whatsappunpacker.model.DateFilterMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

object ChatDateUtils {

    private val TS_PARTS_REGEX = Regex(
        """^(\d{1,4})([./-])(\d{1,2})\2(\d{1,4}),\s*(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\s*([APap][Mm]))?$"""
    )

    enum class DateOrder { DMY, MDY, YMD }

    fun detectDateOrder(timestamps: List<String>): DateOrder {
        val pairs = mutableListOf<Pair<Int, Int>>()
        for (ts in timestamps) {
            val m = TS_PARTS_REGEX.matchEntire(ts.trim()) ?: continue
            val p1 = m.groupValues[1].toIntOrNull() ?: continue
            val sep = m.groupValues[2]
            val p2 = m.groupValues[3].toIntOrNull() ?: continue
            if (sep == "-" && m.groupValues[1].length == 4) {
                return DateOrder.YMD
            }
            if (p1 > 31) return DateOrder.YMD
            if (p1 > 12) return DateOrder.DMY
            if (p2 > 12) return DateOrder.MDY
            pairs.add(p1 to p2)
        }

        // Disambiguate when all day/month values are <= 12 by watching which component advances
        var p1Changes = 0
        var p2Changes = 0
        for (i in 1 until pairs.size) {
            if (pairs[i].first != pairs[i - 1].first) p1Changes++
            if (pairs[i].second != pairs[i - 1].second) p2Changes++
        }
        return if (p2Changes > p1Changes) DateOrder.MDY else DateOrder.DMY
    }

    fun parseTimestamp(timestamp: String, order: DateOrder = DateOrder.DMY): LocalDateTime? {
        val m = TS_PARTS_REGEX.matchEntire(timestamp.trim()) ?: return null
        val p1 = m.groupValues[1].toIntOrNull() ?: return null
        val p2 = m.groupValues[3].toIntOrNull() ?: return null
        val p3 = m.groupValues[4].toIntOrNull() ?: return null
        var hour = m.groupValues[5].toIntOrNull() ?: return null
        val minute = m.groupValues[6].toIntOrNull() ?: return null
        val second = m.groupValues[7].toIntOrNull() ?: 0
        val amPm = m.groupValues[8].uppercase(Locale.ROOT)

        if (amPm == "PM" && hour < 12) hour += 12
        if (amPm == "AM" && hour == 12) hour = 0

        val (yearRaw, month, day) = when (order) {
            DateOrder.YMD -> Triple(p1, p2, p3)
            DateOrder.MDY -> Triple(p3, p1, p2)
            DateOrder.DMY -> Triple(p3, p2, p1)
        }
        val year = if (yearRaw < 100) 2000 + yearRaw else yearRaw

        return try {
            LocalDateTime.of(LocalDate.of(year, month, day), LocalTime.of(hour, minute, second))
        } catch (_: Exception) {
            null
        }
    }

    fun getAvailableDays(export: ChatExport): List<ChatDaySummary> {
        val order = detectDateOrder(export.messages.map { it.timestamp })
        val countsByDate = linkedMapOf<LocalDate, Int>()
        for (msg in export.messages) {
            val dt = parseTimestamp(msg.timestamp, order) ?: continue
            val d = dt.toLocalDate()
            countsByDate[d] = (countsByDate[d] ?: 0) + 1
        }
        val sortedDates = countsByDate.keys.sorted()
        return sortedDates.mapIndexed { idx, date ->
            ChatDaySummary(
                dayNumber = idx + 1,
                date = date,
                messageCount = countsByDate[date] ?: 0
            )
        }
    }

    fun filterExportByDate(export: ChatExport, filter: DateFilterConfig): ChatExport {
        if (filter.mode == DateFilterMode.ALL) {
            return export
        }

        val order = detectDateOrder(export.messages.map { it.timestamp })
        val startDateTime = filter.startDate?.atTime(filter.startTime)
        val endDateTime = filter.endDate?.atTime(filter.endTime)

        val filteredMessages = export.messages.filter { msg ->
            val dt = parseTimestamp(msg.timestamp, order) ?: return@filter false
            when (filter.mode) {
                DateFilterMode.ALL -> true
                DateFilterMode.RANGE -> {
                    val afterStart = startDateTime == null || !dt.isBefore(startDateTime)
                    val beforeEnd = endDateTime == null || !dt.isAfter(endDateTime)
                    afterStart && beforeEnd
                }
                DateFilterMode.SPECIFIC_DAYS -> {
                    dt.toLocalDate() in filter.selectedDates
                }
            }
        }.map { it.copy() }.toMutableList()

        val referencedAttachments = filteredMessages.mapNotNull { it.attachmentName }.toSet()
        val filteredParticipants = linkedSetOf<String>()
        filteredMessages.forEach { filteredParticipants.add(it.sender) }

        return ChatExport(
            messages = filteredMessages,
            participants = filteredParticipants,
            voiceMessages = export.voiceMessages.filter { it in referencedAttachments }.toMutableList(),
            images = export.images.filter { it in referencedAttachments }.toMutableList(),
            videos = export.videos.filter { it in referencedAttachments }.toMutableList(),
            otherFiles = export.otherFiles.filter { it in referencedAttachments }.toMutableList(),
            transcriptions = linkedMapOf(),
            videoTranscriptions = linkedMapOf(),
            extractedDir = export.extractedDir,
            chatName = export.chatName
        )
    }
}

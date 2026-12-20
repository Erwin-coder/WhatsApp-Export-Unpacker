package com.erwincoder.whatsappunpacker.model

import java.io.File
import java.time.LocalDate
import java.time.LocalTime

data class Message(
    val timestamp: String,
    var sender: String,
    var content: String,
    val isAttachment: Boolean = false,
    val attachmentName: String? = null,
    val attachmentType: String? = null, // "voice", "image", "video", "other"
    var transcription: String? = null
)

data class ChatExport(
    val messages: MutableList<Message> = mutableListOf(),
    val participants: MutableSet<String> = linkedSetOf(),
    val voiceMessages: MutableList<String> = mutableListOf(),
    val images: MutableList<String> = mutableListOf(),
    val videos: MutableList<String> = mutableListOf(),
    val otherFiles: MutableList<String> = mutableListOf(),
    val transcriptions: MutableMap<String, String> = linkedMapOf(),
    val videoTranscriptions: MutableMap<String, String> = linkedMapOf(),
    var extractedDir: File? = null,
    var chatName: String = "WhatsApp Chat"
)

data class WordCount(
    val word: String,
    val count: Int
)

data class EmojiCount(
    val emoji: String,
    val count: Int
)

data class DayOfWeekStat(
    val dayName: String,
    val shortName: String,
    val count: Int,
    val percentage: Double
)

data class HourOfDayStat(
    val hour: Int,
    val label: String,
    val count: Int,
    val percentage: Double
)

data class ActivityTimeline(
    val daysOfWeek: List<DayOfWeekStat> = emptyList(),
    val hoursOfDay: List<HourOfDayStat> = emptyList(),
    val busiestDay: String? = null,
    val busiestDayCount: Int = 0,
    val busiestHourLabel: String? = null,
    val busiestHourCount: Int = 0,
    val activeDaysCount: Int = 0,
    val busiestDate: String? = null,
    val busiestDateCount: Int = 0
)

data class ParticipantStat(
    val name: String,
    val messageCount: Int,
    val percentage: Double,
    val voiceCount: Int = 0,
    val imageCount: Int = 0,
    val videoCount: Int = 0,
    val otherCount: Int = 0,
    val linksCount: Int = 0,
    val wordCount: Int = 0,
    val textMessageCount: Int = 0,
    val avgWordsPerMessage: Double = 0.0,
    val avgCharsPerMessage: Double = 0.0,
    val topWords: List<WordCount> = emptyList(),
    val topEmojis: List<EmojiCount> = emptyList()
)

enum class TimeBucketUnit(val title: String, val rateUnit: String) {
    HOUR("Hour", "msgs/hour"),
    DAY("Day", "msgs/day"),
    WEEK("Week", "msgs/week"),
    MONTH("Month", "msgs/month")
}

data class TimeSeriesPoint(
    val key: String,
    val label: String,
    val count: Int
)

data class TimeSeriesData(
    val hourly: List<TimeSeriesPoint> = emptyList(),
    val daily: List<TimeSeriesPoint> = emptyList(),
    val weekly: List<TimeSeriesPoint> = emptyList(),
    val monthly: List<TimeSeriesPoint> = emptyList()
) {
    fun forUnit(unit: TimeBucketUnit): List<TimeSeriesPoint> = when (unit) {
        TimeBucketUnit.HOUR -> hourly
        TimeBucketUnit.DAY -> daily
        TimeBucketUnit.WEEK -> weekly
        TimeBucketUnit.MONTH -> monthly
    }
}

data class ChatAnalytics(
    val totalMessages: Int = 0,
    val totalWords: Int = 0,
    val totalLinks: Int = 0,
    val participantStats: List<ParticipantStat> = emptyList(),
    val activityTimeline: ActivityTimeline = ActivityTimeline(),
    val timeSeries: TimeSeriesData = TimeSeriesData(),
    val topWords: List<WordCount> = emptyList(),
    val topEmojis: List<EmojiCount> = emptyList()
)

data class ChatStatistics(
    val totalMessages: Int,
    val participants: List<String>,
    val participantCount: Int,
    val voiceMessages: Int,
    val images: Int,
    val videos: Int,
    val otherFiles: Int,
    val firstMessage: String?,
    val lastMessage: String?,
    val messageCounts: Map<String, Int>,
    val messagePercentages: Map<String, Double> = emptyMap(),
    val participantStats: List<ParticipantStat> = emptyList(),
    val analytics: ChatAnalytics = ChatAnalytics()
)

enum class DateFilterMode {
    ALL,
    RANGE,
    SPECIFIC_DAYS
}

data class DateFilterConfig(
    val mode: DateFilterMode = DateFilterMode.ALL,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val startTime: LocalTime = LocalTime.MIN,
    val endTime: LocalTime = LocalTime.of(23, 59, 59),
    val selectedDates: Set<LocalDate> = emptySet()
)

data class ChatDaySummary(
    val dayNumber: Int,
    val date: LocalDate,
    val messageCount: Int
)

enum class AliasStyle(val key: String, val label: String) {
    HUMAN("human", "Human Names (Alice, Bob...)"),
    GENERIC("generic", "Generic (Participant A, B...)"),
    CODENAME("codename", "Codenames (Alpha, Bravo...)")
}

enum class ParticipantAction {
    KEEP,
    RANDOM,
    CUSTOM
}

data class ParticipantRule(
    var action: ParticipantAction = ParticipantAction.KEEP,
    var customName: String = ""
)

data class ProcessingOptions(
    val transcribeVoice: Boolean = true,
    val transcribeVideos: Boolean = false,
    val generatePdf: Boolean = true,
    val generateHtml: Boolean = true,
    val saveToLibrary: Boolean = true,
    val dateFilter: DateFilterConfig = DateFilterConfig(),
    val aliasStyle: AliasStyle = AliasStyle.HUMAN,
    val participantRules: Map<String, ParticipantRule> = emptyMap()
)

data class GeneratedFile(
    val name: String,
    val relativePath: String,
    val type: String, // "json", "text", "csv", "pdf", "html"
    val file: File,
    val isPreview: Boolean = false
)

data class AudioEntry(
    val filename: String,
    val sender: String,
    val timestamp: String,
    val transcription: String?,
    val type: String // "voice" or "video"
)

data class TranscriptionEntry(
    val filename: String?,
    val sender: String,
    val timestamp: String,
    val transcription: String,
    val type: String?
)

data class LibraryEntry(
    val slug: String,
    val chatName: String,
    val createdAt: String,
    val messageCount: Int,
    val participantCount: Int
)

data class ProcessingResult(
    val export: ChatExport,
    val outputDir: File,
    val extractedDir: File,
    val files: List<GeneratedFile>,
    val audioEntries: List<AudioEntry>,
    val transcriptionEntries: List<TranscriptionEntry>,
    val participantStats: List<ParticipantStat> = emptyList(),
    val analytics: ChatAnalytics = ChatAnalytics(),
    val librarySlug: String? = null
)

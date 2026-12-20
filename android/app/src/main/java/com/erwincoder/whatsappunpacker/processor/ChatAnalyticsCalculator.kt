package com.erwincoder.whatsappunpacker.processor

import com.erwincoder.whatsappunpacker.model.ActivityTimeline
import com.erwincoder.whatsappunpacker.model.ChatAnalytics
import com.erwincoder.whatsappunpacker.model.ChatExport
import com.erwincoder.whatsappunpacker.model.DayOfWeekStat
import com.erwincoder.whatsappunpacker.model.EmojiCount
import com.erwincoder.whatsappunpacker.model.HourOfDayStat
import com.erwincoder.whatsappunpacker.model.ParticipantStat
import com.erwincoder.whatsappunpacker.model.TimeSeriesData
import com.erwincoder.whatsappunpacker.model.TimeSeriesPoint
import com.erwincoder.whatsappunpacker.model.WordCount
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.round

object ChatAnalyticsCalculator {

    private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val WORD_REGEX = Regex("""[\p{L}\p{N}']{3,}""")

    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "you", "your", "are", "was", "were",
        "have", "has", "had", "from", "not", "but", "what", "when", "where", "which", "who",
        "why", "how", "all", "can", "just", "will", "would", "could", "should", "been",
        "being", "into", "out", "about", "there", "their", "they", "them", "then", "than",
        "she", "him", "her", "his", "its", "our", "out", "yes", "yeah", "yep", "nah", "nope",
        "okay", "ok", "lol", "haha", "http", "https", "www", "com", "org", "net",
        "message", "deleted", "media", "omitted", "null", "also", "more", "some", "very",
        "like", "one", "two", "get", "got", "see", "now", "here", "too", "did", "does"
    )

    fun extractUrls(text: String): List<String> = URL_REGEX.findAll(text).map { it.value }.toList()

    fun extractWords(text: String): List<String> {
        val withoutUrls = URL_REGEX.replace(text, " ")
        return WORD_REGEX.findAll(withoutUrls.lowercase(Locale.ROOT))
            .map { it.value.trim('\'') }
            .filter { it.length >= 3 && it !in STOP_WORDS && !it.all { ch -> ch.isDigit() } }
            .toList()
    }

    fun countAllWords(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        return trimmed.split(Regex("\\s+")).count { it.isNotEmpty() }
    }

    fun extractEmojis(text: String): List<String> {
        val emojis = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            if (isEmojiCodePoint(cp)) {
                val sb = StringBuilder()
                sb.appendCodePoint(cp)
                var j = i + charCount
                // Consume variation selector / skin tone / ZWJ sequences
                while (j < text.length) {
                    val nextCp = text.codePointAt(j)
                    val nextLen = Character.charCount(nextCp)
                    if (nextCp == 0xFE0F || nextCp == 0xFE0E || nextCp in 0x1F3FB..0x1F3FF) {
                        sb.appendCodePoint(nextCp)
                        j += nextLen
                    } else if (nextCp == 0x200D && j + nextLen < text.length) {
                        val joinedCp = text.codePointAt(j + nextLen)
                        val joinedLen = Character.charCount(joinedCp)
                        sb.appendCodePoint(nextCp)
                        sb.appendCodePoint(joinedCp)
                        j += nextLen + joinedLen
                    } else {
                        break
                    }
                }
                emojis.add(sb.toString())
                i = j
            } else {
                i += charCount
            }
        }
        return emojis
    }

    private fun isEmojiCodePoint(cp: Int): Boolean {
        return cp in 0x1F300..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x1F1E6..0x1F1FF ||
            cp in 0x231A..0x23FA
    }

    private fun round1(value: Double): Double = round(value * 10.0) / 10.0
    private fun round2(value: Double): Double = round(value * 100.0) / 100.0

    fun compute(export: ChatExport): ChatAnalytics {
        val totalMessages = export.messages.size
        val order = ChatDateUtils.detectDateOrder(export.messages.map { it.timestamp })

        val dowCounts = IntArray(7) // Monday=0 .. Sunday=6
        val hourCounts = IntArray(24)
        val dateCounts = linkedMapOf<LocalDate, Int>()
        val hourBucketCounts = linkedMapOf<LocalDateTime, Int>()

        val globalWords = linkedMapOf<String, Int>()
        val globalEmojis = linkedMapOf<String, Int>()
        var totalWords = 0
        var totalLinks = 0

        class Acc {
            var totalMsgs = 0
            var textMsgs = 0
            var words = 0
            var chars = 0
            var voice = 0
            var images = 0
            var videos = 0
            var other = 0
            var links = 0
            val wordFreq = linkedMapOf<String, Int>()
            val emojiFreq = linkedMapOf<String, Int>()
        }

        val perParticipant = linkedMapOf<String, Acc>()
        export.participants.sorted().forEach { perParticipant[it] = Acc() }

        for (msg in export.messages) {
            val acc = perParticipant.getOrPut(msg.sender) { Acc() }
            acc.totalMsgs++

            val dt = ChatDateUtils.parseTimestamp(msg.timestamp, order)
            if (dt != null) {
                val dowIdx = dt.dayOfWeek.value - 1 // 1..7 -> 0..6
                dowCounts[dowIdx]++
                hourCounts[dt.hour]++
                val d = dt.toLocalDate()
                dateCounts[d] = (dateCounts[d] ?: 0) + 1
                val hourBucket = dt.truncatedTo(ChronoUnit.HOURS)
                hourBucketCounts[hourBucket] = (hourBucketCounts[hourBucket] ?: 0) + 1
            }

            if (msg.isAttachment) {
                when (msg.attachmentType) {
                    "voice" -> acc.voice++
                    "image" -> acc.images++
                    "video" -> acc.videos++
                    else -> acc.other++
                }
            } else {
                acc.textMsgs++
                val wc = countAllWords(msg.content)
                acc.words += wc
                acc.chars += msg.content.length
                totalWords += wc

                val urls = extractUrls(msg.content)
                acc.links += urls.size
                totalLinks += urls.size

                for (w in extractWords(msg.content)) {
                    acc.wordFreq[w] = (acc.wordFreq[w] ?: 0) + 1
                    globalWords[w] = (globalWords[w] ?: 0) + 1
                }
                for (e in extractEmojis(msg.content)) {
                    acc.emojiFreq[e] = (acc.emojiFreq[e] ?: 0) + 1
                    globalEmojis[e] = (globalEmojis[e] ?: 0) + 1
                }
            }
        }

        val participantStats = perParticipant.map { (name, acc) ->
            val pct = if (totalMessages > 0) round2((acc.totalMsgs * 100.0) / totalMessages) else 0.0
            val avgWords = if (acc.textMsgs > 0) round1(acc.words.toDouble() / acc.textMsgs) else 0.0
            val avgChars = if (acc.textMsgs > 0) round1(acc.chars.toDouble() / acc.textMsgs) else 0.0
            ParticipantStat(
                name = name,
                messageCount = acc.totalMsgs,
                percentage = pct,
                voiceCount = acc.voice,
                imageCount = acc.images,
                videoCount = acc.videos,
                otherCount = acc.other,
                linksCount = acc.links,
                wordCount = acc.words,
                textMessageCount = acc.textMsgs,
                avgWordsPerMessage = avgWords,
                avgCharsPerMessage = avgChars,
                topWords = acc.wordFreq.entries
                    .sortedByDescending { it.value }
                    .take(5)
                    .map { WordCount(it.key, it.value) },
                topEmojis = acc.emojiFreq.entries
                    .sortedByDescending { it.value }
                    .take(5)
                    .map { EmojiCount(it.key, it.value) }
            )
        }.sortedByDescending { it.messageCount }

        val dowNames = listOf(
            DayOfWeek.MONDAY to ("Monday" to "Mon"),
            DayOfWeek.TUESDAY to ("Tuesday" to "Tue"),
            DayOfWeek.WEDNESDAY to ("Wednesday" to "Wed"),
            DayOfWeek.THURSDAY to ("Thursday" to "Thu"),
            DayOfWeek.FRIDAY to ("Friday" to "Fri"),
            DayOfWeek.SATURDAY to ("Saturday" to "Sat"),
            DayOfWeek.SUNDAY to ("Sunday" to "Sun")
        )
        val totalDatedMsgs = dowCounts.sum()
        val daysOfWeekStats = dowNames.mapIndexed { idx, (_, pair) ->
            val cnt = dowCounts[idx]
            val pct = if (totalDatedMsgs > 0) round1((cnt * 100.0) / totalDatedMsgs) else 0.0
            DayOfWeekStat(pair.first, pair.second, cnt, pct)
        }
        val busiestDayStat = daysOfWeekStats.maxByOrNull { it.count }?.takeIf { it.count > 0 }

        val hoursStats = (0..23).map { h ->
            val cnt = hourCounts[h]
            val pct = if (totalDatedMsgs > 0) round1((cnt * 100.0) / totalDatedMsgs) else 0.0
            HourOfDayStat(h, String.format(Locale.US, "%02d:00", h), cnt, pct)
        }
        val busiestHourStat = hoursStats.maxByOrNull { it.count }?.takeIf { it.count > 0 }
        val busiestHourLabel = busiestHourStat?.let {
            String.format(Locale.US, "%02d:00 - %02d:59", it.hour, it.hour)
        }

        val busiestDateEntry = dateCounts.entries.maxByOrNull { it.value }

        val timeline = ActivityTimeline(
            daysOfWeek = daysOfWeekStats,
            hoursOfDay = hoursStats,
            busiestDay = busiestDayStat?.dayName,
            busiestDayCount = busiestDayStat?.count ?: 0,
            busiestHourLabel = busiestHourLabel,
            busiestHourCount = busiestHourStat?.count ?: 0,
            activeDaysCount = dateCounts.size,
            busiestDate = busiestDateEntry?.key?.toString(),
            busiestDateCount = busiestDateEntry?.value ?: 0
        )

        val timeSeries = buildTimeSeries(dateCounts, hourBucketCounts)

        return ChatAnalytics(
            totalMessages = totalMessages,
            totalWords = totalWords,
            totalLinks = totalLinks,
            participantStats = participantStats,
            activityTimeline = timeline,
            timeSeries = timeSeries,
            topWords = globalWords.entries.sortedByDescending { it.value }.take(10).map { WordCount(it.key, it.value) },
            topEmojis = globalEmojis.entries.sortedByDescending { it.value }.take(10).map { EmojiCount(it.key, it.value) }
        )
    }

    private fun buildTimeSeries(
        dateCounts: Map<LocalDate, Int>,
        hourBucketCounts: Map<LocalDateTime, Int>
    ): TimeSeriesData {
        if (dateCounts.isEmpty()) return TimeSeriesData()

        val sortedDates = dateCounts.keys.sorted()
        val minDate = sortedDates.first()
        val maxDate = sortedDates.last()

        // 1. Daily series (fill continuous gap days up to 730 days)
        val daily = mutableListOf<TimeSeriesPoint>()
        if (ChronoUnit.DAYS.between(minDate, maxDate) <= 730) {
            var cur = minDate
            while (!cur.isAfter(maxDate)) {
                val ds = cur.toString()
                daily.add(TimeSeriesPoint(ds, ds, dateCounts[cur] ?: 0))
                cur = cur.plusDays(1)
            }
        } else {
            for (d in sortedDates) {
                val ds = d.toString()
                daily.add(TimeSeriesPoint(ds, ds, dateCounts[d] ?: 0))
            }
        }

        // 2. Weekly series (Monday-aligned, fill continuous gap weeks up to 260 weeks)
        val weekCounts = linkedMapOf<LocalDate, Int>()
        for ((d, cnt) in dateCounts) {
            val wk = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            weekCounts[wk] = (weekCounts[wk] ?: 0) + cnt
        }
        val sortedWeeks = weekCounts.keys.sorted()
        val weekly = mutableListOf<TimeSeriesPoint>()
        if (sortedWeeks.isNotEmpty()) {
            val minW = sortedWeeks.first()
            val maxW = sortedWeeks.last()
            if (ChronoUnit.WEEKS.between(minW, maxW) <= 260) {
                var cur = minW
                while (!cur.isAfter(maxW)) {
                    val ws = cur.toString()
                    weekly.add(TimeSeriesPoint(ws, ws, weekCounts[cur] ?: 0))
                    cur = cur.plusWeeks(1)
                }
            } else {
                for (w in sortedWeeks) {
                    val ws = w.toString()
                    weekly.add(TimeSeriesPoint(ws, ws, weekCounts[w] ?: 0))
                }
            }
        }

        // 3. Monthly series (fill continuous gap months up to 240 months)
        val monthCounts = linkedMapOf<YearMonth, Int>()
        for ((d, cnt) in dateCounts) {
            val ym = YearMonth.from(d)
            monthCounts[ym] = (monthCounts[ym] ?: 0) + cnt
        }
        val sortedMonths = monthCounts.keys.sorted()
        val monthly = mutableListOf<TimeSeriesPoint>()
        if (sortedMonths.isNotEmpty()) {
            val minM = sortedMonths.first()
            val maxM = sortedMonths.last()
            if (ChronoUnit.MONTHS.between(minM, maxM) <= 240) {
                var cur = minM
                while (!cur.isAfter(maxM)) {
                    val ms = cur.toString()
                    monthly.add(TimeSeriesPoint(ms, ms, monthCounts[cur] ?: 0))
                    cur = cur.plusMonths(1)
                }
            } else {
                for (m in sortedMonths) {
                    val ms = m.toString()
                    monthly.add(TimeSeriesPoint(ms, ms, monthCounts[m] ?: 0))
                }
            }
        }

        // 4. Hourly series (fill continuous hours if span <= 336 hours / 14 days, else active hours)
        val hourly = mutableListOf<TimeSeriesPoint>()
        if (hourBucketCounts.isNotEmpty()) {
            val sortedHours = hourBucketCounts.keys.sorted()
            val minH = sortedHours.first()
            val maxH = sortedHours.last()
            val keyFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:00", Locale.US)
            val labelFmt = DateTimeFormatter.ofPattern("MM-dd HH:00", Locale.US)
            if (ChronoUnit.HOURS.between(minH, maxH) <= 336) {
                var cur = minH
                while (!cur.isAfter(maxH)) {
                    hourly.add(
                        TimeSeriesPoint(
                            key = cur.format(keyFmt),
                            label = cur.format(labelFmt),
                            count = hourBucketCounts[cur] ?: 0
                        )
                    )
                    cur = cur.plusHours(1)
                }
            } else {
                for (h in sortedHours) {
                    hourly.add(
                        TimeSeriesPoint(
                            key = h.format(keyFmt),
                            label = h.format(labelFmt),
                            count = hourBucketCounts[h] ?: 0
                        )
                    )
                }
            }
        }

        return TimeSeriesData(
            hourly = hourly,
            daily = daily,
            weekly = weekly,
            monthly = monthly
        )
    }
}

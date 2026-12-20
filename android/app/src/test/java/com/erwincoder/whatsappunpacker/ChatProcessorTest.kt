package com.erwincoder.whatsappunpacker

import com.erwincoder.whatsappunpacker.model.AliasStyle
import com.erwincoder.whatsappunpacker.model.DateFilterConfig
import com.erwincoder.whatsappunpacker.model.DateFilterMode
import com.erwincoder.whatsappunpacker.model.ParticipantAction
import com.erwincoder.whatsappunpacker.model.ParticipantRule
import com.erwincoder.whatsappunpacker.model.ProcessingOptions
import com.erwincoder.whatsappunpacker.processor.ChatDateUtils
import com.erwincoder.whatsappunpacker.processor.ChatParser
import com.erwincoder.whatsappunpacker.processor.ChatProcessor
import com.erwincoder.whatsappunpacker.processor.CsvGenerator
import com.erwincoder.whatsappunpacker.processor.HtmlGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ChatProcessorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseAndroidChatExport_handlesMultilineAndAttachments() {
        val sample = """
            12/01/2024, 09:15 AM - Alice: Hey there!
            How is it going?
            12/01/2024, 09:16 AM - Bob: PTT-20241201-WA0001.opus (file attached)
            12/01/2024, 09:17 AM - Alice: IMG-20241201-WA0002.jpg (file attached)
            12/01/2024, 09:18 AM - Bob: VID-20241201-WA0003.mp4 (file attached)
        """.trimIndent()

        val export = ChatParser.parseChatText(sample)
        assertEquals(4, export.messages.size)
        assertEquals(setOf("Alice", "Bob"), export.participants)
        assertEquals("Hey there!\nHow is it going?", export.messages[0].content)
        assertTrue(export.messages[1].isAttachment)
        assertEquals("voice", export.messages[1].attachmentType)
        assertEquals("image", export.messages[2].attachmentType)
        assertEquals("video", export.messages[3].attachmentType)
    }

    @Test
    fun parseIosChatExport_handlesBracketedTimestampsAndAttachedTag() {
        val sample = """
            [12/01/2024, 9:15:02 AM] Alice: Hello from iOS
            [12/01/2024, 9:16:10 AM] Bob: <attached: 00000001-AUDIO-2024-12-01.opus>
        """.trimIndent()

        val export = ChatParser.parseChatText(sample)
        assertEquals(2, export.messages.size)
        assertEquals("Alice", export.messages[0].sender)
        assertTrue(export.messages[1].isAttachment)
        assertEquals("voice", export.messages[1].attachmentType)
        assertEquals("00000001-AUDIO-2024-12-01.opus", export.messages[1].attachmentName)
    }

    @Test
    fun extractAndProcessZip_generatesOutputsAndAnonymizes() {
        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("_chat.txt"))
                zos.write(
                    """
                    01/05/2025, 14:20 - Alice: Hello Bob!
                    01/05/2025, 14:21 - Bob: PTT-20250105-WA0001.opus (file attached)
                    01/05/2025, 14:22 - Alice: IMG-20250105-WA0002.jpg (file attached)
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                )
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("PTT-20250105-WA0001.opus"))
                zos.write(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("IMG-20250105-WA0002.jpg"))
                zos.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        val jobRoot = tempFolder.newFolder("job")
        val extractedDir = File(jobRoot, "extracted")
        val export = ChatProcessor.extractWhatsappExport(
            ByteArrayInputStream(zipBytes),
            extractedDir,
            "Family Chat.zip"
        )

        assertEquals("Family Chat", export.chatName)
        assertEquals(listOf("PTT-20250105-WA0001.opus"), export.voiceMessages)
        assertEquals(listOf("IMG-20250105-WA0002.jpg"), export.images)

        val options = ProcessingOptions(
            transcribeVoice = false,
            transcribeVideos = false,
            generatePdf = false, // Android PdfDocument requires runtime graphics
            generateHtml = true,
            saveToLibrary = false,
            aliasStyle = AliasStyle.CODENAME,
            participantRules = mapOf(
                "Alice" to ParticipantRule(ParticipantAction.CUSTOM, "Witness A"),
                "Bob" to ParticipantRule(ParticipantAction.RANDOM, "")
            )
        )

        val outputDir = File(jobRoot, "output")
        val result = ChatProcessor.processExport(export, outputDir, options, "") { _, _ -> }

        assertTrue(result.export.participants.contains("Witness A"))
        assertFalse(result.export.participants.contains("Alice"))
        assertFalse(result.export.participants.contains("Bob"))

        val constructed = File(outputDir, "elements/constructed-chat.txt").readText(Charsets.UTF_8)
        assertTrue(constructed.contains("Witness A: Hello Bob!"))

        val html = File(outputDir, "elements/chat.html").readText(Charsets.UTF_8)
        assertTrue(html.contains("Family Chat"))
        assertTrue(html.contains("Witness A"))
        assertTrue(html.contains("PTT-20250105-WA0001.opus"))
    }

    @Test(expected = SecurityException::class)
    fun extractZip_blocksZipSlipTraversal() {
        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("../../evil.txt"))
                zos.write("bad".toByteArray())
                zos.closeEntry()
            }
            baos.toByteArray()
        }
        val extractedDir = tempFolder.newFolder("slip")
        ChatProcessor.extractWhatsappExport(ByteArrayInputStream(zipBytes), extractedDir, "evil.zip")
    }

    @Test
    fun escapeHtml_escapesSpecialCharacters() {
        assertEquals("&lt;script&gt;&amp;&quot;&#39;", HtmlGenerator.escapeHtml("<script>&\"'"))
    }

    @Test
    fun dateFilter_rangeAndSpecificDays_filtersMessagesAndMedia() {
        val lines = (1..10).flatMap { day ->
            val dd = day.toString().padStart(2, '0')
            listOf(
                "$dd/01/2025, 09:00 - Alice: Morning day $day",
                "$dd/01/2025, 16:30 - Bob: PTT-202501$dd-WA0001.opus (file attached)"
            )
        }.joinToString("\n")

        val export = ChatParser.parseChatText(lines)
        ChatParser.categorizeFiles(
            export,
            (1..10).map { "PTT-202501${it.toString().padStart(2, '0')}-WA0001.opus" }
        )

        val days = ChatDateUtils.getAvailableDays(export)
        assertEquals(10, days.size)
        assertEquals(LocalDate.of(2025, 1, 1), days.first().date)
        assertEquals(LocalDate.of(2025, 1, 10), days.last().date)

        // Third to fifth day (range)
        val rangeFiltered = ChatDateUtils.filterExportByDate(
            export,
            DateFilterConfig(
                mode = DateFilterMode.RANGE,
                startDate = LocalDate.of(2025, 1, 3),
                endDate = LocalDate.of(2025, 1, 5)
            )
        )
        assertEquals(6, rangeFiltered.messages.size)
        assertEquals(
            listOf("PTT-20250103-WA0001.opus", "PTT-20250104-WA0001.opus", "PTT-20250105-WA0001.opus"),
            rangeFiltered.voiceMessages
        )

        // 4th and 7th day (specific days)
        val specificFiltered = ChatDateUtils.filterExportByDate(
            export,
            DateFilterConfig(
                mode = DateFilterMode.SPECIFIC_DAYS,
                selectedDates = setOf(LocalDate.of(2025, 1, 4), LocalDate.of(2025, 1, 7))
            )
        )
        assertEquals(4, specificFiltered.messages.size)
        assertEquals(listOf("PTT-20250104-WA0001.opus", "PTT-20250107-WA0001.opus"), specificFiltered.voiceMessages)

        // Time-of-day window inside a day
        val timeWindowFiltered = ChatDateUtils.filterExportByDate(
            export,
            DateFilterConfig(
                mode = DateFilterMode.RANGE,
                startDate = LocalDate.of(2025, 1, 3),
                endDate = LocalDate.of(2025, 1, 3),
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(18, 0)
            )
        )
        assertEquals(1, timeWindowFiltered.messages.size)
        assertEquals("PTT-20250103-WA0001.opus", timeWindowFiltered.voiceMessages.single())
    }

    @Test
    fun participantStats_calculatesCountsPercentagesAndJson() {
        val sample = """
            01/05/2025, 10:00 - Alice: One
            01/05/2025, 10:01 - Alice: Two
            01/05/2025, 10:02 - Alice: Three
            01/05/2025, 10:03 - Bob: PTT-20250105-WA0001.opus (file attached)
        """.trimIndent()

        val export = ChatParser.parseChatText(sample)
        val stats = ChatParser.getChatStatistics(export)

        assertEquals(4, stats.totalMessages)
        assertEquals(3, stats.messageCounts["Alice"])
        assertEquals(1, stats.messageCounts["Bob"])
        assertEquals(75.0, stats.messagePercentages["Alice"] ?: 0.0, 0.01)
        assertEquals(25.0, stats.messagePercentages["Bob"] ?: 0.0, 0.01)
        assertEquals("Alice", stats.participantStats[0].name)
        assertEquals(75.0, stats.participantStats[0].percentage, 0.01)
        assertEquals(1, stats.participantStats[1].voiceCount)

        val jsonFile = File(tempFolder.newFolder("stats"), "participants.json")
        ChatProcessor.generateParticipantsJson(export, jsonFile)
        val jsonText = jsonFile.readText(Charsets.UTF_8)
        assertTrue(jsonText.contains("message_percentages"))
        assertTrue(jsonText.contains("participant_stats"))
        assertTrue(jsonText.contains("75"))
    }

    @Test
    fun deepAnalytics_andCsvExport_workCorrectly() {
        val sample = """
            03/01/2025, 21:10 - Alice: Check this project link https://example.com/docs 😂😂
            03/01/2025, 21:12 - Alice: Project meeting tomorrow morning 😂
            03/01/2025, 21:15 - Alice: Project notes ready
            04/01/2025, 09:05 - Bob: IMG-20250104-WA0001.jpg (file attached)
            04/01/2025, 09:10 - Bob: Awesome project update!
        """.trimIndent()

        val export = ChatParser.parseChatText(sample)
        val stats = ChatParser.getChatStatistics(export)
        val analytics = stats.analytics

        assertEquals(5, analytics.totalMessages)
        assertEquals(1, analytics.totalLinks)
        assertTrue(analytics.totalWords >= 12)
        assertEquals(2, analytics.activityTimeline.activeDaysCount)
        assertEquals("Friday", analytics.activityTimeline.busiestDay)
        assertEquals(3, analytics.activityTimeline.busiestDayCount)
        assertEquals("21:00 - 21:59", analytics.activityTimeline.busiestHourLabel)
        assertEquals(3, analytics.activityTimeline.busiestHourCount)
        assertEquals("😂", analytics.topEmojis.first().emoji)
        assertEquals(3, analytics.topEmojis.first().count)
        assertEquals("project", analytics.topWords.first().word)
        assertEquals(4, analytics.topWords.first().count)

        val alice = analytics.participantStats.first { it.name == "Alice" }
        assertEquals(1, alice.linksCount)
        assertTrue(alice.wordCount > 0)
        assertTrue(alice.avgWordsPerMessage > 0.0)

        val bob = analytics.participantStats.first { it.name == "Bob" }
        assertEquals(1, bob.imageCount)

        val csvFile = File(tempFolder.newFolder("csv"), "messages.csv")
        CsvGenerator.generateCsv(export, csvFile)
        val csvText = csvFile.readText(Charsets.UTF_8)
        assertTrue(csvText.startsWith("\uFEFFMessage #,Timestamp,Date,Time,Day of Week,Sender,Type,Content"))
        assertTrue(csvText.contains("https://example.com/docs"))
        assertTrue(csvText.contains("IMG-20250104-WA0001.jpg"))
    }

    @Test
    fun timeSeries_computesHourlyDailyWeeklyMonthlyWithGapFilling() {
        val sample = """
            01/01/2025, 10:00 - Alice: Day 1 msg 1
            01/01/2025, 10:15 - Bob: Day 1 msg 2
            03/01/2025, 14:00 - Alice: Day 3 msg 1
            01/02/2025, 09:00 - Bob: Feb msg 1
        """.trimIndent()

        val export = ChatParser.parseChatText(sample)
        val ts = ChatParser.getChatStatistics(export).analytics.timeSeries

        // Daily from 2025-01-01 to 2025-02-01 = 32 calendar days (including 0-msg gap days)
        assertEquals(32, ts.daily.size)
        assertEquals("2025-01-01", ts.daily.first().key)
        assertEquals(2, ts.daily.first().count)
        assertEquals("2025-01-02", ts.daily[1].key)
        assertEquals(0, ts.daily[1].count) // gap day filled with 0
        assertEquals("2025-01-03", ts.daily[2].key)
        assertEquals(1, ts.daily[2].count)
        assertEquals("2025-02-01", ts.daily.last().key)
        assertEquals(1, ts.daily.last().count)

        // Monthly: 2025-01 (3 msgs), 2025-02 (1 msg)
        assertEquals(2, ts.monthly.size)
        assertEquals("2025-01", ts.monthly[0].key)
        assertEquals(3, ts.monthly[0].count)
        assertEquals("2025-02", ts.monthly[1].key)
        assertEquals(1, ts.monthly[1].count)

        // Weekly: Dec 30 2024 Monday week has 3 msgs; Jan 27 2025 Monday week has 1 msg
        assertEquals(5, ts.weekly.size)
        assertEquals(3, ts.weekly.first().count)
        assertEquals(1, ts.weekly.last().count)

        // Hourly: 2025-01-01 10:00 has 2 msgs
        assertTrue(ts.hourly.any { it.key == "2025-01-01 10:00" && it.count == 2 })
    }
}

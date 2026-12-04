package com.erwincoder.whatsappunpacker.processor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.erwincoder.whatsappunpacker.model.ChatExport
import java.io.File
import java.io.FileOutputStream

object PdfGenerator {

    private const val PAGE_WIDTH = 595 // A4 points
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_H = 44f
    private const val MARGIN_TOP = 48f
    private const val MARGIN_BOTTOM = 48f

    fun generatePdf(export: ChatExport, outputFile: File): Boolean {
        return try {
            outputFile.parentFile?.mkdirs()
            val document = PdfDocument()
            val contentWidth = (PAGE_WIDTH - MARGIN_H * 2).toInt()

            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#075E54")
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#555555")
                textSize = 10.5f
            }
            val timestampPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#777777")
                textSize = 8.5f
            }
            val senderPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#075E54")
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1A1A1A")
                textSize = 10.5f
            }
            val transcriptionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#333333")
                textSize = 10f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
            }
            val tagVoicePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1565C0")
                textSize = 10f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val tagImagePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2E7D32")
                textSize = 10f
            }
            val tagVideoPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#6A1B9A")
                textSize = 10f
            }
            val tagOtherPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#EF6C00")
                textSize = 10f
            }
            val linePaint = Paint().apply {
                color = Color.parseColor("#CCCCCC")
                strokeWidth = 1f
            }
            val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#999999")
                textSize = 8.5f
            }

            var pageNumber = 1
            var page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            var canvas: Canvas = page.canvas
            var y = MARGIN_TOP

            fun finishPageAndStartNew() {
                // Draw page number footer
                val pageLabel = "Page $pageNumber"
                val labelWidth = footerPaint.measureText(pageLabel)
                canvas.drawText(pageLabel, (PAGE_WIDTH - labelWidth) / 2f, PAGE_HEIGHT - 22f, footerPaint)
                document.finishPage(page)
                pageNumber++
                page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
                canvas = page.canvas
                y = MARGIN_TOP
            }

            fun makeLayout(text: String, paint: TextPaint, width: Int, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): StaticLayout {
                return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
                    .setAlignment(align)
                    .setLineSpacing(2f, 1.15f)
                    .setIncludePad(false)
                    .build()
            }

            fun drawLayout(layout: StaticLayout, x: Float) {
                if (y + layout.height > PAGE_HEIGHT - MARGIN_BOTTOM) {
                    finishPageAndStartNew()
                }
                canvas.save()
                canvas.translate(x, y)
                layout.draw(canvas)
                canvas.restore()
                y += layout.height
            }

            // Header
            drawLayout(makeLayout(export.chatName, titlePaint, contentWidth, Layout.Alignment.ALIGN_CENTER), MARGIN_H)
            y += 6f
            val participantsLine = "Participants: ${export.participants.sorted().joinToString(", ")}"
            drawLayout(makeLayout(participantsLine, subtitlePaint, contentWidth, Layout.Alignment.ALIGN_CENTER), MARGIN_H)
            y += 10f
            canvas.drawLine(MARGIN_H, y, PAGE_WIDTH - MARGIN_H, y, linePaint)
            y += 14f

            // Messages
            for (msg in export.messages) {
                val tsLayout = makeLayout(msg.timestamp, timestampPaint, contentWidth)
                // Ensure at least timestamp + 1 line fit together
                if (y + tsLayout.height + 24f > PAGE_HEIGHT - MARGIN_BOTTOM) {
                    finishPageAndStartNew()
                }
                drawLayout(tsLayout, MARGIN_H)
                y += 2f

                if (msg.isAttachment) {
                    when (msg.attachmentType) {
                        "voice" -> {
                            drawLayout(makeLayout("${msg.sender} (voice message)", tagVoicePaint, contentWidth), MARGIN_H)
                            val tr = msg.transcription
                            if (!tr.isNullOrBlank()) {
                                y += 2f
                                drawLayout(makeLayout("\"$tr\"", transcriptionPaint, contentWidth - 16), MARGIN_H + 16f)
                            } else {
                                drawLayout(makeLayout("[Voice: ${msg.attachmentName ?: "audio"}]", bodyPaint, contentWidth - 16), MARGIN_H + 16f)
                            }
                        }
                        "video" -> {
                            drawLayout(makeLayout("${msg.sender}: [Video: ${msg.attachmentName ?: "video"}]", tagVideoPaint, contentWidth), MARGIN_H)
                            val tr = msg.transcription
                            if (!tr.isNullOrBlank()) {
                                y += 2f
                                drawLayout(makeLayout("\"$tr\"", transcriptionPaint, contentWidth - 16), MARGIN_H + 16f)
                            }
                        }
                        "image" -> {
                            drawLayout(makeLayout("${msg.sender}: [Image: ${msg.attachmentName ?: "image"}]", tagImagePaint, contentWidth), MARGIN_H)
                        }
                        else -> {
                            drawLayout(makeLayout("${msg.sender}: [Attachment: ${msg.attachmentName ?: "file"}]", tagOtherPaint, contentWidth), MARGIN_H)
                        }
                    }
                } else {
                    drawLayout(makeLayout("${msg.sender}:", senderPaint, contentWidth), MARGIN_H)
                    y += 1f
                    drawLayout(makeLayout(msg.content, bodyPaint, contentWidth), MARGIN_H)
                }

                y += 10f
            }

            // Final page footer
            val pageLabel = "Page $pageNumber"
            val labelWidth = footerPaint.measureText(pageLabel)
            canvas.drawText(pageLabel, (PAGE_WIDTH - labelWidth) / 2f, PAGE_HEIGHT - 22f, footerPaint)
            document.finishPage(page)

            FileOutputStream(outputFile).use { out ->
                document.writeTo(out)
            }
            document.close()
            outputFile.exists() && outputFile.length() > 0
        } catch (_: Exception) {
            false
        }
    }
}

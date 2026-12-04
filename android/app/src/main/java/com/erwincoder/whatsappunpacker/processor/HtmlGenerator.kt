package com.erwincoder.whatsappunpacker.processor

import com.erwincoder.whatsappunpacker.model.ChatExport
import java.io.File
import java.net.URLEncoder

object HtmlGenerator {

    private val BUBBLE_COLORS = listOf(
        "#DCF8C6", "#E3F2FD", "#FFF3E0", "#F3E5F5", "#E8F5E9", "#FFEBEE"
    )

    fun escapeHtml(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun encodePathSegments(path: String): String {
        return path.split("/").joinToString("/") { segment ->
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }
    }

    fun generateHtmlChat(export: ChatExport, outputFile: File, mediaRelPath: String = "../extracted") {
        val sortedParticipants = export.participants.sorted()
        val participantColors = mutableMapOf<String, String>()
        sortedParticipants.forEachIndexed { index, p ->
            participantColors[p] = BUBBLE_COLORS[index % BUBBLE_COLORS.size]
        }

        val firstParticipant = sortedParticipants.firstOrNull()
        val messagesHtml = StringBuilder()

        for (msg in export.messages) {
            val color = participantColors[msg.sender] ?: "#FFFFFF"
            val senderClass = if (msg.sender == firstParticipant) "sent" else "received"
            val escapedSender = escapeHtml(msg.sender)
            val escapedTs = escapeHtml(msg.timestamp)

            val contentHtml = if (msg.isAttachment && !msg.attachmentName.isNullOrBlank()) {
                val encodedMedia = "$mediaRelPath/${encodePathSegments(msg.attachmentName)}"
                when (msg.attachmentType) {
                    "voice" -> {
                        val trHtml = if (!msg.transcription.isNullOrBlank()) {
                            """<div class="transcription">"${escapeHtml(msg.transcription!!)}"</div>"""
                        } else ""
                        """
                        <div class="voice-message">
                            <audio controls preload="metadata">
                                <source src="$encodedMedia" type="audio/ogg">
                                Your browser does not support audio.
                            </audio>
                            $trHtml
                        </div>
                        """.trimIndent()
                    }
                    "image" -> {
                        """
                        <div class="image-message">
                            <img src="$encodedMedia" alt="Image" loading="lazy">
                        </div>
                        """.trimIndent()
                    }
                    "video" -> {
                        val trHtml = if (!msg.transcription.isNullOrBlank()) {
                            """<div class="transcription">"${escapeHtml(msg.transcription!!)}"</div>"""
                        } else ""
                        """
                        <div class="video-message">
                            <video controls preload="metadata">
                                <source src="$encodedMedia" type="video/mp4">
                                Your browser does not support video.
                            </video>
                            $trHtml
                        </div>
                        """.trimIndent()
                    }
                    else -> {
                        """<div class="attachment">[Attachment: ${escapeHtml(msg.attachmentName)}]</div>"""
                    }
                }
            } else {
                """<div class="text">${escapeHtml(msg.content)}</div>"""
            }

            messagesHtml.append(
                """
                <div class="message $senderClass" style="background-color: $color;">
                    <div class="sender">$escapedSender</div>
                    $contentHtml
                    <div class="timestamp">$escapedTs</div>
                </div>
                """.trimIndent()
            ).append("\n")
        }

        val escapedChatName = escapeHtml(export.chatName)
        val escapedParticipants = escapeHtml(sortedParticipants.joinToString(", "))

        val htmlContent = """<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>$escapedChatName</title>
    <style>
        * {
            box-sizing: border-box;
            margin: 0;
            padding: 0;
        }
        body {
            font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif;
            background-color: #E5DDD5;
            background-image: url("data:image/svg+xml,%3Csvg width='60' height='60' viewBox='0 0 60 60' xmlns='http://www.w3.org/2000/svg'%3E%3Cg fill='none' fill-rule='evenodd'%3E%3Cg fill='%23d4cdc4' fill-opacity='0.4'%3E%3Cpath d='M36 34v-4h-2v4h-4v2h4v4h2v-4h4v-2h-4zm0-30V0h-2v4h-4v2h4v4h2V6h4V4h-4zM6 34v-4H4v4H0v2h4v4h2v-4h4v-2H6zM6 4V0H4v4H0v2h4v4h2V6h4V4H6z'/%3E%3C/g%3E%3C/g%3E%3C/svg%3E");
        }
        .container {
            max-width: 800px;
            margin: 0 auto;
            padding: 8px;
        }
        .header {
            background: #075E54;
            color: white;
            padding: 14px 16px;
            border-radius: 10px 10px 0 0;
        }
        .header h1 {
            font-size: 1.15em;
            font-weight: 500;
        }
        .header .participants {
            font-size: 0.82em;
            opacity: 0.9;
            margin-top: 4px;
        }
        .chat-container {
            background: transparent;
            padding: 12px 8px;
            border-radius: 0 0 10px 10px;
            min-height: 300px;
        }
        .message {
            max-width: 82%;
            padding: 8px 12px;
            margin-bottom: 10px;
            border-radius: 8px;
            position: relative;
            box-shadow: 0 1px 1px rgba(0,0,0,0.12);
            clear: both;
        }
        .message.sent {
            margin-left: auto;
            margin-right: 0;
            float: right;
            clear: both;
        }
        .message.received {
            margin-left: 0;
            margin-right: auto;
            float: left;
            clear: both;
        }
        .sender {
            font-weight: 600;
            font-size: 0.85em;
            color: #075E54;
            margin-bottom: 4px;
        }
        .text {
            word-wrap: break-word;
            line-height: 1.4;
            white-space: pre-wrap;
            font-size: 0.95em;
        }
        .timestamp {
            font-size: 0.7em;
            color: #667781;
            text-align: right;
            margin-top: 4px;
        }
        .voice-message audio {
            width: 100%;
            min-width: 220px;
            max-width: 300px;
            height: 40px;
        }
        .transcription {
            font-style: italic;
            color: #444;
            margin-top: 8px;
            padding: 8px;
            background: rgba(255,255,255,0.6);
            border-radius: 4px;
            font-size: 0.88em;
        }
        .image-message img {
            max-width: 100%;
            max-height: 280px;
            border-radius: 8px;
            cursor: pointer;
        }
        .video-message video {
            max-width: 100%;
            max-height: 280px;
            border-radius: 8px;
        }
        .attachment {
            color: #667781;
            font-style: italic;
        }
        .clearfix::after {
            content: "";
            display: table;
            clear: both;
        }
        .modal {
            display: none;
            position: fixed;
            z-index: 1000;
            left: 0;
            top: 0;
            width: 100%;
            height: 100%;
            background-color: rgba(0,0,0,0.92);
        }
        .modal img {
            max-width: 94%;
            max-height: 90%;
            margin: auto;
            display: block;
            position: absolute;
            top: 50%;
            left: 50%;
            transform: translate(-50%, -50%);
        }
        .modal .close {
            position: absolute;
            top: 16px;
            right: 24px;
            color: white;
            font-size: 38px;
            cursor: pointer;
        }
    </style>
</head>
<body>
    <div class="container">
        <div class="header">
            <h1>$escapedChatName</h1>
            <div class="participants">$escapedParticipants</div>
        </div>
        <div class="chat-container clearfix">
            $messagesHtml
        </div>
    </div>

    <div id="imageModal" class="modal" onclick="this.style.display='none'">
        <span class="close">&times;</span>
        <img id="modalImg">
    </div>

    <script>
        document.querySelectorAll('.image-message img').forEach(img => {
            img.onclick = function() {
                const modal = document.getElementById('imageModal');
                const modalImg = document.getElementById('modalImg');
                modal.style.display = 'block';
                modalImg.src = this.src;
            };
        });
    </script>
</body>
</html>
"""
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(htmlContent, Charsets.UTF_8)
    }
}

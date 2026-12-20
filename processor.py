"""
WhatsApp Export Processor

Core processing logic for extracting, transcribing, and reconstructing WhatsApp exports.
This module provides the backend for the web UI.
"""

import copy
import csv
import json
import os
import random
import re
import shutil
import subprocess
import zipfile
from collections import Counter
from dataclasses import dataclass, field
from datetime import date, datetime, time, timedelta
from pathlib import Path

from dotenv import load_dotenv
from openai import OpenAI

load_dotenv()


@dataclass
class Message:
    """Represents a single chat message."""
    timestamp: str
    sender: str
    content: str
    is_attachment: bool = False
    attachment_name: str | None = None
    attachment_type: str | None = None  # 'voice', 'image', 'video', 'other'
    transcription: str | None = None


@dataclass
class ChatExport:
    """Represents a parsed WhatsApp chat export."""
    messages: list[Message] = field(default_factory=list)
    participants: set[str] = field(default_factory=set)
    voice_messages: list[str] = field(default_factory=list)
    images: list[str] = field(default_factory=list)
    videos: list[str] = field(default_factory=list)
    other_files: list[str] = field(default_factory=list)
    transcriptions: dict[str, str] = field(default_factory=dict)
    video_transcriptions: dict[str, str] = field(default_factory=dict)
    extracted_dir: Path | None = None
    chat_name: str = "WhatsApp Chat"


# Alias pools for anonymization
ALIAS_POOLS = {
    'human': ['Alice', 'Bob', 'Carol', 'David', 'Eve', 'Frank',
              'Grace', 'Henry', 'Ivy', 'Jack', 'Kate', 'Leo',
              'Maria', 'Nathan', 'Olivia', 'Paul', 'Quinn', 'Rachel',
              'Sam', 'Tina', 'Uma', 'Victor', 'Wendy', 'Xavier'],
    'generic': [f'Participant {chr(65 + i)}' for i in range(26)],
    'codename': ['Alpha', 'Bravo', 'Charlie', 'Delta', 'Echo',
                 'Foxtrot', 'Golf', 'Hotel', 'India', 'Juliet',
                 'Kilo', 'Lima', 'Mike', 'November', 'Oscar',
                 'Papa', 'Quebec', 'Romeo', 'Sierra', 'Tango']
}


# Regex patterns - support both DD/MM/YYYY and MM/DD/YYYY formats
MESSAGE_PATTERN = re.compile(
    r"^(\d{1,2}/\d{1,2}/\d{2,4}, \d{1,2}:\d{2}(?::\d{2})?(?: [AP]M)?) - ([^:]+): (.+)$"
)
SYSTEM_PATTERN = re.compile(
    r"^(\d{1,2}/\d{1,2}/\d{2,4}, \d{1,2}:\d{2}(?::\d{2})?(?: [AP]M)?) - (.+)$"
)
ATTACHMENT_PATTERN = re.compile(r"^(.+) \(file attached\)$")
CONTINUATION_PATTERN = re.compile(r"^\d{1,2}/\d{1,2}/\d{2,4}, \d{1,2}:\d{2}")


def get_attachment_type(filename: str) -> str:
    """Determine the type of attachment from filename."""
    lower = filename.lower()
    if lower.startswith("ptt-") or lower.endswith(".opus"):
        return "voice"
    elif lower.endswith((".jpg", ".jpeg", ".png", ".gif", ".webp")):
        return "image"
    elif lower.endswith((".mp4", ".mov", ".avi", ".mkv", ".webm")):
        return "video"
    return "other"


def parse_chat_text(text: str) -> ChatExport:
    """Parse WhatsApp chat text and extract messages and participants."""
    export = ChatExport()
    lines = text.strip().split("\n")
    current_message = None

    for line in lines:
        if CONTINUATION_PATTERN.match(line):
            match = MESSAGE_PATTERN.match(line)
            if match:
                if current_message:
                    export.messages.append(current_message)
                    export.participants.add(current_message.sender)

                timestamp, sender, content = match.groups()
                attach_match = ATTACHMENT_PATTERN.match(content)

                if attach_match:
                    filename = attach_match.group(1)
                    att_type = get_attachment_type(filename)
                    current_message = Message(
                        timestamp=timestamp,
                        sender=sender,
                        content=content,
                        is_attachment=True,
                        attachment_name=filename,
                        attachment_type=att_type,
                    )
                else:
                    current_message = Message(
                        timestamp=timestamp,
                        sender=sender,
                        content=content,
                    )
            elif current_message:
                current_message.content += "\n" + line
        elif current_message and line:
            current_message.content += "\n" + line

    if current_message:
        export.messages.append(current_message)
        export.participants.add(current_message.sender)

    return export


def categorize_files(export: ChatExport, filenames: list[str]) -> None:
    """Categorize extracted files by type."""
    for filename in filenames:
        lower = filename.lower()
        if lower.endswith(".txt"):
            continue
        elif lower.startswith("ptt-") or lower.endswith(".opus"):
            export.voice_messages.append(filename)
        elif lower.endswith((".jpg", ".jpeg", ".png", ".gif", ".webp")):
            export.images.append(filename)
        elif lower.endswith((".mp4", ".mov", ".avi", ".mkv", ".webm")):
            export.videos.append(filename)
        else:
            export.other_files.append(filename)


def convert_opus_to_ogg(opus_path: Path) -> Path | None:
    """Convert opus file to ogg format for Whisper API compatibility."""
    ogg_path = opus_path.with_suffix(".ogg")
    try:
        result = subprocess.run(
            ["ffmpeg", "-y", "-i", str(opus_path), "-c:a", "libopus", str(ogg_path)],
            capture_output=True,
            text=True
        )
        if result.returncode == 0 and ogg_path.exists():
            return ogg_path
        return None
    except FileNotFoundError:
        return None


def extract_audio_from_video(video_path: Path) -> Path | None:
    """Extract audio from video file for transcription."""
    audio_path = video_path.with_suffix(".audio.ogg")
    try:
        result = subprocess.run(
            ["ffmpeg", "-y", "-i", str(video_path), "-vn", "-c:a", "libopus", str(audio_path)],
            capture_output=True,
            text=True
        )
        if result.returncode == 0 and audio_path.exists():
            return audio_path
        return None
    except FileNotFoundError:
        return None


def transcribe_audio(audio_path: Path, client: OpenAI) -> str:
    """Transcribe an audio file using OpenAI Whisper API."""
    try:
        with open(audio_path, "rb") as audio_file:
            transcription = client.audio.transcriptions.create(
                model="whisper-1",
                file=audio_file,
                response_format="text"
            )
        return transcription.strip()
    except Exception as e:
        return f"[Transcription failed: {e}]"


def transcribe_voice_message(audio_path: Path, client: OpenAI) -> str:
    """Transcribe a voice message using OpenAI Whisper API."""
    file_to_transcribe = audio_path
    converted = False

    if audio_path.suffix.lower() == ".opus":
        converted_path = convert_opus_to_ogg(audio_path)
        if converted_path:
            file_to_transcribe = converted_path
            converted = True
        else:
            return "[Transcription failed: Could not convert opus file. Ensure ffmpeg is installed.]"

    try:
        result = transcribe_audio(file_to_transcribe, client)
        return result
    finally:
        if converted and file_to_transcribe.exists():
            file_to_transcribe.unlink()


def transcribe_video(video_path: Path, client: OpenAI) -> str:
    """Extract audio from video and transcribe it."""
    audio_path = extract_audio_from_video(video_path)
    if not audio_path:
        return "[Transcription failed: Could not extract audio from video. Ensure ffmpeg is installed.]"

    try:
        result = transcribe_audio(audio_path, client)
        return result
    finally:
        if audio_path.exists():
            audio_path.unlink()


def transcribe_all_voice_messages(export: ChatExport, client: OpenAI, progress_callback=None) -> None:
    """Transcribe all voice messages in the export."""
    if not export.extracted_dir:
        return

    total = len(export.voice_messages)

    for i, voice_file in enumerate(export.voice_messages, 1):
        audio_path = export.extracted_dir / voice_file
        if audio_path.exists():
            if progress_callback:
                progress_callback(f"Transcribing voice message {i}/{total}: {voice_file}")

            transcription = transcribe_voice_message(audio_path, client)
            export.transcriptions[voice_file] = transcription

            for msg in export.messages:
                if msg.attachment_name == voice_file:
                    msg.transcription = transcription


def transcribe_all_videos(export: ChatExport, client: OpenAI, progress_callback=None) -> None:
    """Transcribe all videos in the export."""
    if not export.extracted_dir:
        return

    total = len(export.videos)

    for i, video_file in enumerate(export.videos, 1):
        video_path = export.extracted_dir / video_file
        if video_path.exists():
            if progress_callback:
                progress_callback(f"Transcribing video {i}/{total}: {video_file}")

            transcription = transcribe_video(video_path, client)
            export.video_transcriptions[video_file] = transcription

            for msg in export.messages:
                if msg.attachment_name == video_file:
                    msg.transcription = transcription


def generate_random_alias(style: str, used: set[str]) -> str:
    """Generate a random alias from the specified style pool."""
    pool = ALIAS_POOLS.get(style, ALIAS_POOLS['human'])
    available = [name for name in pool if name not in used]

    if available:
        return random.choice(available)

    # If pool exhausted, generate numbered alias
    base = pool[0] if pool else 'User'
    counter = 1
    while f"{base}{counter}" in used:
        counter += 1
    return f"{base}{counter}"


def apply_anonymization(export: ChatExport, mapping: dict[str, str]) -> None:
    """Apply anonymization mapping to all messages."""
    # Update participants set
    new_participants = set()
    for p in export.participants:
        new_participants.add(mapping.get(p, p))
    export.participants = new_participants

    # Update messages
    for msg in export.messages:
        if msg.sender in mapping:
            msg.sender = mapping[msg.sender]


def extract_whatsapp_export(zip_path: Path, output_dir: Path | None = None) -> ChatExport:
    """Extract and process a WhatsApp export ZIP file."""
    if not zip_path.exists():
        raise FileNotFoundError(f"ZIP file not found: {zip_path}")

    if output_dir is None:
        output_dir = zip_path.parent / zip_path.stem

    output_dir.mkdir(parents=True, exist_ok=True)

    chat_text = None
    extracted_files = []

    with zipfile.ZipFile(zip_path, "r") as zf:
        for member in zf.namelist():
            zf.extract(member, output_dir)
            extracted_files.append(member)
            if member.lower().endswith(".txt"):
                with zf.open(member) as f:
                    chat_text = f.read().decode("utf-8")

    if chat_text is None:
        raise ValueError("No chat text file found in ZIP")

    export = parse_chat_text(chat_text)
    export.extracted_dir = output_dir
    export.chat_name = zip_path.stem
    categorize_files(export, extracted_files)

    return export


_URL_RE = re.compile(r"https?://\S+", re.IGNORECASE)
_WORD_RE = re.compile(r"[A-Za-z0-9'\u00C0-\u024F\u0400-\u04FF\u0600-\u06FF\u4E00-\u9FFF]{3,}")
_STOP_WORDS = {
    "the", "and", "for", "that", "this", "with", "you", "your", "are", "was", "were",
    "have", "has", "had", "from", "not", "but", "what", "when", "where", "which", "who",
    "why", "how", "all", "can", "just", "will", "would", "could", "should", "been",
    "being", "into", "out", "about", "there", "their", "they", "them", "then", "than",
    "she", "him", "her", "his", "its", "our", "yes", "yeah", "yep", "nah", "nope",
    "okay", "ok", "lol", "haha", "http", "https", "www", "com", "org", "net",
    "message", "deleted", "media", "omitted", "null", "also", "more", "some", "very",
    "like", "one", "two", "get", "got", "see", "now", "here", "too", "did", "does",
}


def _is_emoji_cp(cp: int) -> bool:
    return (
        0x1F300 <= cp <= 0x1FAFF
        or 0x2600 <= cp <= 0x27BF
        or 0x1F1E6 <= cp <= 0x1F1FF
        or 0x231A <= cp <= 0x23FA
    )


def _extract_emojis(text: str) -> list[str]:
    emojis: list[str] = []
    i = 0
    n = len(text)
    while i < n:
        cp = ord(text[i])
        if _is_emoji_cp(cp):
            seq = [text[i]]
            j = i + 1
            while j < n:
                ncp = ord(text[j])
                if ncp in (0xFE0F, 0xFE0E) or 0x1F3FB <= ncp <= 0x1F3FF:
                    seq.append(text[j])
                    j += 1
                elif ncp == 0x200D and j + 1 < n:
                    seq.append(text[j])
                    seq.append(text[j + 1])
                    j += 2
                else:
                    break
            emojis.append("".join(seq))
            i = j
        else:
            i += 1
    return emojis


def _extract_words(text: str) -> list[str]:
    cleaned = _URL_RE.sub(" ", text)
    words = []
    for match in _WORD_RE.findall(cleaned.lower()):
        w = match.strip("'")
        if len(w) >= 3 and w not in _STOP_WORDS and not w.isdigit():
            words.append(w)
    return words


def compute_chat_analytics(export: ChatExport) -> dict:
    """Compute deep activity timeline, word/emoji, media, and link analytics."""
    total_messages = len(export.messages)
    order = detect_date_order([m.timestamp for m in export.messages])

    dow_counts = [0] * 7
    hour_counts = [0] * 24
    date_counts: dict[date, int] = {}
    hour_bucket_counts: dict[datetime, int] = {}
    global_words: Counter[str] = Counter()
    global_emojis: Counter[str] = Counter()
    total_words = 0
    total_links = 0

    per_person: dict[str, dict] = {}
    for p in sorted(export.participants):
        per_person[p] = {
            "total_msgs": 0,
            "text_msgs": 0,
            "words": 0,
            "chars": 0,
            "voice": 0,
            "images": 0,
            "videos": 0,
            "other": 0,
            "links": 0,
            "word_freq": Counter(),
            "emoji_freq": Counter(),
        }

    for msg in export.messages:
        acc = per_person.setdefault(
            msg.sender,
            {
                "total_msgs": 0,
                "text_msgs": 0,
                "words": 0,
                "chars": 0,
                "voice": 0,
                "images": 0,
                "videos": 0,
                "other": 0,
                "links": 0,
                "word_freq": Counter(),
                "emoji_freq": Counter(),
            },
        )
        acc["total_msgs"] += 1

        dt = parse_whatsapp_timestamp(msg.timestamp, order)
        if dt is not None:
            dow_counts[dt.weekday()] += 1
            hour_counts[dt.hour] += 1
            d = dt.date()
            date_counts[d] = date_counts.get(d, 0) + 1
            hb = dt.replace(minute=0, second=0, microsecond=0)
            hour_bucket_counts[hb] = hour_bucket_counts.get(hb, 0) + 1

        if msg.is_attachment:
            if msg.attachment_type == "voice":
                acc["voice"] += 1
            elif msg.attachment_type == "image":
                acc["images"] += 1
            elif msg.attachment_type == "video":
                acc["videos"] += 1
            else:
                acc["other"] += 1
        else:
            acc["text_msgs"] += 1
            wc = len(msg.content.split())
            acc["words"] += wc
            acc["chars"] += len(msg.content)
            total_words += wc

            urls = _URL_RE.findall(msg.content)
            acc["links"] += len(urls)
            total_links += len(urls)

            for w in _extract_words(msg.content):
                acc["word_freq"][w] += 1
                global_words[w] += 1
            for e in _extract_emojis(msg.content):
                acc["emoji_freq"][e] += 1
                global_emojis[e] += 1

    participant_stats = []
    for name, acc in per_person.items():
        cnt = acc["total_msgs"]
        text_cnt = acc["text_msgs"]
        pct = round((cnt * 100.0) / total_messages, 2) if total_messages > 0 else 0.0
        avg_words = round(acc["words"] / text_cnt, 1) if text_cnt > 0 else 0.0
        avg_chars = round(acc["chars"] / text_cnt, 1) if text_cnt > 0 else 0.0
        participant_stats.append({
            "name": name,
            "message_count": cnt,
            "percentage": pct,
            "voice_count": acc["voice"],
            "image_count": acc["images"],
            "video_count": acc["videos"],
            "other_count": acc["other"],
            "links_count": acc["links"],
            "word_count": acc["words"],
            "text_message_count": text_cnt,
            "avg_words_per_message": avg_words,
            "avg_chars_per_message": avg_chars,
            "top_words": [{"word": w, "count": c} for w, c in acc["word_freq"].most_common(5)],
            "top_emojis": [{"emoji": e, "count": c} for e, c in acc["emoji_freq"].most_common(5)],
        })
    participant_stats.sort(key=lambda x: x["message_count"], reverse=True)

    dow_labels = [
        ("Monday", "Mon"),
        ("Tuesday", "Tue"),
        ("Wednesday", "Wed"),
        ("Thursday", "Thu"),
        ("Friday", "Fri"),
        ("Saturday", "Sat"),
        ("Sunday", "Sun"),
    ]
    total_dated = sum(dow_counts)
    days_of_week = []
    for idx, (full_name, short_name) in enumerate(dow_labels):
        c = dow_counts[idx]
        pct = round((c * 100.0) / total_dated, 1) if total_dated > 0 else 0.0
        days_of_week.append({
            "day_name": full_name,
            "short_name": short_name,
            "count": c,
            "percentage": pct,
        })

    busiest_day_item = max(days_of_week, key=lambda x: x["count"], default=None)
    if busiest_day_item and busiest_day_item["count"] == 0:
        busiest_day_item = None

    hours_of_day = []
    for h in range(24):
        c = hour_counts[h]
        pct = round((c * 100.0) / total_dated, 1) if total_dated > 0 else 0.0
        hours_of_day.append({
            "hour": h,
            "label": f"{h:02d}:00",
            "count": c,
            "percentage": pct,
        })

    busiest_hour_item = max(hours_of_day, key=lambda x: x["count"], default=None)
    if busiest_hour_item and busiest_hour_item["count"] == 0:
        busiest_hour_item = None

    busiest_date_pair = max(date_counts.items(), key=lambda x: x[1], default=None)

    activity_timeline = {
        "days_of_week": days_of_week,
        "hours_of_day": hours_of_day,
        "busiest_day": busiest_day_item["day_name"] if busiest_day_item else None,
        "busiest_day_count": busiest_day_item["count"] if busiest_day_item else 0,
        "busiest_hour_label": (
            f"{busiest_hour_item['hour']:02d}:00 - {busiest_hour_item['hour']:02d}:59"
            if busiest_hour_item
            else None
        ),
        "busiest_hour_count": busiest_hour_item["count"] if busiest_hour_item else 0,
        "active_days_count": len(date_counts),
        "busiest_date": busiest_date_pair[0].isoformat() if busiest_date_pair else None,
        "busiest_date_count": busiest_date_pair[1] if busiest_date_pair else 0,
    }

    time_series = _build_time_series(date_counts, hour_bucket_counts)

    return {
        "total_messages": total_messages,
        "total_words": total_words,
        "total_links": total_links,
        "participant_stats": participant_stats,
        "activity_timeline": activity_timeline,
        "time_series": time_series,
        "top_words": [{"word": w, "count": c} for w, c in global_words.most_common(10)],
        "top_emojis": [{"emoji": e, "count": c} for e, c in global_emojis.most_common(10)],
    }


def _build_time_series(
    date_counts: dict[date, int],
    hour_bucket_counts: dict[datetime, int],
) -> dict:
    """Build hourly, daily, weekly, and monthly message rate series."""
    if not date_counts:
        return {"hourly": [], "daily": [], "weekly": [], "monthly": []}

    sorted_dates = sorted(date_counts.keys())
    min_d, max_d = sorted_dates[0], sorted_dates[-1]

    # 1. Daily (fill gap days up to 730 days)
    daily = []
    if (max_d - min_d).days <= 730:
        cur = min_d
        while cur <= max_d:
            ds = cur.isoformat()
            daily.append({"key": ds, "label": ds, "count": date_counts.get(cur, 0)})
            cur += timedelta(days=1)
    else:
        for d in sorted_dates:
            ds = d.isoformat()
            daily.append({"key": ds, "label": ds, "count": date_counts[d]})

    # 2. Weekly (Monday-aligned, fill gap weeks up to 260 weeks)
    week_counts: dict[date, int] = {}
    for d, cnt in date_counts.items():
        wk = d - timedelta(days=d.weekday())
        week_counts[wk] = week_counts.get(wk, 0) + cnt
    sorted_weeks = sorted(week_counts.keys())
    weekly = []
    if sorted_weeks:
        min_w, max_w = sorted_weeks[0], sorted_weeks[-1]
        if ((max_w - min_w).days // 7) <= 260:
            cur = min_w
            while cur <= max_w:
                ws = cur.isoformat()
                weekly.append({"key": ws, "label": ws, "count": week_counts.get(cur, 0)})
                cur += timedelta(days=7)
        else:
            for w in sorted_weeks:
                ws = w.isoformat()
                weekly.append({"key": ws, "label": ws, "count": week_counts[w]})

    # 3. Monthly (fill gap months up to 240 months)
    month_counts: dict[tuple[int, int], int] = {}
    for d, cnt in date_counts.items():
        ym = (d.year, d.month)
        month_counts[ym] = month_counts.get(ym, 0) + cnt
    sorted_months = sorted(month_counts.keys())
    monthly = []
    if sorted_months:
        min_y, min_m = sorted_months[0]
        max_y, max_m = sorted_months[-1]
        span_months = (max_y - min_y) * 12 + (max_m - min_m)
        if span_months <= 240:
            cy, cm = min_y, min_m
            while (cy, cm) <= (max_y, max_m):
                ms = f"{cy:04d}-{cm:02d}"
                monthly.append({"key": ms, "label": ms, "count": month_counts.get((cy, cm), 0)})
                cm += 1
                if cm > 12:
                    cm = 1
                    cy += 1
        else:
            for cy, cm in sorted_months:
                ms = f"{cy:04d}-{cm:02d}"
                monthly.append({"key": ms, "label": ms, "count": month_counts[(cy, cm)]})

    # 4. Hourly (fill gap hours if <= 336 hours / 14 days, else active hours)
    hourly = []
    if hour_bucket_counts:
        sorted_hours = sorted(hour_bucket_counts.keys())
        min_h, max_h = sorted_hours[0], sorted_hours[-1]
        if int((max_h - min_h).total_seconds() // 3600) <= 336:
            cur = min_h
            while cur <= max_h:
                hourly.append({
                    "key": cur.strftime("%Y-%m-%d %H:00"),
                    "label": cur.strftime("%m-%d %H:00"),
                    "count": hour_bucket_counts.get(cur, 0),
                })
                cur += timedelta(hours=1)
        else:
            for h in sorted_hours:
                hourly.append({
                    "key": h.strftime("%Y-%m-%d %H:00"),
                    "label": h.strftime("%m-%d %H:00"),
                    "count": hour_bucket_counts[h],
                })

    return {
        "hourly": hourly,
        "daily": daily,
        "weekly": weekly,
        "monthly": monthly,
    }


def get_chat_statistics(export: ChatExport) -> dict:
    """Calculate statistics about the chat export."""
    analytics = compute_chat_analytics(export)
    stats = {
        "total_messages": analytics["total_messages"],
        "total_words": analytics["total_words"],
        "total_links": analytics["total_links"],
        "participants": sorted(list(export.participants)),
        "participant_count": len(export.participants),
        "voice_messages": len(export.voice_messages),
        "images": len(export.images),
        "videos": len(export.videos),
        "other_files": len(export.other_files),
        "first_message": None,
        "last_message": None,
        "message_counts": {},
        "message_percentages": {},
        "participant_stats": analytics["participant_stats"],
        "activity_timeline": analytics["activity_timeline"],
        "time_series": analytics["time_series"],
        "top_words": analytics["top_words"],
        "top_emojis": analytics["top_emojis"],
    }

    if export.messages:
        stats["first_message"] = export.messages[0].timestamp
        stats["last_message"] = export.messages[-1].timestamp

    for entry in analytics["participant_stats"]:
        stats["message_counts"][entry["name"]] = entry["message_count"]
        stats["message_percentages"][entry["name"]] = entry["percentage"]

    return stats


_TS_PARTS_RE = re.compile(
    r"^(\d{1,4})([./-])(\d{1,2})\2(\d{1,4}),\s*(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\s*([APap][Mm]))?$"
)


def detect_date_order(timestamps: list[str]) -> str:
    """Detect whether chat timestamps use DMY, MDY, or YMD."""
    pairs = []
    for ts in timestamps:
        m = _TS_PARTS_RE.match(ts.strip())
        if not m:
            continue
        p1 = int(m.group(1))
        sep = m.group(2)
        p2 = int(m.group(3))
        if sep == "-" and len(m.group(1)) == 4:
            return "YMD"
        if p1 > 31:
            return "YMD"
        if p1 > 12:
            return "DMY"
        if p2 > 12:
            return "MDY"
        pairs.append((p1, p2))

    p1_changes = sum(1 for i in range(1, len(pairs)) if pairs[i][0] != pairs[i - 1][0])
    p2_changes = sum(1 for i in range(1, len(pairs)) if pairs[i][1] != pairs[i - 1][1])
    return "MDY" if p2_changes > p1_changes else "DMY"


def parse_whatsapp_timestamp(timestamp: str, order: str = "DMY") -> datetime | None:
    """Parse a WhatsApp message timestamp string into a datetime object."""
    m = _TS_PARTS_RE.match(timestamp.strip())
    if not m:
        return None
    p1 = int(m.group(1))
    p2 = int(m.group(3))
    p3 = int(m.group(4))
    hour = int(m.group(5))
    minute = int(m.group(6))
    second = int(m.group(7)) if m.group(7) else 0
    ampm = (m.group(8) or "").upper()

    if ampm == "PM" and hour < 12:
        hour += 12
    elif ampm == "AM" and hour == 12:
        hour = 0

    if order == "YMD":
        year, month, day = p1, p2, p3
    elif order == "MDY":
        year, month, day = p3, p1, p2
    else:
        year, month, day = p3, p2, p1

    if year < 100:
        year += 2000

    try:
        return datetime(year, month, day, hour, minute, second)
    except ValueError:
        return None


def get_available_days(export: ChatExport) -> list[dict]:
    """Return sorted list of unique days present in the export with message counts."""
    order = detect_date_order([m.timestamp for m in export.messages])
    counts: dict[date, int] = {}
    for msg in export.messages:
        dt = parse_whatsapp_timestamp(msg.timestamp, order)
        if dt is None:
            continue
        d = dt.date()
        counts[d] = counts.get(d, 0) + 1

    return [
        {
            "day_number": idx + 1,
            "date": d.isoformat(),
            "message_count": counts[d],
        }
        for idx, d in enumerate(sorted(counts.keys()))
    ]


def filter_export_by_date(export: ChatExport, date_filter: dict | None) -> ChatExport:
    """Return a filtered copy of ChatExport matching the date/time filter configuration."""
    if not date_filter or date_filter.get("mode", "all") == "all":
        return copy.deepcopy(export)

    mode = date_filter.get("mode", "all")
    order = detect_date_order([m.timestamp for m in export.messages])

    start_dt = None
    end_dt = None
    selected_dates: set[date] = set()

    if mode == "range":
        s_date_str = date_filter.get("start_date")
        e_date_str = date_filter.get("end_date")
        s_time_str = date_filter.get("start_time") or "00:00"
        e_time_str = date_filter.get("end_time") or "23:59"
        if s_date_str:
            s_time_parts = [int(x) for x in s_time_str.split(":")]
            start_dt = datetime.combine(
                date.fromisoformat(s_date_str),
                time(s_time_parts[0], s_time_parts[1], 0),
            )
        if e_date_str:
            e_time_parts = [int(x) for x in e_time_str.split(":")]
            end_dt = datetime.combine(
                date.fromisoformat(e_date_str),
                time(e_time_parts[0], e_time_parts[1], 59),
            )
    elif mode == "specific_days":
        for d_str in date_filter.get("selected_dates", []):
            try:
                selected_dates.add(date.fromisoformat(d_str))
            except ValueError:
                pass

    filtered_messages: list[Message] = []
    for msg in export.messages:
        dt = parse_whatsapp_timestamp(msg.timestamp, order)
        if dt is None:
            continue
        if mode == "range":
            if start_dt and dt < start_dt:
                continue
            if end_dt and dt > end_dt:
                continue
        elif mode == "specific_days":
            if dt.date() not in selected_dates:
                continue
        filtered_messages.append(copy.copy(msg))

    referenced = {m.attachment_name for m in filtered_messages if m.attachment_name}
    filtered_participants = {m.sender for m in filtered_messages}

    return ChatExport(
        messages=filtered_messages,
        participants=filtered_participants,
        voice_messages=[f for f in export.voice_messages if f in referenced],
        images=[f for f in export.images if f in referenced],
        videos=[f for f in export.videos if f in referenced],
        other_files=[f for f in export.other_files if f in referenced],
        extracted_dir=export.extracted_dir,
        chat_name=export.chat_name,
    )


def generate_participants_json(export: ChatExport, output_path: Path) -> None:
    """Generate participants.json analysis file."""
    stats = get_chat_statistics(export)
    participants_data = {
        "participants": stats["participants"],
        "message_counts": stats["message_counts"],
        "message_percentages": stats["message_percentages"],
        "voice_message_counts": {},
        "participant_stats": stats["participant_stats"],
        "total_messages": stats["total_messages"],
        "total_words": stats["total_words"],
        "total_links": stats["total_links"],
        "top_words": stats["top_words"],
        "top_emojis": stats["top_emojis"],
        "activity_timeline": stats["activity_timeline"],
        "time_series": stats["time_series"],
        "date_range": {
            "first": stats["first_message"],
            "last": stats["last_message"],
        },
        "media_counts": {
            "voice": stats["voice_messages"],
            "images": stats["images"],
            "videos": stats["videos"],
            "other": stats["other_files"],
        },
    }

    for entry in stats["participant_stats"]:
        participants_data["voice_message_counts"][entry["name"]] = entry["voice_count"]

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with open(output_path, "w", encoding="utf-8") as f:
        json.dump(participants_data, f, indent=2, ensure_ascii=False)


def generate_messages_csv(export: ChatExport, output_path: Path) -> None:
    """Generate Excel-compatible UTF-8 BOM CSV export of all messages."""
    order = detect_date_order([m.timestamp for m in export.messages])
    output_path.parent.mkdir(parents=True, exist_ok=True)

    with open(output_path, "w", encoding="utf-8-sig", newline="") as f:
        writer = csv.writer(f)
        writer.writerow([
            "Message #",
            "Timestamp",
            "Date",
            "Time",
            "Day of Week",
            "Sender",
            "Type",
            "Content",
            "Attachment",
            "Link Count",
            "Word Count",
            "Transcription",
        ])

        for idx, msg in enumerate(export.messages, start=1):
            dt = parse_whatsapp_timestamp(msg.timestamp, order)
            date_str = dt.date().isoformat() if dt else ""
            time_str = dt.time().strftime("%H:%M:%S") if dt else ""
            dow_str = dt.strftime("%A") if dt else ""

            msg_type = (msg.attachment_type or "other") if msg.is_attachment else "text"
            content_text = "" if msg.is_attachment else msg.content
            attachment_name = msg.attachment_name or ""
            link_count = 0 if msg.is_attachment else len(_URL_RE.findall(msg.content))
            word_count = 0 if msg.is_attachment else len(msg.content.split())
            transcription = msg.transcription or ""

            writer.writerow([
                idx,
                msg.timestamp,
                date_str,
                time_str,
                dow_str,
                msg.sender,
                msg_type,
                content_text,
                attachment_name,
                link_count,
                word_count,
                transcription,
            ])


def generate_audio_index(export: ChatExport, output_path: Path) -> None:
    """Generate audio-index.json with metadata for all audio files."""
    audio_entries = []

    for msg in export.messages:
        if msg.attachment_type == "voice" and msg.attachment_name:
            entry = {
                "filename": msg.attachment_name,
                "sender": msg.sender,
                "timestamp": msg.timestamp,
                "transcription": msg.transcription,
                "type": "voice",
            }
            audio_entries.append(entry)
        elif msg.attachment_type == "video" and msg.attachment_name:
            # Include videos with audio transcriptions
            entry = {
                "filename": msg.attachment_name,
                "sender": msg.sender,
                "timestamp": msg.timestamp,
                "transcription": msg.transcription,
                "type": "video",
            }
            audio_entries.append(entry)

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with open(output_path, "w", encoding="utf-8") as f:
        json.dump(audio_entries, f, indent=2, ensure_ascii=False)


def generate_transcriptions_json(export: ChatExport, output_path: Path) -> None:
    """Generate transcriptions.json with all transcriptions and metadata."""
    transcriptions = []

    for msg in export.messages:
        if msg.transcription:
            entry = {
                "filename": msg.attachment_name,
                "sender": msg.sender,
                "timestamp": msg.timestamp,
                "transcription": msg.transcription,
                "type": msg.attachment_type,
            }
            transcriptions.append(entry)

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with open(output_path, "w", encoding="utf-8") as f:
        json.dump(transcriptions, f, indent=2, ensure_ascii=False)


def generate_constructed_chat(export: ChatExport, output_path: Path) -> None:
    """Generate constructed chat with transcriptions inline."""
    lines = []
    lines.append(f"# {export.chat_name}")
    lines.append(f"# Participants: {', '.join(sorted(export.participants))}")
    lines.append("")

    for msg in export.messages:
        if msg.is_attachment:
            if msg.attachment_type == "voice" and msg.transcription:
                lines.append(f"[{msg.timestamp}] {msg.sender} (voice message):")
                lines.append(f'  "{msg.transcription}"')
            elif msg.attachment_type == "video":
                if msg.transcription:
                    lines.append(f"[{msg.timestamp}] {msg.sender} (video):")
                    lines.append(f'  "{msg.transcription}"')
                else:
                    lines.append(f"[{msg.timestamp}] {msg.sender}: [Video: {msg.attachment_name}]")
            elif msg.attachment_type == "image":
                lines.append(f"[{msg.timestamp}] {msg.sender}: [Image: {msg.attachment_name}]")
            else:
                lines.append(f"[{msg.timestamp}] {msg.sender}: [Attachment: {msg.attachment_name}]")
        else:
            lines.append(f"[{msg.timestamp}] {msg.sender}: {msg.content}")

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with open(output_path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))


def generate_typst_file(export: ChatExport, output_path: Path) -> None:
    """Generate Typst source file for PDF generation."""
    lines = [
        '#set page(margin: 2cm)',
        '#set text(font: "Liberation Sans", size: 11pt)',
        '',
        f'#align(center)[#text(size: 18pt, weight: "bold")[{export.chat_name}]]',
        '',
        f'#align(center)[Participants: {", ".join(sorted(export.participants))}]',
        '',
        '#line(length: 100%)',
        '',
    ]

    for msg in export.messages:
        def escape(s):
            return s.replace("\\", "\\\\").replace("#", "\\#").replace("$", "\\$").replace("@", "\\@")

        sender = escape(msg.sender)
        timestamp = escape(msg.timestamp)

        if msg.is_attachment:
            if msg.attachment_type == "voice" and msg.transcription:
                transcription = escape(msg.transcription)
                lines.append(f'#text(size: 9pt, fill: gray)[{timestamp}]')
                lines.append(f'#text(weight: "bold")[{sender}] #text(fill: blue)[(voice message)]')
                lines.append(f'#block(inset: (left: 1em))[_{transcription}_]')
                lines.append('')
            elif msg.attachment_type == "video":
                lines.append(f'#text(size: 9pt, fill: gray)[{timestamp}]')
                lines.append(f'#text(weight: "bold")[{sender}]: #text(fill: purple)[\\[Video\\]]')
                if msg.transcription:
                    transcription = escape(msg.transcription)
                    lines.append(f'#block(inset: (left: 1em))[_{transcription}_]')
                lines.append('')
            elif msg.attachment_type == "image":
                lines.append(f'#text(size: 9pt, fill: gray)[{timestamp}]')
                lines.append(f'#text(weight: "bold")[{sender}]: #text(fill: green)[\\[Image\\]]')
                lines.append('')
            else:
                lines.append(f'#text(size: 9pt, fill: gray)[{timestamp}]')
                lines.append(f'#text(weight: "bold")[{sender}]: #text(fill: orange)[\\[Attachment\\]]')
                lines.append('')
        else:
            content = escape(msg.content)
            lines.append(f'#text(size: 9pt, fill: gray)[{timestamp}]')
            lines.append(f'#text(weight: "bold")[{sender}]: {content}')
            lines.append('')

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with open(output_path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))


def generate_pdf(typst_path: Path, pdf_path: Path) -> bool:
    """Compile Typst file to PDF."""
    try:
        result = subprocess.run(
            ["typst", "compile", str(typst_path), str(pdf_path)],
            capture_output=True,
            text=True
        )
        if result.returncode != 0:
            return False
        return True
    except FileNotFoundError:
        return False


def generate_html_chat(export: ChatExport, output_path: Path, media_dir: Path) -> None:
    """Generate interactive HTML chat viewer."""
    colors = ["#DCF8C6", "#E3F2FD", "#FFF3E0", "#F3E5F5", "#E8F5E9", "#FFEBEE"]
    participant_colors = {}
    for i, p in enumerate(sorted(export.participants)):
        participant_colors[p] = colors[i % len(colors)]

    media_rel = os.path.relpath(media_dir, output_path.parent)

    messages_html = []
    for msg in export.messages:
        color = participant_colors.get(msg.sender, "#FFFFFF")
        sender_class = "sent" if msg.sender == sorted(export.participants)[0] else "received"

        if msg.is_attachment:
            if msg.attachment_type == "voice":
                transcription_html = ""
                if msg.transcription:
                    transcription_html = f'<div class="transcription">"{msg.transcription}"</div>'
                content_html = f'''
                    <div class="voice-message">
                        <audio controls>
                            <source src="{media_rel}/{msg.attachment_name}" type="audio/ogg">
                            Your browser does not support audio.
                        </audio>
                        {transcription_html}
                    </div>
                '''
            elif msg.attachment_type == "image":
                content_html = f'''
                    <div class="image-message">
                        <img src="{media_rel}/{msg.attachment_name}" alt="Image" loading="lazy">
                    </div>
                '''
            elif msg.attachment_type == "video":
                transcription_html = ""
                if msg.transcription:
                    transcription_html = f'<div class="transcription">"{msg.transcription}"</div>'
                content_html = f'''
                    <div class="video-message">
                        <video controls>
                            <source src="{media_rel}/{msg.attachment_name}" type="video/mp4">
                            Your browser does not support video.
                        </video>
                        {transcription_html}
                    </div>
                '''
            else:
                content_html = f'<div class="attachment">[Attachment: {msg.attachment_name}]</div>'
        else:
            import html
            content_html = f'<div class="text">{html.escape(msg.content)}</div>'

        messages_html.append(f'''
            <div class="message {sender_class}" style="background-color: {color};">
                <div class="sender">{msg.sender}</div>
                {content_html}
                <div class="timestamp">{msg.timestamp}</div>
            </div>
        ''')

    html_content = f'''<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>{export.chat_name}</title>
    <style>
        * {{
            box-sizing: border-box;
            margin: 0;
            padding: 0;
        }}

        body {{
            font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif;
            background-color: #E5DDD5;
            background-image: url("data:image/svg+xml,%3Csvg width='60' height='60' viewBox='0 0 60 60' xmlns='http://www.w3.org/2000/svg'%3E%3Cg fill='none' fill-rule='evenodd'%3E%3Cg fill='%23d4cdc4' fill-opacity='0.4'%3E%3Cpath d='M36 34v-4h-2v4h-4v2h4v4h2v-4h4v-2h-4zm0-30V0h-2v4h-4v2h4v4h2V6h4V4h-4zM6 34v-4H4v4H0v2h4v4h2v-4h4v-2H6zM6 4V0H4v4H0v2h4v4h2V6h4V4H6z'/%3E%3C/g%3E%3C/g%3E%3C/svg%3E");
        }}

        .container {{
            max-width: 800px;
            margin: 0 auto;
            padding: 20px;
        }}

        .header {{
            background: #075E54;
            color: white;
            padding: 15px 20px;
            border-radius: 10px 10px 0 0;
            margin-bottom: 0;
        }}

        .header h1 {{
            font-size: 1.2em;
            font-weight: 500;
        }}

        .header .participants {{
            font-size: 0.85em;
            opacity: 0.9;
            margin-top: 5px;
        }}

        .chat-container {{
            background: #E5DDD5;
            padding: 20px;
            border-radius: 0 0 10px 10px;
            min-height: 400px;
        }}

        .message {{
            max-width: 75%;
            padding: 8px 12px;
            margin-bottom: 10px;
            border-radius: 8px;
            position: relative;
            box-shadow: 0 1px 1px rgba(0,0,0,0.1);
            clear: both;
        }}

        .message.sent {{
            margin-left: auto;
            margin-right: 0;
            float: right;
            clear: both;
        }}

        .message.received {{
            margin-left: 0;
            margin-right: auto;
            float: left;
            clear: both;
        }}

        .message::after {{
            content: "";
            display: table;
            clear: both;
        }}

        .sender {{
            font-weight: 600;
            font-size: 0.85em;
            color: #075E54;
            margin-bottom: 4px;
        }}

        .text {{
            word-wrap: break-word;
            line-height: 1.4;
            white-space: pre-wrap;
        }}

        .timestamp {{
            font-size: 0.7em;
            color: #667781;
            text-align: right;
            margin-top: 4px;
        }}

        .voice-message audio {{
            width: 100%;
            max-width: 300px;
            height: 40px;
        }}

        .transcription {{
            font-style: italic;
            color: #555;
            margin-top: 8px;
            padding: 8px;
            background: rgba(255,255,255,0.5);
            border-radius: 4px;
            font-size: 0.9em;
        }}

        .image-message img {{
            max-width: 100%;
            max-height: 300px;
            border-radius: 8px;
            cursor: pointer;
        }}

        .video-message video {{
            max-width: 100%;
            max-height: 300px;
            border-radius: 8px;
        }}

        .attachment {{
            color: #667781;
            font-style: italic;
        }}

        .clearfix::after {{
            content: "";
            display: table;
            clear: both;
        }}

        .modal {{
            display: none;
            position: fixed;
            z-index: 1000;
            left: 0;
            top: 0;
            width: 100%;
            height: 100%;
            background-color: rgba(0,0,0,0.9);
        }}

        .modal img {{
            max-width: 90%;
            max-height: 90%;
            margin: auto;
            display: block;
            position: absolute;
            top: 50%;
            left: 50%;
            transform: translate(-50%, -50%);
        }}

        .modal .close {{
            position: absolute;
            top: 20px;
            right: 30px;
            color: white;
            font-size: 40px;
            cursor: pointer;
        }}
    </style>
</head>
<body>
    <div class="container">
        <div class="header">
            <h1>{export.chat_name}</h1>
            <div class="participants">{', '.join(sorted(export.participants))}</div>
        </div>
        <div class="chat-container clearfix">
            {''.join(messages_html)}
        </div>
    </div>

    <div id="imageModal" class="modal" onclick="this.style.display='none'">
        <span class="close">&times;</span>
        <img id="modalImg">
    </div>

    <script>
        document.querySelectorAll('.image-message img').forEach(img => {{
            img.onclick = function() {{
                const modal = document.getElementById('imageModal');
                const modalImg = document.getElementById('modalImg');
                modal.style.display = 'block';
                modalImg.src = this.src;
            }};
        }});
    </script>
</body>
</html>
'''

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with open(output_path, "w", encoding="utf-8") as f:
        f.write(html_content)

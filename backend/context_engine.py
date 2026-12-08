"""Small, deterministic context helpers for film-style subtitle translation.

The model still translates one subtitle cue at a time. These helpers preserve a
short dialogue window and a user-provided glossary so the API can pass relevant
context without returning the entire conversation as a subtitle.
"""
from __future__ import annotations

import re
from collections import deque
from dataclasses import dataclass, field
from typing import Deque, Dict, Iterable, List

MAX_CONTEXT_TURNS = 6
MAX_CONTEXT_CHARS = 900
MAX_GLOSSARY_ITEMS = 40
MAX_CUE_CHARS = 1200


def clean_text(value: str) -> str:
    return re.sub(r"\s+", " ", (value or "")).strip()


def split_subtitle_text(value: str, max_chars: int = 1200) -> List[str]:
    """Split long recognition output at sentence/clause boundaries."""
    text = clean_text(value)
    if not text:
        return []
    if max_chars < 40:
        raise ValueError("max_chars must be at least 40")
    pieces: List[str] = []
    while len(text) > max_chars:
        boundary = max(
            text.rfind(mark, 0, max_chars + 1)
            for mark in (". ", "? ", "! ", "; ", ", ", " ")
        )
        if boundary < max_chars // 2:
            boundary = max_chars
        else:
            boundary += 1
        pieces.append(text[:boundary].strip())
        text = text[boundary:].strip()
    if text:
        pieces.append(text)
    return pieces


@dataclass
class DialogueContext:
    turns: Deque[str] = field(default_factory=lambda: deque(maxlen=MAX_CONTEXT_TURNS))

    def add(self, source_text: str) -> None:
        cue = clean_text(source_text)
        if cue and (not self.turns or cue != self.turns[-1]):
            self.turns.append(cue)

    def recent(self) -> List[str]:
        result: List[str] = []
        total = 0
        for turn in reversed(self.turns):
            if total + len(turn) > MAX_CONTEXT_CHARS:
                break
            result.append(turn)
            total += len(turn)
        return list(reversed(result))


def normalize_glossary(glossary: Dict[str, str] | None) -> Dict[str, str]:
    """Keep a bounded, clean source-term -> preferred translated-term map."""
    clean: Dict[str, str] = {}
    for source, target in (glossary or {}).items():
        key, value = clean_text(str(source)), clean_text(str(target))
        if key and value:
            clean[key] = value
        if len(clean) >= MAX_GLOSSARY_ITEMS:
            break
    return clean


def build_context_hint(
    recent_context: Iterable[str] | None,
    glossary: Dict[str, str] | None,
) -> str:
    """Create a compact hint; callers keep it separate from the cue to translate."""
    turns = [clean_text(item) for item in (recent_context or [])]
    turns = [item for item in turns if item][-MAX_CONTEXT_TURNS:]
    glossary_items = normalize_glossary(glossary)
    sections: List[str] = []
    if turns:
        sections.append("Recent dialogue (context only): " + " | ".join(turns)[-MAX_CONTEXT_CHARS:])
    if glossary_items:
        pairs = "; ".join(f"{src} = {dst}" for src, dst in glossary_items.items())
        sections.append("Preferred terminology: " + pairs)
    return "\n".join(sections)


def format_subtitle(value: str, max_lines: int = 2, max_line_chars: int = 42) -> str:
    """Format translated text into short readable lines without changing words."""
    words = clean_text(value).split()
    if not words:
        return ""
    lines: List[str] = []
    current = ""
    for word in words:
        candidate = f"{current} {word}".strip()
        if current and len(candidate) > max_line_chars and len(lines) < max_lines - 1:
            lines.append(current)
            current = word
        else:
            current = candidate
    if current:
        lines.append(current)
    return "\n".join(lines)

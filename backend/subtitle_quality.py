"""Context and subtitle-formatting primitives for LiveSub.

This module deliberately does not claim to improve model quality by itself.
It prepares rolling dialogue context and stable terminology for a translation
model that has been evaluated for the requested language pair.
"""
from __future__ import annotations

from collections import deque
from dataclasses import dataclass, field
import re
import threading
import time
from typing import Deque


@dataclass
class DialogueTurn:
    source_text: str
    translated_text: str
    source_language: str
    target_language: str
    speaker: str | None = None
    created_at: float = field(default_factory=time.time)


class SubtitleContext:
    """Small in-memory rolling context; never writes raw dialogue to disk."""

    def __init__(self, max_turns: int = 8, max_age_seconds: int = 900):
        self.turns: Deque[DialogueTurn] = deque(maxlen=max_turns)
        self.max_age_seconds = max_age_seconds
        self.glossary: dict[str, str] = {}

    def add_glossary(self, source_term: str, preferred_translation: str) -> None:
        source_term = source_term.strip()
        preferred_translation = preferred_translation.strip()
        if source_term and preferred_translation:
            self.glossary[source_term] = preferred_translation

    def remember(self, turn: DialogueTurn) -> None:
        self._expire()
        self.turns.append(turn)

    def _expire(self) -> None:
        cutoff = time.time() - self.max_age_seconds
        while self.turns and self.turns[0].created_at < cutoff:
            self.turns.popleft()

    def recent_context(self, limit: int = 5) -> list[dict[str, str]]:
        self._expire()
        return [
            {
                "speaker": turn.speaker or "",
                "source": turn.source_text,
                "translation": turn.translated_text,
            }
            for turn in list(self.turns)[-limit:]
        ]

    def glossary_items(self) -> list[dict[str, str]]:
        return [
            {"source": source, "preferred_translation": target}
            for source, target in self.glossary.items()
        ]


class ContextStore:
    """Thread-safe, process-local sessions. Production needs bounded shared storage."""

    def __init__(self, max_sessions: int = 2000):
        self._sessions: dict[str, tuple[float, SubtitleContext]] = {}
        self._max_sessions = max_sessions
        self._lock = threading.Lock()

    def get(self, session_id: str) -> SubtitleContext:
        if not session_id or len(session_id) > 128:
            raise ValueError("session_id must contain 1–128 characters")
        now = time.time()
        with self._lock:
            expired = [
                key for key, (seen, _) in self._sessions.items()
                if now - seen > 900
            ]
            for key in expired:
                self._sessions.pop(key, None)
            entry = self._sessions.get(session_id)
            if entry is None:
                if len(self._sessions) >= self._max_sessions:
                    oldest = min(self._sessions, key=lambda key: self._sessions[key][0])
                    self._sessions.pop(oldest, None)
                context = SubtitleContext()
            else:
                context = entry[1]
            self._sessions[session_id] = (now, context)
            return context


def make_context_note(context: list[dict[str, str]], glossary: list[dict[str, str]]) -> str:
    """Build compact, clearly separated context metadata for model adapters."""
    sections: list[str] = []
    if context:
        lines = []
        for turn in context[-5:]:
            speaker = f"{turn['speaker']}: " if turn.get("speaker") else ""
            lines.append(f"{speaker}{turn.get('source', '')}")
        sections.append("RECENT DIALOGUE (context only; do not translate again):\n" + "\n".join(lines))
    if glossary:
        pairs = [
            f"{item['source']} => {item['preferred_translation']}"
            for item in glossary[:40]
            if item.get("source") and item.get("preferred_translation")
        ]
        if pairs:
            sections.append("PREFERRED TERM GLOSSARY:\n" + "\n".join(pairs))
    return "\n\n".join(sections)


def split_subtitle_text(text: str, max_chars: int = 84) -> list[str]:
    """Split at sentence/clause boundaries; avoid cutting words where possible."""
    normalized = re.sub(r"\s+", " ", text).strip()
    if not normalized:
        return []
    sentences = re.split(r"(?<=[.!?。！？])\s+", normalized)
    chunks: list[str] = []
    current = ""
    for sentence in sentences:
        sentence = sentence.strip()
        if not sentence:
            continue
        if len(sentence) > max_chars:
            words = sentence.split(" ")
            for word in words:
                candidate = f"{current} {word}".strip()
                if current and len(candidate) > max_chars:
                    chunks.append(current)
                    current = word
                else:
                    current = candidate
            continue
        candidate = f"{current} {sentence}".strip()
        if current and len(candidate) > max_chars:
            chunks.append(current)
            current = sentence
        else:
            current = candidate
    if current:
        chunks.append(current)
    return chunks

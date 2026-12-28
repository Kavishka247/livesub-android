package com.livesub.app

import java.text.BreakIterator
import java.util.ArrayDeque
import java.util.Locale

/** Short-lived dialogue memory. Nothing is written to disk. */
class SubtitleContextMemory(
    private val maxTurns: Int = 6,
    private val maxChars: Int = 900
) {
    data class Turn(val source: String, val translated: String)

    private val turns = ArrayDeque<Turn>()

    @Synchronized
    fun remember(source: String, translated: String) {
        val cleanSource = source.trim().replace(Regex("\\s+"), " ")
        val cleanTranslation = translated.trim().replace(Regex("\\s+"), " ")
        if (cleanSource.isEmpty() || cleanTranslation.isEmpty()) return
        if (turns.lastOrNull()?.source == cleanSource) return
        turns.addLast(Turn(cleanSource, cleanTranslation))
        while (turns.size > maxTurns) turns.removeFirst()
    }

    @Synchronized
    fun recentTranslatedDialogue(): List<String> {
        val result = mutableListOf<String>()
        var chars = 0
        for (turn in turns.toList().asReversed()) {
            if (chars + turn.translated.length > maxChars) break
            result.add(turn.translated)
            chars += turn.translated.length
        }
        return result.asReversed()
    }

    @Synchronized
    fun recentSourceDialogue(): List<String> {
        val result = mutableListOf<String>()
        var chars = 0
        for (turn in turns.toList().asReversed()) {
            if (chars + turn.source.length > maxChars) break
            result.add(turn.source)
            chars += turn.source.length
        }
        return result.asReversed()
    }

    @Synchronized
    fun recentDialoguePairs(): List<String> {
        val result = mutableListOf<String>()
        var chars = 0
        for (turn in turns.toList().asReversed()) {
            val pair = "Source: ${turn.source}\nSubtitle: ${turn.translated}"
            if (chars + pair.length > maxChars) break
            result.add(pair)
            chars += pair.length
        }
        return result.asReversed()
    }

    /** Keep the previous completed subtitle visible above the newest completed line. */
    @Synchronized
    fun recentSubtitleOverlay(current: String, maxLines: Int = 2): String {
        val lines = turns.dropLast(1).map { it.translated }.filter { it.isNotBlank() }
            .takeLast((maxLines - 1).coerceAtLeast(0)).toMutableList()
        if (current.isNotBlank()) lines.add(current.trim())
        return lines.joinToString("\n")
    }

    @Synchronized
    fun clear() = turns.clear()

    companion object {
        fun formatForOverlay(value: String, maxLineChars: Int = 42): String {
            if (maxLineChars < 1) return ""
            val sourceLines = value.trim().replace("\r\n", "\n").replace('\r', '\n')
                .split('\n')
            val output = mutableListOf<String>()

            // Keep line breaks deliberately chosen by the localization model.
            // Wrap each authored line independently rather than flattening all
            // whitespace, which used to erase film-style subtitle line breaks.
            for (sourceLine in sourceLines) {
                val normalized = sourceLine.trim().replace(Regex("\\s+"), " ")
                if (normalized.isEmpty()) continue
                val iterator = BreakIterator.getLineInstance(Locale.ROOT)
                iterator.setText(normalized)
                var line = StringBuilder()
                var start = iterator.first()
                var next = iterator.next()
                while (next != BreakIterator.DONE) {
                    val part = normalized.substring(start, next)
                    val candidate = line.toString() + part
                    if (line.isNotEmpty() &&
                        candidate.trimEnd().codePointCount(0, candidate.trimEnd().length) > maxLineChars) {
                        output.add(line.toString().trim())
                        line = StringBuilder(part.trimStart())
                    } else {
                        line.append(part)
                    }

                    // Split an unusually long token at Unicode character
                    // boundaries without breaking UTF-16 surrogate pairs.
                    if (line.codePointCount(0, line.length) > maxLineChars) {
                        val characters = BreakIterator.getCharacterInstance(Locale.ROOT)
                        characters.setText(line.toString())
                        var charStart = characters.first()
                        var charEnd = characters.next()
                        var piece = StringBuilder()
                        while (charEnd != BreakIterator.DONE) {
                            val character = line.substring(charStart, charEnd)
                            if (piece.codePointCount(0, piece.length) >= maxLineChars) {
                                output.add(piece.toString().trim())
                                piece = StringBuilder()
                            }
                            piece.append(character)
                            charStart = charEnd
                            charEnd = characters.next()
                        }
                        line = piece
                    }

                    start = next
                    next = iterator.next()
                }
                if (line.isNotEmpty()) output.add(line.toString().trim())
            }
            return output.filter { it.isNotEmpty() }.joinToString("\n")
        }
    }
}

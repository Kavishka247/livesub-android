package com.livesub.app

import java.util.ArrayDeque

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
    fun clear() = turns.clear()

    companion object {
        fun formatForOverlay(value: String, maxLineChars: Int = 42): String {
            val words = value.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (words.isEmpty()) return ""
            val lines = mutableListOf<String>()
            var line = ""
            for (word in words) {
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (line.isNotEmpty() && candidate.length > maxLineChars) {
                    lines.add(line)
                    line = word
                } else {
                    line = candidate
                }
            }
            if (line.isNotEmpty()) lines.add(line)
            return lines.joinToString("\n")
        }
    }
}

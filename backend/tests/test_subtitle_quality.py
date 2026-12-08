import unittest

from backend.subtitle_quality import DialogueTurn, SubtitleContext, make_context_note, split_subtitle_text


class SubtitleQualityTests(unittest.TestCase):
    def test_context_keeps_recent_dialogue_and_glossary(self):
        context = SubtitleContext(max_turns=3)
        context.remember(DialogueTurn("Where are you?", "ඔයා කොහෙද?", "en", "si", "A"))
        context.add_glossary("Captain", "කැප්ටන්")
        recent = context.recent_context()
        note = make_context_note(recent, context.glossary_items())
        self.assertIn("Where are you?", note)
        self.assertIn("Captain => කැප්ටන්", note)

    def test_context_is_rolling(self):
        context = SubtitleContext(max_turns=2)
        for value in ("one", "two", "three"):
            context.remember(DialogueTurn(value, value, "en", "en"))
        self.assertEqual([turn["source"] for turn in context.recent_context()], ["two", "three"])

    def test_split_preserves_words_and_content(self):
        source = "This is the first sentence. This is the second sentence."
        parts = split_subtitle_text(source, max_chars=32)
        self.assertTrue(all(len(part) <= 32 for part in parts))
        self.assertEqual(" ".join(parts), source)


if __name__ == "__main__":
    unittest.main()

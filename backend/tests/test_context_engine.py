import unittest

from backend.context_engine import (
    DialogueContext,
    build_context_hint,
    format_subtitle,
    normalize_glossary,
    split_subtitle_text,
)


class ContextEngineTests(unittest.TestCase):
    def test_dialogue_context_keeps_only_recent_unique_turns(self):
        context = DialogueContext()
        for line in ["Hello", "Hello", "How are you?", "Fine"]:
            context.add(line)
        self.assertEqual(context.recent(), ["Hello", "How are you?", "Fine"])

    def test_glossary_is_cleaned_and_bounded(self):
        result = normalize_glossary({"  John  ": " ජෝන් ", "": "skip"})
        self.assertEqual(result, {"John": "ජෝන්"})

    def test_context_hint_keeps_dialogue_and_terms_separate(self):
        hint = build_context_hint(["We are in Paris."], {"Paris": "පැරිස්"})
        self.assertIn("Recent dialogue", hint)
        self.assertIn("Paris = පැරිස්", hint)

    def test_long_text_splits_at_readable_boundaries(self):
        chunks = split_subtitle_text("This is the first sentence. " + "word " * 30, 60)
        self.assertGreater(len(chunks), 1)
        self.assertTrue(all(len(chunk) <= 60 for chunk in chunks))


    def test_clean_text_collapses_whitespace(self):
        from backend.context_engine import clean_text
        self.assertEqual(clean_text("  Hello\\n   there  "), "Hello there")

    def test_split_preserves_all_text(self):
        source = "One sentence. Another sentence that is much longer than the limit."
        chunks = split_subtitle_text(source, 40)
        self.assertEqual(" ".join(chunks), source)

    def test_subtitle_wraps_to_two_lines(self):
        result = format_subtitle("This is a readable subtitle that should wrap into two lines")
        self.assertEqual(len(result.splitlines()), 2)


if __name__ == "__main__":
    unittest.main()

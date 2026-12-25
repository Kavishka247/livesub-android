import test from "node:test";
import assert from "node:assert/strict";
import {removeLeadingOverlap} from "./audio-translate.mjs";

test("removes repeated leading words from overlapping audio windows", () => {
  const context = ["Source: We need to get out of here before sunrise\nSubtitle: අපි ඉර පායන්න කලින් මෙතැනින් යමු"];
  assert.equal(removeLeadingOverlap("get out of here before sunrise. The car is ready.", context), "The car is ready.");
});

test("keeps new dialogue when there is no meaningful overlap", () => {
  const context = ["Source: We need to get out of here\nSubtitle: අපි මෙතැනින් යමු"];
  assert.equal(removeLeadingOverlap("The car is ready now.", context), "The car is ready now.");
});

test("does not remove short common-word matches", () => {
  const context = ["Source: I know you\nSubtitle: මම ඔබව දන්නවා"];
  assert.equal(removeLeadingOverlap("I think we should leave.", context), "I think we should leave.");
});

test("handles punctuation and case in repeated phrases", () => {
  const context = ["Source: Wait for me, please!\nSubtitle: කරුණාකර මම එනකම් ඉන්න"];
  assert.equal(removeLeadingOverlap("WAIT FOR ME, please! Come on.", context), "Come on.");
});

test("keeps the transcript when there is no previous context", () => {
  assert.equal(removeLeadingOverlap("Hello there.", []), "Hello there.");
});

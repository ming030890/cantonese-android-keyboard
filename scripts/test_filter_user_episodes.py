#!/usr/bin/env python3
"""Unit tests for strict episode filtering in filter_user_episodes.py."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import filter_user_episodes as fue


class FilterUserEpisodesTest(unittest.TestCase):
    def test_rejects_typo_to_typo_self_attestation(self) -> None:
        episodes = [
            {
                "signal": "backspace_retype_repair",
                "left": "Where is the room ",
                "typed": "ehcoh",
                "auto_committed": "ehcoh",
                "target": "whcoh",
            },
            {
                "signal": "unchallenged_keep",
                "left": "Where is the room whcoh ",
                "typed": "we",
                "auto_committed": "we",
                "target": "we",
            },
            {
                "signal": "backspace_retype_repair",
                "left": "He has sent an email to ",
                "typed": "anmoicne",
                "auto_committed": "anmoicne",
                "target": "annouce",
            },
            {
                "signal": "unchallenged_keep",
                "left": "He has sent an email to annouce ",
                "typed": "the",
                "auto_committed": "the",
                "target": "the",
            },
        ]
        cleaned, rejected, _ = fue.filter_episodes(episodes)
        clean_targets = [e["target"] for e in cleaned]
        self.assertNotIn("whcoh", clean_targets)
        self.assertNotIn("annouce", clean_targets)
        self.assertEqual(len(rejected), 2)

    def test_rejects_non_scowl_acronym_bare_contraction_and_oov_names(self) -> None:
        episodes = [
            {
                "signal": "backspace_retype_repair",
                "left": "",
                "typed": "tr",
                "auto_committed": "tr",
                "target": "MTR",
            },
            {
                "signal": "backspace_retype_repair",
                "left": "Hopefully my son ",
                "typed": "wokt",
                "auto_committed": "wokt",
                "target": "wont",
            },
            {
                "signal": "backspace_retype_repair",
                "left": "Hey ",
                "typed": "tomi",
                "auto_committed": "tomi",
                "target": "Toki",
            },
            {
                "signal": "backspace_retype_repair",
                "left": "",
                "typed": "appfunctiom",
                "auto_committed": "appfunctiom",
                "target": "appfunction",
            },
        ]
        cleaned, rejected, _ = fue.filter_episodes(episodes)
        self.assertEqual(cleaned, [])
        self.assertEqual(len(rejected), 4)

    def test_rejects_short_word_mind_change_but_keeps_adjacent_typos(self) -> None:
        episodes = [
            # Mind change: nad -> Has (non-adjacent 2-edit on 3-letter word)
            {
                "signal": "backspace_retype_repair",
                "left": "Look Like Finally ",
                "typed": "nad",
                "auto_committed": "and",
                "target": "Has",
            },
            # Adjacent 2-edit on 3-letter word: snf -> and
            {
                "signal": "backspace_retype_repair",
                "left": "This ",
                "typed": "snf",
                "auto_committed": "snf",
                "target": "and",
            },
            # Adjacent 1-edit: rhse -> these
            {
                "signal": "backspace_retype_repair",
                "left": "All of ",
                "typed": "rhse",
                "auto_committed": "rhse",
                "target": "these",
            },
        ]
        cleaned, rejected, _ = fue.filter_episodes(episodes)
        kept_pairs = [(e["typed"], e["target"]) for e in cleaned]
        self.assertNotIn(("nad", "Has"), kept_pairs)
        self.assertIn(("snf", "and"), kept_pairs)
        self.assertIn(("rhse", "these"), kept_pairs)
        self.assertEqual(len(rejected), 1)

    def test_keeps_confirmed_oov_undo_keep_literal_without_polluting_vocab(self) -> None:
        episodes = [
            {
                "signal": "undo_keep_literal",
                "left": "Cantonese ",
                "typed": "asr",
                "auto_committed": "as",
                "target": "asr",
            },
            {
                "signal": "unchallenged_keep",
                "left": "Cantonese asr ",
                "typed": "model",
                "auto_committed": "model",
                "target": "model",
            },
            # Unrelated repair targeting 'asr' must STILL be rejected (no Pass 0 leak)
            {
                "signal": "backspace_retype_repair",
                "left": "Try ",
                "typed": "aer",
                "auto_committed": "aer",
                "target": "asr",
            },
        ]
        cleaned, rejected, _ = fue.filter_episodes(episodes)
        self.assertEqual(len(cleaned), 2)
        self.assertEqual(cleaned[0]["signal"], "undo_keep_literal")
        self.assertEqual(cleaned[0]["target"], "asr")
        self.assertEqual(len(rejected), 1)
        self.assertTrue(rejected[0]["reject_reason"].startswith("target_not_in_vocab:"))

    def test_drops_ambiguous_unchallenged_unknown_typos(self) -> None:
        episodes = [
            {
                "signal": "unchallenged_keep",
                "left": "Should we ",
                "typed": "jsur",
                "auto_committed": "jsur",
                "target": "jsur",
            },
            {
                "signal": "unchallenged_keep",
                "left": "I ",
                "typed": "dotn",
                "auto_committed": "dotn",
                "target": "dotn",
            },
            {
                "signal": "unchallenged_keep",
                "left": "Just seen ",
                "typed": "ir",
                "auto_committed": "ir",
                "target": "ir",
            },
            {
                "signal": "unchallenged_keep",
                "left": "Better ",
                "typed": "UX",
                "auto_committed": "UX",
                "target": "UX",
            },
        ]
        cleaned, rejected, _ = fue.filter_episodes(episodes)
        self.assertEqual([e["target"] for e in cleaned], ["UX"])
        self.assertEqual(len(rejected), 3)


if __name__ == "__main__":
    unittest.main()

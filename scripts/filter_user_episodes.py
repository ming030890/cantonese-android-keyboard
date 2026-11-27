#!/usr/bin/env python3
"""
Deterministic Data Sanitizer & Filter for User Autocorrect Episodes.

Applies strict, zero-leak filters to transform noisy raw keyboard episodes into
verified, high-precision training pairs:
  1. Partial-Word Prefix Reconstruction: merges trailing word fragments in `left`
     (e.g. left='Can y', typed='oi', target='ou' -> left='Can ', typed='yoi', target='you').
  2. Chained-Edit & Future-Context Lookahead Recovery: checks subsequent episodes'
     `left` context to verify the final word that actually remained in the text
     (recovering e.g. jcon->ocon->icon, weakwar->weakesr->weakest, thasw->thwse->these,
     ken->mem->men). Rejects repairs that were subsequently overwritten.
  3. Punctuation-Undo Reclassification: when `typed != auto_committed` and the user
     undid only the trailing space to add punctuation so `target == auto_committed`
     (e.g. dridau -> Friday.), reclassifies as `accepted_correction`.
  4. Mind-Change / Rephrasing Rejection: drops pairs where the user changed their
     mind, inserted a word before the original word (e.g. 'asian' -> 'east Asian'),
     or made non-adjacent multi-character rewrites on short words (e.g. 'nad' -> 'Has').
  5. Strict Verified Target Lexicon Gate (NO self-attestation): requires repair and
     confirmation targets to be in the verified English dictionary/canonical LM
     vocabulary (`english_valid_words.txt` | `priors.tsv`, excluding noisy web
     lexicons and self-attested typos). Rejects non-SCOWL all-caps acronyms (e.g.
     'tr' -> 'MTR') and un-apostrophized bare contraction typos (e.g. 'wokt' -> 'wont').
  6. Unchallenged-Keep Verification: drops unfixed unknown typos (e.g. 'midrl',
     'ww', 'stre', 'dotn', 'losting', 'ahes') from `unchallenged_keep` rather than
     guessing ambiguous targets.
"""

from __future__ import annotations

import json
import re
from collections import Counter
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
APP_ROOT = SCRIPT_DIR.parent
REPO_ROOT = APP_ROOT.parent

DEFAULT_EPISODES_FILE = APP_ROOT / "data" / "user_autocorrect" / "episodes.jsonl"
DEFAULT_CLEAN_FILE = APP_ROOT / "data" / "user_autocorrect" / "episodes_clean.jsonl"
DEFAULT_REJECTED_FILE = APP_ROOT / "data" / "user_autocorrect" / "episodes_rejected.jsonl"
CNG_SRC = REPO_ROOT / "QwenASR" / "crates" / "cantonese-ngram" / "src"
WORDS_TSV = CNG_SRC / "english_valid_words.txt"
PRIORS_TSV = CNG_SRC / "english_channel_data" / "priors.tsv"

_QWERTY_ROWS = ("qwertyuiop", "asdfghjkl", "zxcvbnm")

# Bare (apostrophe-omitted) forms of common contractions. When a user repairs a
# typo to e.g. 'wont' instead of "won't", treat it as an un-canonicalized target
# rather than training the model to emit 'wont'.
BARE_CONTRACTION_FORMS = {
    "dont",
    "wont",
    "cant",
    "didnt",
    "doesnt",
    "isnt",
    "arent",
    "wasnt",
    "werent",
    "havent",
    "hasnt",
    "hadnt",
    "wouldnt",
    "couldnt",
    "shouldnt",
}

# Standard English 2-letter words & common tech/locale abbreviations.
# Obscure 2-letter SCOWL abbreviations (e.g. 'ir', 'ut', 'ww', 'th', 'ro', 'hr',
# 'od', 've', 'mj') left unchallenged in `unchallenged_keep` are overwhelmingly
# unfixed typos and must NOT be fed as clean negative (y=0) training examples.
COMMON_TWO_LETTER_WORDS = {
    "am", "an", "as", "at", "be", "by", "do", "go", "he", "hi",
    "if", "in", "is", "it", "me", "my", "no", "of", "ok", "on",
    "or", "so", "to", "up", "us", "we",
    "ah", "eh", "ha", "oh", "uh", "um",
    "ad", "ex", "id", "ox", "tv", "pc", "uk", "hk",
    "ai", "ui", "ux", "gp", "pr", "db", "pm", "vs",
}

STANDARD_CONTRACTIONS = {
    "a",
    "i",
    "don't",
    "won't",
    "can't",
    "didn't",
    "doesn't",
    "isn't",
    "aren't",
    "wasn't",
    "weren't",
    "haven't",
    "hasn't",
    "hadn't",
    "wouldn't",
    "couldn't",
    "shouldn't",
    "i'm",
    "i've",
    "i'll",
    "i'd",
    "you're",
    "you've",
    "you'll",
    "we're",
    "we've",
    "they're",
    "it's",
    "that's",
    "there's",
    "what's",
    "who's",
    "let's",
}


def _qwerty_pos(c: str) -> tuple[int, int] | None:
    for r, row in enumerate(_QWERTY_ROWS):
        idx = row.find(c)
        if idx != -1:
            return (r, idx)
    return None


def qwerty_adjacent(a: str, b: str) -> bool:
    a, b = a.lower(), b.lower()
    if a == b:
        return False
    pa, pb = _qwerty_pos(a), _qwerty_pos(b)
    return bool(pa and pb and abs(pa[0] - pb[0]) <= 1 and abs(pa[1] - pb[1]) <= 1)


def load_vocabularies() -> tuple[set[str], set[str], set[str]]:
    """
    Returns (verified_vocab, scowl_words, cng_spellings):
      - scowl_words: curated SCOWL English dictionary (`english_valid_words.txt`) + contractions.
      - cng_spellings: the ~34,293 canonical spellings in `priors.tsv` (`model.cng`
        `english_word_ids`) that the on-device candidate generator can produce.
      - verified_vocab: union of `scowl_words` and `cng_spellings` (deliberately excludes
        the noisy 170k `lexicon.tsv` web crawl).
    """
    scowl_words: set[str] = set()
    cng_spellings: set[str] = set()
    if WORDS_TSV.exists():
        for line in WORDS_TSV.read_text(encoding="utf-8").splitlines():
            w = line.strip().lower().replace("’", "'")
            if len(w) > 1 or w in {"a", "i"}:
                scowl_words.add(w)
    if PRIORS_TSV.exists():
        for line in PRIORS_TSV.read_text(encoding="utf-8").splitlines():
            parts = line.strip().split("\t")
            if parts and parts[0]:
                w = parts[0].lower().replace("’", "'")
                if len(w) > 1 or w in {"a", "i"}:
                    cng_spellings.add(w)
    scowl_words.update(STANDARD_CONTRACTIONS)
    cng_spellings.update(STANDARD_CONTRACTIONS)
    verified_vocab = scowl_words | cng_spellings
    return verified_vocab, scowl_words, cng_spellings


def load_known_words() -> tuple[set[str], set[str]]:
    """Backward-compatible wrapper returning (verified_vocab, cng_spellings)."""
    verified_vocab, _, cng_spellings = load_vocabularies()
    return verified_vocab, cng_spellings


def osa_distance(a: str, b: str) -> int:
    a = a.lower().replace("’", "'")
    b = b.lower().replace("’", "'")
    n, m = len(a), len(b)
    if n == 0:
        return m
    if m == 0:
        return n
    dp = [[0] * (m + 1) for _ in range(n + 1)]
    for i in range(n + 1):
        dp[i][0] = i
    for j in range(m + 1):
        dp[0][j] = j
    for i in range(1, n + 1):
        for j in range(1, m + 1):
            cost = 0 if a[i - 1] == b[j - 1] else 1
            dp[i][j] = min(
                dp[i - 1][j] + 1,
                dp[i][j - 1] + 1,
                dp[i - 1][j - 1] + cost,
            )
            if i > 1 and j > 1 and a[i - 1] == b[j - 2] and a[i - 2] == b[j - 1]:
                dp[i][j] = min(dp[i][j], dp[i - 2][j - 2] + 1)
    return dp[n][m]


def is_plausible_typo_or_prefix(
    typed: str,
    target: str,
    signal: str = "",
) -> bool:
    a = typed.lower().replace("’", "'")
    b = target.lower().replace("’", "'")
    if not a or not b or a == b:
        return False

    is_selection = signal in {"candidate_selected", "backspace_then_select"}

    # Clean prefix completion (e.g. 'recommendatio' -> 'recommendation', 'origi' -> 'original')
    if b.startswith(a) and 1 <= len(b) - len(a) <= 7:
        if len(a) >= 3 or (is_selection and len(a) >= 2):
            return True

    # Noisy prefix completion (e.g. 'sugveatio' -> 'suggestion', 'ibdependenyl' -> 'independently')
    if len(b) >= 6 and len(a) >= 5 and len(b) >= len(a):
        prefix_b = b[: len(a)]
        max_prefix_edits = 3 if (is_selection and len(a) >= 7) else 2
        if osa_distance(a, prefix_b) <= max_prefix_edits:
            return True

    if abs(len(a) - len(b)) > 3:
        return False

    d = osa_distance(a, b)
    min_len = min(len(a), len(b))
    if min_len <= 2:
        return d <= 1
    if min_len == 3:
        if d <= 1:
            return True
        # For 3-letter words at edit distance 2, require equal length and
        # strictly QWERTY-adjacent substitutions (keeps aoo->app, doe->for,
        # owr->per, odd->off, snf->and, amf->and; rejects mind-change nad->Has).
        if d == 2 and len(a) == len(b) == 3:
            diffs = [(ca, cb) for ca, cb in zip(a, b) if ca != cb]
            return len(diffs) == 2 and all(qwerty_adjacent(ca, cb) for ca, cb in diffs)
        return False
    if min_len <= 4:
        return d <= 2
    if min_len == 5:
        if d <= 2:
            return True
        # For 5-letter equal-length words at edit distance 3, allow strictly
        # QWERTY-adjacent key slips (e.g. vrknf->bring, hbtik->until, duekd->field,
        # iboit->input) while rejecting unrelated mind-change rewrites.
        if d == 3 and len(a) == len(b) == 5:
            diffs = [(ca, cb) for ca, cb in zip(a, b) if ca != cb]
            return len(diffs) == 3 and all(qwerty_adjacent(ca, cb) for ca, cb in diffs)
        return False
    return d <= 3


def split_trailing_word_prefix(left: str) -> tuple[str, str]:
    """If `left` ends with ASCII letters (mid-word backspace), split into (base_left, word_prefix)."""
    m = re.search(r"([A-Za-z'’]+)$", left)
    if not m:
        return left, ""
    prefix = m.group(1)
    base_left = left[: -len(prefix)]
    return base_left, prefix


def recover_final_word_from_future_left(
    base_left: str,
    typed: str,
    target: str,
    auto_c: str,
    future_episodes: list[dict[str, Any]],
) -> str | None:
    """
    Look ahead in subsequent episodes' `left` context to find the actual word
    committed immediately after `base_left`.
    """
    anchor = base_left[-36:] if len(base_left) > 36 else base_left
    for f_ep in future_episodes:
        f_left = str(f_ep.get("left", ""))
        if anchor:
            pos = f_left.find(anchor)
            if pos == -1:
                continue
            rem = f_left[pos + len(anchor) :]
        else:
            if not f_left or "\n" in f_left[:25]:
                continue
            rem = f_left
        m = re.match(r"^([A-Za-z'’]+)[\s.,!?;:，。！？；：]", rem)
        if m:
            candidate = m.group(1)
            # When base_left is empty, ensure `f_left` belongs to the same sentence
            # (not a brand-new query after pressing Enter/Send).
            if not anchor:
                if not any(
                    candidate.lower() == ref.lower() or is_plausible_typo_or_prefix(ref, candidate)
                    for ref in (typed, target, auto_c)
                    if ref
                ):
                    continue
            return candidate
    return None


def extract_bounded_left(left: str) -> str:
    """
    Extract the context after the last hard sentence/paragraph boundary
    (`\\n`, `\\r`, `.`, `!`, `?`, `。`, `！`, `？`), matching `tokenizer.rs::boundaries()`.
    Protects URLs (`http...`, `www...`) and decimal numbers (`12.34`).
    """
    if not left:
        return ""
    url_spans = [m.span() for m in re.finditer(r"(?i)https?://[^\s<>]+|www\.[^\s<>]+", left)]
    last_boundary = 0
    for idx, ch in enumerate(left):
        if any(s <= idx < e for s, e in url_spans):
            continue
        prev_ch = left[idx - 1] if idx > 0 else ""
        next_ch = left[idx + 1] if idx + 1 < len(left) else ""
        is_hard = ch in "。！？!?\n\r" or (
            ch == "."
            and prev_ch != "."
            and next_ch != "."
            and not (prev_ch.isdigit() and next_ch.isdigit())
        )
        if is_hard:
            last_boundary = idx + 1
    return left[last_boundary:].lstrip(" \t")


def _is_valid_ascii_word(word: str) -> bool:
    w = word.replace("’", "'")
    if not w:
        return False
    if len(w) == 1:
        return w.lower() in {"a", "i"}
    return bool(re.fullmatch(r"[A-Za-z]+(?:'[A-Za-z]+)?", w))


def _is_verified_single_word(
    word: str,
    typed: str,
    verified_vocab: set[str],
    scowl_words: set[str],
) -> tuple[bool, str | None]:
    norm_t = word.lower().replace("’", "'")
    norm_typed = typed.lower().replace("’", "'")
    if not _is_valid_ascii_word(word):
        return False, f"target_non_ascii_word:{word}"
    if norm_t not in verified_vocab:
        return False, f"target_not_in_vocab:{word}"
    if len(norm_t) == 2 and norm_t not in COMMON_TWO_LETTER_WORDS:
        return False, f"target_obscure_two_letter:{word}"
    if word.isupper() and len(word) >= 2 and norm_t not in scowl_words:
        return False, f"target_non_scowl_acronym:{word}"
    if norm_t in BARE_CONTRACTION_FORMS and norm_typed != norm_t:
        return False, f"target_bare_contraction_typo:{word}"
    return True, None


def _is_verified_repair_target(
    target: str,
    typed: str,
    verified_vocab: set[str],
    scowl_words: set[str],
) -> tuple[bool, str | None]:
    # Support multi-word space-split repairs (e.g. 'ibfinally' -> 'I finally',
    # 'finallybuild' -> 'finally build') when every token is verified and the
    # edit distance is small.
    if " " in target:
        parts = target.split(" ")
        if 2 <= len(parts) <= 3 and all(parts):
            for part in parts:
                ok, err = _is_verified_single_word(part, typed, verified_vocab, scowl_words)
                if not ok:
                    return False, err
            if osa_distance(typed, target) <= 3 and len(typed) >= 4:
                return True, None
        return False, f"target_non_ascii_word:{target}"
    return _is_verified_single_word(target, typed, verified_vocab, scowl_words)


def filter_episodes(
    episodes: list[dict[str, Any]],
    known_words: set[str] | None = None,
) -> tuple[list[dict[str, Any]], list[dict[str, Any]], dict[str, Any]]:
    default_verified, scowl_words, cng_spellings = load_vocabularies()
    if known_words is None:
        verified_vocab = default_verified
    else:
        verified_vocab = {w.lower().replace("’", "'") for w in known_words}
        scowl_words = verified_vocab

    cleaned: list[dict[str, Any]] = []
    rejected: list[dict[str, Any]] = []
    stats = Counter()
    seen_clean_keys: set[tuple[str, str, str, str]] = set()
    skip_indices: set[int] = set()

    for i, raw_ep in enumerate(episodes):
        if i in skip_indices:
            continue
        ep = dict(raw_ep)
        sig = str(ep.get("signal", ""))
        raw_left = str(ep.get("left", ""))
        raw_typed = str(ep.get("typed", ""))
        raw_auto = str(ep.get("auto_committed", ""))
        raw_target = str(ep.get("target", ""))

        # Filter 1: Reconstruct partial-word backspace in Quick mode
        base_left, word_prefix = split_trailing_word_prefix(raw_left)
        if word_prefix and sig in {
            "backspace_retype_repair",
            "backspace_then_select",
            "candidate_selected",
        }:
            # Check if the previous episode was the first half of a chained repair at `base_left`
            # (e.g. [254] weakwar -> weakesr, followed by [255] left='...weakes', typed='r' -> 't')
            if (
                cleaned
                and cleaned[-1].get("left") == base_left
                and str(cleaned[-1].get("target", "")).startswith(word_prefix)
            ):
                prev = cleaned[-1]
                reconstructed_target = word_prefix + raw_target
                ok_target, _ = _is_verified_repair_target(
                    reconstructed_target,
                    str(prev.get("typed", "")),
                    verified_vocab,
                    scowl_words,
                )
                if ok_target:
                    prev["target"] = reconstructed_target
                    prev["filter_note"] = "merged_chained_suffix_repair"
                    stats["merged_chained_suffix_repair"] += 1
                    continue

            ep["left"] = base_left
            ep["typed"] = word_prefix + raw_typed
            ep["auto_committed"] = word_prefix + raw_auto
            ep["target"] = word_prefix + raw_target
            # Partial-word reconstruction invalidates tap-to-character alignment.
            if "points" in ep:
                ep["points"] = []
            ep["filter_note"] = f"reconstructed_prefix:{word_prefix}"
            stats["reconstructed_partial_word"] += 1

        left = str(ep["left"])
        typed = str(ep["typed"])
        auto_c = str(ep["auto_committed"])
        target = str(ep["target"])
        target_norm = target.lower().replace("’", "'")
        future_eps = episodes[i + 1 : i + 10]
        future_word = recover_final_word_from_future_left(left, typed, target, auto_c, future_eps)

        # Filter 3: Punctuation-boundary undo where target == auto_committed and typed != target
        # (e.g. dridau -> Friday, user backspaced space to type 'Friday.')
        if (
            sig in {"undo_then_edit", "undo_keep_literal"}
            and target.lower() == auto_c.lower()
            and typed.lower() != target.lower()
        ):
            if target_norm in verified_vocab:
                ep["signal"] = "accepted_correction"
                ep["filter_note"] = "reclassified_punctuation_undo_to_accepted"
                sig = "accepted_correction"
                stats["reclassified_punctuation_undo"] += 1

        # Actionable signals
        if sig in {
            "undo_keep_literal",
            "candidate_keep_literal",
            "undo_then_edit",
            "backspace_retype_repair",
            "backspace_then_select",
            "candidate_selected",
            "cursor_inspect_repair",
        }:
            # Keep-literal signals: user explicitly rejected an autocorrection and kept `target`.
            if sig in {"undo_keep_literal", "candidate_keep_literal"}:
                is_casing_only_undo = typed.lower() == auto_c.lower() and typed != auto_c
                if future_word is None:
                    ep["reject_reason"] = f"unconfirmed_undo_literal_cleared_or_end:{target}"
                    rejected.append(ep)
                    stats["rejected_aborted_undo_literal"] += 1
                    continue

                if is_casing_only_undo:
                    if future_word != target:
                        ep["reject_reason"] = f"casing_undo_not_kept_in_future:{target}!={future_word}"
                        rejected.append(ep)
                        stats["rejected_aborted_undo_literal"] += 1
                        continue
                elif future_word.lower() != target.lower():
                    ok_future, _ = _is_verified_repair_target(
                        future_word, typed, verified_vocab, scowl_words
                    )
                    if ok_future and is_plausible_typo_or_prefix(typed, future_word, "undo_then_edit"):
                        ep["signal"] = "undo_then_edit"
                        ep["target"] = future_word
                        ep["filter_note"] = f"recovered_from_future:{target}->{future_word}"
                        cleaned.append(ep)
                        stats["recovered_target_from_future"] += 1
                    else:
                        ep["reject_reason"] = f"undo_literal_not_kept_in_future:{target}!={future_word}"
                        rejected.append(ep)
                        stats["rejected_aborted_undo_literal"] += 1
                    continue

                if not _is_valid_ascii_word(target):
                    ep["reject_reason"] = f"unattested_nonword_literal:{target}"
                    rejected.append(ep)
                    stats["rejected_unattested_literal"] += 1
                    continue

                cleaned.append(ep)
                stats["kept_clean_keep_literal"] += 1
                continue

            # Repair/selection signal (typed -> target)
            ok_target, target_err = _is_verified_repair_target(
                target, typed, verified_vocab, scowl_words
            )

            # Filter 2: Chained-Edit / Intermediate-Typo Recovery via future `left` context
            if not ok_target or (
                future_word
                and future_word.lower() != target.lower()
                and _is_verified_repair_target(future_word, typed, verified_vocab, scowl_words)[0]
                and is_plausible_typo_or_prefix(typed, future_word, sig)
            ):
                # Check if the user inserted `target` BEFORE `auto_c` (Mind-change / word insertion)
                if future_word and future_word.lower() == target.lower():
                    anchor = (left + target + " ")[-36:]
                    inserted_before = any(
                        (anchor in str(fe.get("left", "")))
                        and str(fe.get("left", ""))
                        .split(anchor, 1)[1]
                        .lower()
                        .startswith(auto_c.lower())
                        for fe in future_eps
                    )
                    if inserted_before:
                        ep["reject_reason"] = f"word_insertion_rephrase:{typed}->{target}+{auto_c}"
                        rejected.append(ep)
                        stats["rejected_mind_change_rephrase"] += 1
                        continue

                if (
                    future_word
                    and _is_verified_repair_target(future_word, typed, verified_vocab, scowl_words)[0]
                    and is_plausible_typo_or_prefix(typed, future_word, sig)
                ):
                    for offset in range(1, min(4, len(episodes) - i)):
                        next_ep = episodes[i + offset]
                        next_base, _ = split_trailing_word_prefix(str(next_ep.get("left", "")))
                        if next_base == left:
                            skip_indices.add(i + offset)
                    ep["target"] = future_word
                    ep["filter_note"] = f"chained_repair_recovered:{target}->{future_word}"
                    target = future_word
                    ok_target, target_err = True, None
                    stats["recovered_chained_repair"] += 1
                    # If the recovered final word equals auto_committed, the user kept
                    # the autocorrection (e.g. punctuation-boundary undo).
                    if (
                        sig in {"undo_then_edit", "undo_keep_literal"}
                        and target.lower() == auto_c.lower()
                        and typed.lower() != target.lower()
                    ):
                        ep["signal"] = "accepted_correction"
                        ep["filter_note"] = "reclassified_punctuation_undo_to_accepted"
                        sig = "accepted_correction"
                        stats["reclassified_punctuation_undo"] += 1
                        cleaned.append(ep)
                        stats["kept_clean_accepted"] += 1
                        continue

            # Reject if user selected a candidate or repaired, then immediately overwrote it
            next_left_0 = str(episodes[i + 1].get("left", "")) if i + 1 < len(episodes) else ""
            if sig == "candidate_selected" and (
                (
                    future_word
                    and future_word.lower() != target.lower()
                    and not future_word.lower().startswith(target.lower())
                )
                or (
                    not left
                    and next_left_0
                    and len(target) >= 4
                    and next_left_0.strip() != target
                    and target.lower().startswith(next_left_0.strip().lower())
                )
            ):
                ep["reject_reason"] = (
                    f"candidate_selected_overwritten_in_future:{target}->{future_word or next_left_0.strip()}"
                )
                rejected.append(ep)
                stats["rejected_overwritten_candidate_selection"] += 1
                continue

            if future_word and future_word.lower() != target.lower() and not future_word.lower().startswith(target.lower()):
                ep["reject_reason"] = f"repair_overwritten_in_future:{target}->{future_word}"
                rejected.append(ep)
                stats["rejected_overwritten_repair"] += 1
                continue

            # Filter 4: Mind-change / word insertion check
            if future_word and future_word.lower() == target.lower():
                anchor = (left + target + " ")[-36:]
                inserted_before = any(
                    (anchor in str(fe.get("left", "")))
                    and str(fe.get("left", ""))
                    .split(anchor, 1)[1]
                    .lower()
                    .startswith(auto_c.lower())
                    for fe in future_eps
                )
                if inserted_before:
                    ep["reject_reason"] = f"word_insertion_rephrase:{typed}->{target}+{auto_c}"
                    rejected.append(ep)
                    stats["rejected_mind_change_rephrase"] += 1
                    continue

            # Filter 5: Strict verified target lexicon & plausibility gate
            if not ok_target:
                ep["reject_reason"] = target_err or f"target_not_in_vocab:{target}"
                rejected.append(ep)
                stats["rejected_target_not_in_vocab"] += 1
                continue

            if not is_plausible_typo_or_prefix(typed, target, sig):
                ep["reject_reason"] = f"implausible_edit_distance:{typed}->{target}"
                rejected.append(ep)
                stats["rejected_implausible_distance"] += 1
                continue

            # Reject short-word mind-change rewrites where auto-commit already made a
            # 1-edit fix and the user replaced it with a 2-edit different-initial word
            # (e.g. typed='nad', auto='and' -> target='Has').
            if (
                min(len(typed), len(target)) <= 3
                and osa_distance(typed, target) >= 2
                and typed[0].lower() != target[0].lower()
                and auto_c
                and auto_c.lower() != typed.lower()
                and osa_distance(typed, auto_c) <= 1
            ):
                ep["reject_reason"] = f"short_word_mind_change:{typed}({auto_c})->{target}"
                rejected.append(ep)
                stats["rejected_mind_change_rephrase"] += 1
                continue

            # Deduplicate identical bursts
            dedup_key = (left[-32:], typed.lower(), target.lower(), sig)
            if dedup_key in seen_clean_keys:
                ep["reject_reason"] = "duplicate_burst_episode"
                rejected.append(ep)
                stats["rejected_duplicate_burst"] += 1
                continue
            seen_clean_keys.add(dedup_key)

            cleaned.append(ep)
            stats["kept_clean_repair"] += 1
            continue

        # Confirmation signals: accepted_correction & unchallenged_keep
        if sig == "accepted_correction":
            if target_norm not in verified_vocab:
                ep["reject_reason"] = f"accepted_nonword:{target}"
                rejected.append(ep)
                stats["rejected_unverified_confirmation"] += 1
                continue
            if future_word and future_word.lower() != target.lower():
                ep["reject_reason"] = f"accepted_overwritten_later:{target}->{future_word}"
                rejected.append(ep)
                stats["rejected_overwritten_confirmation"] += 1
                continue
            cleaned.append(ep)
            stats["kept_clean_accepted"] += 1
            continue

        if sig == "unchallenged_keep":
            # Filter 6: Drop unchallenged_keep if the word is an unknown typo (rather than
            # guessing an ambiguous target), an obscure 2-letter abbreviation (overwhelmingly
            # unfixed typos like 'ir', 'ut', 'ww', 'th', 'ro', 'od'), a bare contraction
            # (e.g. 'wont', 'dont'), an obscure <=3-letter non-CNG word (e.g. 'fro', 'dix',
            # 'blu', 'tha'), or was later edited.
            if target_norm not in verified_vocab:
                ep["reject_reason"] = f"unchallenged_unknown_typo:{target}"
                rejected.append(ep)
                stats["rejected_unchallenged_typo"] += 1
                continue
            if len(target_norm) == 2 and target_norm not in COMMON_TWO_LETTER_WORDS:
                ep["reject_reason"] = f"unchallenged_obscure_two_letter:{target}"
                rejected.append(ep)
                stats["rejected_unchallenged_typo"] += 1
                continue
            if target_norm in BARE_CONTRACTION_FORMS:
                ep["reject_reason"] = f"unchallenged_bare_contraction:{target}"
                rejected.append(ep)
                stats["rejected_unchallenged_typo"] += 1
                continue
            if len(target_norm) <= 3 and target_norm not in cng_spellings:
                ep["reject_reason"] = f"unchallenged_obscure_short_word:{target}"
                rejected.append(ep)
                stats["rejected_unchallenged_typo"] += 1
                continue
            if future_word and future_word.lower() != target.lower():
                ep["reject_reason"] = f"unchallenged_overwritten_later:{target}->{future_word}"
                rejected.append(ep)
                stats["rejected_overwritten_confirmation"] += 1
                continue
            cleaned.append(ep)
            stats["kept_clean_unchallenged"] += 1

    import math

    for ep in cleaned:
        b_left = extract_bounded_left(str(ep.get("left", "")))
        ep["bounded_left"] = b_left
        ep["bounded_sentence_start"] = b_left.strip() == ""
        t_norm = str(ep.get("target", "")).lower().replace("’", "'")
        ep["target_in_cng_vocab"] = all(tok in cng_spellings for tok in t_norm.split(" "))
        pts = ep.get("points") or []
        ctrs = ep.get("centers") or []
        typed_str = str(ep.get("typed", ""))
        ep["touch_valid"] = (
            isinstance(ctrs, list)
            and len(ctrs) == 52
            and isinstance(pts, list)
            and len(pts) == 2 * len(typed_str)
            and len(typed_str) > 0
            and all(isinstance(v, (int, float)) and math.isfinite(v) for v in ctrs)
            and all(isinstance(v, (int, float)) and math.isfinite(v) for v in pts)
        )
        ep["is_completion_tap"] = (
            ep.get("signal") == "candidate_selected"
            and len(t_norm) - len(typed_str) >= 2
            and " " not in t_norm
        )

    return cleaned, rejected, dict(stats)


def main() -> None:
    if not DEFAULT_EPISODES_FILE.exists():
        print(f"No episodes file at {DEFAULT_EPISODES_FILE}")
        return
    raw_eps = [
        json.loads(line)
        for line in DEFAULT_EPISODES_FILE.read_text(encoding="utf-8").splitlines()
        if line.strip()
    ]
    cleaned, rejected, stats = filter_episodes(raw_eps)

    DEFAULT_CLEAN_FILE.write_text(
        "\n".join(json.dumps(e, ensure_ascii=False) for e in cleaned) + "\n",
        encoding="utf-8",
    )
    DEFAULT_REJECTED_FILE.write_text(
        "\n".join(json.dumps(e, ensure_ascii=False) for e in rejected) + "\n",
        encoding="utf-8",
    )

    print(f"Raw episodes:      {len(raw_eps)}")
    print(f"Cleaned episodes:  {len(cleaned)}")
    print(f"Rejected episodes: {len(rejected)}")
    print("Filter breakdown:", json.dumps(stats, indent=2))


if __name__ == "__main__":
    main()

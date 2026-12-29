#!/usr/bin/env python3
"""Evaluate ngram_probe on the frozen user_chat_eval.jsonl benchmark."""
from __future__ import annotations

import argparse
import json
import subprocess
from collections import defaultdict
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_EVAL = ROOT / "config" / "autocorrect_eval_v5" / "user_chat_eval.jsonl"
DEFAULT_MODEL = ROOT / "app" / "src" / "main" / "assets" / "language_model" / "model.cng"
DEFAULT_PROBE = ROOT / "build" / "host-probes" / "release" / "ngram_probe"


def norm(s: str | None) -> str:
    return (s or "").strip().replace("’", "'").casefold()


def f05(tp: int, fp: int, fn: int) -> float:
    denom = 1.25 * tp + fp + 0.25 * fn
    return (1.25 * tp / denom) if denom > 0 else 0.0


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--eval", type=Path, default=DEFAULT_EVAL)
    p.add_argument("--probe", type=Path, default=DEFAULT_PROBE)
    p.add_argument("--model", type=Path, default=DEFAULT_MODEL)
    p.add_argument("--with-context-revision", action="store_true", help="Apply right-context reconsideration when uncommitted and right text is present.")
    p.add_argument("--show-misses", action="store_true")
    args = p.parse_args()

    cases = [json.loads(l) for l in args.eval.read_text(encoding="utf-8").splitlines() if l.strip()]
    reqs = "\n".join(json.dumps({"left": c["left"], "typed": c["typed"], "spelling_limit": 8}) for c in cases) + "\n"
    proc = subprocess.run([str(args.probe), str(args.model)], input=reqs, text=True, capture_output=True, check=True)
    outs = [json.loads(l) for l in proc.stdout.splitlines() if l.strip()]

    if args.with_context_revision:
        rev_indices = [i for i, (c, o) in enumerate(zip(cases, outs)) if not o.get("correction") and c.get("right")]
        if rev_indices:
            r_reqs = "\n".join(
                json.dumps({"left": cases[i]["left"], "typed": cases[i]["typed"], "right": cases[i]["right"], "reconsider": True, "spelling_limit": 8})
                for i in rev_indices
            ) + "\n"
            r_proc = subprocess.run([str(args.probe), str(args.model)], input=r_reqs, text=True, capture_output=True, check=True)
            r_outs = [json.loads(l) for l in r_proc.stdout.splitlines() if l.strip()]
            for i, ro in zip(rev_indices, r_outs, strict=True):
                if ro.get("correction"):
                    outs[i]["correction"] = ro["correction"]

    tp = fp = fn = clean_total = clean_damaged = wrong_typo = top1_hits = top8_hits = 0
    by_cat: dict[str, dict[str, int]] = defaultdict(lambda: {"total": 0, "ok": 0, "top1": 0})
    misses, clean_dmg_list, wrong_list = [], [], []

    for c, o in zip(cases, outs, strict=True):
        t = norm(c["typed"])
        tgt = norm(c["target"])
        corr = norm(o.get("correction"))
        pred = corr if corr else t
        cands = [norm(x.get("word")) for x in o.get("candidates", [])]
        cat = c["category"]
        by_cat[cat]["total"] += 1
        if t != tgt:
            if cands and cands[0] == tgt:
                top1_hits += 1
                by_cat[cat]["top1"] += 1
            if tgt in cands[:8]:
                top8_hits += 1
            if pred == tgt:
                tp += 1
                by_cat[cat]["ok"] += 1
            elif pred == t:
                fn += 1
                misses.append((cat, c["typed"], c["target"], cands[:3]))
            else:
                fp += 1
                wrong_typo += 1
                wrong_list.append((cat, c["typed"], c["target"], o.get("correction")))
        else:
            clean_total += 1
            if pred == t:
                by_cat[cat]["ok"] += 1
            else:
                fp += 1
                clean_damaged += 1
                clean_dmg_list.append((cat, c["typed"], o.get("correction")))

    typos = tp + fn + wrong_typo
    summary = {
        "cases": len(cases),
        "typos": typos,
        "clean": clean_total,
        "tp": tp,
        "fn": fn,
        "wrong_typo_fp": wrong_typo,
        "clean_damaged": clean_damaged,
        "f05": round(f05(tp, fp, fn), 4),
        "recall": round(tp / max(typos, 1), 4),
        "top1_recall": round(top1_hits / max(typos, 1), 4),
        "top8_recall": round(top8_hits / max(typos, 1), 4),
        "by_category": dict(by_cat),
    }
    print(json.dumps(summary, indent=2))
    if args.show_misses:
        print(f"\nClean damaged ({len(clean_dmg_list)}):")
        for r in clean_dmg_list: print(" ", r)
        print(f"\nWrong typo edits ({len(wrong_list)}):")
        for r in wrong_list: print(" ", r)
        print(f"\nMissed typos ({len(misses)}):")
        for r in misses: print(" ", r)


if __name__ == "__main__":
    main()

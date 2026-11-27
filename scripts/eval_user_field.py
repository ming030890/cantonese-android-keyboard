#!/usr/bin/env python3
"""Evaluate ngram_probe on the frozen chronological user field eval split."""
from __future__ import annotations

import argparse
import json
import subprocess
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_EVAL = ROOT / "config" / "autocorrect_eval_v5" / "user_field_eval.jsonl"
DEFAULT_MODEL = ROOT / "app" / "src" / "main" / "assets" / "language_model" / "model.cng"
DEFAULT_PROBE = ROOT / "build" / "host-probes" / "release" / "ngram_probe"

REPAIR_SIGNALS = {
    "backspace_retype_repair",
    "backspace_then_select",
    "candidate_selected",
    "undo_then_edit",
    "cursor_inspect_repair",
}


def f05(tp: int, fp: int, fn: int) -> float:
    denom = 1.25 * tp + fp + 0.25 * fn
    return (1.25 * tp / denom) if denom > 0 else 0.0


def norm(s: str | None) -> str:
    return (s or "").strip().replace("’", "'").casefold()


def score(cases: list[dict[str, Any]], outputs: list[dict[str, Any]]) -> dict[str, Any]:
    tp = fp = fn = clean_total = clean_damaged = typo_total = 0
    top1_hits = top8_hits = 0
    repair_total = repair_fixed = repair_top1 = 0
    comp_tap_total = comp_tap_top3 = comp_tap_top8 = 0
    clean_damage_examples: list[dict[str, Any]] = []
    missed_repairs: list[dict[str, Any]] = []
    wrong_typo_edits: list[dict[str, Any]] = []
    latencies_ms: list[float] = []

    for c, o in zip(cases, outputs, strict=True):
        if "elapsedMicros" in o:
            latencies_ms.append(float(o["elapsedMicros"]) / 1000.0)
        typed = norm(c["typed"])
        target = norm(c["target"])
        corr = norm(o.get("correction"))
        predicted = corr if corr else typed
        changed = predicted != typed
        is_typo = typed != target
        sig = str(c.get("signal", ""))
        cands = [norm(x.get("word")) for x in o.get("candidates", [])]

        # Mid-word prefix completion taps (candidate_selected with len(target)-len(typed)>=2)
        # are evaluated on candidate strip recall rather than space auto-commit.
        if c.get("is_completion_tap"):
            comp_tap_total += 1
            if target in cands[:3]:
                comp_tap_top3 += 1
            if target in cands[:8]:
                comp_tap_top8 += 1
            continue

        if is_typo:
            typo_total += 1
            if cands and cands[0] == target:
                top1_hits += 1
            if target in cands[:8]:
                top8_hits += 1
            if sig in REPAIR_SIGNALS:
                repair_total += 1
                if cands and cands[0] == target:
                    repair_top1 += 1
            if changed:
                if predicted == target:
                    tp += 1
                    if sig in REPAIR_SIGNALS:
                        repair_fixed += 1
                else:
                    fp += 1
                    wrong_typo_edits.append({
                        "left": c["left"][-30:], "typed": c["typed"], "target": c["target"],
                        "predicted": o.get("correction"), "signal": sig,
                    })
            else:
                fn += 1
                if sig in REPAIR_SIGNALS:
                    missed_repairs.append({
                        "left": c["left"][-30:], "typed": c["typed"], "target": c["target"],
                        "top1": o.get("candidates", [{}])[0].get("word") if o.get("candidates") else None,
                        "signal": sig,
                    })
        else:
            clean_total += 1
            if changed:
                fp += 1
                clean_damaged += 1
                clean_damage_examples.append({
                    "left": c["left"][-30:], "typed": c["typed"], "predicted": o.get("correction"),
                    "signal": sig,
                })

    prec = tp / (tp + fp) if (tp + fp) > 0 else 1.0
    rec = tp / (tp + fn) if (tp + fn) > 0 else 0.0
    lat_sorted = sorted(latencies_ms)
    med_ms = lat_sorted[len(lat_sorted) // 2] if lat_sorted else 0.0
    p95_ms = lat_sorted[int(0.95 * (len(lat_sorted) - 1))] if lat_sorted else 0.0
    return {
        "cases": typo_total + clean_total,
        "typos": typo_total,
        "clean": clean_total,
        "tp": tp,
        "fp": fp,
        "fn": fn,
        "f05": f05(tp, fp, fn),
        "precision": prec,
        "recall": rec,
        "clean_damaged": clean_damaged,
        "clean_damage_per_1000": (1000.0 * clean_damaged / clean_total) if clean_total else 0.0,
        "top1_recall": top1_hits / typo_total if typo_total else 0.0,
        "top8_recall": top8_hits / typo_total if typo_total else 0.0,
        "explicit_repairs_total": repair_total,
        "explicit_repairs_fixed": repair_fixed,
        "explicit_repairs_top1": repair_top1,
        "completion_taps_total": comp_tap_total,
        "completion_taps_top3": comp_tap_top3,
        "completion_taps_top8": comp_tap_top8,
        "median_ms": round(med_ms, 3),
        "p95_ms": round(p95_ms, 3),
        "clean_damage_examples": clean_damage_examples,
        "wrong_typo_edits": wrong_typo_edits,
        "missed_repairs": missed_repairs,
    }


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--eval", type=Path, default=DEFAULT_EVAL)
    p.add_argument("--probe", type=Path, default=DEFAULT_PROBE)
    p.add_argument("--model", type=Path, default=DEFAULT_MODEL)
    p.add_argument("--with-touch", action="store_true", help="Pass recorded touch centers+points when touch_valid.")
    p.add_argument("--output", type=Path, default=None)
    args = p.parse_args()

    cases = [json.loads(l) for l in args.eval.read_text(encoding="utf-8").splitlines() if l.strip()]
    req_lines = []
    for c in cases:
        req: dict[str, Any] = {"left": c["left"], "typed": c["typed"], "spelling_limit": 8, "timing": True}
        if args.with_touch and c.get("touch_valid", True) and c.get("centers") and c.get("points") and len(c["points"]) == 2 * len(c["typed"]):
            req["centers"] = c["centers"]
            req["points"] = c["points"]
        req_lines.append(json.dumps(req, ensure_ascii=False))
    reqs = "\n".join(req_lines) + "\n"
    proc = subprocess.run(
        [str(args.probe), str(args.model)],
        input=reqs,
        text=True,
        capture_output=True,
        check=True,
        timeout=120,
    )
    outputs = [json.loads(l) for l in proc.stdout.splitlines() if l.strip()]
    report = score(cases, outputs)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    summary = {k: v for k, v in report.items() if not isinstance(v, list)}
    print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    main()

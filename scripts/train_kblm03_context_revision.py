#!/usr/bin/env python3
"""
Train the 9-feature logistic right-context revision acceptance model from
quarantined full sentences in `build/acceptance-refit-2026-10-21/cases.jsonl`.

Strict anti-overfitting & Bitter-Lesson discipline:
  - Uses ONLY quarantined `train` + `selection` sentences (zero overlap with
    v4 frozen, ITE dev/conf, mixed product sessions, user_field_eval, or user_chat_eval).
  - Trains ONLY on words where the left-only engine did NOT already auto-commit
    (matching production ContextRevisionWindow).
  - Zero hardcoded `if known` rules: the 9-feature model learns from data how to
    weigh left_logit, known, typed_in_scowl, right_word_count, and exact causal PMI.
  - Threshold is calibrated strictly on `selection` with `max_clean_fp = 0`.
"""
from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path
from typing import Any

import numpy as np
import torch
import torch.nn as nn

SCRIPTS_DIR = Path(__file__).resolve().parent
PROJECT_DIR = SCRIPTS_DIR.parent
REPO_ROOT = PROJECT_DIR.parent
sys.path.insert(0, str(SCRIPTS_DIR))

from iterate_english_policy import f05, split
from train_kblm03_acceptance_24f import CACHE_DIR, MODEL_CNG, NGRAM_PROBE, load_quarantine_keys

PROD_REVISION_JSON = (
    REPO_ROOT / "QwenASR" / "crates" / "cantonese-ngram" / "src" / "english_revision_acceptance.json"
)
USER_CHAT_EVAL = PROJECT_DIR / "config" / "autocorrect_eval_v5" / "user_chat_eval.jsonl"

FEATURE_NAMES_9 = [
    "left_logit",
    "known",
    "typed_in_scowl",
    "right_word_count",
    "best_pmi",
    "pmi_over_lit",
    "pmi_margin",
    "joint_bayes_log_odds",
    "joint_score_over_lit",
]


def load_full_quarantine() -> set[tuple[str, str]]:
    q = set(load_quarantine_keys())
    if USER_CHAT_EVAL.exists():
        for line in USER_CHAT_EVAL.read_text(encoding="utf-8").splitlines():
            if not line.strip():
                continue
            r = json.loads(line)
            q.add((" ".join(r["left"].casefold().split()), r["typed"].casefold()))
    return q


def build_right_context_pairs(quarantine: set[tuple[str, str]]) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    rows = [
        json.loads(l)
        for l in (PROJECT_DIR / "build" / "acceptance-refit-2026-10-21" / "cases.jsonl")
        .read_text(encoding="utf-8")
        .splitlines()
        if l.strip()
    ]
    by_group: dict[tuple[str, str], list[dict[str, Any]]] = {}
    for r in rows:
        if r.get("source") != "real":
            continue
        part = split(r["group"])
        if part not in {"train", "selection"}:
            continue
        by_group.setdefault((part, r["group"]), []).append(r)

    out: dict[str, list[dict[str, Any]]] = {"train": [], "selection": []}
    for (part, grp), items in by_group.items():
        full = max(((it["left"] + it["target"]).strip() for it in items), key=len)
        full_lower = full.lower()
        for it in items:
            left, typed, target = it["left"], it["typed"], it["target"]
            k = (" ".join(left.casefold().split()), typed.casefold())
            if k in quarantine:
                continue
            prefix = (left + target).lower()
            if full_lower.startswith(prefix) and len(full) > len(prefix):
                rest = full[len(prefix):]
                if rest.startswith(" "):
                    rwords = rest.strip().split()
                    if rwords:
                        out[part].append({"left": left, "typed": typed, "target": target, "right": rwords[0]})
                        if len(rwords) >= 2:
                            out[part].append({
                                "left": left, "typed": typed, "target": target,
                                "right": f"{rwords[0]} {rwords[1]}",
                            })
    return out["train"], out["selection"]


def run_probe(cases: list[dict[str, Any]], reconsider: bool, cache_path: Path) -> list[dict[str, Any]]:
    if cache_path.exists():
        lines = [l for l in cache_path.read_text(encoding="utf-8").splitlines() if l.strip()]
        if len(lines) == len(cases):
            return [json.loads(l) for l in lines]
    reqs = []
    for c in cases:
        req: dict[str, Any] = {"left": c["left"], "typed": c["typed"], "spelling_limit": 8}
        if reconsider:
            req["right"] = c["right"]
            req["reconsider"] = True
        reqs.append(json.dumps(req, ensure_ascii=False))
    proc = subprocess.run(
        [str(NGRAM_PROBE), str(MODEL_CNG)],
        input="\n".join(reqs) + "\n",
        text=True,
        capture_output=True,
        check=True,
        timeout=300,
    )
    cache_path.parent.mkdir(parents=True, exist_ok=True)
    cache_path.write_text(proc.stdout, encoding="utf-8")
    return [json.loads(l) for l in proc.stdout.splitlines() if l.strip()]


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--clean-weight", type=float, default=4.0)
    p.add_argument("--wrong-typo-weight", type=float, default=0.35)
    p.add_argument("--l2", type=float, default=0.05)
    p.add_argument("--max-clean-fp", type=int, default=0)
    p.add_argument("--apply", action="store_true")
    p.add_argument("--refresh-cache", action="store_true")
    args = p.parse_args()

    quarantine = load_full_quarantine()
    tr_cases, sel_cases = build_right_context_pairs(quarantine)
    all_cases = tr_cases + sel_cases
    print(f"Quarantined right-context pairs: train={len(tr_cases)}, selection={len(sel_cases)}")

    left_cache = CACHE_DIR / "kblm03_ctxrev_left_cache.jsonl"
    rev_cache = CACHE_DIR / "kblm03_ctxrev_right_cache.jsonl"
    if args.refresh_cache:
        left_cache.unlink(missing_ok=True)
        rev_cache.unlink(missing_ok=True)

    left_outs = run_probe(all_cases, reconsider=False, cache_path=left_cache)
    rev_outs = run_probe(all_cases, reconsider=True, cache_path=rev_cache)

    def collect(cases, l_outs, r_outs):
        X, y, w, meta = [], [], [], []
        for c, lo, ro in zip(cases, l_outs, r_outs, strict=True):
            # ContextRevisionWindow only revises words that were NOT auto-committed at space.
            if lo.get("correction"):
                continue
            feats = ro.get("revisionFeatures")
            cands = ro.get("candidates") or []
            if not feats or not cands:
                continue
            topw = cands[0]["word"].strip().lower()
            typed = c["typed"].strip().lower()
            target = c["target"].strip().lower()
            is_typo = typed != target
            hit = is_typo and topw == target
            X.append(feats)
            y.append(1.0 if hit else 0.0)
            if hit:
                w.append(1.0)
            elif not is_typo:
                w.append(args.clean_weight)
            else:
                w.append(args.wrong_typo_weight)
            meta.append((is_typo, hit, c["typed"], c["target"], topw, c["right"]))
        return np.array(X, dtype=np.float64), np.array(y, dtype=np.float64), np.array(w, dtype=np.float64), meta

    n_tr = len(tr_cases)
    X_tr, y_tr, w_tr, tr_meta = collect(tr_cases, left_outs[:n_tr], rev_outs[:n_tr])
    X_sel, y_sel, w_sel, sel_meta = collect(sel_cases, left_outs[n_tr:], rev_outs[n_tr:])
    print(f"Uncommitted train={len(X_tr)} (hits={int(y_tr.sum())}), selection={len(X_sel)} (hits={int(y_sel.sum())})")

    means = X_tr.mean(axis=0)
    scales = np.maximum(X_tr.std(axis=0), 1e-6)
    X_tr_n = torch.tensor((X_tr - means) / scales, dtype=torch.float32)
    y_t = torch.tensor(y_tr, dtype=torch.float32)
    w_t = torch.tensor(w_tr, dtype=torch.float32)
    X_sel_n = torch.tensor((X_sel - means) / scales, dtype=torch.float32)

    torch.manual_seed(20261229)
    linear = nn.Linear(9, 1)
    opt = torch.optim.LBFGS(linear.parameters(), lr=0.5, max_iter=200)
    bce = nn.BCEWithLogitsLoss(reduction="none")

    def closure():
        opt.zero_grad()
        logits = linear(X_tr_n).squeeze(-1)
        loss = (bce(logits, y_t) * w_t).mean() + 0.5 * args.l2 * (linear.weight ** 2).sum()
        loss.backward()
        return loss

    opt.step(closure)

    with torch.no_grad():
        sel_probs = torch.sigmoid(linear(X_sel_n).squeeze(-1)).numpy()

    best = None
    for thr in np.linspace(0.30, 0.98, 137):
        tp = fp = fn = clean_fp = wrong_fp = 0
        for prob, (is_t, hit, *_rest) in zip(sel_probs, sel_meta):
            acc = prob >= thr
            if is_t:
                if acc:
                    if hit:
                        tp += 1
                    else:
                        fp += 1
                        wrong_fp += 1
                else:
                    fn += 1
            else:
                if acc:
                    fp += 1
                    clean_fp += 1
        if clean_fp <= args.max_clean_fp:
            # Maximize utility U = tp - 0.5 * wrong_fp (tie-break by F0.5, higher thr)
            u = tp - 0.5 * wrong_fp
            key = (u, f05(tp, fp, fn), float(thr))
            if best is None or key > best[0]:
                best = (key, float(thr), tp, wrong_fp, clean_fp, fn, f05(tp, fp, fn))

    assert best is not None
    _, best_thr, tp, wrong_fp, clean_fp, fn, f05_val = best
    w_vec = [float(linear.bias.item())] + [float(v) for v in linear.weight.detach().numpy().reshape(-1)]
    print(f"Fitted 9-feature logreg weights (bias + 9):")
    print(f"  bias = {w_vec[0]:+.4f}")
    for name, val in zip(FEATURE_NAMES_9, w_vec[1:]):
        print(f"  {name:22} = {val:+.4f}")
    print(
        f"\nSelection (thr={best_thr:.4f}): tp={tp} wrong_typo_fp={wrong_fp} clean_fp={clean_fp} "
        f"fn={fn} F0.5={f05_val:.4f}"
    )

    if args.apply:
        out = {
            "schema": "shared-english-revision-acceptance-v1-logreg",
            "features": FEATURE_NAMES_9,
            "means": [float(v) for v in means],
            "scales": [float(v) for v in scales],
            "weights": w_vec,
            "threshold": best_thr,
            "provenance": {
                "method": "9-feature L2 logistic regression on quarantined uncommitted full-sentence right-context pairs",
                "clean_weight": args.clean_weight,
                "wrong_typo_weight": args.wrong_typo_weight,
                "l2": args.l2,
                "max_clean_fp": args.max_clean_fp,
            },
        }
        PROD_REVISION_JSON.write_text(json.dumps(out, indent=2) + "\n", encoding="utf-8")
        print(f"Wrote calibrated right-context revision model to {PROD_REVISION_JSON}")


if __name__ == "__main__":
    main()

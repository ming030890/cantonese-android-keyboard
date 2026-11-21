#!/usr/bin/env python3
"""
Train the 24-feature 24-24-1 ReLU English acceptance FFN on KBLM03 scores.

Features (24 total — zero hardcoded rules):
  0..21: existing 22 features (LM score, literal score [disabled], score_over_literal,
         raw/penalized runner margins, known_word, lengths, edits, edit_ratio,
         QWERTY neighbor/other/swap/extra/missing, first_diff, is_space_split,
         observed_apostrophe, completed_chars, typed_in_scowl, candidate_in_scowl)
  22:    mid_sentence_cap (1.0 if typed starts uppercase mid-sentence, else 0.0)
  23:    channel_cost (learned 29x29 character confusion cost from channel.json, clamped to 20.0)

Training data:
  - `train` split of `build/acceptance-refit-2026-10-21/cases.jsonl` (quarantined against
    v4 frozen eval, ITE dev/conf, and mixed product sessions)
  - Strict-cleaned user episodes from `data/user_autocorrect/episodes_clean.jsonl`
Calibration:
  - F0.5 threshold calibrated strictly on the held-out `selection` split.
"""
from __future__ import annotations

import argparse
import hashlib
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

import autocorrect_iterative_daemon as daemon
from iterate_english_policy import f05, split

CNG_SRC = REPO_ROOT / "QwenASR" / "crates" / "cantonese-ngram" / "src"
PROD_ACCEPTANCE_JSON = CNG_SRC / "english_acceptance.json"
PROD_CHANNEL_JSON = CNG_SRC / "english_channel_data" / "channel.json"
MODEL_CNG = PROJECT_DIR / "app" / "src" / "main" / "assets" / "language_model" / "model.cng"
NGRAM_PROBE = PROJECT_DIR / "build" / "host-probes" / "release" / "ngram_probe"
CACHE_DIR = PROJECT_DIR / "build" / "user-iterative-training"

FEATURE_NAMES_24 = [
    "raw_lm_score",
    "literal_score",
    "score_over_literal",
    "raw_runner_margin",
    "penalized_runner_margin",
    "known_word",
    "typed_len",
    "candidate_len",
    "len_diff",
    "total_edits",
    "edit_ratio",
    "neighbor_replacements",
    "other_replacements",
    "swap_or_alternation",
    "extra_character",
    "missing_character",
    "first_character_change",
    "is_space_split",
    "observed_apostrophe",
    "completed_chars",
    "typed_in_scowl",
    "candidate_in_scowl",
    "mid_sentence_cap",
    "channel_cost",
]


def _char_id(ch: str) -> int:
    o = ord(ch)
    if 97 <= o <= 122:
        return o - 97 + 1
    if ch == "'":
        return 27
    if ch == " ":
        return 28
    return 0


def channel_edit_cost(channel: dict[str, Any], observed: str, intended: str, cap: float = 20.0) -> float:
    obs = observed.lower().replace("’", "'")
    tgt = intended.lower().replace("’", "'")
    n, m = len(obs), len(tgt)
    if n > 32 or m > 32:
        return cap
    sub = channel["substitution"]
    dele = channel["deletion"]
    ins = channel["insertion"]
    trans = channel["transposition"]
    obs_ids = [_char_id(c) for c in obs]
    tgt_ids = [_char_id(c) for c in tgt]
    dp = [[0.0] * (m + 1) for _ in range(n + 1)]
    for i in range(n + 1):
        for j in range(m + 1):
            if i == 0 and j == 0:
                continue
            v = 1e30
            if i > 0:
                p = obs_ids[i - 2] if i > 1 else 0
                c = dp[i - 1][j] + ins[p][obs_ids[i - 1]]
                if c < v:
                    v = c
            if j > 0:
                rep = (j > 1 and tgt[j - 2] == tgt[j - 1]) or (j < m and tgt[j] == tgt[j - 1])
                c = dp[i][j - 1] + dele[tgt_ids[j - 1]][1 if rep else 0]
                if c < v:
                    v = c
            if i > 0 and j > 0:
                c = dp[i - 1][j - 1] + sub[tgt_ids[j - 1]][obs_ids[i - 1]]
                if c < v:
                    v = c
            if i > 1 and j > 1 and obs[i - 1] == tgt[j - 2] and obs[i - 2] == tgt[j - 1]:
                c = dp[i - 2][j - 2] + trans[tgt_ids[j - 2]][tgt_ids[j - 1]]
                if c < v:
                    v = c
            dp[i][j] = v
    return min(float(np.float32(dp[n][m])), cap)


def mid_sentence_cap_feature(left: str, typed: str) -> float:
    cap1 = bool(typed) and typed[0].isupper()
    t_end = left.rstrip()
    is_sent_start = t_end.endswith((".", "?", "!", "\n"))
    sentence_start = (not left.strip()) or is_sent_start or left.rstrip(" \t").endswith("\n")
    return 1.0 if (cap1 and not sentence_start) else 0.0


def extract_24_features(
    left: str,
    typed: str,
    out: dict[str, Any],
    channel: dict[str, Any],
    margin_cap: float = 20.0,
) -> tuple[np.ndarray | None, str | None]:
    if len(typed) < 2:
        return None, None
    cands = out.get("candidates", [])
    surfaces = {e["word"] for e in out.get("apostropheEvidence", [])}
    non_lit = [
        c for c in cands
        if str(c["word"]).lower() != typed.lower() and str(c["word"]) not in surfaces
    ]
    if not non_lit:
        return None, None
    c0 = non_lit[0]
    if len(str(c0["word"])) < 2:
        return None, None
    known = bool(out.get("known", False))
    lit = out.get("literalScore")
    if known and lit is None:
        return None, None
    c1 = non_lit[1] if len(non_lit) > 1 else None
    f22 = daemon.extract_exact_22_features(
        typed=typed, known=known, cand=c0, runner=c1, lit_score=lit, margin_cap=margin_cap
    )
    msc = mid_sentence_cap_feature(left, typed)
    ch_cost = channel_edit_cost(channel, typed, str(c0["word"]), cap=margin_cap)
    f24 = np.concatenate([f22, np.array([msc, ch_cost], dtype=np.float64)])
    return f24, str(c0["word"])


def load_quarantine_keys() -> set[tuple[str, str]]:
    keys: set[tuple[str, str]] = set()
    for path in (
        PROJECT_DIR / "build" / "autocorrect-eval-v4" / "frozen" / "cases.jsonl",
        PROJECT_DIR / "config" / "autocorrect_eval_v5" / "user_field_eval.jsonl",
    ):
        if path.exists():
            for line in path.read_text(encoding="utf-8").splitlines():
                if not line.strip():
                    continue
                c = json.loads(line)
                keys.add((" ".join(c["left"].casefold().split()), c["typed"].casefold()))
    return keys


def probe_batch(cases: list[dict[str, Any]], cache_path: Path) -> list[dict[str, Any]]:
    if cache_path.exists():
        lines = [l for l in cache_path.read_text(encoding="utf-8").splitlines() if l.strip()]
        if len(lines) == len(cases):
            return [json.loads(l) for l in lines]
    reqs = "".join(
        json.dumps({"left": c["left"], "typed": c["typed"], "spelling_limit": 8}, ensure_ascii=False) + "\n"
        for c in cases
    )
    proc = subprocess.run(
        [str(NGRAM_PROBE), str(MODEL_CNG)],
        input=reqs,
        text=True,
        capture_output=True,
        check=True,
        timeout=600,
    )
    out_lines = [l for l in proc.stdout.splitlines() if l.strip()]
    assert len(out_lines) == len(cases), f"Probe count mismatch: {len(out_lines)} != {len(cases)}"
    cache_path.parent.mkdir(parents=True, exist_ok=True)
    cache_path.write_text("\n".join(out_lines) + "\n", encoding="utf-8")
    return [json.loads(l) for l in out_lines]


class AcceptanceFFN(nn.Module):
    def __init__(self, in_dim: int = 24, hidden_dim: int = 24) -> None:
        super().__init__()
        self.fc1 = nn.Linear(in_dim, hidden_dim)
        self.relu = nn.ReLU()
        self.fc2 = nn.Linear(hidden_dim, 1)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        return self.fc2(self.relu(self.fc1(x))).squeeze(-1)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--epochs", type=int, default=40)
    parser.add_argument("--seed", type=int, default=20261121)
    parser.add_argument("--user-weight", type=float, default=2.0)
    parser.add_argument("--neg-weight", type=float, default=1.0)
    parser.add_argument("--fbeta", type=float, default=0.5)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()

    torch.manual_seed(args.seed)
    np.random.seed(args.seed)

    channel = json.loads(PROD_CHANNEL_JSON.read_text(encoding="utf-8"))
    quarantine = load_quarantine_keys()

    # 1. Load train + selection from acceptance-refit (excluding evaluation & v4 overlap)
    cases_path = PROJECT_DIR / "build" / "acceptance-refit-2026-10-21" / "cases.jsonl"
    raw_cases = [json.loads(l) for l in cases_path.read_text(encoding="utf-8").splitlines() if l.strip()]
    train_sel_cases = []
    for c in raw_cases:
        part = split(c["group"])
        if part not in {"train", "selection"}:
            continue
        k = (" ".join(c["left"].casefold().split()), c["typed"].casefold())
        if k in quarantine:
            continue
        c["_part"] = part
        train_sel_cases.append(c)

    print(f"Quarantined train+selection cases: {len(train_sel_cases)}", flush=True)
    probe_outs = probe_batch(train_sel_cases, CACHE_DIR / "kblm03_train_sel_probe_cache.jsonl")

    # 2. Load strict-cleaned user episodes
    user_eps = [
        json.loads(l)
        for l in (PROJECT_DIR / "data" / "user_autocorrect" / "episodes_clean.jsonl").read_text(encoding="utf-8").splitlines()
        if l.strip()
    ]
    user_cases = [{"left": e.get("left", ""), "typed": e.get("typed", "")} for e in user_eps]
    user_outs = probe_batch(user_cases, CACHE_DIR / "kblm03_user_probe_cache.jsonl")

    # Extract features
    X_tr, y_tr, w_tr = [], [], []
    X_sel, y_sel, sel_meta = [], [], []

    for c, o in zip(train_sel_cases, probe_outs):
        f24, topw = extract_24_features(c["left"], c["typed"], o, channel)
        if f24 is None or topw is None:
            continue
        is_typo = c["typed"].casefold() != c["target"].casefold()
        hit = is_typo and topw.casefold() == c["target"].casefold() and int(f24[19]) == 0
        if c["_part"] == "train":
            X_tr.append(f24)
            y_tr.append(1.0 if hit else 0.0)
            if int(f24[19]) > 0:
                w_tr.append(12.0)
            else:
                src_w = 2.0 if c.get("source") == "real" else 1.0
                w_tr.append(src_w * (1.0 if hit else args.neg_weight))
        else:
            if c.get("source") == "real":
                X_sel.append(f24)
                y_sel.append(1.0 if hit else 0.0)
                sel_meta.append((is_typo, hit))

    # Add strict-cleaned user episodes to train
    user_added = 0
    for ep, o in zip(user_eps, user_outs):
        sig = str(ep.get("signal", ""))
        typed = str(ep.get("typed", ""))
        target = str(ep.get("target", ""))
        f24, topw = extract_24_features(str(ep.get("left", "")), typed, o, channel)
        if f24 is None or topw is None:
            continue
        comp0 = int(f24[19])
        if comp0 > 0 and sig == "candidate_selected":
            continue
        if sig == "unchallenged_keep":
            X_tr.append(f24); y_tr.append(0.0); w_tr.append(args.user_weight * 1.5); user_added += 1
        elif sig in {"undo_keep_literal", "candidate_keep_literal"}:
            X_tr.append(f24); y_tr.append(0.0); w_tr.append(args.user_weight * 4.0); user_added += 1
        elif sig == "accepted_correction":
            if topw.casefold() == target.casefold() and comp0 == 0:
                X_tr.append(f24); y_tr.append(1.0); w_tr.append(args.user_weight * 0.5); user_added += 1
        else:
            if topw.casefold() == target.casefold() and comp0 == 0:
                X_tr.append(f24); y_tr.append(1.0); w_tr.append(args.user_weight * 1.5); user_added += 1
            elif topw.casefold() != target.casefold():
                X_tr.append(f24); y_tr.append(0.0); w_tr.append(args.user_weight * 2.0); user_added += 1

    X_tr_arr = np.vstack(X_tr)
    y_tr_arr = np.array(y_tr, dtype=np.float64)
    w_tr_arr = np.array(w_tr, dtype=np.float64)
    X_sel_arr = np.vstack(X_sel)
    y_sel_arr = np.array(y_sel, dtype=np.float64)

    print(f"Train samples: {len(X_tr_arr)} (incl {user_added} user), Selection samples: {len(X_sel_arr)}", flush=True)

    # Warm-start from base 22-feature production FFN so epoch 0 matches production bit-for-bit,
    # while columns 22 (mid_sentence_cap) and 23 (channel_cost) learn from zero initialization.
    base_22f_path = CACHE_DIR / "base_22f_acceptance.json"
    base_22f = json.loads(base_22f_path.read_text(encoding="utf-8"))
    means = np.zeros(24, dtype=np.float64)
    scales = np.ones(24, dtype=np.float64)
    means[:22] = np.array(base_22f["means"], dtype=np.float64)
    scales[:22] = np.array(base_22f["scales"], dtype=np.float64)
    means[22:] = X_tr_arr[:, 22:].mean(axis=0)
    scales[22:] = np.where(X_tr_arr[:, 22:].std(axis=0) < 1e-6, 1.0, X_tr_arr[:, 22:].std(axis=0))
    disabled = list(base_22f.get("disabled_input_indices", [1]))

    Z_tr = (X_tr_arr - means) / scales
    Z_sel = (X_sel_arr - means) / scales
    for d in disabled:
        Z_tr[:, d] = 0.0
        Z_sel[:, d] = 0.0

    model = AcceptanceFFN(24, 24)
    with torch.no_grad():
        w1_init = np.zeros((24, 24), dtype=np.float32)
        w1_init[:, :22] = np.array(base_22f["w1"], dtype=np.float32)
        model.fc1.weight.copy_(torch.tensor(w1_init))
        model.fc1.bias.copy_(torch.tensor(np.array(base_22f["b1"], dtype=np.float32)))
        model.fc2.weight.copy_(torch.tensor(np.array(base_22f["w2"], dtype=np.float32).reshape(1, 24)))
        model.fc2.bias.copy_(torch.tensor(np.array([float(base_22f["b2"])], dtype=np.float32)))
        for d in disabled:
            model.fc1.weight[:, d] = 0.0

    w1_anchor = model.fc1.weight.detach().clone()
    b1_anchor = model.fc1.bias.detach().clone()
    w2_anchor = model.fc2.weight.detach().clone()
    b2_anchor = model.fc2.bias.detach().clone()

    opt = torch.optim.AdamW(model.parameters(), lr=1e-3, weight_decay=0.0)
    sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=args.epochs)
    loss_fn = nn.BCEWithLogitsLoss(reduction="none")

    tX = torch.tensor(Z_tr, dtype=torch.float32)
    ty = torch.tensor(y_tr_arr, dtype=torch.float32)
    tw = torch.tensor(w_tr_arr, dtype=torch.float32)
    tX_sel = torch.tensor(Z_sel, dtype=torch.float32)

    batch_size = 512
    l2_anchor = 0.8
    for ep_i in range(args.epochs):
        perm = torch.randperm(len(tX))
        model.train()
        for start in range(0, len(tX), batch_size):
            idx = perm[start : start + batch_size]
            opt.zero_grad()
            logits = model(tX[idx])
            bce = (loss_fn(logits, ty[idx]) * tw[idx]).mean()
            reg = l2_anchor * (
                ((model.fc1.weight[:, :22] - w1_anchor[:, :22]) ** 2).mean()
                + ((model.fc1.bias - b1_anchor) ** 2).mean()
                + ((model.fc2.weight - w2_anchor) ** 2).mean()
                + 5.0 * ((model.fc2.bias - b2_anchor) ** 2).mean()
            ) + 0.01 * (model.fc1.weight[:, 22:] ** 2).mean()
            loss = bce + reg
            loss.backward()
            opt.step()
            with torch.no_grad():
                for d in disabled:
                    model.fc1.weight[:, d] = 0.0
        sched.step()

    # Calibrate threshold on selection split for F0.5
    model.eval()
    with torch.no_grad():
        sel_logits = model(tX_sel).numpy()
        sel_probs = 1.0 / (1.0 + np.exp(-np.clip(sel_logits, -30.0, 30.0)))

    total_typos_sel = sum(1 for is_typo, _ in sel_meta if is_typo)
    order = np.argsort(-sel_probs)
    tp = fp = 0
    best_f05 = -1.0
    best_thr = 0.75
    b2_f = args.fbeta * args.fbeta
    for pos, k in enumerate(order):
        is_typo, hit = sel_meta[k]
        if hit:
            tp += 1
        else:
            fp += 1
        if pos + 1 < len(order) and sel_probs[order[pos + 1]] == sel_probs[k]:
            continue
        denom = (1.0 + b2_f) * tp + fp + b2_f * (total_typos_sel - tp)
        score = ((1.0 + b2_f) * tp / denom) if denom > 0 else 0.0
        if score > best_f05:
            best_f05 = score
            best_thr = float(sel_probs[k])

    print(f"Selection calibrated F0.5={best_f05:.6f} at threshold={best_thr:.6f}", flush=True)

    # Export JSON
    w1 = model.fc1.weight.detach().cpu().numpy().astype(np.float64)
    b1 = model.fc1.bias.detach().cpu().numpy().astype(np.float64)
    w2 = model.fc2.weight.detach().cpu().numpy().reshape(-1).astype(np.float64)
    b2 = float(model.fc2.bias.detach().cpu().numpy()[0])
    for d in disabled:
        w1[:, d] = 0.0

    model_sha = hashlib.sha256(MODEL_CNG.read_bytes()).hexdigest()
    exported = {
        "schema": "shared-english-acceptance-v5-24f-kblm03-ffn",
        "model_sha256": model_sha,
        "architecture": "24-24-1-relu",
        "features": FEATURE_NAMES_24,
        "means": [round(float(v), 12) for v in means],
        "scales": [round(float(v), 12) for v in scales],
        "w1": [[round(float(v), 12) for v in row] for row in w1],
        "b1": [round(float(v), 12) for v in b1],
        "w2": [round(float(v), 12) for v in w2],
        "b2": round(float(b2), 12),
        "threshold": round(float(best_thr), 12),
        "margin_cap": 20.0,
        "minimum_observed_length": 2,
        "minimum_candidate_length": 2,
        "preserve_known_words": False,
        "disabled_input_indices": disabled,
    }
    out_path = CACHE_DIR / "english_acceptance_24f_candidate.json"
    out_path.write_text(json.dumps(exported, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote candidate to {out_path}")
    if args.apply:
        PROD_ACCEPTANCE_JSON.write_text(json.dumps(exported, indent=2) + "\n", encoding="utf-8")
        print(f"Applied to {PROD_ACCEPTANCE_JSON}")


if __name__ == "__main__":
    main()

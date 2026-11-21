#!/usr/bin/env python3
"""
Train the 25-feature 25-24-1 ReLU English acceptance FFN on KBLM03 scores.

Freezes the proven 22-feature base weights (columns 0..22, b1, w2, b2) and fits
the 3 new pure-ML feature columns strictly on quarantined TRAIN + user episodes:
  22: mid_sentence_cap    (1.0 if typed starts uppercase mid-sentence, else 0.0)
  23: best_channel_cost   (learned 29x29 character confusion cost of top candidate)
  24: channel_cost_margin (runner_channel_cost - best_channel_cost, clamped to [-20, 20])

Threshold and regularization are selected strictly on the held-out `selection`
split (zero leakage from v4 frozen eval, ITE dev/conf, or mixed sessions).
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

import numpy as np
import torch

SCRIPTS_DIR = Path(__file__).resolve().parent
PROJECT_DIR = SCRIPTS_DIR.parent
REPO_ROOT = PROJECT_DIR.parent
sys.path.insert(0, str(SCRIPTS_DIR))

import autocorrect_iterative_daemon as daemon
from iterate_english_policy import f05, split
from train_kblm03_acceptance_24f import (
    CACHE_DIR,
    FEATURE_NAMES_24,
    PROD_ACCEPTANCE_JSON,
    PROD_CHANNEL_JSON,
    channel_edit_cost,
    load_quarantine_keys,
    mid_sentence_cap_feature,
    probe_batch,
)

FEATURE_NAMES_25 = FEATURE_NAMES_24[:-1] + ["best_channel_cost", "channel_cost_margin"]


def extract_25_features(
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
    best_ch = channel_edit_cost(channel, typed, str(c0["word"]), cap=margin_cap)
    if c1 is not None:
        runner_ch = channel_edit_cost(channel, typed, str(c1["word"]), cap=margin_cap)
        ch_margin = float(np.clip(runner_ch - best_ch, -margin_cap, margin_cap))
    else:
        ch_margin = margin_cap
    f25 = np.concatenate([f22, np.array([msc, best_ch, ch_margin], dtype=np.float64)])
    return f25, str(c0["word"])


def eval_selection(probs: np.ndarray, meta: list[tuple[bool, bool]], thr: float) -> tuple[float, int, int, int, int]:
    tp = fp = fn = clean_fp = 0
    for p, (is_typo, hit) in zip(probs, meta):
        acc = p >= thr
        if is_typo:
            if acc:
                if hit:
                    tp += 1
                else:
                    fp += 1
            else:
                fn += 1
        else:
            if acc:
                fp += 1
                clean_fp += 1
    return f05(tp, fp, fn), tp, fp, fn, clean_fp


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--l2", type=float, default=0.05)
    parser.add_argument("--l2-channel", type=float, default=None,
                        help="Separate L2 penalty for dense channel features (cols 23..24); defaults to --l2")
    parser.add_argument("--anchor-l2", type=float, default=0.0,
                        help="If > 0, jointly fine-tune base 22f weights with proximal L2 anchor")
    parser.add_argument("--base", type=Path, default=CACHE_DIR / "hc13_acceptance.json")
    parser.add_argument("--steps", type=int, default=400)
    parser.add_argument("--lr", type=float, default=0.05)
    parser.add_argument("--user-weight", type=float, default=3.0)
    parser.add_argument("--neg-weight", type=float, default=1.0)
    parser.add_argument("--seed", type=int, default=20261121)
    parser.add_argument("--keep-base-threshold", action="store_true")
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()

    torch.manual_seed(args.seed)
    np.random.seed(args.seed)

    base = json.loads(args.base.read_text(encoding="utf-8"))
    # Extract the proven 22-feature base parameters
    base_means = np.array(base["means"][:22], dtype=np.float64)
    base_scales = np.array(base["scales"][:22], dtype=np.float64)
    base_w1_22 = np.array([row[:22] for row in base["w1"]], dtype=np.float64)
    base_b1 = np.array(base["b1"], dtype=np.float64)
    base_w2 = np.array(base["w2"], dtype=np.float64)
    base_b2 = float(base["b2"])
    base_thr = float(base["threshold"])

    channel = json.loads(PROD_CHANNEL_JSON.read_text(encoding="utf-8"))
    quarantine = load_quarantine_keys()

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

    probe_outs = probe_batch(train_sel_cases, CACHE_DIR / "kblm03_train_sel_probe_cache.jsonl")

    user_eps = [
        json.loads(l)
        for l in (PROJECT_DIR / "data" / "user_autocorrect" / "episodes_clean.jsonl").read_text(encoding="utf-8").splitlines()
        if l.strip()
    ]
    user_cases = [{"left": e.get("left", ""), "typed": e.get("typed", "")} for e in user_eps]
    user_outs = probe_batch(user_cases, CACHE_DIR / "kblm03_user_probe_cache.jsonl")

    X_tr, y_tr, w_tr = [], [], []
    X_sel, sel_meta = [], []

    for c, o in zip(train_sel_cases, probe_outs):
        f25, topw = extract_25_features(c["left"], c["typed"], o, channel)
        if f25 is None or topw is None:
            continue
        comp0 = int(f25[19])
        is_typo = c["typed"].casefold() != c["target"].casefold()
        hit = is_typo and topw.casefold() == c["target"].casefold() and comp0 == 0
        if c["_part"] == "train":
            X_tr.append(f25)
            y_tr.append(1.0 if hit else 0.0)
            if comp0 >= 2:
                w_tr.append(20.0)
            elif comp0 == 1:
                w_tr.append(1.0)
            else:
                src_w = 2.0 if c.get("source") == "real" else 1.0
                w_tr.append(src_w * (1.0 if hit else args.neg_weight))
        else:
            if c.get("source") == "real":
                X_sel.append(f25)
                sel_meta.append((is_typo, is_typo and topw.casefold() == c["target"].casefold()))

    for ep, o in zip(user_eps, user_outs):
        sig = str(ep.get("signal", ""))
        typed = str(ep.get("typed", ""))
        target = str(ep.get("target", ""))
        left_s = str(ep.get("left", ""))
        if (" ".join(left_s.casefold().split()), typed.casefold()) in quarantine:
            continue
        f25, topw = extract_25_features(left_s, typed, o, channel)
        if f25 is None or topw is None:
            continue
        comp0 = int(f25[19])
        if comp0 > 0 and sig == "candidate_selected":
            continue
        if sig == "unchallenged_keep":
            X_tr.append(f25); y_tr.append(0.0); w_tr.append(args.user_weight * 1.5)
        elif sig in {"undo_keep_literal", "candidate_keep_literal"}:
            X_tr.append(f25); y_tr.append(0.0); w_tr.append(args.user_weight * 4.0)
        elif sig == "accepted_correction":
            if topw.casefold() == target.casefold() and comp0 == 0:
                X_tr.append(f25); y_tr.append(1.0); w_tr.append(args.user_weight * 1.5)
        elif sig in {"explicit_repair", "candidate_selected"}:
            if topw.casefold() == target.casefold() and comp0 == 0:
                X_tr.append(f25); y_tr.append(1.0); w_tr.append(args.user_weight * 3.0)

    X_tr_arr = np.array(X_tr, dtype=np.float64)
    y_tr_arr = np.array(y_tr, dtype=np.float64)
    w_tr_arr = np.array(w_tr, dtype=np.float64)
    X_sel_arr = np.array(X_sel, dtype=np.float64)

    # Standardize new features 22..25 on TRAIN only (msc stays binary 0/1)
    m22, s22 = 0.0, 1.0
    m23 = float(X_tr_arr[:, 23].mean())
    s23 = float(max(X_tr_arr[:, 23].std(), 1e-6))
    m24 = float(X_tr_arr[:, 24].mean())
    s24 = float(max(X_tr_arr[:, 24].std(), 1e-6))

    means = np.concatenate([base_means, [m22, m23, m24]])
    scales = np.concatenate([base_scales, [s22, s23, s24]])

    def norm(X: np.ndarray) -> np.ndarray:
        return (X - means) / scales

    X_tr_n = norm(X_tr_arr)
    X_sel_n = norm(X_sel_arr)

    # Precompute frozen 22f hidden pre-activations
    h0_tr = torch.tensor(X_tr_n[:, :22] @ base_w1_22.T + base_b1, dtype=torch.float64)
    xnew_tr = torch.tensor(X_tr_n[:, 22:25], dtype=torch.float64)
    y_t = torch.tensor(y_tr_arr, dtype=torch.float64)
    w_t = torch.tensor(w_tr_arr, dtype=torch.float64)

    h0_sel = torch.tensor(X_sel_n[:, :22] @ base_w1_22.T + base_b1, dtype=torch.float64)
    xnew_sel = torch.tensor(X_sel_n[:, 22:25], dtype=torch.float64)

    w2_t = torch.tensor(base_w2, dtype=torch.float64)
    b2_t = torch.tensor(base_b2, dtype=torch.float64)

    # Baseline selection score (W_new = 0)
    with torch.no_grad():
        base_logits = torch.relu(h0_sel) @ w2_t + b2_t
        base_probs = torch.sigmoid(base_logits).numpy()
    bf, btp, bfp, bfn, bcfp = eval_selection(base_probs, sel_meta, base_thr)
    print(f"Base 22f on selection (thr={base_thr:.4f}): F0.5={bf:.6f} tp={btp} fp={bfp} fn={bfn} clean_fp={bcfp}")

    w_new = torch.zeros((24, 3), dtype=torch.float64, requires_grad=True)
    bce = torch.nn.BCEWithLogitsLoss(reduction="none")

    l2_ch = args.l2 if args.l2_channel is None else args.l2_channel
    def new_reg(w: torch.Tensor) -> torch.Tensor:
        return (args.l2 * (w[:, 0] ** 2).mean() + l2_ch * (w[:, 1:] ** 2).mean()) / 2.0

    if args.anchor_l2 > 0.0:
        x22_tr = torch.tensor(X_tr_n[:, :22], dtype=torch.float64)
        x22_sel = torch.tensor(X_sel_n[:, :22], dtype=torch.float64)
        w1_0 = torch.tensor(base_w1_22, dtype=torch.float64)
        b1_0 = torch.tensor(base_b1, dtype=torch.float64)
        w2_0 = torch.tensor(base_w2, dtype=torch.float64)
        b2_0 = torch.tensor(base_b2, dtype=torch.float64)
        w1_p = w1_0.clone().detach().requires_grad_(True)
        b1_p = b1_0.clone().detach().requires_grad_(True)
        w2_p = w2_0.clone().detach().requires_grad_(True)
        b2_p = b2_0.clone().detach().requires_grad_(True)
        opt = torch.optim.Adam([w1_p, b1_p, w2_p, b2_p, w_new], lr=args.lr * 0.2)
        for step in range(args.steps):
            opt.zero_grad()
            h = torch.relu(x22_tr @ w1_p.T + xnew_tr @ w_new.T + b1_p)
            logits = h @ w2_p + b2_p
            anchor = (
                ((w1_p - w1_0) ** 2).mean()
                + ((b1_p - b1_0) ** 2).mean()
                + ((w2_p - w2_0) ** 2).mean()
                + (b2_p - b2_0) ** 2
            )
            loss = (bce(logits, y_t) * w_t).mean() + new_reg(w_new) + args.anchor_l2 * anchor
            loss.backward()
            opt.step()
        with torch.no_grad():
            sel_logits = torch.relu(x22_sel @ w1_p.T + xnew_sel @ w_new.T + b1_p) @ w2_p + b2_p
            sel_probs = torch.sigmoid(sel_logits).numpy()
        final_w1_22 = w1_p.detach().numpy()
        final_b1 = b1_p.detach().numpy()
        final_w2 = w2_p.detach().numpy()
        final_b2 = float(b2_p.detach().item())
    else:
        opt = torch.optim.Adam([w_new], lr=args.lr)
        for step in range(args.steps):
            opt.zero_grad()
            h = torch.relu(h0_tr + xnew_tr @ w_new.T)
            logits = h @ w2_t + b2_t
            loss = (bce(logits, y_t) * w_t).mean() + new_reg(w_new)
            loss.backward()
            opt.step()
        with torch.no_grad():
            sel_logits = torch.relu(h0_sel + xnew_sel @ w_new.T) @ w2_t + b2_t
            sel_probs = torch.sigmoid(sel_logits).numpy()
        final_w1_22 = base_w1_22
        final_b1 = base_b1
        final_w2 = base_w2
        final_b2 = base_b2

    if args.keep_base_threshold:
        best_thr = base_thr
        best_res = eval_selection(sel_probs, sel_meta, best_thr)
    else:
        best_thr = base_thr
        best_res = eval_selection(sel_probs, sel_meta, best_thr)
        best_f = -1.0
        for thr in np.linspace(0.35, 0.90, 111):
            res = eval_selection(sel_probs, sel_meta, float(thr))
            if res[4] <= bcfp and res[0] > best_f:
                best_f = res[0]
                best_res = res
                best_thr = float(thr)

    w_new_d = w_new.detach()
    print(
        f"25f (l2={args.l2}, anchor={args.anchor_l2}, nw={args.neg_weight}) on selection (thr={best_thr:.4f}): "
        f"F0.5={best_res[0]:.6f} tp={best_res[1]} fp={best_res[2]} fn={best_res[3]} clean_fp={best_res[4]} "
        f"| ||w_msc||={float(w_new_d[:,0].norm()):.3f} ||w_ch||={float(w_new_d[:,1].norm()):.3f} ||w_mg||={float(w_new_d[:,2].norm()):.3f}"
    )

    if args.apply:
        w1_25 = np.concatenate([final_w1_22, w_new_d.numpy()], axis=1)
        out = dict(base)
        out["features"] = FEATURE_NAMES_25
        out["means"] = [float(v) for v in means]
        out["scales"] = [float(v) for v in scales]
        out["w1"] = [[float(v) for v in row] for row in w1_25]
        out["b1"] = [float(v) for v in final_b1]
        out["w2"] = [float(v) for v in final_w2]
        out["b2"] = float(final_b2)
        out["threshold"] = float(best_thr)
        PROD_ACCEPTANCE_JSON.write_text(json.dumps(out, indent=2) + "\n", encoding="utf-8")
        print(f"Wrote 25f model to {PROD_ACCEPTANCE_JSON}")


if __name__ == "__main__":
    main()

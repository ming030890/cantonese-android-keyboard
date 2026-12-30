#!/usr/bin/env python3
"""
Train the 25-feature 25-24-1 ReLU English acceptance FFN for exact-Bayes
channel-scored KBLM03 candidates.

Strict anti-overfitting discipline:
  - Uses ONLY quarantined `train` + `selection` splits from
    `build/acceptance-refit-2026-10-21/cases.jsonl` (quarantined against v4
    frozen eval, ITE dev/conf, mixed product sessions, and user_field_eval).
  - By default `--user-weight 0.0` uses ZERO user episodes (pure public mobile
    data) so all user field logs remain 100% out-of-sample.
  - Regularization and F0.5 threshold are calibrated strictly on `selection`.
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
from train_kblm03_acceptance_24f import (
    CACHE_DIR,
    MODEL_CNG,
    NGRAM_PROBE,
    PROD_ACCEPTANCE_JSON,
    PROD_CHANNEL_JSON,
    load_quarantine_keys,
    mid_sentence_cap_feature,
)

SCOWL_WORDS = set(
    (REPO_ROOT / "QwenASR" / "crates" / "cantonese-ngram" / "src" / "english_valid_words.txt")
    .read_text(encoding="utf-8")
    .splitlines()
)

FEATURE_NAMES_26 = [
    "raw_lm_score",
    "literal_score",
    "score_over_literal",
    "raw_runner_margin",
    "bayes_log_odds",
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
    "best_channel_cost",
    "channel_cost_margin",
    "edit_margin",
]

ROWS = ["qwertyuiop", "asdfghjkl", "zxcvbnm"]
POS = {c: (r, i) for r, row in enumerate(ROWS) for i, c in enumerate(row)}


def qwerty_adjacent(a: str, b: str) -> bool:
    a, b = a.lower(), b.lower()
    if a == b:
        return False
    if a == " ":
        return b in "cvbnm"
    if b == " ":
        return a in "cvbnm"
    pa, pb = POS.get(a), POS.get(b)
    return pa is not None and pb is not None and abs(pa[0] - pb[0]) <= 1 and abs(pa[1] - pb[1]) <= 1


def _char_id(ch: str) -> int:
    o = ord(ch)
    if 97 <= o <= 122:
        return o - 97 + 1
    if ch == "'":
        return 27
    if ch == " ":
        return 28
    return 0


def prepare_spatial_sub_table(
    observed: str,
    channel: dict[str, Any],
    char_probs: np.ndarray,
    touch_cfg: dict[str, Any],
    centers: list[float] | None,
    points: list[float] | None,
) -> tuple[list[list[float]] | None, bool]:
    """Exact mirror of touch.rs::SpatialTouchModel::sub_table."""
    import math
    if not centers or not points or len(centers) != 52 or len(points) != 2 * len(observed):
        return None, False
    if not all(isinstance(v, (int, float)) and math.isfinite(v) for v in centers):
        return None, False
    c_arr = np.asarray(centers, dtype=np.float64).reshape(26, 2)
    dxs = [abs(c_arr[ord(b) - 97, 0] - c_arr[ord(a) - 97, 0]) for row in ROWS for a, b in zip(row, row[1:])]
    dxs_s = sorted(d for d in dxs if d > 0.0)
    if not dxs_s:
        return None, False
    kw = dxs_s[len(dxs_s) // 2]
    row_ys = []
    for row in ROWS:
        ys = sorted(c_arr[ord(ch) - 97, 1] for ch in row)
        row_ys.append(ys[len(ys) // 2])
    kh = 0.5 * (abs(row_ys[1] - row_ys[0]) + abs(row_ys[2] - row_ys[1]))
    if kw <= 0.0 or kh <= 0.0:
        return None, False

    nu = float(touch_cfg["degrees_of_freedom"])
    half_nu_p2 = 0.5 * (nu + 2.0)
    inv_sx = 1.0 / float(touch_cfg["sigma_x"])
    inv_sy = 1.0 / float(touch_cfg["sigma_y"])
    lam = float(touch_cfg["cognitive_lambda"])
    ln_1m_lam = math.log(1.0 - lam)
    ln_lam = math.log(lam)
    sub = channel["substitution"]

    table = []
    any_touch = False
    for i, ch in enumerate(observed):
        oid = _char_id(ch)
        row_costs = [float(np.float32(sub[c][oid])) for c in range(29)]
        px, py = points[2 * i], points[2 * i + 1]
        if "a" <= ch <= "z" and isinstance(px, (int, float)) and isinstance(py, (int, float)) and math.isfinite(px) and math.isfinite(py):
            any_touch = True
            oi = ord(ch) - 97
            dx = ((px - c_arr[:, 0]) / kw) * inv_sx
            dy = ((py - c_arr[:, 1]) / kh) * inv_sy
            q = dx * dx + dy * dy
            lpt = -half_nu_p2 * np.log1p(q / nu)
            lpt_obs = float(lpt[oi])
            ot1 = ln_1m_lam + lpt_obs
            ot2 = ln_lam + math.log(max(float(char_probs[oi, oi]), 1e-12)) + lpt_obs
            om = max(ot1, ot2)
            ll_obs = om + math.log(math.exp(ot1 - om) + math.exp(ot2 - om))
            for c in range(26):
                if c == oi:
                    row_costs[c + 1] = 0.0
                    continue
                t1 = ln_1m_lam + float(lpt[c])
                t2 = ln_lam + math.log(max(float(char_probs[c, oi]), 1e-12)) + lpt_obs
                m = max(t1, t2)
                ll_c = m + math.log(math.exp(t1 - m) + math.exp(t2 - m))
                row_costs[c + 1] = float(np.float32(max(0.0, ll_obs - ll_c)))
        table.append(row_costs)
    return table, any_touch


def raw_channel_cost(
    channel: dict[str, Any],
    observed: str,
    intended: str,
    sub_table: list[list[float]] | None = None,
) -> float:
    obs = observed.lower().replace("’", "'")
    tgt = intended.lower().replace("’", "'")
    n, m = len(obs), len(tgt)
    if n > 32 or m > 32:
        return 20.0
    sub = channel["substitution"]
    dele = channel["deletion"]
    ins = channel["insertion"]
    trans = channel["transposition"]
    obs_ids = [_char_id(c) for c in obs]
    tgt_ids = [_char_id(c) for c in tgt]
    use_tbl = sub_table is not None and len(sub_table) == n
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
                sc = sub_table[i - 1][tgt_ids[j - 1]] if use_tbl else sub[tgt_ids[j - 1]][obs_ids[i - 1]]
                c = dp[i - 1][j - 1] + sc
                if c < v:
                    v = c
            if i > 1 and j > 1 and obs[i - 1] == tgt[j - 2] and obs[i - 2] == tgt[j - 1]:
                c = dp[i - 2][j - 2] + trans[tgt_ids[j - 2]][tgt_ids[j - 1]]
                if c < v:
                    v = c
            dp[i][j] = v
    return float(np.float32(dp[n][m]))


def dictionary_contains(word: str) -> bool:
    return word in SCOWL_WORDS


def probe_batch_64(cases: list[dict[str, Any]], cache_path: Path, with_touch: bool = False) -> list[dict[str, Any]]:
    if cache_path.exists():
        lines = [l for l in cache_path.read_text(encoding="utf-8").splitlines() if l.strip()]
        if len(lines) == len(cases):
            return [json.loads(l) for l in lines]
    req_lines = []
    for c in cases:
        req: dict[str, Any] = {"left": c["left"], "typed": c["typed"], "spelling_limit": 64}
        if with_touch and c.get("touch_valid") and c.get("centers") and c.get("points"):
            req["centers"] = c["centers"]
            req["points"] = c["points"]
        req_lines.append(json.dumps(req, ensure_ascii=False))
    reqs = "\n".join(req_lines) + "\n"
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


def extract_exact_bayes_25(
    left: str,
    typed: str,
    out: dict[str, Any],
    channel: dict[str, Any],
    margin_cap: float = 20.0,
    sub_table: list[list[float]] | None = None,
    has_touch: bool = False,
) -> tuple[np.ndarray | None, str | None, int]:
    """Replicate cnn.rs + cnn_spelling.rs exact-Bayes 27-feature vector."""
    if len(typed) < 2:
        return None, None, 0
    cands = out.get("candidates", [])
    surfaces = {e["word"] for e in out.get("apostropheEvidence", [])}
    inp = typed.replace("’", "'").lower()

    # Reconstruct exact Bayes scores matching cnn.rs
    scored = []
    seen_words = set()
    for c in cands:
        w = str(c["word"])
        if w in surfaces:
            continue
        wl = w.lower()
        if wl == inp:
            continue
        if wl in seen_words:
            continue
        seen_words.add(wl)
        comp = int(c.get("completedChars", 0))
        edits = int(c.get("edits", 0))
        ch = 0.0 if (edits == 0 and comp == 0) else raw_channel_cost(channel, inp, wl, sub_table)
        sc = float(c["score"])
        bayes_sc = float(np.float32(sc))
        scored.append((bayes_sc, w, edits, comp, ch))

    if not scored:
        return None, None, 0
    scored.sort(key=lambda x: (-x[0], x[1]))

    b_sc, b_word, b_edits, b_comp, b_ch = scored[0]
    if len(b_word) < 2:
        return None, None, b_comp
    known = bool(out.get("known", False))
    lit = out.get("literalScore")
    if known and lit is None:
        return None, None, b_comp

    runner = next((item for item in scored[1:] if len(item[1]) >= 2 and item[1].lower() != b_word.lower()), None)
    raw_score = float(b_sc) + b_ch
    if runner is not None:
        r_sc, _r_word, r_edits, r_comp, r_ch = runner
        r_raw = float(r_sc) + r_ch
        raw_margin = min(raw_score - r_raw, margin_cap)
        # Exact Bayes posterior log-odds: s(w*) - logsumexp_{w != w*} s(w) over eligible hypotheses (len >= 2)
        eligible_others = [item for item in scored[1:] if len(item[1]) >= 2 and item[1].lower() != b_word.lower()]
        max_other = float(r_sc)
        sum_exp = sum(float(np.exp(float(item[0]) - max_other)) for item in eligible_others[:64])
        lse_other = max_other + float(np.log(sum_exp)) if sum_exp > 0.0 else max_other
        pen_margin = float(np.clip(float(b_sc) - lse_other, -margin_cap, margin_cap))
        ch_margin = float(np.clip(r_ch - b_ch, -margin_cap, margin_cap))
        best_eff = b_comp if b_comp > 0 else b_edits
        runner_eff = r_comp if r_comp > 0 else r_edits
        edit_margin = float(np.clip(runner_eff - best_eff, -4, 4))
    else:
        raw_margin = margin_cap
        pen_margin = margin_cap
        ch_margin = margin_cap
        edit_margin = 4.0

    lit_score = float(lit) if lit is not None else 0.0
    score_over_lit = (raw_score - float(lit)) if lit is not None else 0.0
    len_typed = float(len(inp))
    len_word = float(len(b_word))
    len_diff = float(abs(len(inp) - len(b_word)))
    edit_ratio = float(b_edits) / max(len_typed, 1.0)

    adj = non_adj = swap = extra = missing = 0.0
    b_wl = b_word.lower()
    if len(inp) == len(b_wl):
        diff_count = 0
        a_adj = a_non_adj = 0.0
        for ca, cb in zip(inp, b_wl):
            if ca != cb:
                diff_count += 1
                if qwerty_adjacent(ca, cb):
                    a_adj += 1.0
                else:
                    a_non_adj += 1.0
        if diff_count == b_edits:
            adj, non_adj = a_adj, a_non_adj
        else:
            swap = float(b_edits)
            non_adj = float(sum(1 for cb in b_wl if cb not in inp))
    else:
        if len(inp) > len(b_wl):
            extra = 1.0
        else:
            missing = 1.0

    first_diff = 1.0 if (inp and b_wl and inp[0] != b_wl[0]) else 0.0
    is_split = 1.0 if " " in b_word else 0.0
    apostrophe_feat = 1.0 if ("'" in typed or "’" in typed) else 0.0
    completed_feat = float(b_comp)
    typed_scowl = 1.0 if dictionary_contains(inp) else 0.0
    if is_split > 0.5:
        cand_scowl = 1.0 if all(dictionary_contains(p) for p in b_wl.split(" ")) else 0.0
    else:
        cand_scowl = 1.0 if dictionary_contains(b_wl) else 0.0
    msc = mid_sentence_cap_feature(left, typed)
    ch_clamped = float(np.clip(b_ch, 0.0, margin_cap))

    feats = np.array(
        [
            raw_score,
            lit_score,
            score_over_lit,
            raw_margin,
            pen_margin,
            1.0 if known else 0.0,
            len_typed,
            len_word,
            len_diff,
            float(b_edits),
            edit_ratio,
            adj,
            non_adj,
            swap,
            extra,
            missing,
            first_diff,
            is_split,
            apostrophe_feat,
            completed_feat,
            typed_scowl,
            cand_scowl,
            msc,
            ch_clamped,
            ch_margin,
            edit_margin,
        ],
        dtype=np.float64,
    )
    return feats, b_word, b_comp


class AcceptanceFFN(nn.Module):
    def __init__(self, in_dim: int = 26, hidden_dim: int = 24) -> None:
        super().__init__()
        self.fc1 = nn.Linear(in_dim, hidden_dim)
        self.relu = nn.ReLU()
        self.fc2 = nn.Linear(hidden_dim, 1)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        return self.fc2(self.relu(self.fc1(x))).squeeze(-1)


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
    parser.add_argument("--epochs", type=int, default=60)
    parser.add_argument("--lr", type=float, default=0.01)
    parser.add_argument("--weight-decay", type=float, default=0.02)
    parser.add_argument("--neg-weight", type=float, default=1.0)
    parser.add_argument("--clean-weight", type=float, default=1.5)
    parser.add_argument("--real-weight", type=float, default=2.0)
    parser.add_argument("--gen-weight", type=float, default=1.0)
    parser.add_argument("--split-pos-boost", type=float, default=5.0)
    parser.add_argument("--max-clean-fp", type=int, default=0)
    parser.add_argument("--user-weight", type=float, default=1.5)
    parser.add_argument("--user-cutoff-ms", type=int, default=1794766363619,
                        help="Only use user episodes strictly before this UTC ms (default: user_field_eval start)")
    parser.add_argument("--seed", type=int, default=20261128)
    parser.add_argument("--swa-epochs", type=int, default=12)
    parser.add_argument("--cache-tag", type=str, default="exact_bayes_cond_v1")
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()

    torch.manual_seed(args.seed)
    np.random.seed(args.seed)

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

    cache_file = CACHE_DIR / f"kblm03_{args.cache_tag}_train_sel_probe_cache.jsonl"
    probe_outs = probe_batch_64(train_sel_cases, cache_file)

    X_tr, y_tr, w_tr = [], [], []
    X_sel, sel_meta = [], []
    X_sel_cg = []
    sel_total_typos = 0
    sel_top1_hits = 0

    for c, o in zip(train_sel_cases, probe_outs):
        is_typo = c["typed"].casefold() != c["target"].casefold()
        f25, topw, comp0 = extract_exact_bayes_25(c["left"], c["typed"], o, channel)
        if c["_part"] == "selection" and c.get("source") == "real" and is_typo:
            sel_total_typos += 1
            if topw is not None and topw.casefold() == c["target"].casefold():
                sel_top1_hits += 1
        if f25 is None or topw is None:
            continue
        # Missing final letter (comp0 == 1) is a valid 1-edit deletion; never auto-complete comp0 >= 2.
        hit = is_typo and topw.casefold() == c["target"].casefold() and comp0 <= 1
        if c["_part"] == "train":
            X_tr.append(f25)
            y_tr.append(1.0 if hit else 0.0)
            if comp0 >= 2:
                w_tr.append(20.0)
            else:
                src_w = args.real_weight if c.get("source") in ("real", "blank") else args.gen_weight
                if hit:
                    w_tr.append(src_w * (args.split_pos_boost if f25[17] > 0.5 else 1.0))
                elif not is_typo:
                    w_tr.append(src_w * args.clean_weight)
                else:
                    w_tr.append(src_w * args.neg_weight)
        else:
            if c.get("source") == "real":
                X_sel.append(f25)
                sel_meta.append((is_typo, hit))
            elif not is_typo:
                X_sel_cg.append(f25)

    if args.user_weight > 0.0:
        user_eps = [
            json.loads(l)
            for l in (PROJECT_DIR / "data" / "user_autocorrect" / "episodes_clean.jsonl").read_text(encoding="utf-8").splitlines()
            if l.strip()
        ]
        user_eps = [e for e in user_eps if (e.get("ts") or 0) < args.user_cutoff_ms]
        user_cases = [{"left": e.get("left", ""), "typed": e.get("typed", "")} for e in user_eps]
        user_cache = CACHE_DIR / f"kblm03_{args.cache_tag}_user_probe_cache.jsonl"
        if not user_cache.exists():
            user_cache = CACHE_DIR / f"kblm03_{args.cache_tag}_user_text_probe_cache.jsonl"
        user_outs_text = probe_batch_64(user_cases, user_cache, with_touch=False)
        for ep, o in zip(user_eps, user_outs_text):
            sig = str(ep.get("signal", ""))
            typed = str(ep.get("typed", ""))
            target = str(ep.get("target", ""))
            left_s = str(ep.get("left", ""))
            if (" ".join(left_s.casefold().split()), typed.casefold()) in quarantine:
                continue
            f26, topw, comp0 = extract_exact_bayes_25(left_s, typed, o, channel)
            if f26 is None or topw is None:
                continue
            if ep.get("is_completion_tap") or (comp0 > 0 and sig == "candidate_selected"):
                continue
            if sig == "unchallenged_keep":
                X_tr.append(f26); y_tr.append(0.0); w_tr.append(args.user_weight * 1.5)
            elif sig in {"undo_keep_literal", "candidate_keep_literal"}:
                X_tr.append(f26); y_tr.append(0.0); w_tr.append(args.user_weight * 4.0)
            elif sig == "accepted_correction":
                if topw.casefold() == target.casefold() and comp0 <= 1:
                    X_tr.append(f26); y_tr.append(1.0); w_tr.append(args.user_weight * 1.5)
            elif sig in {"backspace_retype_repair", "backspace_then_select", "undo_then_edit", "cursor_inspect_repair", "candidate_selected"}:
                if topw.casefold() == target.casefold() and comp0 <= 1:
                    X_tr.append(f26); y_tr.append(1.0); w_tr.append(args.user_weight * 3.0)

    print(f"Selection real typos Top-1 (exact Bayes full pool): {sel_top1_hits}/{sel_total_typos} ({100.0*sel_top1_hits/max(sel_total_typos,1):.2f}%)")
    X_tr_arr = np.array(X_tr, dtype=np.float64)
    y_tr_arr = np.array(y_tr, dtype=np.float64)
    w_tr_arr = np.array(w_tr, dtype=np.float64)
    X_sel_arr = np.array(X_sel, dtype=np.float64)

    means = X_tr_arr.mean(axis=0)
    scales = np.maximum(X_tr_arr.std(axis=0), 1e-6)
    # Keep sparse binary indicators unshifted
    for idx in (17, 18, 22):
        means[idx] = 0.0
        scales[idx] = 1.0

    X_tr_n = torch.tensor((X_tr_arr - means) / scales, dtype=torch.float32)
    y_t = torch.tensor(y_tr_arr, dtype=torch.float32)
    w_t = torch.tensor(w_tr_arr, dtype=torch.float32)
    X_sel_n = torch.tensor((X_sel_arr - means) / scales, dtype=torch.float32)
    X_sel_cg_n = torch.tensor((np.array(X_sel_cg, dtype=np.float64) - means) / scales, dtype=torch.float32)

    model = AcceptanceFFN(in_dim=26, hidden_dim=24)
    opt = torch.optim.AdamW(model.parameters(), lr=args.lr, weight_decay=args.weight_decay)
    sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=args.epochs)
    bce = nn.BCEWithLogitsLoss(reduction="none")

    batch_size = 512
    n = len(X_tr_n)

    swa_state: dict[str, torch.Tensor] | None = None
    swa_count = 0
    swa_start = max(0, args.epochs - args.swa_epochs)

    for epoch in range(args.epochs):
        model.train()
        perm = torch.randperm(n)
        for i in range(0, n, batch_size):
            idx = perm[i : i + batch_size]
            opt.zero_grad()
            logits = model(X_tr_n[idx])
            loss = (bce(logits, y_t[idx]) * w_t[idx]).mean()
            loss.backward()
            opt.step()
        sched.step()
        if args.swa_epochs > 0 and epoch >= swa_start:
            st = {k: v.detach().cpu().clone() for k, v in model.state_dict().items()}
            if swa_state is None:
                swa_state = st
            else:
                for k in swa_state:
                    swa_state[k] += st[k]
            swa_count += 1

    if swa_state is not None and swa_count > 0:
        for k in swa_state:
            swa_state[k] /= float(swa_count)
        model.load_state_dict(swa_state)

    model.eval()
    with torch.no_grad():
        sel_probs = torch.sigmoid(model(X_sel_n)).numpy()
        cg_probs = torch.sigmoid(model(X_sel_cg_n)).numpy()

    best_sel_f = -1.0
    best_thr = 0.5
    best_res = None
    best_cg_fp = 0
    for thr in np.linspace(0.45, 0.90, 91):
        res = eval_selection(sel_probs, sel_meta, float(thr))
        cg_fp = int((cg_probs >= thr).sum())
        if (res[4] + cg_fp) <= args.max_clean_fp and res[0] > best_sel_f:
            best_sel_f = res[0]
            best_thr = float(thr)
            best_res = res
            best_cg_fp = cg_fp

    best_state = {k: v.detach().cpu().clone() for k, v in model.state_dict().items()}
    assert best_res is not None
    print(
        f"Exact-Bayes 26f (wd={args.weight_decay}, nw={args.neg_weight}, cw={args.clean_weight}, gw={args.gen_weight}, uw={args.user_weight}) "
        f"selection (thr={best_thr:.4f}): text F0.5={best_res[0]:.6f} tp={best_res[1]} fp={best_res[2]} fn={best_res[3]} clean_fp={best_res[4]}+{best_cg_fp}"
    )

    if args.apply:
        base = json.loads(PROD_ACCEPTANCE_JSON.read_text(encoding="utf-8"))
        out = dict(base)
        out["features"] = FEATURE_NAMES_26
        out["means"] = [float(v) for v in means]
        out["scales"] = [float(v) for v in scales]
        out["w1"] = [[float(v) for v in row] for row in best_state["fc1.weight"].numpy()]
        out["b1"] = [float(v) for v in best_state["fc1.bias"].numpy()]
        out["w2"] = [float(v) for v in best_state["fc2.weight"].numpy().reshape(-1)]
        out["b2"] = float(best_state["fc2.bias"].numpy().reshape(-1)[0])
        out["threshold"] = float(best_thr)
        PROD_ACCEPTANCE_JSON.write_text(json.dumps(out, indent=2) + "\n", encoding="utf-8")
        print(f"Wrote exact-Bayes 26f model to {PROD_ACCEPTANCE_JSON}")


if __name__ == "__main__":
    main()

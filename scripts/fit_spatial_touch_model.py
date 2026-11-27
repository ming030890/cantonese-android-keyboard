#!/usr/bin/env python3
"""Fit the universal 3-parameter generative spatial touch channel strictly on pre-Nov-15 TRAIN.

Zero eval leakage: uses ONLY episodes with ts < 1794766363619 (strictly prior to
user_field_eval.jsonl, user_field_touch_eval.jsonl, and independent vt_exp2).
"""
from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np
from scipy.optimize import minimize

ROOT = Path(__file__).resolve().parents[1]
REPO = ROOT.parent
CLEAN_EPISODES = ROOT / "data" / "user_autocorrect" / "episodes_clean.jsonl"
CHANNEL_JSON = REPO / "QwenASR" / "crates" / "cantonese-ngram" / "src" / "english_channel_data" / "channel.json"
OUT_JSON = REPO / "QwenASR" / "crates" / "cantonese-ngram" / "src" / "english_touch.json"

# Strictly before user_field_eval.jsonl min timestamp (2026-11-15T18:12:43.619Z)
TRAIN_MAX_TS_EXCLUSIVE = 1794766363619
NU = 4.0
QWERTY = ("qwertyuiop", "asdfghjkl", "zxcvbnm")


def cid(c: str) -> int:
    if "a" <= c <= "z":
        return ord(c) - ord("a") + 1
    if c == "'":
        return 27
    if c == " ":
        return 28
    return 0


def centers52_to_geom(centers52: list[float]) -> np.ndarray:
    c = np.asarray(centers52, dtype=np.float64).reshape(26, 2)
    dxs = [abs(c[ord(b) - 97, 0] - c[ord(a) - 97, 0]) for row in QWERTY for a, b in zip(row, row[1:])]
    kw = float(np.median(dxs))
    ys = [float(np.median([c[ord(ch) - 97, 1] for ch in row])) for row in QWERTY]
    kh = float(np.median([abs(ys[1] - ys[0]), abs(ys[2] - ys[1])]))
    g = np.zeros((26, 4), dtype=np.float64)
    g[:, :2] = c
    g[:, 2] = kw
    g[:, 3] = kh
    return g


def main() -> None:
    ch_data = json.loads(CHANNEL_JSON.read_text(encoding="utf-8"))
    sub_m = np.asarray(ch_data["substitution"], dtype=np.float64)
    ins_m = np.asarray(ch_data["insertion"], dtype=np.float64)
    del_m = np.asarray(ch_data["deletion"], dtype=np.float64)
    tr_m = np.asarray(ch_data["transposition"], dtype=np.float64)

    sub26 = sub_m[1:27, 1:27]
    p_char = np.exp(-sub26) / np.exp(-sub26).sum(axis=1, keepdims=True)

    rows = [json.loads(l) for l in CLEAN_EPISODES.read_text(encoding="utf-8").splitlines() if l.strip()]
    train_rows = [r for r in rows if r.get("ts", 0) < TRAIN_MAX_TS_EXCLUSIVE and r.get("touch_valid")]

    dxs_list, dys_list, oi_list, ti_list = [], [], [], []
    for r in train_rows:
        typed = r["typed"].lower()
        target = r["target"].lower()
        if not (typed.isalpha() and target.isalpha()) or len(typed) != len(target):
            continue
        g = centers52_to_geom(r["centers"])
        pts = np.asarray(r["points"], dtype=np.float64).reshape(-1, 2)
        for o, t, p in zip(typed, target, pts):
            if not np.all(np.isfinite(p)):
                continue
            dxs_list.append((p[0] - g[:, 0]) / g[:, 2])
            dys_list.append((p[1] - g[:, 1]) / g[:, 3])
            oi_list.append(ord(o) - 97)
            ti_list.append(ord(t) - 97)

    dxs = np.asarray(dxs_list)
    dys = np.asarray(dys_list)
    oi = np.asarray(oi_list)
    ti = np.asarray(ti_list)
    row_idx = np.arange(len(oi))

    def cond_nll(params: np.ndarray) -> float:
        log_sx, log_sy, logit_lam = params
        sx, sy = math.exp(log_sx), math.exp(log_sy)
        lam = 1.0 / (1.0 + math.exp(-logit_lam))
        q = (dxs / sx) ** 2 + (dys / sy) ** 2
        lpt = -0.5 * (NU + 2.0) * np.log1p(q / NU)
        lpt_obs = lpt[row_idx, oi][:, None]
        lp_c = np.log(np.maximum(1e-12, p_char[:, oi].T))
        t1 = math.log(max(1e-12, 1.0 - lam)) + lpt
        t2 = math.log(max(1e-12, lam)) + lp_c + lpt_obs
        m = np.maximum(t1, t2)
        ll = m + np.log(np.exp(t1 - m) + np.exp(t2 - m))
        cost = ll[row_idx, oi][:, None] - ll
        cmin = cost.min(axis=1, keepdims=True)
        lse = np.log(np.exp(-(cost - cmin)).sum(axis=1)) - cmin[:, 0]
        return float(np.mean(cost[row_idx, ti] + lse))

    res = minimize(cond_nll, np.array([math.log(0.24), math.log(0.18), -3.0]), method="Nelder-Mead")
    sx = float(math.exp(res.x[0]))
    sy = float(math.exp(res.x[1]))
    lam = float(1.0 / (1.0 + math.exp(-res.x[2])))

    # Fit per-length weighted trie cost budgets from empirical p95 of TRAIN typo costs
    def make_sub_table(typed: str, centers52=None, points=None) -> np.ndarray:
        n = len(typed)
        tbl = np.zeros((n, 29), dtype=np.float64)
        g = centers52_to_geom(centers52) if centers52 is not None and len(centers52) == 52 else None
        pts = np.asarray(points, dtype=np.float64).reshape(-1, 2) if points is not None and len(points) == 2 * n else None
        for i, ch in enumerate(typed):
            oid = cid(ch)
            tbl[i, :] = sub_m[:, oid]
            if g is not None and pts is not None and "a" <= ch <= "z" and np.all(np.isfinite(pts[i])):
                o_i = ord(ch) - 97
                q = ((pts[i, 0] - g[:, 0]) / g[:, 2] / sx) ** 2 + ((pts[i, 1] - g[:, 1]) / g[:, 3] / sy) ** 2
                lpt = -0.5 * (NU + 2.0) * np.log1p(q / NU)
                lpt_obs = lpt[o_i]
                t1 = math.log(1.0 - lam) + lpt
                t2 = math.log(lam) + np.log(np.maximum(1e-12, p_char[:, o_i])) + lpt_obs
                m = np.maximum(t1, t2)
                ll = m + np.log(np.exp(t1 - m) + np.exp(t2 - m))
                cost = np.maximum(0.0, ll[o_i] - ll)
                cost[o_i] = 0.0
                tbl[i, 1:27] = cost
        return tbl

    def dp_cost(obs: str, intend: str, sub_tbl: np.ndarray) -> float:
        n, m = len(obs), len(intend)
        x = np.full((n + 1, m + 1), 1e9)
        x[0, 0] = 0.0
        for i in range(n + 1):
            for j in range(m + 1):
                if i == 0 and j == 0:
                    continue
                v = 1e9
                if i > 0:
                    p = cid(obs[i - 2]) if i > 1 else 0
                    v = min(v, x[i - 1, j] + ins_m[p, cid(obs[i - 1])])
                if j > 0:
                    c = cid(intend[j - 1])
                    rep = int((j > 1 and intend[j - 2] == intend[j - 1]) or (j < m and intend[j] == intend[j - 1]))
                    v = min(v, x[i, j - 1] + del_m[c, rep])
                if i > 0 and j > 0:
                    v = min(v, x[i - 1, j - 1] + sub_tbl[i - 1, cid(intend[j - 1])])
                if i > 1 and j > 1 and obs[i - 1] == intend[j - 2] and obs[i - 2] == intend[j - 1]:
                    v = min(v, x[i - 2, j - 2] + tr_m[cid(intend[j - 2]), cid(intend[j - 1])])
                x[i, j] = v
        return float(x[n, m])

    train_typos = [
        r for r in train_rows
        if r["typed"].lower() != r["target"].lower()
        and " " not in r["target"]
        and len(r["typed"]) <= 32
        and len(r["target"]) <= 32
    ]

    buckets = [
        ("len_le_2", lambda n: n <= 2),
        ("len_3", lambda n: n == 3),
        ("len_4", lambda n: n == 4),
        ("len_5", lambda n: n == 5),
        ("len_ge_6", lambda n: n >= 6),
    ]
    text_budgets = []
    touch_budgets = []
    for _, pred in buckets:
        tc = [dp_cost(r["typed"].lower(), r["target"].lower(), make_sub_table(r["typed"].lower())) for r in train_typos if pred(len(r["typed"]))]
        sc = [dp_cost(r["typed"].lower(), r["target"].lower(), make_sub_table(r["typed"].lower(), r["centers"], r["points"])) for r in train_typos if pred(len(r["typed"]))]
        # Use p95 empirical channel cost from TRAIN for trie search budget (fast + high recall)
        text_budgets.append(round(float(np.percentile(tc, 95)), 4))
        touch_budgets.append(round(float(np.percentile(sc, 95)), 4))

    payload = {
        "schema": "spatial-touch-channel-v1",
        "degrees_of_freedom": NU,
        "sigma_x": round(sx, 6),
        "sigma_y": round(sy, 6),
        "cognitive_lambda": round(lam, 6),
        "text_cost_budgets": text_budgets,
        "touch_cost_budgets": touch_budgets,
        "fit_metadata": {
            "source": "data/user_autocorrect/episodes_clean.jsonl",
            "max_ts_exclusive": TRAIN_MAX_TS_EXCLUSIVE,
            "train_episodes": len(train_rows),
            "train_taps": int(len(oi)),
            "train_substitutions": int(np.sum(oi != ti)),
            "train_cond_nll": round(float(res.fun), 6),
            "budget_quantile": 0.95,
            "budget_buckets": [b[0] for b in buckets],
        },
    }
    OUT_JSON.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(payload, indent=2))


if __name__ == "__main__":
    main()

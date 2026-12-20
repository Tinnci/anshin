#!/usr/bin/env python3
"""Offline drug-catalog audit & probability-driven triage using OpenRouter Decisions API
(perplexity/pplx-decider-v1.3) combined with discrete Fourier spectral statistics.

Key guarantees:
- Zero third-party dependencies (Python stdlib only).
- Reads OPENROUTER_API_KEY strictly from environment; never logs or persists secrets.
- Never modifies production assets under app/src/main/assets/json/.
- Writes idempotent JSONL cache + reports to build/reports/decider_audit/.
"""

from __future__ import annotations

import argparse
import cmath
import hashlib
import json
import math
import os
import random
import re
import sys
import threading
import time
import urllib.error
import urllib.request
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Any

PROJECT_ROOT = Path(__file__).resolve().parents[1]
ASSETS = PROJECT_ROOT / "app" / "src" / "main" / "assets" / "json"
RAW = PROJECT_ROOT / "scripts" / "data"
OUT_DIR = PROJECT_ROOT / "build" / "reports" / "decider_audit"
CACHE_PATH = OUT_DIR / "cache.jsonl"
MODELS_API_URL = "https://openrouter.ai/api/v1/models?output_modalities=decisions"
API_URL = "https://openrouter.ai/api/v1/decisions"
PREFERRED_MODEL_ORDER = (
    "perplexity/pplx-decider-v1.3:free",
    "perplexity/pplx-decider-flash-v1.3:free",
    "nvidia/nemotron-3.5-decision-8b:free",
    "langchain/raven-1:free",
)
MODEL = PREFERRED_MODEL_ORDER[0]
SEED = 20261221


def discover_decision_model(api_key: str, preferred_override: str | None = None) -> tuple[str, list[dict[str, Any]]]:
    """Dynamically discover Decisions models currently accessible under this API key."""
    req = urllib.request.Request(
        MODELS_API_URL,
        headers={"Authorization": f"Bearer {api_key}"},
        method="GET",
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        models = json.loads(resp.read().decode("utf-8")).get("data", [])

    available_ids = {m["id"]: m for m in models if isinstance(m, dict) and "id" in m}
    free_models = [
        m for m in models
        if str(m.get("pricing", {}).get("prompt", "1")) in ("0", "0.0")
        and str(m.get("pricing", {}).get("completion", "1")) in ("0", "0.0")
    ]
    if preferred_override and preferred_override in available_ids:
        return preferred_override, free_models
    for candidate in PREFERRED_MODEL_ORDER:
        if candidate in available_ids:
            return candidate, free_models
    if free_models:
        return free_models[0]["id"], free_models
    if models:
        cheapest = min(models, key=lambda m: float(m.get("pricing", {}).get("prompt", "999")))
        return cheapest["id"], free_models
    raise RuntimeError("No Decisions API models available for this API key.")


def build_unified_questions(state: dict[str, Any]) -> dict[str, Any]:
    """Combine multiple audit dimensions for ONE medication into a single Decisions API call.

    Sends the drug state once (~150-220 input tokens) and answers up to 6 typed questions
    simultaneously (~1 output token each), cutting HTTP calls & input tokens by 60-75%.
    """
    qs: dict[str, Any] = {
        "is_patient_medication": {
            "type": "noul",
            "instructions": "Is this entry a real clinical medication used by patients (not a diagnostic kit, radiopharmaceutical, pure excipient, or industrial disinfectant)?",
            "criteria": {"true": "Clinical drug/vaccine/therapeutic supplement", "false": "Non-patient/diagnostic/invalid entry"},
        },
        "is_compound": {
            "type": "noul",
            "instructions": "Does this medication contain 2 or more distinct active pharmaceutical ingredients?",
            "criteria": {"true": "Combination product (>=2 active ingredients)", "false": "Single active ingredient (including salts/esters)"},
        },
        "good_starter": {
            "type": "noul",
            "instructions": "Is this a very common household OTC or primary-care chronic medication suitable for quick-pick suggestions?",
            "criteria": {"true": "Common household/primary-care drug", "false": "Specialist, rare, or hospital-only drug"},
        },
        "commonality": {
            "type": "score",
            "instructions": "How commonly would an everyday patient use this medication?",
            "criteria": ["rare_hospital_only", "specialist_chronic", "common_primary_care", "household_otc"],
        },
    }
    if state.get("assigned_tags"):
        qs["tags_accurate"] = {
            "type": "noul",
            "instructions": "Are ALL assigned Chinese clinical-intent tags accurate for the primary patient-facing use of this medication?",
            "criteria": {"true": "All assigned tags accurately fit", "false": "At least one tag is wrong or misleading"},
        }
    paths = state.get("paths") or []
    if len(paths) > 1:
        qs["best_primary_path"] = {
            "type": "choice",
            "instructions": "Which candidate path best represents the primary clinical use most patients recognize?",
            "criteria": {str(i): p for i, p in enumerate(paths[:6])},
        }
        qs["has_misplaced_path"] = {
            "type": "noul",
            "instructions": "Is any listed category path obviously wrong or clinically unrelated to this medication?",
            "criteria": {"true": "Contains an obviously wrong/unrelated category", "false": "All listed categories are plausible"},
        }
    return qs


# ---------------------------------------------------------------------------
# Discrete Fourier / Spectral Statistics (pure stdlib)
# ---------------------------------------------------------------------------

def dft_power_spectrum(signal: list[float]) -> list[float]:
    """Compute centered DFT power spectrum |X[k]|^2 for k = 1 .. N//2 (AC components)."""
    n = len(signal)
    if n < 4:
        return []
    mean = sum(signal) / n
    centered = [x - mean for x in signal]
    # Limit very large sequences via uniform bin aggregation (preserves low-freq structure in O(M^2)).
    if n > 256:
        bins = 128
        step = n / bins
        binned = []
        for b in range(bins):
            lo, hi = int(b * step), int((b + 1) * step)
            seg = centered[lo:max(lo + 1, hi)]
            binned.append(sum(seg) / len(seg))
        centered = binned
        n = len(centered)

    half = n // 2
    powers: list[float] = []
    two_pi_over_n = -2.0 * math.pi / n
    for k in range(1, half + 1):
        acc = 0j
        for t, val in enumerate(centered):
            if val != 0.0:
                acc += val * cmath.exp(1j * two_pi_over_n * k * t)
        powers.append(abs(acc) ** 2)
    return powers


def spectral_profile(signal: list[float]) -> dict[str, float]:
    """Summarize clustering vs uniformity of a binary/rate sequence via DFT metrics."""
    n = len(signal)
    if n == 0:
        return {"n": 0, "mean": 0.0, "var": 0.0, "low_freq_ratio": 0.0, "spectral_flatness": 1.0, "clustering_index": 0.0}
    mean = sum(signal) / n
    var = sum((x - mean) ** 2 for x in signal) / n
    powers = dft_power_spectrum(signal)
    total_power = sum(powers)
    if not powers or total_power <= 1e-12:
        return {
            "n": n,
            "mean": round(mean, 4),
            "var": round(var, 4),
            "low_freq_ratio": 0.0,
            "spectral_flatness": 1.0,
            "clustering_index": 0.0,
        }
    k_low = max(1, len(powers) // 6)
    low_freq_ratio = sum(powers[:k_low]) / total_power
    eps = 1e-12
    log_mean = sum(math.log(p + eps) for p in powers) / len(powers)
    geom_mean = math.exp(log_mean)
    arith_mean = total_power / len(powers)
    flatness = min(1.0, geom_mean / arith_mean) if arith_mean > eps else 1.0
    # Clustering index: high when defects concentrate in low frequencies (low flatness, high low-freq power).
    clustering = max(0.0, min(1.0, 0.55 * low_freq_ratio + 0.45 * (1.0 - flatness)))
    return {
        "n": n,
        "mean": round(mean, 4),
        "var": round(var, 4),
        "low_freq_ratio": round(low_freq_ratio, 4),
        "spectral_flatness": round(flatness, 4),
        "clustering_index": round(clustering, 4),
    }


def beta_posterior(successes: int, trials: int, alpha0: float = 1.0, beta0: float = 1.0) -> dict[str, float]:
    """Beta-Binomial posterior mean, variance, and approximate 95% credible interval."""
    a = alpha0 + successes
    b = beta0 + (trials - successes)
    mean = a / (a + b)
    var = (a * b) / (((a + b) ** 2) * (a + b + 1))
    sd = math.sqrt(var)
    return {
        "mean": round(mean, 4),
        "sd": round(sd, 4),
        "var": round(var, 6),
        "ci95_low": round(max(0.0, mean - 1.96 * sd), 4),
        "ci95_high": round(min(1.0, mean + 1.96 * sd), 4),
    }


# ---------------------------------------------------------------------------
# Catalog loading
# ---------------------------------------------------------------------------

def load_data() -> dict[str, Any]:
    catalog = json.loads((ASSETS / "drug_catalog.json").read_text(encoding="utf-8"))
    cats = json.loads((ASSETS / "drug_categories.json").read_text(encoding="utf-8"))
    names = json.loads((ASSETS / "drug_names.json").read_text(encoding="utf-8"))["names"]
    manifest = json.loads((ASSETS / "drug_dataset_manifest.json").read_text(encoding="utf-8"))
    rxnorm = json.loads((RAW / "drug_rxnorm_matches.json").read_text(encoding="utf-8"))

    def build_paths(nodes: list[dict]) -> list[str]:
        paths: list[str] = []
        for n in nodes:
            parent = paths[n["parent"]] if n.get("parent") is not None else None
            paths.append(n["name"] if parent is None else f"{parent} > {n['name']}")
        return paths

    w_paths = build_paths(cats["western"])
    t_paths = build_paths(cats["tcm"])
    western = {
        k: [f"{w_paths[i]} > {k}" for i in v["categories"]]
        for k, v in sorted(catalog["western"].items())
    }
    tcm = {
        k: [f"{t_paths[i]} > {k}" for i in v["categories"]]
        for k, v in sorted(catalog["tcm"].items())
    }
    return {
        "western": western,
        "tcm": tcm,
        "names": names,
        "manifest": manifest,
        "rxnorm": rxnorm,
    }


# ---------------------------------------------------------------------------
# OpenRouter Decisions API client with idempotent JSONL cache
# ---------------------------------------------------------------------------

def load_cache() -> dict[str, dict[str, Any]]:
    if not CACHE_PATH.exists():
        return {}
    cache: dict[str, dict[str, Any]] = {}
    for line in CACHE_PATH.read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        try:
            row = json.loads(line)
            cache[row["key"]] = row
        except (json.JSONDecodeError, KeyError):
            continue
    return cache


def append_cache(row: dict[str, Any]) -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    with CACHE_PATH.open("a", encoding="utf-8") as fh:
        fh.write(json.dumps(row, ensure_ascii=False) + "\n")


def request_key(task: str, item_id: str, state: Any, questions: dict[str, Any]) -> str:
    payload = json.dumps({"task": task, "item_id": item_id, "state": state, "questions": questions}, ensure_ascii=False, sort_keys=True)
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def call_decisions_api(
    api_key: str,
    state: Any,
    questions: dict[str, Any],
    max_retries: int = 4,
) -> dict[str, Any]:
    body = json.dumps(
        {"model": MODEL, "state": state, "questions": questions},
        ensure_ascii=False,
    ).encode("utf-8")
    headers = {
        "Content-Type": "application/json",
        "Authorization": f"Bearer {api_key}",
    }
    last_err: Exception | None = None
    for attempt in range(max_retries):
        req = urllib.request.Request(API_URL, data=body, headers=headers, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=45) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as err:
            detail = err.read().decode("utf-8", errors="replace")[:400]
            if err.code in (400, 401, 402, 403, 404):
                raise RuntimeError(f"OpenRouter HTTP {err.code}: {detail}") from err
            if err.code in (429, 502, 503, 504):
                sleep_s = (1.5 ** attempt) * 1.2 + random.uniform(0.1, 0.6)
                last_err = RuntimeError(f"OpenRouter HTTP {err.code}: {detail}")
                time.sleep(sleep_s)
                continue
            raise RuntimeError(f"OpenRouter HTTP {err.code}: {detail}") from err
        except (urllib.error.URLError, TimeoutError) as err:
            last_err = err
            time.sleep((1.5 ** attempt) + random.uniform(0.1, 0.5))
    raise RuntimeError(f"Exhausted retries: {last_err}")


def extract_decision_value(response: dict[str, Any], qid: str) -> Any:
    """Normalize Decisions API response across documented container keys."""
    for container_key in ("decisions", "results", "answers", "outputs", "data"):
        container = response.get(container_key)
        if isinstance(container, dict) and qid in container:
            return container[qid]
    if qid in response:
        return response[qid]
    return None


def parse_noul_prob(val: Any) -> float | None:
    if isinstance(val, dict) and isinstance(val.get("noul"), (int, float)):
        return float(val["noul"])
    if isinstance(val, bool):
        return 1.0 if val else 0.0
    if isinstance(val, (int, float)):
        return float(val)
    return None


def parse_noul_bool(val: Any) -> bool | None:
    prob = parse_noul_prob(val)
    if prob is not None:
        return prob >= 0.5
    if isinstance(val, str):
        low = val.strip().lower()
        if low in ("true", "yes", "1"):
            return True
        if low in ("false", "no", "0"):
            return False
    if isinstance(val, dict):
        for k in ("answer", "value", "choice", "decision", "result", "label", "prediction"):
            if k in val:
                parsed = parse_noul_bool(val[k])
                if parsed is not None:
                    return parsed
        probs = val.get("probabilities") or val.get("probs")
        if isinstance(probs, dict):
            pt = probs.get("true", probs.get(True))
            pf = probs.get("false", probs.get(False))
            if isinstance(pt, (int, float)) and isinstance(pf, (int, float)):
                return pt >= pf
    return None


def parse_choice(val: Any) -> str | None:
    if isinstance(val, str):
        return val
    if isinstance(val, dict):
        for k in ("answer", "value", "choice", "decision", "result", "label", "prediction"):
            if k in val and isinstance(val[k], str):
                return val[k]
    return None


def parse_score(val: Any) -> str | float | None:
    if isinstance(val, (str, int, float)):
        return val
    if isinstance(val, dict):
        for k in ("answer", "value", "score", "label", "decision", "result"):
            if k in val and isinstance(val[k], (str, int, float)):
                return val[k]
    return None


def run_cached_decision(
    api_key: str,
    cache: dict[str, dict[str, Any]],
    task: str,
    item_id: str,
    state: Any,
    questions: dict[str, Any],
    call_counter: list[int],
    max_calls: int,
) -> dict[str, Any] | None:
    key = request_key(task, item_id, state, questions)
    if key in cache:
        return cache[key]["response"]
    if call_counter[0] >= max_calls:
        return None
    resp = call_decisions_api(api_key, state, questions)
    call_counter[0] += 1
    row = {"key": key, "task": task, "item_id": item_id, "state": state, "response": resp, "ts": time.time()}
    cache[key] = row
    append_cache(row)
    return resp


# ---------------------------------------------------------------------------
# Task definitions
# ---------------------------------------------------------------------------

def build_task_pools(data: dict[str, Any]) -> dict[str, list[dict[str, Any]]]:
    western, tcm, names = data["western"], data["tcm"], data["names"]
    rxnorm = data["rxnorm"]

    # T1: Western miscellaneous / edge records (515+)
    t1 = [
        {"id": k, "state": {"name": k, "paths": paths, "aliases": names.get(k, {}).get("aliases", [])}}
        for k, paths in western.items()
        if paths[0].startswith("杂类 >")
    ]

    # T2: Interaction boundary check (current mineral chelators & broad classes)
    mineral_kws = (
        "钙剂", "碳酸钙", "葡萄糖酸钙", "乳酸钙", "枸橼酸钙", "醋酸钙", "磷酸氢钙", "磷酸钙",
        "泛酸钙", "葡磷钙", "硫酸亚铁", "富马酸亚铁", "琥珀酸亚铁", "葡萄糖酸亚铁", "乳酸亚铁",
        "多糖铁", "右旋糖酐铁", "蔗糖铁", "蛋白琥珀酸铁", "枸橼酸铁", "铝碳酸镁", "氢氧化铝",
        "硫糖铝", "三硅酸镁", "氧化镁", "氢氧化镁", "碳酸镁", "硫酸镁", "门冬氨酸钾镁",
    )
    t2 = [
        {
            "id": k,
            "state": {
                "name": k,
                "paths": paths,
                "rule_group": "oral divalent/trivalent metal chelator or antacid (reduces fluoroquinolone/tetracycline/levothyroxine absorption)",
            },
        }
        for k, paths in western.items()
        if any(kw in f"{k} {' '.join(paths)}" for kw in mineral_kws)
    ]

    # T3: Multi-path Western & TCM primary-path / misplacement check
    t3_w = [
        {"id": f"W:{k}", "state": {"name": k, "is_tcm": False, "candidate_paths": paths[:6]}}
        for k, paths in western.items()
        if len(paths) > 1
    ]
    t3_t = [
        {"id": f"T:{k}", "state": {"name": k, "is_tcm": True, "candidate_paths": paths[:6]}}
        for k, paths in tcm.items()
        if len(paths) > 1
    ]
    t3 = t3_w + t3_t

    # T4: Hidden TCM spec artifacts & implicit Western compounds (digits/latin/long names)
    t4_tcm = [
        {"id": f"T:{k}", "state": {"name": k, "is_tcm": True, "path": paths[0]}}
        for k, paths in tcm.items()
        if re.search(r"[0-9A-Za-z]|重$|装$|\s", k) or len(k) >= 9
    ]
    t4_comp = [
        {"id": f"W:{k}", "state": {"name": k, "is_tcm": False, "paths": paths}}
        for k, paths in western.items()
        if ("/" not in k and not k.startswith("复方")) and len(k) >= 5
    ]

    # T5: Western semanticTags QA (check if rule-assigned tags fit clinical primary use)
    t5 = [
        {
            "id": k,
            "state": {"name": k, "paths": paths, "assigned_tags": names[k]["tags"]},
        }
        for k, paths in western.items()
        if names.get(k, {}).get("tags")
    ]

    # T6: Ambiguous RxNorm matches (all 8)
    t6 = [
        {
            "id": k,
            "state": {
                "name": k,
                "aliases": names.get(k, {}).get("aliases", []),
                "paths": western.get(k, []),
                "candidate_rxcuis": cands,
            },
        }
        for k, cands in sorted(rxnorm.get("ambiguous", {}).items())
    ]

    # T7: Starter priority scoring among EN-localized Western drugs
    t7 = [
        {
            "id": k,
            "state": {
                "name": k,
                "en_name": names[k]["localized"]["en"],
                "aliases": names[k].get("aliases", []),
                "primary_path": paths[0],
            },
        }
        for k, paths in western.items()
        if "en" in names.get(k, {}).get("localized", {})
    ]

    return {
        "T1_misc_non_drug": t1,
        "T2_mineral_rule_qa": t2,
        "T3_multipath_tcm_w": t3,
        "T4_tcm_spec_check": t4_tcm,
        "T4_implicit_compound": t4_comp,
        "T5_semantic_tags_qa": t5,
        "T6_rxnorm_ambiguous": t6,
        "T7_starter_scoring": t7,
    }


def task_questions(task: str, state: dict[str, Any]) -> dict[str, Any]:
    if task == "T1_misc_non_drug":
        return {
            "is_patient_medication": {
                "type": "noul",
                "instructions": "Is this entry a real clinical medication a patient uses (as opposed to an in-vitro reagent, pure excipient, packaging, or non-drug item)?",
                "criteria": {"true": "Clinical drug/vaccine/therapeutic supplement", "false": "Diagnostic kit, non-drug consumable, or invalid entry"},
            },
            "needs_cleanup": {
                "type": "noul",
                "instructions": "Should this record be removed or segregated from a consumer medication-reminder catalog?",
                "criteria": {"true": "Diagnostic reagent, industrial/non-patient item, or invalid entry", "false": "Reasonable to keep in a medication catalog"},
            },
        }
    if task == "T2_mineral_rule_qa":
        return {
            "is_true_chelator": {
                "type": "noul",
                "instructions": "Does this medication actually act as an oral divalent/trivalent metal chelator or antacid (Ca/Fe/Mg/Al) that reduces absorption of fluoroquinolones, tetracyclines, or levothyroxine?",
                "criteria": {"true": "Oral calcium/iron/magnesium/aluminum supplement or antacid", "false": "False match (e.g. calcium channel blocker, systemic salt, non-chelating drug, or unrelated)"},
            },
        }
    if task == "T3_multipath_tcm_w":
        cands = state["candidate_paths"]
        criteria = {str(i): p for i, p in enumerate(cands)}
        return {
            "best_primary_path": {
                "type": "choice",
                "instructions": "Which candidate path best represents the primary clinical use most patients recognize?",
                "criteria": criteria,
            },
            "has_misplaced_path": {
                "type": "noul",
                "instructions": "Is any listed category path obviously wrong or clinically unrelated to this medication (e.g. gynecology drug under dentistry)?",
                "criteria": {"true": "Contains an obviously wrong/unrelated category", "false": "All listed categories are plausible"},
            },
        }
    if task == "T4_tcm_spec_check":
        return {
            "has_spec_artifact": {
                "type": "noul",
                "instructions": "Does this Chinese patent medicine name still contain leftover dosage-weight, pack-count, plaster-size, or specification text concatenated to the name?",
                "criteria": {"true": "Name contains leftover spec/size/count/coat text", "false": "Clean canonical medicine name"},
            },
        }
    if task == "T4_implicit_compound":
        return {
            "is_compound": {
                "type": "noul",
                "instructions": "Does this medication contain 2 or more distinct active pharmaceutical ingredients (fixed-dose combination)?",
                "criteria": {"true": "Combination product with >=2 active ingredients", "false": "Single active ingredient (including salts/esters)"},
            },
        }
    if task == "T5_semantic_tags_qa":
        return {
            "tags_accurate": {
                "type": "noul",
                "instructions": "Are ALL assigned Chinese clinical-intent tags accurate for the primary patient-facing use of this medication?",
                "criteria": {"true": "Every assigned tag accurately fits", "false": "At least one tag is misleading or wrong (e.g. topical NSAID tagged as antipyretic)"},
            },
        }
    if task == "T6_rxnorm_ambiguous":
        return {
            "is_ambiguous_risk": {
                "type": "noul",
                "instructions": "Given multiple candidate RxCUIs, is it unsafe to auto-assign a single English display name without manual pharmacy verification?",
                "criteria": {"true": "Unsafe/ambiguous — keep manual review", "false": "Unambiguously safe"},
            },
        }
    if task == "T7_starter_scoring":
        return {
            "good_starter": {
                "type": "noul",
                "instructions": "Is this a very common household OTC or primary-care chronic medication suitable for an app's default quick-pick starter suggestions?",
                "criteria": {"true": "Top common household/primary-care drug", "false": "Specialist, rare, hospital-only, or niche drug"},
            },
            "commonality": {
                "type": "score",
                "instructions": "How commonly would an everyday patient use this medication?",
                "criteria": ["rare_hospital_only", "specialist_chronic", "common_primary_care", "household_otc"],
            },
        }
    raise ValueError(f"Unknown task: {task}")


def task_positive_prob(task: str, resp: dict[str, Any], state: dict[str, Any]) -> float | None:
    """Extract the calibrated event probability from pplx-decider-v1.3:free answers."""
    if task == "T1_misc_non_drug":
        return parse_noul_prob(extract_decision_value(resp, "needs_cleanup"))
    if task == "T2_mineral_rule_qa":
        p = parse_noul_prob(extract_decision_value(resp, "is_true_chelator"))
        return None if p is None else (1.0 - p)  # event = FALSE POSITIVE
    if task == "T3_multipath_tcm_w":
        return parse_noul_prob(extract_decision_value(resp, "has_misplaced_path"))
    if task == "T4_tcm_spec_check":
        return parse_noul_prob(extract_decision_value(resp, "has_spec_artifact"))
    if task == "T4_implicit_compound":
        return parse_noul_prob(extract_decision_value(resp, "is_compound"))
    if task == "T5_semantic_tags_qa":
        p = parse_noul_prob(extract_decision_value(resp, "tags_accurate"))
        return None if p is None else (1.0 - p)  # event = TAG ERROR
    if task == "T6_rxnorm_ambiguous":
        return parse_noul_prob(extract_decision_value(resp, "is_ambiguous_risk"))
    if task == "T7_starter_scoring":
        return parse_noul_prob(extract_decision_value(resp, "good_starter"))
    return None


def task_positive_flag(task: str, resp: dict[str, Any], state: dict[str, Any]) -> bool | None:
    prob = task_positive_prob(task, resp, state)
    return None if prob is None else (prob >= 0.5)


# ---------------------------------------------------------------------------
# Coverage allocation using Fourier clustering + Beta posterior uncertainty
# ---------------------------------------------------------------------------

TASK_IMPACT_WEIGHT = {
    "T2_mineral_rule_qa": 1.00,      # safety-critical
    "T1_misc_non_drug": 0.90,        # high catalog cleanliness impact
    "T5_semantic_tags_qa": 0.85,     # directly powers search intent
    "T3_multipath_tcm_w": 0.80,      # primary category accuracy
    "T4_tcm_spec_check": 0.70,       # residual name hygiene
    "T4_implicit_compound": 0.65,    # compound flag quality
    "T7_starter_scoring": 0.60,      # onboarding UX
    "T6_rxnorm_ambiguous": 0.50,     # tiny pool (8 items)
}


def compute_task_spectral_signals(data: dict[str, Any], pools: dict[str, list[dict[str, Any]]]) -> dict[str, dict[str, float]]:
    """Compute DFT power-spectral clustering over ordered catalog indicator sequences."""
    western, tcm, names = data["western"], data["tcm"], data["names"]
    # Order western by primary category path -> drug name (exposes category-level defect clustering!)
    w_ordered = sorted(western.items(), key=lambda kv: (kv[1][0], kv[0]))
    t_ordered = sorted(tcm.items(), key=lambda kv: (kv[1][0], kv[0]))

    t1_ids = {x["id"] for x in pools["T1_misc_non_drug"]}
    t2_ids = {x["id"] for x in pools["T2_mineral_rule_qa"]}
    t4_t_ids = {x["id"] for x in pools["T4_tcm_spec_check"]}
    t4_c_ids = {x["id"] for x in pools["T4_implicit_compound"]}

    return {
        "T1_misc_non_drug": spectral_profile([1.0 if k in t1_ids else 0.0 for k, _ in w_ordered]),
        "T2_mineral_rule_qa": spectral_profile([1.0 if k in t2_ids else 0.0 for k, _ in w_ordered]),
        "T3_multipath_tcm_w": spectral_profile([1.0 if len(p) > 1 else 0.0 for _, p in t_ordered]),
        "T4_tcm_spec_check": spectral_profile([1.0 if f"T:{k}" in t4_t_ids else 0.0 for k, _ in t_ordered]),
        "T4_implicit_compound": spectral_profile([1.0 if f"W:{k}" in t4_c_ids else 0.0 for k, _ in w_ordered]),
        "T5_semantic_tags_qa": spectral_profile([1.0 if names.get(k, {}).get("tags") else 0.0 for k, _ in w_ordered]),
        "T6_rxnorm_ambiguous": spectral_profile([1.0 if k in data["rxnorm"].get("ambiguous", {}) else 0.0 for k, _ in w_ordered]),
        "T7_starter_scoring": spectral_profile([1.0 if "en" in names.get(k, {}).get("localized", {}) else 0.0 for k, _ in w_ordered]),
    }


def recommended_coverage(
    task: str,
    pool_size: int,
    posterior: dict[str, float],
    spec: dict[str, float],
    budget_total: int,
    priority_scores: dict[str, float],
) -> dict[str, Any]:
    """Convert Beta posterior probability + DFT clustering into an actionable coverage decision."""
    p_mean = posterior["mean"]
    p_sd = posterior["sd"]
    ci_width = posterior["ci95_high"] - posterior["ci95_low"]
    if pool_size <= 16:
        return {"mode": "FULL_CENSUS", "target_n": pool_size, "reason": "Pool <= 16; full census cheaper than sampling."}
    if p_mean < 0.08 and posterior["ci95_high"] < 0.25:
        return {"mode": "EARLY_STOP_SPOTCHECK", "target_n": min(pool_size, 10), "reason": "Estimated defect probability very low."}
    total_priority = sum(priority_scores.values()) or 1.0
    share = priority_scores[task] / total_priority
    raw_alloc = max(12, int(round(budget_total * share)))
    target_n = min(pool_size, raw_alloc)
    if target_n >= pool_size * 0.8:
        mode = "NEAR_FULL_CENSUS"
        target_n = pool_size
    elif spec["clustering_index"] >= 0.45:
        mode = "CLUSTER_TARGETED_SCAN"
    else:
        mode = "STRATIFIED_UNIFORM_SAMPLE"
    return {
        "mode": mode,
        "target_n": target_n,
        "coverage_pct": round(target_n / pool_size * 100.0, 2),
        "reason": f"p_hat={p_mean:.2f} (sd={p_sd:.2f}, CI_w={ci_width:.2f}), clustering={spec['clustering_index']:.2f}",
    }


# ---------------------------------------------------------------------------
# Phases: smoke | estimate | execute
# ---------------------------------------------------------------------------

def cmd_smoke(api_key: str) -> None:
    global MODEL
    MODEL, free_models = discover_decision_model(api_key)
    print(f"Discovered active Decisions model: {MODEL} ({len(free_models)} free Decisions models available)")
    sample_state = {
        "name": "氨氯地平",
        "paths": ["心血管系统 > 钙通道阻断药 > 主要对血管产生影响的选择性钙通道阻断药 > 二氢吡啶衍生物 > 氨氯地平"],
        "assigned_tags": ["降压"],
    }
    qs = build_unified_questions(sample_state)
    resp = call_decisions_api(api_key, sample_state, qs)
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    (OUT_DIR / "smoke_response.json").write_text(json.dumps(resp, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Batched {len(qs)} questions in 1 call (usage={resp.get('usage')})")
    print(json.dumps(resp, ensure_ascii=False, indent=2)[:1200])


def cmd_unified(api_key: str, limit: int, workers: int) -> None:
    """Single-request multi-question batch audit over a stratified sample of Western drugs."""
    global MODEL
    MODEL, free_models = discover_decision_model(api_key)
    data = load_data()
    western, names = data["western"], data["names"]
    cache = load_cache()
    rng = random.Random(SEED + 2)
    keys = list(western.keys())
    chosen = rng.sample(keys, min(limit, len(keys)))

    separate_equiv_calls = 0
    batched_calls = 0
    total_input_tokens = 0
    total_output_tokens = 0
    lock = threading.Lock()
    rows: list[dict[str, Any]] = []

    def work(k: str) -> dict[str, Any]:
        nonlocal separate_equiv_calls, batched_calls, total_input_tokens, total_output_tokens
        meta = names.get(k, {})
        state = {
            "name": k,
            "paths": western[k][:6],
            "aliases": meta.get("aliases", []),
            "assigned_tags": meta.get("tags", []),
        }
        qs = build_unified_questions(state)
        key = request_key("UNIFIED", k, state, qs)
        with lock:
            if key in cache:
                resp = cache[key]["response"]
                cached = True
            else:
                cached = False
                resp = None
        if not cached:
            resp = call_decisions_api(api_key, state, qs)
            row = {"key": key, "task": "UNIFIED", "item_id": k, "state": state, "response": resp, "ts": time.time()}
            with lock:
                cache[key] = row
                append_cache(row)
        usage = resp.get("usage", {}) if isinstance(resp, dict) else {}
        with lock:
            separate_equiv_calls += len(qs)
            batched_calls += 1
            total_input_tokens += int(usage.get("input_tokens", 0))
            total_output_tokens += int(usage.get("output_tokens", 0))
        return {"id": k, "questions": len(qs), "answers": resp.get("answers", {})}

    with ThreadPoolExecutor(max_workers=workers) as ex:
        futs = [ex.submit(work, k) for k in chosen]
        for fut in as_completed(futs):
            rows.append(fut.result())

    saved_pct = (1.0 - batched_calls / separate_equiv_calls) * 100.0 if separate_equiv_calls else 0.0
    print(f"Unified batch complete: model={MODEL} (free_available={len(free_models)})")
    print(
        f"  items={len(rows)}, batched_calls={batched_calls} vs separate_equiv={separate_equiv_calls} "
        f"(HTTP reduction: {saved_pct:.1f}%)"
    )
    print(f"  total_input_tokens={total_input_tokens}, total_output_tokens={total_output_tokens}, cost=0")


def cmd_estimate(api_key: str, pilot_per_task: int, execution_budget: int) -> None:
    data = load_data()
    pools = build_task_pools(data)
    specs = compute_task_spectral_signals(data, pools)
    cache = load_cache()
    rng = random.Random(SEED)
    call_counter = [0]
    max_pilot_calls = pilot_per_task * len(pools) + 16

    task_results: dict[str, dict[str, Any]] = {}
    priority_scores: dict[str, float] = {}

    for task, pool in pools.items():
        nh = min(len(pool), pilot_per_task if task != "T6_rxnorm_ambiguous" else len(pool))
        sampled = rng.sample(pool, nh) if nh < len(pool) else list(pool)
        successes = 0
        parsed = 0
        probs: list[float] = []
        examples: list[dict[str, Any]] = []
        errors: list[str] = []

        for item in sampled:
            qs = task_questions(task, item["state"])
            try:
                resp = run_cached_decision(
                    api_key, cache, task, item["id"], item["state"], qs, call_counter, max_pilot_calls
                )
            except Exception as exc:
                errors.append(f"{item['id']}: {exc}")
                if "HTTP 401" in str(exc) or "HTTP 402" in str(exc) or "HTTP 403" in str(exc):
                    raise
                continue
            if resp is None:
                continue
            prob = task_positive_prob(task, resp, item["state"])
            flag = None if prob is None else (prob >= 0.5)
            if prob is not None:
                parsed += 1
                probs.append(prob)
                if flag:
                    successes += 1
            examples.append({
                "id": item["id"],
                "prob": None if prob is None else round(prob, 4),
                "event": flag,
                "raw_decisions": {q: extract_decision_value(resp, q) for q in qs},
            })

        post = beta_posterior(successes, parsed)
        soft_mean = round(sum(probs) / len(probs), 4) if probs else 0.0
        soft_var = round(sum((p - soft_mean) ** 2 for p in probs) / len(probs), 6) if probs else 0.0
        spec = specs[task]
        impact = TASK_IMPACT_WEIGHT[task]
        # Neyman + Fourier priority weight: impact * sqrt(pool_size * var_posterior) * (1 + clustering)
        p_score = impact * math.sqrt(len(pool) * max(post["var"], 1e-4)) * (1.0 + 0.5 * spec["clustering_index"])
        priority_scores[task] = p_score
        task_results[task] = {
            "pool_size": len(pool),
            "pilot_requested": nh,
            "pilot_parsed": parsed,
            "pilot_events": successes,
            "soft_prob_mean": soft_mean,
            "soft_prob_var": soft_var,
            "posterior": post,
            "spectral": spec,
            "impact_weight": impact,
            "priority_score": round(p_score, 4),
            "errors": errors,
            "flagged_examples": sorted(
                [e for e in examples if e["event"] is True],
                key=lambda x: -(x["prob"] or 0.0),
            )[:5],
            "all_examples_count": len(examples),
        }

    plan: dict[str, Any] = {
        "model": MODEL,
        "seed": SEED,
        "new_api_calls_used": call_counter[0],
        "execution_budget_planned": execution_budget,
        "tasks": {},
    }
    for task, info in task_results.items():
        cov = recommended_coverage(
            task, info["pool_size"], info["posterior"], info["spectral"], execution_budget, priority_scores
        )
        plan["tasks"][task] = {**info, "coverage_decision": cov}

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    plan_path = OUT_DIR / "coverage_plan.json"
    plan_path.write_text(json.dumps(plan, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    # Write concise markdown summary
    md = [
        "# Decider V1.3 + Fourier Spectral Probability Estimation Report",
        "",
        f"- Model: `{MODEL}`",
        f"- New API calls used (Stage A pilot): `{call_counter[0]}`",
        f"- Execution budget planned (Stage B): `{execution_budget}`",
        "",
        "| Task | Pool `N` | Pilot `k/n` | Posterior `p̂` (95% CI) | DFT LowFreq | Flatness | ClusterIdx | Priority | Decision | Target `n` |",
        "| --- | ---: | ---: | --- | ---: | ---: | ---: | ---: | --- | ---: |",
    ]
    for task, info in sorted(plan["tasks"].items(), key=lambda kv: -kv[1]["priority_score"]):
        post = info["posterior"]
        sp = info["spectral"]
        cd = info["coverage_decision"]
        md.append(
            f"| `{task}` | {info['pool_size']} | {info['pilot_events']}/{info['pilot_parsed']} | "
            f"{post['mean']:.2%} [{post['ci95_low']:.1%}, {post['ci95_high']:.1%}] | "
            f"{sp['low_freq_ratio']:.2f} | {sp['spectral_flatness']:.2f} | {sp['clustering_index']:.2f} | "
            f"{info['priority_score']:.3f} | `{cd['mode']}` | {cd['target_n']} |"
        )
    (OUT_DIR / "estimate_summary.md").write_text("\n".join(md) + "\n", encoding="utf-8")
    print("\n".join(md))


def cmd_execute(api_key: str, max_calls: int, workers: int) -> None:
    plan_path = OUT_DIR / "coverage_plan.json"
    if not plan_path.exists():
        raise RuntimeError("Run --phase estimate first to generate coverage_plan.json.")
    plan = json.loads(plan_path.read_text(encoding="utf-8"))
    data = load_data()
    pools = build_task_pools(data)
    cache = load_cache()
    rng = random.Random(SEED + 1)
    lock = threading.Lock()
    new_calls = [0]

    # Probability-driven expansion: T4_tcm_spec_check showed 50% dirty rate in pilot on a tiny N=152 pool -> full census!
    targets: dict[str, int] = {
        "T4_tcm_spec_check": len(pools["T4_tcm_spec_check"]),
        "T1_misc_non_drug": max(plan["tasks"]["T1_misc_non_drug"]["coverage_decision"]["target_n"], 45),
        "T5_semantic_tags_qa": max(plan["tasks"]["T5_semantic_tags_qa"]["coverage_decision"]["target_n"], 63),
        "T3_multipath_tcm_w": min(plan["tasks"]["T3_multipath_tcm_w"]["coverage_decision"]["target_n"], 80),
        "T2_mineral_rule_qa": 24,
        "T6_rxnorm_ambiguous": len(pools["T6_rxnorm_ambiguous"]),
    }

    work_items: list[tuple[str, dict[str, Any], dict[str, Any]]] = []
    for task, target_n in targets.items():
        pool = pools[task]
        n = min(len(pool), target_n)
        chosen = list(pool) if n >= len(pool) else rng.sample(pool, n)
        for item in chosen:
            work_items.append((task, item, task_questions(task, item["state"])))

    def worker(entry: tuple[str, dict[str, Any], dict[str, Any]]) -> dict[str, Any] | None:
        task, item, qs = entry
        key = request_key(task, item["id"], item["state"], qs)
        with lock:
            if key in cache:
                resp = cache[key]["response"]
                cached = True
            else:
                if new_calls[0] >= max_calls:
                    return None
                new_calls[0] += 1
                cached = False
                resp = None
        if not cached:
            resp = call_decisions_api(api_key, item["state"], qs)
            row = {"key": key, "task": task, "item_id": item["id"], "state": item["state"], "response": resp, "ts": time.time()}
            with lock:
                cache[key] = row
                append_cache(row)
        prob = task_positive_prob(task, resp, item["state"])
        return {
            "task": task,
            "id": item["id"],
            "prob": None if prob is None else round(prob, 4),
            "event": None if prob is None else (prob >= 0.5),
            "state": item["state"],
            "answers": {q: extract_decision_value(resp, q) for q in qs},
        }

    results_by_task: dict[str, list[dict[str, Any]]] = defaultdict(list)
    errors: list[str] = []
    with ThreadPoolExecutor(max_workers=workers) as ex:
        futs = {ex.submit(worker, entry): entry for entry in work_items}
        for fut in as_completed(futs):
            task, item, _ = futs[fut]
            try:
                res = fut.result()
                if res is not None:
                    results_by_task[task].append(res)
            except Exception as exc:
                errors.append(f"{task}:{item['id']}: {exc}")

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    flagged_path = OUT_DIR / "stage_b_flagged.jsonl"
    flagged_rows: list[dict[str, Any]] = []
    md = [
        "# Decider V1.3 + Fourier Stage B Execution Report",
        "",
        f"- Model: `{MODEL}`",
        f"- New API calls used (Stage B): `{new_calls[0]}`",
        f"- Errors: `{len(errors)}`",
        "",
        "| Task | Pool `N` | Audited `n` | Coverage | Flagged `k` | Rate `k/n` | Beta `p̂` (95% CI) |",
        "| --- | ---: | ---: | ---: | ---: | ---: | --- |",
    ]
    for task in targets:
        rows = results_by_task[task]
        parsed = [r for r in rows if r["event"] is not None]
        flagged = sorted([r for r in parsed if r["event"]], key=lambda x: -(x["prob"] or 0.0))
        flagged_rows.extend(flagged)
        post = beta_posterior(len(flagged), len(parsed))
        pool_n = len(pools[task])
        md.append(
            f"| `{task}` | {pool_n} | {len(parsed)} | {len(parsed)/pool_n:.1%} | {len(flagged)} | "
            f"{(len(flagged)/len(parsed) if parsed else 0):.1%} | {post['mean']:.1%} [{post['ci95_low']:.1%}, {post['ci95_high']:.1%}] |"
        )
    md.append("")
    md.append("## Top High-Confidence Flagged Findings")
    for task in ("T4_tcm_spec_check", "T1_misc_non_drug", "T2_mineral_rule_qa", "T5_semantic_tags_qa", "T3_multipath_tcm_w"):
        rows = sorted([r for r in results_by_task[task] if r["event"]], key=lambda x: -(x["prob"] or 0.0))[:12]
        md.append(f"\n### `{task}` ({sum(1 for r in results_by_task[task] if r['event'])} flagged)")
        for r in rows:
            md.append(f"- `{r['id']}` (`p={r['prob']:.3f}`)")
    if errors:
        md.append(f"\n## Errors ({len(errors)})")
        for e in errors[:10]:
            md.append(f"- {e}")

    flagged_path.write_text("\n".join(json.dumps(r, ensure_ascii=False) for r in flagged_rows) + "\n", encoding="utf-8")
    (OUT_DIR / "stage_b_summary.md").write_text("\n".join(md) + "\n", encoding="utf-8")
    print("\n".join(md))


def main() -> None:
    parser = argparse.ArgumentParser(description="Audit drug catalog via OpenRouter Decisions API + Fourier statistics.")
    parser.add_argument("--phase", choices=("smoke", "estimate", "execute", "unified"), required=True)
    parser.add_argument("--pilot-per-task", type=int, default=6)
    parser.add_argument("--execution-budget", type=int, default=240)
    parser.add_argument("--max-calls", type=int, default=350)
    parser.add_argument("--limit", type=int, default=20)
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()

    api_key = os.environ.get("OPENROUTER_API_KEY", "").strip()
    if not api_key:
        sys.stderr.write("Missing OPENROUTER_API_KEY environment variable.\n")
        sys.exit(2)

    if args.phase == "smoke":
        cmd_smoke(api_key)
    elif args.phase == "estimate":
        cmd_estimate(api_key, args.pilot_per_task, args.execution_budget)
    elif args.phase == "unified":
        cmd_unified(api_key, args.limit, args.workers)
    else:
        cmd_execute(api_key, args.max_calls, args.workers)


if __name__ == "__main__":
    main()

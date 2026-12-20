#!/usr/bin/env python3
"""Offline CI hygiene guards for Anshin's bundled drug catalog assets.

Prevents regression of data-quality defects caught by stratified sampling and
Decider V1.3 audits: diagnostic kits, non-consumer misc items, TCM spec artifacts,
cross-catalog duplicates, alias semantic warnings, and taxonomy typos.
"""

from __future__ import annotations

import json
import re
import unittest
from pathlib import Path

from drug_aliases import find_alias_semantic_warnings, load_alias_source
from drug_data_cleaning import DIAGNOSTIC_KIT_TOKENS, NON_CONSUMER_WESTERN_SUBCATS

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app" / "src" / "main" / "assets" / "json"

TCM_DIRTY_RE = re.compile(
    r"(?:\d+(?:\.\d+)?\s*(?:cm|㎝|mm|mg|ml|ｇ|g|c|s)?\s*[×x*]\s*\d+|"
    r"每\s*\d*\s*(?:[丸粒片袋克瓶支盒枚贴]|素片)重?|"
    r"片芯重|基片重|薄膜衣小?片|μg|规格|[：:]|、)",
    re.I,
)


def load_assets() -> tuple[dict, dict, dict, list[str]]:
    catalog = json.loads((ASSETS / "drug_catalog.json").read_text(encoding="utf-8"))
    categories = json.loads((ASSETS / "drug_categories.json").read_text(encoding="utf-8"))
    names = json.loads((ASSETS / "drug_names.json").read_text(encoding="utf-8"))["names"]
    w_paths: list[str] = []
    for node in categories["western"]:
        parent = w_paths[node["parent"]] if node.get("parent") is not None else None
        w_paths.append(node["name"] if parent is None else f"{parent} > {node['name']}")
    return catalog, categories, names, w_paths


class DrugCatalogHygieneTest(unittest.TestCase):
    def test_no_cross_catalog_name_overlap(self):
        catalog, _, _, _ = load_assets()
        overlap = set(catalog["western"]) & set(catalog["tcm"])
        self.assertEqual(set(), overlap, f"Cross-catalog duplicate names found: {sorted(overlap)}")

    def test_no_diagnostic_kits_or_non_consumer_misc_in_western(self):
        catalog, _, _, w_paths = load_assets()
        kits = [k for k in catalog["western"] if any(tok in k for tok in DIAGNOSTIC_KIT_TOKENS)]
        self.assertEqual([], kits, f"Diagnostic kits leaked into Western catalog: {kits[:5]}")

        bad_paths = []
        for name, rec in catalog["western"].items():
            for idx in rec["categories"]:
                p = w_paths[idx]
                if any(p.startswith(prefix) for prefix in NON_CONSUMER_WESTERN_SUBCATS):
                    bad_paths.append((name, p))
        self.assertEqual([], bad_paths, f"Non-consumer misc paths leaked: {bad_paths[:5]}")

    def test_no_tcm_spec_artifacts_in_canonical_names(self):
        catalog, _, _, _ = load_assets()
        dirty = [k for k in catalog["tcm"] if TCM_DIRTY_RE.search(k)]
        self.assertEqual([], dirty, f"Dirty TCM names found: {dirty[:10]}")

    def test_no_alias_semantic_warnings_or_taxonomy_typos(self):
        catalog, _, _, w_paths = load_assets()
        warnings = find_alias_semantic_warnings(set(catalog["western"]), load_alias_source())
        self.assertEqual([], warnings, f"Alias semantic warnings found: {warnings[:5]}")
        self.assertFalse(any("消抗炎药" in p for p in w_paths))
        self.assertFalse(any("抑制抑制" in p for p in w_paths))

    def test_all_category_nodes_localized_across_four_locales(self):
        _, categories, _, _ = load_assets()
        missing = []
        for tree in ("western", "tcm"):
            for node in categories[tree]:
                labels = node.get("labels") or {}
                for locale in ("en", "ja", "ko"):
                    if not labels.get(locale):
                        missing.append((tree, node["name"], locale))
        self.assertEqual([], missing, f"Untranslated category nodes found: {missing[:10]}")

    def test_western_pinyin_abbreviations_and_no_endocrine_hypoglycemic_leak(self):
        catalog, _, names, w_paths = load_assets()
        self.assertEqual("amxl", names["阿莫西林"].get("abbr"))
        self.assertEqual("blf", names["布洛芬"].get("abbr"))
        self.assertEqual("aspl", names["阿司匹林"].get("abbr"))
        for hormone in ("缩宫素", "加压素", "曲安西龙", "三磷酸腺苷辅酶胰岛素"):
            self.assertNotIn("降糖", names.get(hormone, {}).get("tags", []))
        self.assertNotIn("抗凝", names.get("双嘧达莫", {}).get("tags", []))
        self.assertNotIn("降压", names.get("尼莫地平", {}).get("tags", []))
        self.assertNotIn("止痛", names.get("牛磺酸", {}).get("tags", []))
        self.assertTrue(w_paths[catalog["western"]["维生素C"]["categories"][0]].startswith("消化道及代谢 > 维生素类"))
        self.assertGreaterEqual(sum(1 for v in names.values() if v.get("starter")), 23)


if __name__ == "__main__":
    unittest.main()

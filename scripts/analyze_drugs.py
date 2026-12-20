#!/usr/bin/env python3
# /// script
# requires-python = ">=3.11"
# dependencies = [
#   "pypinyin>=0.51.0",
# ]
# ///
"""分析和清理药品 JSON 数据库，输出整理后的标准格式"""
import collections
import hashlib
import json
import os
from datetime import UTC, datetime

from drug_aliases import build_clean_aliases, load_alias_source
from drug_catalog import CATALOG_FILE, CATEGORIES_FILE, NAMES_FILE, SCHEMA_VERSION, write_catalog
from drug_category_rules import normalize_western_path
from drug_data_cleaning import (
    build_drug_initials,
    build_western_pinyin_abbrs,
    is_non_consumer_western_path,
    merge_format_duplicate_records,
    reorder_tcm_paths,
    reorder_western_paths,
    replace_path_leaf,
    should_keep_source_record,
    strip_tcm_spec_suffix,
)
from drug_localization import build_localization

PROJECT_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
RAW_BASE = os.path.join(PROJECT_ROOT, "scripts", "data")
ASSET_BASE = os.path.join(PROJECT_ROOT, "app", "src", "main", "assets", "json")
DATASET_MANIFEST = os.path.join(ASSET_BASE, "drug_dataset_manifest.json")
DATA_VERSION = str(SCHEMA_VERSION)
PROTECTED_CANONICAL_NAMES = set(load_alias_source())

def analyze(path, label):
    with open(path, encoding="utf-8") as f:
        data = json.load(f)

    total = len(data)
    multi_cat = sum(1 for v in data.values() if isinstance(v, list))
    single_cat = total - multi_cat

    all_paths = []
    for v in data.values():
        if isinstance(v, list):
            all_paths.extend(v)
        else:
            all_paths.append(v)

    # 顶级分类统计
    top_cats = collections.Counter()
    for p in all_paths:
        top = p.split(" > ")[0].strip()
        top_cats[top] += 1

    # 路径深度统计
    depth_dist = collections.Counter(len(p.split(" > ")) for p in all_paths)

    # 检测问题数据
    empty_names = [k for k in data if not k.strip()]
    empty_paths = [k for k, v in data.items() if (isinstance(v, list) and not v) or (isinstance(v, str) and not v.strip())]
    dup_paths = {k: v for k, v in data.items() if isinstance(v, list) and len(set(v)) != len(v)}

    print(f"\n{'='*50}")
    print(f"  {label}")
    print(f"{'='*50}")
    print(f"药品总数: {total}")
    print(f"单分类: {single_cat} | 多分类: {multi_cat}")
    print(f"分类路径总计: {len(all_paths)}")
    print("\n路径深度分布:")
    for depth in sorted(depth_dist):
        print(f"  {depth}级: {depth_dist[depth]} 条")
    print("\n顶级分类 (前20):")
    for cat, cnt in top_cats.most_common(20):
        print(f"  {cnt:4d}  {cat}")
    print("\n数据质量问题:")
    print(f"  空药名: {len(empty_names)}")
    print(f"  空路径: {len(empty_paths)}")
    print(f"  路径内重复: {len(dup_paths)}")
    if dup_paths:
        for k, v in list(dup_paths.items())[:3]:
            print(f"    示例: {k} -> {v}")
    return data, top_cats

def clean_and_normalize(data, source, normalize_path=None):
    """
    清理规则：
    1. 去除空药名、空路径条目
    2. 路径内去重（同一药名下重复路径）
    3. 统一格式：value 始终为 list（即使单分类也用 list）
    4. 按药名拼音/笔画排序（这里按 Unicode 排序）
    """
    cleaned = {}
    for name, paths in data.items():
        name = name.strip()
        if not name:
            continue
        if not should_keep_source_record(name, source):
            continue
        if source == "tcm":
            name = strip_tcm_spec_suffix(name)
        paths = [paths.strip()] if isinstance(paths, str) else [p.strip() for p in paths if p.strip()]
        if normalize_path is not None:
            paths = [normalize_path(p) for p in paths]
        if source == "western":
            paths = [p for p in paths if not is_non_consumer_western_path(p)]
        if source == "tcm":
            paths = [replace_path_leaf(p, name) for p in paths]
        # 路径内去重，保持顺序
        seen = set()
        deduped = []
        for p in paths:
            if p not in seen:
                seen.add(p)
                deduped.append(p)
        if not deduped:
            continue
        if name in cleaned:
            existing = cleaned[name]
            for p in deduped:
                if p not in existing:
                    existing.append(p)
        else:
            cleaned[name] = deduped
    cleaned = merge_format_duplicate_records(cleaned, protected_names=PROTECTED_CANONICAL_NAMES)
    if source == "western":
        cleaned = {name: reorder_western_paths(paths) for name, paths in cleaned.items()}
    elif source == "tcm":
        cleaned = {name: reorder_tcm_paths(name, paths) for name, paths in cleaned.items()}
    # 按药名 Unicode 排序
    return dict(sorted(cleaned.items()))


SEMANTIC_TAG_RULES: tuple[tuple[tuple[str, ...], tuple[str, ...]], ...] = (
    (("抗高血压药", "作用于肾素-血管紧张素系统", "血管紧张素", "钙通道阻断药", "β-受体阻断药"), ("降压",)),
    (("糖尿病用药", "胰岛素及其同系物", "双胍类", "磺脲类", "非胰岛素类降血糖药"), ("降糖",)),
    (("血脂调节剂", "他汀"), ("降脂",)),
    (("其它解热镇痛药", "水杨酸及其衍生物", "酰苯胺类"), ("退烧", "止痛")),
    (("非甾体抗炎药", "镇痛药"), ("止痛",)),
    (("非甾体抗炎药", "抗炎和抗风湿药"), ("消炎",)),
    (("系统用抗组胺药",), ("抗过敏",)),
    (("质子泵抑制药", "治疗与胃酸分泌相关"), ("胃药", "护胃")),
    (("血小板聚集抑制剂",), ("抗血小板",)),
    (("抗血栓形成药",), ("抗凝",)),
    (("系统用抗菌药", "广谱青霉素类", "头孢菌素", "大环内酯", "氟喹诺酮"), ("抗生素",)),
    (("止咳", "镇咳"), ("止咳",)),
    (("阻塞性气管疾病用药",), ("平喘",)),
)


def build_semantic_tags(western_catalog: dict[str, list[str]]) -> dict[str, list[str]]:
    """Derive concise clinical-intent search tags deterministically from ATC paths."""
    result: dict[str, list[str]] = {}
    for name, paths in western_catalog.items():
        # Strip the top-level hormone header containing the word "胰岛素" to prevent tagging pituitary/steroid drugs as 降糖.
        joined = " ".join(p.replace("非性激素和胰岛素类的激素类系统用药", "") for p in paths)
        is_thrombolytic = any(tok in name or tok in joined for tok in ("纤溶酶原", "抗血栓形成药 > 酶类", "尿激酶", "链激酶"))
        tags: list[str] = []
        for triggers, labels in SEMANTIC_TAG_RULES:
            if any(trigger in joined for trigger in triggers):
                for label in labels:
                    if label == "抗凝" and (is_thrombolytic or "抗血小板" in tags):
                        continue
                    if label == "降糖" and "辅酶胰岛素" in name:
                        continue
                    if label == "降压" and name == "尼莫地平":
                        continue
                    if label in ("退烧", "止痛") and name == "牛磺酸":
                        continue
                    if label == "止痛" and name == "阿托品异丙嗪":
                        continue
                    if label not in tags:
                        tags.append(label)
        if tags:
            result[name] = tags
    return result

def build_category_tree(data):
    """从扁平路径构建分类树，叶子节点为药名列表"""
    tree = {}
    for name, paths in data.items():
        for path in paths:
            parts = [p.strip() for p in path.split(" > ")]
            node = tree
            for part in parts[:-1]:
                child = node.get(part)
                # 若叶子已被提前占用为列表，转为 dict
                if isinstance(child, list):
                    node[part] = {"__drugs__": child}
                elif child is None:
                    node[part] = {}
                node = node[part]
            leaf = parts[-1]
            if leaf not in node:
                node[leaf] = []
            if isinstance(node[leaf], list):
                if name not in node[leaf]:
                    node[leaf].append(name)
            elif isinstance(node[leaf], dict):
                node[leaf].setdefault("__drugs__", [])
                if name not in node[leaf]["__drugs__"]:
                    node[leaf]["__drugs__"].append(name)
    return tree

def count_tree(tree, depth=0):
    if isinstance(tree, list):
        return len(tree)
    return sum(count_tree(v, depth+1) for v in tree.values())

def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()

def preserved_generated_at(manifest_path, comparable_payload):
    if not os.path.exists(manifest_path):
        return None
    try:
        with open(manifest_path, encoding="utf-8") as f:
            existing = json.load(f)
    except (OSError, json.JSONDecodeError):
        return None
    for key, value in comparable_payload.items():
        if existing.get(key) != value:
            return None
    return existing.get("generatedAt")

def write_dataset_manifest(western_count, tcm_count, reviewed_alias_count, initial_count, localization):
    source_files = {
        "drugs.json": os.path.join(RAW_BASE, "drugs.json"),
        "tcm_drugs_flat.json": os.path.join(RAW_BASE, "tcm_drugs_flat.json"),
        "drug_aliases_reviewed.json": os.path.join(RAW_BASE, "drug_aliases_reviewed.json"),
        "drug_name_starters.json": os.path.join(RAW_BASE, "drug_name_starters.json"),
        "drug_category_labels.tsv": os.path.join(RAW_BASE, "drug_category_labels.tsv"),
        "drug_reference_names.tsv": os.path.join(RAW_BASE, "drug_reference_names.tsv"),
        "drug_rxnorm_matches.json": os.path.join(RAW_BASE, "drug_rxnorm_matches.json"),
    }
    asset_files = {
        name: os.path.join(ASSET_BASE, name) for name in (CATALOG_FILE, CATEGORIES_FILE, NAMES_FILE)
    }
    comparable_payload = {
        "dataVersion": DATA_VERSION,
        "generator": "scripts/analyze_drugs.py",
        "westernDrugCount": western_count,
        "tcmDrugCount": tcm_count,
        "reviewedAliasCount": reviewed_alias_count,
        "initialCount": initial_count,
        "localization": localization,
        "sourceHashes": {name: sha256_file(path) for name, path in source_files.items()},
        "assetHashes": {name: sha256_file(path) for name, path in asset_files.items()},
    }
    manifest = {
        **comparable_payload,
        "generatedAt": preserved_generated_at(DATASET_MANIFEST, comparable_payload)
        or datetime.now(UTC).replace(microsecond=0).isoformat().replace("+00:00", "Z"),
    }
    with open(DATASET_MANIFEST, "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
        f.write("\n")
    return manifest

# ---- 分析 ----
drugs_data, _ = analyze(os.path.join(RAW_BASE, "drugs.json"), "drugs.json — 西药（ATC 分类）")
tcm_data, _ = analyze(os.path.join(RAW_BASE, "tcm_drugs_flat.json"), "tcm_drugs_flat.json — 中成药")

# ---- 清理 ----
print("\n\n" + "="*50)
print("  清理处理")
print("="*50)

drugs_clean = clean_and_normalize(drugs_data, source="western", normalize_path=normalize_western_path)
tcm_clean = clean_and_normalize(tcm_data, source="tcm")
# Prevent cleaned TCM spec-stripped names (e.g. 碘甘油1% -> 碘甘油) from duplicating canonical Western records.
tcm_clean = {name: paths for name, paths in tcm_clean.items() if name not in drugs_clean}

print(f"西药: {len(drugs_data)} -> {len(drugs_clean)} (清理了 {len(drugs_data)-len(drugs_clean)} 条)")
print(f"中药: {len(tcm_data)} -> {len(tcm_clean)} (清理了 {len(tcm_data)-len(tcm_clean)} 条)")

# ---- 输出清理后的文件 ----
drug_initials = build_drug_initials(drugs_clean, tcm_clean)
aliases_clean = build_clean_aliases(set(drugs_clean), load_alias_source())
semantic_tags = build_semantic_tags(drugs_clean)
pinyin_abbrs = build_western_pinyin_abbrs(drugs_clean)
categories, names, starters, localization = build_localization(drugs_clean, tcm_clean)
write_catalog(
    {"western": drugs_clean, "tcm": tcm_clean},
    categories,
    drug_initials,
    aliases_clean,
    names,
    starters,
    tags=semantic_tags,
    abbrs=pinyin_abbrs,
)
dataset_manifest = write_dataset_manifest(
    len(drugs_clean), len(tcm_clean), len(aliases_clean), len(drug_initials), localization,
)
print(f"  {DATASET_MANIFEST} (dataVersion {dataset_manifest['dataVersion']})")

# ---- 分类树统计 ----
print("\n\n" + "="*50)
print("  西药分类树（前3层）")
print("="*50)
tree = build_category_tree(drugs_clean)
for top, sub in sorted(tree.items()):
    drug_count = count_tree(sub)
    print(f"\n[{top}] ({drug_count} 种药)")
    if isinstance(sub, dict):
        for sec, sub2 in sorted(sub.items())[:5]:
            c = count_tree(sub2)
            print(f"  ├─ {sec} ({c}种)")

print("\n\n" + "="*50)
print("  中药分类树（前3层）")
print("="*50)
tree_tcm = build_category_tree(tcm_clean)
for top, sub in sorted(tree_tcm.items()):
    drug_count = count_tree(sub)
    print(f"\n[{top}] ({drug_count} 种药)")
    if isinstance(sub, dict):
        for sec, sub2 in sorted(sub.items())[:5]:
            c = count_tree(sub2)
            print(f"  ├─ {sec} ({c}种)")

print("\n完成！")

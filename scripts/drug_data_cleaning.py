"""Shared cleaning helpers for MedLog drug seed assets."""

from __future__ import annotations

import re
import unicodedata
from collections import defaultdict
from collections.abc import Iterable

from pypinyin import lazy_pinyin

PRIMARY_SOURCE_OVERRIDES = {
    "复方樟脑乳膏": "tcm",
    "复方甘草片": "western",
}

DIAGNOSTIC_KIT_TOKENS = (
    "药盒",
    "试剂盒",
    "免疫分析",
    "放射免疫",
    "诊断试剂",
    "检测试剂",
    "放免",
    "试纸",
)

_TCM_COLON_SPEC_RE = re.compile(r"(?:糖衣片?|薄膜衣片?)?[：:].*$")
_TCM_INGREDIENT_TAIL_RE = re.compile(r"[、，,。].*$")
_TCM_UNCLOSED_PAREN_RE = re.compile(r"[（(][^）)]*$")
_TCM_SIZE_RE = re.compile(
    r"\s*\d+(?:\.\d+)?\s*(?:cm|㎝|mm|mg|ml|ｇ|g|克|丸|粒|片|袋|c|s)?\s*[×x*/]\s*"
    r"\d*(?:\.\d+)?\s*(?:cm|㎝|mm|mg|ml|ｇ|g|克|丸|粒|片|袋|瓶|板|c|s)?\d?[；;]?.*$",
    re.I,
)
_TCM_PER_UNIT_RE = re.compile(
    r"(?:每\s*\d*\s*(?:[丸粒片袋克瓶支盒枚贴]|素片)重?(?:\d+(?:\.\d+)?克?|[O〇])?|"
    r"每[瓶支盒袋]装|片芯重|基片重|薄膜衣小?片|装)$"
)
_TCM_TRAILING_WEIGHT_RE = re.compile(r"\s*\d+(?:\.\d+)?\.?\s*(?:μg|ug|mg|ml|ｇ|g|克|s|%|片|丸|粒|袋)?/?$", re.I)
_TCM_PACK_COUNT_RE = re.compile(r"(?<=[丸粒片袋散膏丹])\d+(?:\.\d+)?\s*(?:[丸粒片袋克sμg-]|/)*$", re.I)
_TCM_TRAILING_NUM_PUNCT_RE = re.compile(r"[\s0-9.%/-]+$")

NON_CONSUMER_WESTERN_SUBCATS = (
    "杂类 > 诊断用放射性药物",
    "杂类 > 诊断用药",
    "杂类 > 其它所有的非治疗用品",
)

_WESTERN_CATEGORY_PRIORITY = {
    "血液和造血器官": 0,
    "心血管系统": 1,
    "系统用抗感染药": 2,
    "抗肿瘤药和免疫机能调节药": 3,
    "神经系统": 4,
    "非性激素和胰岛素类的激素类系统用药": 5,
    "呼吸系统": 6,
    "肌肉-骨骼系统": 7,
    "生殖泌尿系统和性激素": 8,
    "抗寄生虫药、杀虫药和驱虫药": 9,
    "消化道及代谢": 10,
    "皮肤病用药": 11,
    "感觉器官": 12,
    "杂类": 13,
}

_LOCAL_SUBCATEGORY_PENALTY = (
    "口腔病药物",
    "关节和肌肉疼痛局部用药",
    "局部用药",
    "阴道给药",
    "咽喉用药",
    "眼科用药",
    "止泻药，肠道抗炎/抗感染药",
)


def is_diagnostic_kit_name(name: str) -> bool:
    return any(token in name for token in DIAGNOSTIC_KIT_TOKENS)


def is_non_consumer_western_path(path: str) -> bool:
    return any(path.startswith(prefix) for prefix in NON_CONSUMER_WESTERN_SUBCATS)


def strip_tcm_spec_suffix(name: str) -> str:
    """Remove trailing dosage-weight, coat-spec, plaster-size, pack-count, or ingredient tails from TCM names."""
    cleaned = name.strip()
    for _ in range(5):
        updated = _TCM_COLON_SPEC_RE.sub("", cleaned).strip()
        updated = _TCM_INGREDIENT_TAIL_RE.sub("", updated).strip()
        updated = _TCM_UNCLOSED_PAREN_RE.sub("", updated).strip()
        updated = _TCM_PER_UNIT_RE.sub("", updated).strip()
        updated = _TCM_SIZE_RE.sub("", updated).strip()
        updated = _TCM_PACK_COUNT_RE.sub("", updated).strip()
        updated = _TCM_TRAILING_WEIGHT_RE.sub("", updated).strip()
        updated = _TCM_TRAILING_NUM_PUNCT_RE.sub("", updated).strip()
        if updated == cleaned or len(updated) < 2:
            break
        cleaned = updated
    return cleaned


def reorder_western_paths(paths: list[str]) -> list[str]:
    """Place systemic primary therapeutic categories ahead of minor local/topical/misc paths."""
    if len(paths) <= 1:
        return paths

    def sort_key(item: tuple[int, str]) -> tuple[int, int, int]:
        idx, path = item
        parts = [p.strip() for p in path.split(" > ") if p.strip()]
        top = parts[0] if parts else ""
        is_local = 1 if any(token in path for token in _LOCAL_SUBCATEGORY_PENALTY) else 0
        # For anti-inflammatory analgesics like ibuprofen, prefer systemic NSAIDs over PDA/cardiac indications.
        if "维生素类" in path:
            top_rank = 0
        elif top == "心血管系统" and "其它治疗心脏病药" in path:
            top_rank = 9
        else:
            top_rank = _WESTERN_CATEGORY_PRIORITY.get(top, 12)
        return (is_local, top_rank, idx)

    return [path for _, path in sorted(enumerate(paths), key=sort_key)]


def should_keep_source_record(name: str, source: str) -> bool:
    if source == "western" and is_diagnostic_kit_name(name):
        return False
    primary_source = PRIMARY_SOURCE_OVERRIDES.get(name)
    return primary_source is None or primary_source == source


def format_duplicate_key(name: str) -> str:
    normalized = unicodedata.normalize("NFKC", name).casefold()
    normalized = normalized.replace("×", "x").replace("*", "x")
    return "".join(
        char
        for char in normalized
        if unicodedata.category(char)[0] not in {"P", "Z"}
    )


def merge_format_duplicate_records(
    data: dict[str, list[str]],
    protected_names: set[str] | None = None,
) -> dict[str, list[str]]:
    protected_names = protected_names or set()
    groups: dict[str, list[str]] = defaultdict(list)
    for name in data:
        groups[format_duplicate_key(name)].append(name)

    merged: dict[str, list[str]] = {}
    for names in groups.values():
        canonical_name = choose_canonical_display_name(names, protected_names)
        paths: list[str] = []
        seen_paths: set[str] = set()
        for name in names:
            for path in data[name]:
                normalized_path = replace_path_leaf(path, canonical_name)
                if normalized_path not in seen_paths:
                    seen_paths.add(normalized_path)
                    paths.append(normalized_path)
        merged[canonical_name] = paths
    return dict(sorted(merged.items()))


def choose_canonical_display_name(names: Iterable[str], protected_names: set[str] | None = None) -> str:
    protected_names = protected_names or set()
    return min(
        names,
        key=lambda name: (
            0 if name in protected_names else 1,
            sum(1 for char in name if unicodedata.category(char)[0] in {"P", "Z"}),
            len(name),
            name,
        ),
    )


def replace_path_leaf(path: str, leaf: str) -> str:
    parts = [part.strip() for part in path.split(" > ") if part.strip()]
    if not parts:
        return leaf
    parts[-1] = leaf
    return " > ".join(parts)


def build_drug_initials(*datasets: dict[str, list[str]]) -> dict[str, str]:
    names = sorted(name for dataset in datasets for name in dataset)
    return {name: pinyin_initial(name) for name in names}


def build_western_pinyin_abbrs(western_catalog: dict[str, list[str]]) -> dict[str, str]:
    """Build lowercase pinyin first-letter abbreviations (e.g. 阿莫西林 -> amxl) for fast input lookup."""
    abbrs: dict[str, str] = {}
    for name in sorted(western_catalog):
        letters = []
        for token in lazy_pinyin(name):
            ch = token[:1].lower()
            if "a" <= ch <= "z":
                letters.append(ch)
        abbr = "".join(letters)
        if len(abbr) >= 2:
            abbrs[name] = abbr
    return abbrs


def pinyin_initial(name: str) -> str:
    if not name:
        return "#"
    if "a" <= name[0] <= "z":
        return name[0].upper()
    if "A" <= name[0] <= "Z":
        return name[0]
    pinyin = lazy_pinyin(name[0])
    if not pinyin:
        return "#"
    initial = pinyin[0][:1].upper()
    return initial if "A" <= initial <= "Z" else "#"

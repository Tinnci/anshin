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


# Keyword-to-category affinity rules to avoid purely alphabetical primary selection for multi-path TCM drugs.
_TCM_NAME_PATH_AFFINITY: tuple[tuple[tuple[str, ...], tuple[str, ...], int], ...] = (
    # Form/site-specific specialty categories (strongest signal).
    (("阴道", "泡腾", "洗液", "调经", "乌鸡", "妇科", "妇炎", "更年", "安胎", "保胎", "产后", "乳癖", "经痛", "痛经", "坤"), ("妇科类",), 40),
    (("接骨", "续筋", "正骨", "跌打", "筋骨", "伤科"), ("骨伤科类 > 接骨续筋", "骨伤科类 > 疗伤止痛", "骨伤科类"), 38),
    (("伤湿", "祛痛", "追风", "活络膏", "镇痛膏", "骨痛", "风湿膏", "万花油"), ("骨伤科类 > 疗伤止痛", "骨伤科类 > 通络止痛", "骨伤科类"), 32),
    (("小儿", "儿童", "婴儿", "儿康", "宝宝"), ("儿科类",), 36),
    (("鼻炎", "鼻窦", "通窍", "鼻舒适", "辛夷", "鼻渊", "千柏鼻"), ("鼻科类",), 38),
    (("明目", "眼药", "滴眼", "护眼", "视力", "白内障"), ("眼科类",), 38),
    (("耳鸣", "耳聋", "聪耳", "中耳"), ("耳科类",), 34),
    (("咽炎", "利咽", "喉宝", "喉症", "嗓音", "清音", "润喉", "西瓜霜"), ("咽喉科类",), 36),
    (("牙痛", "口腔", "齿痛", "口炎", "溃烂"), ("口腔科类",), 34),
    # Organ/indication-specific internal-medicine signals.
    (("平喘", "止咳", "咳喘", "镇咳", "宣肺", "定喘", "喘灵", "痰饮"), ("内科止咳平喘剂", "内科祛痰剂"), 32),
    (("升血", "补血", "养血", "生血", "阿胶", "当归补血"), ("内科补益剂 > 养血", "内科补益剂 > 气血双补", "内科补益剂 > 滋阴"), 34),
    (("生白", "八珍", "十全", "归脾", "气血"), ("内科补益剂 > 气血双补", "内科补益剂 > 养血", "内科补益剂"), 28),
    (("桂枝", "感冒", "解表", "伤风", "桑菊", "银翘", "荆防"), ("内科解表类",), 32),
    (("止泻", "泄泻", "肠炎", "固肠", "痢", "止痢"), ("内科固涩剂 > 固肠止泻",), 34),
    (("健胃", "养胃", "愈疡", "胃泰", "胃康", "胃痛", "消食", "保和", "香砂"), ("内科消导剂", "内科理气剂 > 理气和中", "内科理气剂 > 理气疏肝", "内科安神剂 > 疏肝解郁"), 26),
    (("四逆", "顺气", "舒肝", "理气"), ("内科理气剂 > 理气和中", "内科理气剂 > 理气疏肝", "内科理气剂"), 28),
    (("醒脑", "定眩", "安神", "失眠", "助眠", "健脑", "脑安", "天麻"), ("内科祛风剂 > 平肝息风", "内科安神剂 > 养血宁心", "内科安神剂"), 26),
    (("前列", "泌尿", "舒泌", "淋通", "排石", "肾宝", "利湿", "通淋"), ("内科祛湿剂 > 清热利湿", "内科祛湿剂"), 28),
    (("补肾", "强肾", "全鹿", "龟鹿", "六味地黄", "金匮肾气", "壮阳", "固精"), ("内科补益剂 > 助阳", "内科补益剂 > 滋阴", "内科固涩剂 > 固肾涩精", "内科补益剂"), 26),
    (("白药", "止血", "云南白药", "断血流"), ("内科理气剂 > 止血", "骨伤科类 > 疗伤止痛", "外科类 > 解毒消肿"), 30),
    (("片仔癀", "消肿", "解毒", "疮", "疖", "痈"), ("外科类 > 解毒消肿", "内科清热剂 > 清热解毒"), 24),
    (("双黄连", "板蓝根", "清热解毒", "抗病毒", "连花"), ("内科清热剂 > 清热解毒",), 24),
    (("心痛", "冠心", "速效救心", "丹参", "血栓", "脑络", "复方丹参", "生脉", "黄芪生脉"), ("内科补益剂 > 益气养阴", "内科理气剂 > 活血化瘀", "内科补益剂 > 益气"), 24),
)

# High-frequency overly broad or form-mismatched primary buckets used as mild tie-breakers only.
_TCM_GENERIC_PENALTIES: dict[str, int] = {
    "内科安神剂 > 补脾益肾": -10,
    "内科理气剂 > 止血": -6,
    "内科理气剂 > 化瘀消癥": -4,
}


def _tcm_path_score(name: str, path: str) -> int:
    # Strip the leaf drug name before matching category tokens.
    cat_path = " > ".join(path.split(" > ")[:-1]) if " > " in path else path
    score = _TCM_GENERIC_PENALTIES.get(cat_path, 0)
    if ("膏" in name or "喷雾" in name or "气雾" in name or "贴" in name or "油" in name or "酊" in name) and (
        cat_path.startswith("骨伤科类") or cat_path.startswith("皮肤科类") or cat_path.startswith("外科类")
    ):
        score += 12
    for name_tokens, path_prefixes, bonus in _TCM_NAME_PATH_AFFINITY:
        if any(tok in name for tok in name_tokens):
            for rank, prefix in enumerate(path_prefixes):
                if cat_path.startswith(prefix):
                    # Earlier prefixes in the tuple are more specific matches.
                    score += bonus - rank * 3
                    break
    return score


def reorder_tcm_paths(name: str, paths: list[str]) -> list[str]:
    """Rank multi-path TCM categories by name/indication affinity instead of Unicode alphabetical order."""
    if len(paths) <= 1:
        return paths
    return [
        path
        for _, path in sorted(
            enumerate(paths),
            key=lambda item: (-_tcm_path_score(name, item[1]), item[0]),
        )
    ]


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

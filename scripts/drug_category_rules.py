"""Shared category normalization rules for MedLog drug assets."""

from __future__ import annotations

MISC_REHOME_RULES: dict[str, str] = {
    "系统用药的抗病毒药": "系统用抗感染药",
    "抗分支杆菌药": "系统用抗感染药",
    "性激素和生殖系统调节药": "生殖泌尿系统和性激素",
    "精神兴奋药": "神经系统",
    "抗抑郁药": "神经系统",
    "抗震颤麻痹药": "神经系统",
    "免疫抑制剂": "抗肿瘤药和免疫机能调节药",
    "内分泌疗法": "抗肿瘤药和免疫机能调节药",
    "垂体和下丘脑激素及其类似药物": "非性激素和胰岛素类的激素类系统用药",
    "血脂调节剂": "心血管系统",
    "抗高血压药": "心血管系统",
    "β-受体阻断药": "心血管系统",
    "钙通道阻断药": "心血管系统",
    "外周血管扩张剂": "心血管系统",
    "抗痤疮药": "皮肤病用药",
}


CATEGORY_TYPO_FIXES: dict[str, str] = {
    "局部用非甾体消抗炎药": "局部用非甾体抗炎药",
    "血管紧张素转化酶抑制抑制药，单方": "血管紧张素转化酶抑制药，单方",
    "血管紧张素转化酶抑制抑制药，复方": "血管紧张素转化酶抑制药，复方",
    "血管紧张素转化酶抑制抑制药和利尿药": "血管紧张素转化酶抑制药和利尿药",
    "血管紧张素转化酶抑制抑制药和钙通道阻断药": "血管紧张素转化酶抑制药和钙通道阻断药",
    "拟交感神经药，": "拟交感神经药",
    "EGFR酪氨酸k": "EGFR酪氨酸激酶抑制剂",
    "PD-1/PDL-1（编程细胞死亡蛋白1/死亡）": "PD-1/PD-L1抑制剂",
    "局部用于治疗痤疮的": "局部用抗痤疮药",
    "治疗痤疮的": "局部用抗痤疮药",
    "治疗牛皮癣的": "其它治疗牛皮癣药",
    "s 促甲状腺素类": "促甲状腺素类",
    "VEGF / VEGFR (血管内皮生长因子( VEGF ))抑制剂": "VEGF/VEGFR抑制剂",
    "血管内皮生长因子受体（VEGFR）": "VEGFR抑制剂",
    "肾上腺素能与抗胆碱能药物联合使用，包括三种与皮质类固醇联合使用。": "肾上腺素能与抗胆碱能药物复方（含三联）",
    "非质皮质甾体激素类的抗变态反应药": "非皮质甾体激素类的抗变态反应药",
}


def normalize_western_path(path: str) -> str:
    """Fix taxonomy typos and move clear ATC V/misc records under their system category."""
    parts = [CATEGORY_TYPO_FIXES.get(part.strip(), part.strip()) for part in path.split(" > ") if part.strip()]
    if not parts:
        return path
    if len(parts) >= 2 and parts[0] == "杂类":
        rehomed_top = MISC_REHOME_RULES.get(parts[1])
        if rehomed_top is not None:
            parts = [rehomed_top, *parts[1:]]
    return " > ".join(parts)

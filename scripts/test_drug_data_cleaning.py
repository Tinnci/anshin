#!/usr/bin/env python3
"""Tests for drug data normalization helpers."""

import unittest

from drug_data_cleaning import (
    build_drug_initials,
    merge_format_duplicate_records,
    reorder_tcm_paths,
    reorder_western_paths,
    should_keep_source_record,
    strip_tcm_spec_suffix,
)


class DrugDataCleaningTest(unittest.TestCase):
    def test_resolves_known_cross_database_duplicate_ownership(self):
        self.assertFalse(should_keep_source_record("复方樟脑乳膏", "western"))
        self.assertTrue(should_keep_source_record("复方樟脑乳膏", "tcm"))
        self.assertTrue(should_keep_source_record("复方甘草片", "western"))
        self.assertFalse(should_keep_source_record("复方甘草片", "tcm"))

    def test_merges_names_that_only_differ_by_formatting(self):
        merged = merge_format_duplicate_records(
            {
                "碘[125I] 糖类抗原19-9免疫放射分析药盒": [
                    "杂类 > 诊断用放射性药物 > 碘[125I] 糖类抗原19-9免疫放射分析药盒",
                ],
                "碘[125I]糖类抗原19-9免疫放射分析药盒": [
                    "杂类 > 诊断用放射性药物 > 碘[125I]糖类抗原19-9免疫放射分析药盒",
                ],
            },
        )

        self.assertEqual(["碘[125I]糖类抗原19-9免疫放射分析药盒"], list(merged))
        self.assertEqual(
            [
                "杂类 > 诊断用放射性药物 > 碘[125I]糖类抗原19-9免疫放射分析药盒",
            ],
            merged["碘[125I]糖类抗原19-9免疫放射分析药盒"],
        )

    def test_keeps_reviewed_alias_canonical_name_when_merging_format_variants(self):
        merged = merge_format_duplicate_records(
            {
                "重组人凝血因子VIIa": ["血液和造血器官 > 重组人凝血因子VIIa"],
                "重组人凝血因子Ⅶa": ["血液和造血器官 > 重组人凝血因子Ⅶa"],
            },
            protected_names={"重组人凝血因子VIIa"},
        )

        self.assertEqual(["重组人凝血因子VIIa"], list(merged))

    def test_builds_pinyin_initials_at_generation_time(self):
        initials = build_drug_initials({"阿司匹林": [], "重组人促卵泡激素": []})

        self.assertEqual("A", initials["阿司匹林"])
        self.assertEqual("Z", initials["重组人促卵泡激素"])

    def test_filters_diagnostic_kits_from_western_catalog(self):
        self.assertFalse(should_keep_source_record("铁蛋白放免药盒", "western"))
        self.assertFalse(should_keep_source_record("人血清促甲状腺激素免疫放射诊断试剂盒", "western"))
        self.assertTrue(should_keep_source_record("左甲状腺素", "western"))

    def test_strips_tcm_spec_suffixes_cleanly(self):
        self.assertEqual("复肝宁片", strip_tcm_spec_suffix("复肝宁片糖衣片：每片重"))
        self.assertEqual("伤湿止痛膏", strip_tcm_spec_suffix("伤湿止痛膏7×10㎝"))
        self.assertEqual("六味地黄丸", strip_tcm_spec_suffix("六味地黄丸每10丸重2克"))
        self.assertEqual("清肝二十七味丸", strip_tcm_spec_suffix("清肝二十七味丸60丸"))
        self.assertEqual("维C银翘片", strip_tcm_spec_suffix("维C银翘片49.mg"))
        self.assertEqual("复方追风膏", strip_tcm_spec_suffix("复方追风膏7cm*10cm；8cm*13cm；"))
        self.assertEqual("杞菊地黄丸", strip_tcm_spec_suffix("杞菊地黄丸6克/袋×6袋"))
        self.assertEqual("天麻片", strip_tcm_spec_suffix("天麻片100片/瓶"))
        self.assertEqual("断血流颗粒", strip_tcm_spec_suffix("断血流颗粒6.5ｇ"))
        self.assertEqual("西黄丸", strip_tcm_spec_suffix("西黄丸20s/"))
        self.assertEqual("雷公藤片", strip_tcm_spec_suffix("雷公藤片12μg"))
        self.assertEqual("复方丹参片", strip_tcm_spec_suffix("复方丹参片薄膜衣片"))
        self.assertEqual("清瘟解毒片", strip_tcm_spec_suffix("清瘟解毒片0"))
        self.assertEqual("保和丸", strip_tcm_spec_suffix("保和丸、半夏、茯苓、陈皮、连翘、莱菔子炒、炒麦芽。辅料为炼蜜"))

    def test_reorders_western_paths_to_prefer_systemic_indications(self):
        reordered = reorder_western_paths(
            [
                "消化道及代谢 > 口腔病药物 > 口腔局部治疗用其它药物 > 阿司匹林",
                "血液和造血器官 > 抗血栓形成药 > 非肝素类的血小板聚集抑制剂 > 阿司匹林",
                "神经系统 > 镇痛药 > 其它解热镇痛药 > 水杨酸及其衍生物 > 阿司匹林",
            ],
        )
        self.assertTrue(reordered[0].startswith("血液和造血器官"))

    def test_reorders_tcm_paths_by_indication_and_form(self):
        self.assertEqual(
            "内科补益剂 > 养血 > 升血颗粒",
            reorder_tcm_paths(
                "升血颗粒",
                ["内科消导剂 > 消食导滞 > 升血颗粒", "内科补益剂 > 养血 > 升血颗粒"],
            )[0],
        )
        self.assertEqual(
            "骨伤科类 > 接骨续筋 > 接骨片",
            reorder_tcm_paths(
                "接骨片",
                ["内科理气剂 > 活血化瘀 > 接骨片", "骨伤科类 > 接骨续筋 > 接骨片"],
            )[0],
        )
        self.assertEqual(
            "妇科类 > 止带剂 - 清热化湿 > 苦参阴道泡腾片",
            reorder_tcm_paths(
                "苦参阴道泡腾片",
                ["内科祛湿剂 > 清热利湿 > 苦参阴道泡腾片", "妇科类 > 止带剂 - 清热化湿 > 苦参阴道泡腾片"],
            )[0],
        )
        self.assertEqual(
            "内科解表类 > 辛温解表 > 桂枝颗粒",
            reorder_tcm_paths(
                "桂枝颗粒",
                ["内科补益剂 > 益气 > 桂枝颗粒", "内科解表类 > 辛温解表 > 桂枝颗粒"],
            )[0],
        )
        self.assertEqual(
            "骨伤科类 > 疗伤止痛 > 伤湿祛痛膏",
            reorder_tcm_paths(
                "伤湿祛痛膏",
                [
                    "内科理气剂 > 活血化瘀 > 伤湿祛痛膏",
                    "皮肤科类 > 活血祛风 > 伤湿祛痛膏",
                    "骨伤科类 > 疗伤止痛 > 伤湿祛痛膏",
                    "骨伤科类 > 通络止痛 > 伤湿祛痛膏",
                ],
            )[0],
        )
        self.assertEqual(
            "内科安神剂 > 疏肝解郁 > 健胃愈疡颗粒",
            reorder_tcm_paths(
                "健胃愈疡颗粒",
                ["内科安神剂 > 疏肝解郁 > 健胃愈疡颗粒", "内科理气剂 > 止血 > 健胃愈疡颗粒"],
            )[0],
        )


if __name__ == "__main__":
    unittest.main()

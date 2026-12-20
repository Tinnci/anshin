import json
import pathlib
import sys
import tempfile
import unittest
from unittest import mock

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import generate_release_notes as grn  # noqa: E402


class GenerateReleaseNotesTest(unittest.TestCase):
    def test_classify_commit_aligns_with_client_categories_and_filters_noise(self) -> None:
        self.assertEqual(grn.classify_commit("feat(update): add channel selector (#50)")[0:2], ("feature", "major"))
        self.assertEqual(grn.classify_commit("perf(update): concurrent mirror racing")[0:2], ("performance", "minor"))
        self.assertEqual(grn.classify_commit("sec(update): verify apk signature")[0:2], ("security", "major"))
        self.assertEqual(grn.classify_commit("fix(ui): resolve sheet overlap")[0:2], ("ui", "minor"))
        self.assertEqual(grn.classify_commit("fix: avoid crash on empty logs")[0:2], ("fix", "patch"))

        deps = grn.classify_commit("build(deps): bump hilt from 2.60.1 to 2.61 (#49)")
        self.assertEqual(deps[0], "deps")
        self.assertFalse(deps[3])

        ci = grn.classify_commit("ci: update cache key")
        self.assertEqual(ci[0], "maintenance")
        self.assertFalse(ci[3])

    def test_generate_bundle_excludes_deps_and_renders_collapsible_details_and_compare(self) -> None:
        commits = [
            {"hash": "aaa1111", "subject": "feat(update): add What's New carousel (#51)"},
            {"hash": "bbb2222", "subject": "perf(update): resume downloads via Range"},
            {"hash": "ccc3333", "subject": "sec(update): fail-closed SHA-256 verification"},
            {"hash": "ddd4444", "subject": "build(deps): bump hilt from 2.60.1 to 2.61 (#49)"},
            {"hash": "eee5555", "subject": "chore: tweak editorconfig"},
        ]
        bundle = grn.generate_release_bundle(
            commits=commits,
            repo="Tinnci/anshin",
            tag="v1.32.0",
            prev_tag="v1.31.0",
        )
        highlight_texts = [next(iter(h["i18n"].values())) for h in bundle["highlights"]]
        self.assertEqual(len(highlight_texts), 3)
        self.assertFalse(any("hilt" in t.lower() for t in highlight_texts))
        self.assertFalse(any("editorconfig" in t.lower() for t in highlight_texts))
        self.assertFalse(any("#51" in t for t in highlight_texts))
        self.assertIn("<details>", bundle["notes"])
        self.assertIn("https://github.com/Tinnci/anshin/compare/v1.31.0...v1.32.0", bundle["notes"])

    def test_curated_override_takes_precedence_over_rule_extraction(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            override_path = pathlib.Path(tmp) / "v1.32.0.json"
            override_path.write_text(
                json.dumps(
                    {
                        "highlights": [
                            {
                                "category": "feature",
                                "priority": "major",
                                "i18n": {
                                    "zh": "全新更新亮点轮播",
                                    "en": "New What's New carousel",
                                    "ja": "新着情報カルーセル",
                                    "ko": "새로운 기능 캐러셀",
                                },
                            }
                        ]
                    },
                    ensure_ascii=False,
                ),
                encoding="utf-8",
            )
            bundle = grn.generate_release_bundle(
                commits=[{"hash": "aaa1111", "subject": "fix: small bug"}],
                repo="Tinnci/anshin",
                tag="v1.32.0",
                prev_tag="v1.31.0",
                override_path=override_path,
            )
            self.assertEqual(len(bundle["highlights"]), 1)
            self.assertEqual(bundle["highlights"][0]["i18n"]["ja"], "新着情報カルーセル")

    def test_find_previous_tag_excludes_prereleases_for_stable(self) -> None:
        with mock.patch("generate_release_notes.subprocess.run") as run_mock:
            run_mock.return_value = mock.Mock(returncode=0, stdout="v1.31.0\n")
            prev = grn.find_previous_tag("HEAD", "stable")
            self.assertEqual(prev, "v1.31.0")
            args = run_mock.call_args.args[0]
            self.assertIn("--exclude", args)
            self.assertIn("*-*", args)

            grn.find_previous_tag("HEAD", "dev")
            dev_args = run_mock.call_args.args[0]
            self.assertNotIn("--exclude", dev_args)

    def test_visual_validation_and_markdown_fallbacks(self) -> None:
        raw_highlights = [
            {
                "category": "ui",
                "priority": "major",
                "i18n": {"en": "Carousel preview"},
                "visual": {
                    "type": "image",
                    "url": "https://github.com/Tinnci/anshin/releases/download/v1/demo.webp",
                    "alt": {"en": "Carousel UI"},
                },
            },
            {
                "category": "performance",
                "priority": "minor",
                "i18n": {"en": "Speed demo"},
                "visual": {
                    "type": "video",
                    "url": "https://github.com/Tinnci/anshin/releases/download/v1/demo.mp4",
                    "posterUrl": "https://github.com/Tinnci/anshin/releases/download/v1/poster.webp",
                    "alt": {"en": "Speed clip"},
                },
            },
            {
                "category": "security",
                "priority": "major",
                "i18n": {"en": "Verify animation"},
                "visual": {"type": "compose_demo", "demoKey": "security_verify"},
            },
            {
                "category": "fix",
                "priority": "patch",
                "i18n": {"en": "Blocked insecure url"},
                "visual": {"type": "image", "url": "http://insecure.example/x.webp"},
            },
            {
                "category": "feature",
                "priority": "major",
                "i18n": {"en": "Animated WebP preview"},
                "visual": {
                    "type": "animated_webp",
                    "url": "https://github.com/Tinnci/anshin/releases/download/v1/anim.webp",
                    "alt": {"en": "Animated demo"},
                },
            },
        ]
        validated = grn.validate_highlights(raw_highlights)
        self.assertIsNotNone(validated)
        assert validated is not None
        self.assertEqual(len(validated), 5)
        self.assertNotIn("url", validated[3]["visual"])

        md = grn.render_changelog_markdown({}, [], [], validated, "")
        self.assertIn("![Carousel UI](https://github.com/Tinnci/anshin/releases/download/v1/demo.webp)", md)
        self.assertIn(
            "[![Speed clip](https://github.com/Tinnci/anshin/releases/download/v1/poster.webp)]"
            "(https://github.com/Tinnci/anshin/releases/download/v1/demo.mp4)",
            md,
        )
        self.assertNotIn("security_verify", md)
        self.assertNotIn("http://insecure.example", md)
        self.assertEqual(
            grn._render_visual_markdown(validated[4]["visual"], "Animated"),
            "![Animated demo](https://github.com/Tinnci/anshin/releases/download/v1/anim.webp)",
        )


if __name__ == "__main__":
    unittest.main()

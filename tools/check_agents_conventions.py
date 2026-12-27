"""AGENTS.md 可机检红线的静态护栏（纯离线、不触网、仅用标准库）。

借鉴生产端 hmz-auto-iptv-sources 的 tests/test_agents_conventions.py：
把「根目录 MD 白名单、AGENTS/GEMINI 一致、核心章节、关键常量、安全与发版工作流」
等可静态判定的条款固化为检查，防止规范与代码漂移。

用法：python tools/check_agents_conventions.py
"""
import pathlib
import re
import sys
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
WORKFLOWS = sorted((ROOT / ".github" / "workflows").glob("*.yml"))
CONSTANTS = ROOT / "app/src/main/java/top/yogiczy/mytv/data/utils/Constants.kt"


class AgentsConventionsTests(unittest.TestCase):
    """静态校验 AGENTS.md 中可机检的工程红线。"""

    def test_root_md_whitelist(self):
        # 文档归档规范：根目录仅留三份规范/说明文件
        root_mds = sorted(p.name for p in ROOT.glob("*.md"))
        self.assertEqual(root_mds, ["AGENTS.md", "GEMINI.md", "README.md"])

    def test_agents_and_gemini_identical(self):
        # AGENTS.md 为唯一真源，GEMINI.md 必须与之逐字节一致
        agents = (ROOT / "AGENTS.md").read_bytes()
        gemini = (ROOT / "GEMINI.md").read_bytes()
        self.assertEqual(agents, gemini, "GEMINI.md 与 AGENTS.md 不一致，请同步")

    def test_agents_spec_sections_present(self):
        # 规范自我进化：核心章节与关键锚点不得被误删
        spec = (ROOT / "AGENTS.md").read_text(encoding="utf-8")
        for anchor in (
            "## 1.", "## 2.", "## 3.", "## 4.",
            "## 5.", "## 6. 文档归档规范", "## 7. 规范自我进化与自动同步",
            "Semaphore(6)", "VOD_SPEED_TEST_TIMEOUT", "DecoderFallbackPolicy",
            "TlsTrustOverride", "X-Auth-Token", "SHA-256", "bodyFile",
            "tools/check_agents_conventions.py",
        ):
            self.assertIn(anchor, spec, f"AGENTS.md 缺少条款/锚点 {anchor}")

    def test_archive_dirs_and_workflow(self):
        for d in ("docs/releases", "docs/optimization"):
            self.assertTrue((ROOT / d).is_dir(), f"缺少归档目录 {d}")
        archive = (ROOT / ".github/workflows/archive-docs.yml").read_text(encoding="utf-8")
        self.assertIn("docs/releases", archive)
        self.assertIn("docs/optimization", archive)
        self.assertIn("GEMINI.md", archive)

    def test_release_uses_body_file(self):
        release = (ROOT / ".github/workflows/release.yml").read_text(encoding="utf-8")
        self.assertIn("bodyFile:", release, "Release 正文须读取归档 MD")
        self.assertNotIn("body: |", release, "release.yml 不得再硬编码 Release 正文")
        self.assertIn("docs/releases/版本更新说明-v", release)

    def test_no_git_add_all_in_workflows(self):
        # 工作流安全：禁止 git add -A，避免夹带敏感或临时文件
        pattern = re.compile(r"git\s+add\s+-A")
        for path in WORKFLOWS:
            for lineno, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
                if line.lstrip().startswith("#"):
                    continue
                self.assertIsNone(pattern.search(line), f"{path.name}:{lineno} 禁止 git add -A")

    def test_key_constants_unchanged(self):
        text = CONSTANTS.read_text(encoding="utf-8")
        for anchor in (
            "VOD_SEARCH_CONCURRENCY = 6",
            "VOD_SPEED_TEST_TIMEOUT = 3000L",
            "LIVE_HEALTH_TIMEOUT_PENALTY = 30",
            "LIVE_STALL_TIMEOUT = 4000L",
        ):
            self.assertIn(anchor, text, f"Constants.kt 缺少关键常量 {anchor}")

    def test_security_guards_present(self):
        checks = {
            "app/src/main/java/top/yogiczy/mytv/TlsTrustOverride.kt": "insecureHosts",
            "app/src/main/java/top/yogiczy/mytv/ui/utils/HttpServer.kt": "X-Auth-Token",
            "app/src/main/java/top/yogiczy/mytv/utils/Downloader.kt": "SHA-256",
            "app/src/main/java/top/yogiczy/mytv/ui/screens/leanback/video/player/DecoderFallbackPolicy.kt": "shouldSwitchLineInsteadOfSoftwareDecode",
        }
        for rel, anchor in checks.items():
            self.assertIn(anchor, (ROOT / rel).read_text(encoding="utf-8"), f"{rel} 缺少 {anchor}")


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(AgentsConventionsTests)
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    sys.exit(0 if result.wasSuccessful() else 1)

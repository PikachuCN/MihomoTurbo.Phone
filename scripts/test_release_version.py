#!/usr/bin/env python3
"""scripts/release_version.py 单元测试。"""

from __future__ import annotations

import subprocess
import tempfile
import unittest
from pathlib import Path

import release_version as rv


def make_commit(subject: str, body: str = "", short_hash: str = "a1b2c3d") -> rv.CommitInfo:
    return rv.CommitInfo(
        full_hash=short_hash + "0" * (40 - len(short_hash)),
        short_hash=short_hash,
        subject=subject,
        body=body,
    )


class SemVerTest(unittest.TestCase):
    def test_parse_and_version_code(self) -> None:
        v = rv.SemVer.parse("v1.2.3")
        self.assertEqual(v.version, "1.2.3")
        self.assertEqual(v.tag, "v1.2.3")
        self.assertEqual(v.version_code, 1_002_003)
        self.assertEqual(rv.SemVer.parse("1.0.0").version_code, 1_000_000)

    def test_monotonic_bump_and_code(self) -> None:
        v100 = rv.SemVer(1, 0, 0)
        v101 = v100.bump("patch")
        v110 = v101.bump("minor")
        v200 = v110.bump("major")
        self.assertEqual((v101.version, v110.version, v200.version), ("1.0.1", "1.1.0", "2.0.0"))
        self.assertLess(v100.version_code, v101.version_code)
        self.assertLess(v101.version_code, v110.version_code)
        self.assertLess(v110.version_code, v200.version_code)

    def test_invalid_semver_raises(self) -> None:
        with self.assertRaises(ValueError):
            rv.SemVer.parse("1.2")
        with self.assertRaises(ValueError):
            rv.SemVer.parse("release-1")


class CommitParsingTest(unittest.TestCase):
    def test_chinese_feature_bumps_minor(self) -> None:
        c1 = rv.parse_commit(make_commit("新增(诊断): 增加出口 IP 纯净度检测与网站分流矩阵"))
        self.assertEqual(c1.bump, "minor")
        self.assertEqual(c1.scope, "诊断")
        self.assertEqual(c1.section, "新增功能")

        c2 = rv.parse_commit(make_commit("新增（界面）：支持自定义卡片通透度"))
        self.assertEqual(c2.bump, "minor")
        self.assertEqual(c2.scope, "界面")

        c3 = rv.parse_commit(make_commit("新增: 支持分应用代理搜索"))
        self.assertEqual(c3.bump, "minor")
        self.assertEqual(c3.scope, "")

    def test_chinese_fix_and_opt_bump_patch(self) -> None:
        for msg, expected_section in [
            ("修复(界面): 消除深色模式描边闪烁", "问题修复"),
            ("优化(构建): 压缩动态重定位表体积", "优化与重构"),
            ("重构(核心): 抽取诊断探测引擎", "优化与重构"),
            ("构建(发布): 接入自动打包流程", "构建与维护"),
        ]:
            parsed = rv.parse_commit(make_commit(msg))
            self.assertEqual(parsed.bump, "patch", msg)
            self.assertEqual(parsed.section, expected_section, msg)

    def test_breaking_change_bumps_major(self) -> None:
        c1 = rv.parse_commit(make_commit("重构(核心)!: 升级密库密钥派生协议"))
        self.assertEqual(c1.bump, "major")
        self.assertTrue(c1.breaking)

        c2 = rv.parse_commit(make_commit("新增(VPN): 切换新配置格式", body="破坏性变更: 不再兼容旧版配置"))
        self.assertEqual(c2.bump, "major")
        self.assertTrue(c2.breaking)

        c3 = rv.parse_commit(make_commit("feat(core)!: drop legacy format"))
        self.assertEqual(c3.bump, "major")

    def test_docs_only_commit(self) -> None:
        c = rv.parse_commit(make_commit("文档: 更新 README 实测构建指标"))
        self.assertEqual(c.bump, "docs")
        self.assertEqual(c.section, "文档与其他")


class ReleasePlanTest(unittest.TestCase):
    def test_initial_release_without_tags(self) -> None:
        plan = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=None,
            latest_global_tag=None,
            head_tags=[],
            commits=[make_commit("新增(工程): 初始化仓库")],
            head_commit=make_commit("新增(工程): 初始化仓库"),
        )
        self.assertTrue(plan.should_release)
        self.assertEqual(plan.version, "1.0.0")
        self.assertEqual(plan.tag, "v1.0.0")
        self.assertEqual(plan.version_code, 1_000_000)
        self.assertEqual(plan.bump_type, "initial")

    def test_new_feature_increments_minor_each_time(self) -> None:
        c_feat = make_commit("新增(诊断): 上线多源出口风险评估")
        c_fix = make_commit("修复(界面): 修正底部导航栏内边距")
        plan = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 0, 2), "v1.0.2"),
            latest_global_tag=(rv.SemVer(1, 0, 2), "v1.0.2"),
            head_tags=[],
            commits=[c_feat, c_fix],
            head_commit=c_feat,
        )
        self.assertTrue(plan.should_release)
        self.assertEqual(plan.version, "1.1.0")
        self.assertEqual(plan.version_code, 1_001_000)
        self.assertEqual(plan.bump_type, "minor")

    def test_bugfix_increments_patch(self) -> None:
        c_fix = make_commit("修复(内核): 解决网络切换后 DNS 缓存未清理问题")
        plan = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            latest_global_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            head_tags=[],
            commits=[c_fix],
            head_commit=c_fix,
        )
        self.assertTrue(plan.should_release)
        self.assertEqual(plan.version, "1.1.1")
        self.assertEqual(plan.version_code, 1_001_001)
        self.assertEqual(plan.bump_type, "patch")

    def test_pure_docs_skips_auto_push_release(self) -> None:
        c_doc = make_commit("文档: 补充截图说明")
        plan = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            latest_global_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            head_tags=[],
            commits=[c_doc],
            head_commit=c_doc,
        )
        self.assertFalse(plan.should_release)
        self.assertIn("文档", plan.skip_reason)

    def test_doc_only_changed_files_skips_auto_push_release(self) -> None:
        c = make_commit("维护(说明): 调整图片排版")
        plan = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            latest_global_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            head_tags=[],
            commits=[c],
            head_commit=c,
            changed_files=["README.md", "docs/screenshots/light_proxy.png"],
        )
        self.assertFalse(plan.should_release)
        self.assertIn("文档文件", plan.skip_reason)

        plan_with_code = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            latest_global_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            head_tags=[],
            commits=[c],
            head_commit=c,
            changed_files=["README.md", "android/app/build.gradle.kts"],
        )
        self.assertTrue(plan_with_code.should_release)
        self.assertEqual(plan_with_code.version, "1.1.1")

    def test_skip_release_marker(self) -> None:
        c = make_commit("新增(试验): 暂存实验性开关 [skip release]")
        plan = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            latest_global_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            head_tags=[],
            commits=[c],
            head_commit=c,
        )
        self.assertFalse(plan.should_release)
        self.assertIn("skip release", plan.skip_reason)

    def test_already_tagged_head_skips_branch_push_but_runs_tag_push(self) -> None:
        c = make_commit("新增(界面): 优化节点网格")
        branch_plan = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 2, 0), "v1.2.0"),
            latest_global_tag=(rv.SemVer(1, 2, 0), "v1.2.0"),
            head_tags=[(rv.SemVer(1, 2, 0), "v1.2.0")],
            commits=[],
            head_commit=c,
        )
        self.assertFalse(branch_plan.should_release)

        tag_plan = rv.compute_release_plan(
            event="tag",
            ref_name="v1.2.0",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 1, 0), "v1.1.0"),
            latest_global_tag=(rv.SemVer(1, 2, 0), "v1.2.0"),
            head_tags=[(rv.SemVer(1, 2, 0), "v1.2.0")],
            commits=[c],
            head_commit=c,
        )
        self.assertTrue(tag_plan.should_release)
        self.assertEqual(tag_plan.tag, "v1.2.0")
        self.assertEqual(tag_plan.prev_tag, "v1.1.0")

    def test_baseline_override_when_higher(self) -> None:
        c = make_commit("修复(核心): 调整内存上限")
        plan = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(2, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 3, 1), "v1.3.1"),
            latest_global_tag=(rv.SemVer(1, 3, 1), "v1.3.1"),
            head_tags=[],
            commits=[c],
            head_commit=c,
        )
        self.assertTrue(plan.should_release)
        self.assertEqual(plan.version, "2.0.0")
        self.assertEqual(plan.bump_type, "baseline")

    def test_workflow_dispatch_custom_and_bump(self) -> None:
        plan = rv.compute_release_plan(
            event="workflow_dispatch",
            ref_name="main",
            bump_override="auto",
            custom_version="v3.1.4",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 0, 0), "v1.0.0"),
            latest_global_tag=(rv.SemVer(1, 0, 0), "v1.0.0"),
            head_tags=[],
            commits=[],
            head_commit=None,
        )
        self.assertTrue(plan.should_release)
        self.assertEqual(plan.version, "3.1.4")
        self.assertEqual(plan.version_code, 3_001_004)
        self.assertEqual(plan.bump_type, "manual")

    def test_render_notes_is_clean_and_zero_emoji(self) -> None:
        commits = [
            make_commit("新增(诊断): 上线出口 IP 风险评估与流媒体解锁检测", short_hash="111aaaa"),
            make_commit("修复(代理): 修复节点测速并发竞争", short_hash="222bbbb"),
        ]
        plan = rv.compute_release_plan(
            event="push",
            ref_name="main",
            bump_override="auto",
            custom_version="",
            baseline=rv.SemVer(1, 0, 0),
            latest_reachable_tag=(rv.SemVer(1, 0, 0), "v1.0.0"),
            latest_global_tag=(rv.SemVer(1, 0, 0), "v1.0.0"),
            head_tags=[],
            commits=commits,
            head_commit=commits[0],
        )
        notes = rv.render_release_notes(plan, repo_slug="PikachuCN/MihomoTurbo.Phone")
        self.assertIn("v1.1.0", notes)
        self.assertIn("### 新增功能", notes)
        self.assertIn("### 问题修复", notes)
        self.assertIn("https://github.com/PikachuCN/MihomoTurbo.Phone/compare/v1.0.0...v1.1.0", notes)
        # 严格校验零表情符号
        for ch in notes:
            cp = ord(ch)
            self.assertFalse(0x1F300 <= cp <= 0x1FAFF, f"发现禁止的表情符号: {ch!r}")


class EndToEndGitRepoTest(unittest.TestCase):
    def test_real_git_repo_lifecycle(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)

            def git(*args: str) -> None:
                subprocess.run(
                    ["git", *args],
                    cwd=str(repo),
                    check=True,
                    capture_output=True,
                    text=True,
                    encoding="utf-8",
                )

            git("init", "-b", "main")
            git("config", "user.name", "Test Bot")
            git("config", "user.email", "test@example.com")
            (repo / "version.properties").write_text("VERSION_NAME=1.0.0\n", encoding="utf-8")
            (repo / "a.txt").write_text("init\n", encoding="utf-8")
            git("add", ".")
            git("commit", "-m", "新增(工程): 初始化项目")

            # 首次发布 -> v1.0.0
            notes_file = repo / "notes.md"
            gh_out = repo / "github_output.txt"
            rc = rv.main(
                [
                    "--repo-dir",
                    str(repo),
                    "--event",
                    "push",
                    "--ref-name",
                    "main",
                    "--notes-file",
                    str(notes_file),
                    "--github-output",
                    str(gh_out),
                ]
            )
            self.assertEqual(rc, 0)
            out_map = dict(line.split("=", 1) for line in gh_out.read_text(encoding="utf-8").splitlines())
            self.assertEqual(out_map["should_release"], "true")
            self.assertEqual(out_map["tag"], "v1.0.0")
            self.assertEqual(out_map["version_code"], "1000000")

            # 模拟 CI 打上 v1.0.0 标签，再新增功能提交 -> 自动递进至 v1.1.0
            git("tag", "v1.0.0")
            (repo / "a.txt").write_text("feature 1\n", encoding="utf-8")
            git("add", ".")
            git("commit", "-m", "新增(诊断): 上线分流矩阵诊断")

            gh_out2 = repo / "github_output2.txt"
            rv.main(
                [
                    "--repo-dir",
                    str(repo),
                    "--event",
                    "push",
                    "--ref-name",
                    "main",
                    "--github-output",
                    str(gh_out2),
                ]
            )
            out_map2 = dict(line.split("=", 1) for line in gh_out2.read_text(encoding="utf-8").splitlines())
            self.assertEqual(out_map2["should_release"], "true")
            self.assertEqual(out_map2["tag"], "v1.1.0")
            self.assertEqual(out_map2["version_code"], "1001000")
            self.assertEqual(out_map2["bump_type"], "minor")

            # 模拟 CI 打上 v1.1.0 标签，再提交修复 -> 自动递进至 v1.1.1
            git("tag", "v1.1.0")
            (repo / "a.txt").write_text("fix 1\n", encoding="utf-8")
            git("add", ".")
            git("commit", "-m", "修复(诊断): 修正超时提示文案")

            gh_out3 = repo / "github_output3.txt"
            rv.main(
                [
                    "--repo-dir",
                    str(repo),
                    "--event",
                    "push",
                    "--ref-name",
                    "main",
                    "--github-output",
                    str(gh_out3),
                ]
            )
            out_map3 = dict(line.split("=", 1) for line in gh_out3.read_text(encoding="utf-8").splitlines())
            self.assertEqual(out_map3["should_release"], "true")
            self.assertEqual(out_map3["tag"], "v1.1.1")
            self.assertEqual(out_map3["version_code"], "1001001")
            self.assertEqual(out_map3["bump_type"], "patch")


if __name__ == "__main__":
    unittest.main()

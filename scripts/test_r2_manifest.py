#!/usr/bin/env python3
"""scripts/r2_manifest.py 单元测试。"""

from __future__ import annotations

import hashlib
import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

import r2_manifest as rm


class R2ManifestBuildTest(unittest.TestCase):
    def test_single_arm64_apk_manifest_and_utf8_no_bom(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            dist = root / "dist"
            dist.mkdir()
            apk_bytes = b"PK\x03\x04mihomoturbo-arm64-release-payload" * 2048
            apk_path = dist / "MihomoTurbo-v1.2.0-arm64-v8a.apk"
            apk_path.write_bytes(apk_bytes)
            # 非 APK 文件（如校验和文件）必须被忽略
            (dist / "SHA256SUMS.txt").write_text("dummy checksums\n", encoding="utf-8")

            notes_path = root / "release_notes.md"
            notes_path.write_text(
                "## 更新内容\n\n### 新增功能\n- **升级**：支持 Cloudflare R2 在线升级\n",
                encoding="utf-8",
            )
            out_path = root / "out" / "latest.json"

            buf_out = io.StringIO()
            buf_err = io.StringIO()
            with redirect_stdout(buf_out), redirect_stderr(buf_err):
                rc = rm.main(
                    [
                        "--dist-dir",
                        str(dist),
                        "--version",
                        "1.2.0",
                        "--tag",
                        "v1.2.0",
                        "--version-code",
                        "1002000",
                        "--notes-file",
                        str(notes_path),
                        "--signing-mode",
                        "release",
                        "--published-at",
                        "2026-12-04T07:00:00Z",
                        "--output",
                        str(out_path),
                    ]
                )

            self.assertEqual(rc, 0, buf_err.getvalue())
            self.assertEqual(buf_err.getvalue(), "")
            self.assertTrue(out_path.is_file())

            raw_bytes = out_path.read_bytes()
            self.assertFalse(raw_bytes.startswith(b"\xef\xbb\xbf"), "latest.json 不得包含 UTF-8 BOM")
            self.assertTrue(raw_bytes.endswith(b"\n"))

            data = json.loads(raw_bytes.decode("utf-8"))
            self.assertEqual(data["schemaVersion"], 1)
            self.assertEqual(data["appId"], "com.mihomoturbo.phone")
            self.assertEqual(data["version"], "1.2.0")
            self.assertEqual(data["tag"], "v1.2.0")
            self.assertEqual(data["versionCode"], 1_002_000)
            self.assertEqual(data["publishedAt"], "2026-12-04T07:00:00Z")
            self.assertEqual(data["signingMode"], "release")
            self.assertIn("支持 Cloudflare R2 在线升级", data["notes"])

            self.assertEqual(len(data["assets"]), 1)
            asset = data["assets"][0]
            expected_sha = hashlib.sha256(apk_bytes).hexdigest().lower()
            self.assertEqual(asset["abi"], "arm64-v8a")
            self.assertEqual(asset["fileName"], "MihomoTurbo-v1.2.0-arm64-v8a.apk")
            self.assertEqual(asset["path"], "releases/v1.2.0/MihomoTurbo-v1.2.0-arm64-v8a.apk")
            self.assertEqual(asset["sizeBytes"], len(apk_bytes))
            self.assertEqual(asset["sha256"], expected_sha)
            self.assertRegex(asset["sha256"], r"^[0-9a-f]{64}$")

    def test_dual_abi_and_universal_ordering_arm64_first(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist = Path(tmp)
            x86_bytes = b"x86-64-apk-content"
            uni_bytes = b"universal-apk-content"
            arm_bytes = b"arm64-v8a-apk-content"

            # 故意让通用包文件名在字典序上早于 arm64-v8a，验证 arm64-v8a 始终排在最前
            (dist / "MihomoTurbo-v1.3.0-x86_64.apk").write_bytes(x86_bytes)
            (dist / "A-MihomoTurbo-v1.3.0.apk").write_bytes(uni_bytes)
            (dist / "MihomoTurbo-v1.3.0-arm64-v8a.apk").write_bytes(arm_bytes)

            manifest = rm.build_manifest(
                dist_dir=dist,
                version="1.3.0",
                tag="v1.3.0",
                version_code=1_003_000,
                signing_mode="debug-fallback",
                published_at="2026-12-04T15:30:00+08:00",
                app_id="com.mihomoturbo.phone.beta",
            )

            self.assertEqual(manifest["appId"], "com.mihomoturbo.phone.beta")
            self.assertEqual(manifest["signingMode"], "debug-fallback")
            self.assertEqual(manifest["publishedAt"], "2026-12-04T07:30:00Z")
            self.assertEqual(manifest["notes"], "")

            assets = manifest["assets"]
            assert isinstance(assets, list)
            self.assertEqual([a["abi"] for a in assets], ["arm64-v8a", "universal", "x86_64"])
            self.assertEqual(
                [a["fileName"] for a in assets],
                [
                    "MihomoTurbo-v1.3.0-arm64-v8a.apk",
                    "A-MihomoTurbo-v1.3.0.apk",
                    "MihomoTurbo-v1.3.0-x86_64.apk",
                ],
            )
            self.assertEqual(
                assets[0]["sha256"], hashlib.sha256(arm_bytes).hexdigest().lower()
            )
            self.assertEqual(
                assets[1]["sha256"], hashlib.sha256(uni_bytes).hexdigest().lower()
            )
            self.assertEqual(
                assets[2]["sha256"], hashlib.sha256(x86_bytes).hexdigest().lower()
            )
            for item in assets:
                self.assertNotIn("\\", item["path"])
                self.assertTrue(item["path"].startswith("releases/v1.3.0/"))
                self.assertFalse(item["path"].startswith("/"))

    def test_large_multichunk_sha256_accuracy(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist = Path(tmp)
            # 超过单块 1 MiB 缓冲区大小，验证流式分块摘要精确一致
            payload = bytes(range(256)) * 5000  # 1,280,000 bytes
            apk = dist / "MihomoTurbo-v2.0.0-arm64-v8a.apk"
            apk.write_bytes(payload)

            manifest = rm.build_manifest(
                dist_dir=dist,
                version="2.0.0",
                tag="v2.0.0",
                version_code=2_000_000,
            )
            asset = manifest["assets"][0]  # type: ignore[index]
            self.assertEqual(asset["sizeBytes"], len(payload))
            self.assertEqual(asset["sha256"], hashlib.sha256(payload).hexdigest().lower())

    def test_default_published_at_utc_iso_format(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist = Path(tmp)
            (dist / "MihomoTurbo-v1.0.0-arm64-v8a.apk").write_bytes(b"apk-data")

            manifest = rm.build_manifest(
                dist_dir=dist,
                version="1.0.0",
                tag="v1.0.0",
                version_code=1_000_000,
            )
            published_at = manifest["publishedAt"]
            assert isinstance(published_at, str)
            self.assertRegex(published_at, r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")

    def test_notes_reading_strips_emojis_and_ci_checksum_tail(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            dist = root / "dist"
            dist.mkdir()
            (dist / "MihomoTurbo-v1.4.0-arm64-v8a.apk").write_bytes(b"apk-v140")

            # 使用 Unicode 转义构造待清洗文本，测试文件本身同样保持零表情符号
            rocket = "\U0001F680"
            flag_cn = "\U0001F1E8\U0001F1F3"
            sparkles = "\u2728"
            check = "\u2705"
            notes_content = (
                "\ufeff## 版本概览\r\n\r\n"
                f"- 版本号：`v1.4.0` {rocket}\r\n\r\n"
                "## 更新内容\r\n\r\n"
                f"- {sparkles} 新增 {flag_cn} 区域与在线升级校验 {check}\r\n"
                "\r\n## 产物清单与校验\r\n\r\n"
                "| 文件名 | SHA-256 |\r\n"
                "| --- | --- |\r\n"
                "| a.apk | deadbeef |\r\n\r\n"
                "## 构建信息\r\n\r\n"
                "- 签名状态：正式签名\r\n"
            )
            notes_file = root / "notes.md"
            notes_file.write_text(notes_content, encoding="utf-8")

            manifest = rm.build_manifest(
                dist_dir=dist,
                version="1.4.0",
                tag="v1.4.0",
                version_code=1_004_000,
                notes_file=notes_file,
            )
            notes = manifest["notes"]
            assert isinstance(notes, str)
            self.assertIn("## 更新内容", notes)
            self.assertIn("新增 区域与在线升级校验", notes)
            self.assertNotIn("产物清单与校验", notes)
            self.assertNotIn("构建信息", notes)
            for ch in notes:
                self.assertFalse(rm.is_forbidden_emoji_char(ch), f"发现未清洗的禁止符号: {ch!r}")

    def test_sanitize_notes_truncates_overly_long_content(self) -> None:
        long_notes = "\n".join(f"- 更新条目编号 {i:04d}：优化连接稳定性与内存控制" for i in range(400))
        cleaned = rm.sanitize_notes(long_notes, max_length=600)
        self.assertLessEqual(len(cleaned), 600)
        self.assertTrue(cleaned.endswith("（更新说明过长，已截断）"))


class R2ManifestValidationErrorTest(unittest.TestCase):
    def test_missing_apk_raises(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist = Path(tmp)
            (dist / "SHA256SUMS.txt").write_text("only text\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "未找到任何有效 APK"):
                rm.build_manifest(
                    dist_dir=dist,
                    version="1.2.0",
                    tag="v1.2.0",
                    version_code=1_002_000,
                )

    def test_empty_apk_raises(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist = Path(tmp)
            (dist / "MihomoTurbo-v1.2.0-arm64-v8a.apk").write_bytes(b"")
            with self.assertRaisesRegex(ValueError, "空 APK 文件"):
                rm.build_manifest(
                    dist_dir=dist,
                    version="1.2.0",
                    tag="v1.2.0",
                    version_code=1_002_000,
                )

    def test_invalid_version_tag_code_and_signing_mode(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist = Path(tmp)
            (dist / "MihomoTurbo-v1.2.0-arm64-v8a.apk").write_bytes(b"valid")

            for bad_version in ("", "   ", "1.2", "v1.2.0", "abc"):
                with self.assertRaises(ValueError, msg=f"version={bad_version!r}"):
                    rm.build_manifest(
                        dist_dir=dist,
                        version=bad_version,
                        tag="v1.2.0",
                        version_code=1_002_000,
                    )

            for bad_tag in ("", "1.2.0", "v1.2", "v1.2.0/../evil"):
                with self.assertRaises(ValueError, msg=f"tag={bad_tag!r}"):
                    rm.build_manifest(
                        dist_dir=dist,
                        version="1.2.0",
                        tag=bad_tag,
                        version_code=1_002_000,
                    )

            for bad_code in (0, -1, 2_147_483_648):
                with self.assertRaises(ValueError, msg=f"version_code={bad_code!r}"):
                    rm.build_manifest(
                        dist_dir=dist,
                        version="1.2.0",
                        tag="v1.2.0",
                        version_code=bad_code,
                    )

            with self.assertRaisesRegex(ValueError, "签名模式"):
                rm.build_manifest(
                    dist_dir=dist,
                    version="1.2.0",
                    tag="v1.2.0",
                    version_code=1_002_000,
                    signing_mode="unsigned",
                )

            with self.assertRaisesRegex(ValueError, "发布时间"):
                rm.build_manifest(
                    dist_dir=dist,
                    version="1.2.0",
                    tag="v1.2.0",
                    version_code=1_002_000,
                    published_at="2026-12-04 07:00:00",
                )

            with self.assertRaisesRegex(ValueError, "发布说明文件不存在"):
                rm.build_manifest(
                    dist_dir=dist,
                    version="1.2.0",
                    tag="v1.2.0",
                    version_code=1_002_000,
                    notes_file=dist / "missing.md",
                )

            with self.assertRaisesRegex(ValueError, "产物目录不存在"):
                rm.build_manifest(
                    dist_dir=dist / "not_exist",
                    version="1.2.0",
                    tag="v1.2.0",
                    version_code=1_002_000,
                )

            with self.assertRaisesRegex(ValueError, "应用包名"):
                rm.build_manifest(
                    dist_dir=dist,
                    version="1.2.0",
                    tag="v1.2.0",
                    version_code=1_002_000,
                    app_id="invalid_app_id",
                )

    def test_cli_returns_nonzero_and_writes_no_output_on_error(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            dist = root / "empty_dist"
            dist.mkdir()
            out_path = root / "latest.json"

            buf_out = io.StringIO()
            buf_err = io.StringIO()
            with redirect_stdout(buf_out), redirect_stderr(buf_err):
                rc = rm.main(
                    [
                        "--dist-dir",
                        str(dist),
                        "--version",
                        "1.2.0",
                        "--tag",
                        "v1.2.0",
                        "--version-code",
                        "0",
                        "--output",
                        str(out_path),
                    ]
                )

            self.assertNotEqual(rc, 0)
            self.assertIn("versionCode", buf_err.getvalue())
            self.assertFalse(out_path.exists())

            buf_err2 = io.StringIO()
            with redirect_stdout(io.StringIO()), redirect_stderr(buf_err2):
                rc2 = rm.main(
                    [
                        "--dist-dir",
                        str(dist),
                        "--version",
                        "1.2.0",
                        "--tag",
                        "v1.2.0",
                        "--version-code",
                        "1002000",
                        "--output",
                        str(out_path),
                    ]
                )

            self.assertNotEqual(rc2, 0)
            self.assertIn("未找到任何有效 APK", buf_err2.getvalue())
            self.assertFalse(out_path.exists())

            buf_err3 = io.StringIO()
            with redirect_stdout(io.StringIO()), redirect_stderr(buf_err3):
                rc3 = rm.main(
                    [
                        "--dist-dir",
                        str(dist),
                        "--version",
                        "1.2.0",
                        "--tag",
                        "v1.2.0",
                        "--version-code",
                        "not-a-number",
                        "--output",
                        str(out_path),
                    ]
                )

            self.assertNotEqual(rc3, 0)
            self.assertIn("versionCode", buf_err3.getvalue())
            self.assertFalse(out_path.exists())


if __name__ == "__main__":
    unittest.main()

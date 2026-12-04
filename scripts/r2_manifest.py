#!/usr/bin/env python3
"""MihomoTurbo 手机版 Cloudflare R2 发布清单（latest.json）生成脚本。

纯 Python 3 标准库实现，用于将构建目录中的 APK 产物与发布说明编译为
全相对路径、含精确 SHA-256 校验值的 latest.json 清单文件。
"""

from __future__ import annotations

import argparse
import dataclasses
import hashlib
import json
import os
import re
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path
from typing import Sequence

SCHEMA_VERSION = 1
DEFAULT_APP_ID = "com.mihomoturbo.phone"
VALID_SIGNING_MODES = ("release", "debug-fallback")
MAX_VERSION_CODE = 2_147_483_647
MAX_NOTES_LENGTH = 8_000
HASH_CHUNK_SIZE = 1024 * 1024

VERSION_RE = re.compile(
    r"^(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)(?:-[0-9A-Za-z.-]+)?$"
)
TAG_RE = re.compile(
    r"^v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)(?:-[0-9A-Za-z.-]+)?$"
)
APP_ID_RE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+$")
CI_TAIL_SECTION_RE = re.compile(r"(?:^|\n)##\s*产物清单与校验\b.*$", re.DOTALL)


@dataclasses.dataclass(frozen=True)
class ManifestAsset:
    abi: str
    file_name: str
    path: str
    size_bytes: int
    sha256: str

    def to_dict(self) -> dict[str, object]:
        return {
            "abi": self.abi,
            "fileName": self.file_name,
            "path": self.path,
            "sizeBytes": self.size_bytes,
            "sha256": self.sha256,
        }


def is_forbidden_emoji_char(ch: str) -> bool:
    """判断字符是否属于禁止出现的表情符号、国旗或 Emoji 修饰控制符。"""
    cp = ord(ch)
    return (
        0x1F000 <= cp <= 0x1FAFF
        or 0x2600 <= cp <= 0x27BF
        or 0x231A <= cp <= 0x231B
        or 0x23E9 <= cp <= 0x23FA
        or 0x2B05 <= cp <= 0x2B55
        or cp in (0x200D, 0x20E3, 0xFE0F)
        or 0xE0020 <= cp <= 0xE007F
    )


def strip_emojis(text: str) -> str:
    """剥离字符串中的全部表情符号、国旗字符与组合修饰符。"""
    return "".join(ch for ch in text if not is_forbidden_emoji_char(ch))


def sanitize_notes(raw: str, max_length: int = MAX_NOTES_LENGTH) -> str:
    """清洗发布说明：去除 CI 冗余校验尾部、剥离表情符号并控制长度。"""
    text = raw.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")
    text = CI_TAIL_SECTION_RE.sub("", text)

    cleaned_lines: list[str] = []
    for line in text.split("\n"):
        no_emoji = strip_emojis(line)
        # 折叠剥离表情符号后在非缩进区域残留的多余空格，保留 Markdown 缩进
        indent_len = len(no_emoji) - len(no_emoji.lstrip(" "))
        indent = no_emoji[:indent_len]
        body = re.sub(r" {2,}", " ", no_emoji[indent_len:]).rstrip()
        cleaned_lines.append((indent + body).rstrip())

    normalized = "\n".join(cleaned_lines)
    normalized = re.sub(r"\n{3,}", "\n\n", normalized).strip()
    if not normalized:
        return ""

    if max_length > 0 and len(normalized) > max_length:
        suffix = "\n\n（更新说明过长，已截断）"
        cutoff = max(0, max_length - len(suffix))
        head = normalized[:cutoff]
        last_nl = head.rfind("\n")
        if last_nl > cutoff // 2:
            head = head[:last_nl]
        normalized = head.rstrip() + suffix

    return normalized


def detect_abi(file_name: str) -> str:
    """根据 APK 文件名识别目标 ABI。"""
    lower = file_name.lower()
    if "arm64-v8a" in lower or "arm64_v8a" in lower:
        return "arm64-v8a"
    if "x86_64" in lower or "x86-64" in lower:
        return "x86_64"
    return "universal"


def compute_sha256(file_path: Path) -> str:
    """流式计算文件的小写 64 位 SHA-256 摘要。"""
    digest = hashlib.sha256()
    with file_path.open("rb") as fh:
        while True:
            chunk = fh.read(HASH_CHUNK_SIZE)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest().lower()


def normalize_published_at(raw: str | None) -> str:
    """校验并规范化发布时间为 UTC ISO-8601 Z 格式。"""
    if raw is None or not raw.strip():
        return datetime.now(timezone.utc).replace(microsecond=0).strftime("%Y-%m-%dT%H:%M:%SZ")

    text = raw.strip()
    iso_candidate = text[:-1] + "+00:00" if text.endswith(("Z", "z")) else text
    try:
        dt = datetime.fromisoformat(iso_candidate)
    except ValueError as exc:
        raise ValueError(
            f"无效的发布时间格式: {raw!r}（预期 UTC ISO-8601，例如 2026-12-04T07:00:00Z）"
        ) from exc
    if dt.tzinfo is None:
        raise ValueError(f"发布时间缺少时区信息: {raw!r}（请以 Z 结尾或提供显式时区偏移）")
    return dt.astimezone(timezone.utc).replace(microsecond=0).strftime("%Y-%m-%dT%H:%M:%SZ")


def validate_version(version: str) -> str:
    clean = version.strip()
    if not clean:
        raise ValueError("版本号（--version）不能为空")
    if not VERSION_RE.match(clean):
        raise ValueError(f"非法的版本号: {version!r}（预期格式 X.Y.Z，例如 1.2.0）")
    return clean


def validate_tag(tag: str) -> str:
    clean = tag.strip()
    if not clean:
        raise ValueError("发布标签（--tag）不能为空")
    if not TAG_RE.match(clean):
        raise ValueError(f"非法的发布标签: {tag!r}（预期格式 vX.Y.Z，例如 v1.2.0）")
    return clean


def validate_version_code(version_code: int) -> int:
    if isinstance(version_code, bool) or not isinstance(version_code, int):
        raise ValueError(f"非法的 versionCode 类型: {version_code!r}（必须为正整数）")
    if version_code <= 0 or version_code > MAX_VERSION_CODE:
        raise ValueError(
            f"非法的 versionCode: {version_code}（必须为 1 至 {MAX_VERSION_CODE} 之间的正整数）"
        )
    return version_code


def validate_signing_mode(signing_mode: str) -> str:
    clean = signing_mode.strip()
    if clean not in VALID_SIGNING_MODES:
        allowed = " / ".join(VALID_SIGNING_MODES)
        raise ValueError(f"非法的签名模式: {signing_mode!r}（仅支持 {allowed}）")
    return clean


def validate_app_id(app_id: str) -> str:
    clean = app_id.strip()
    if not clean or not APP_ID_RE.match(clean):
        raise ValueError(f"非法的应用包名（--app-id）: {app_id!r}")
    return clean


def scan_apk_assets(dist_dir: Path, tag: str) -> list[ManifestAsset]:
    """扫描构建输出目录中的全部有效 APK 产物，并按 arm64-v8a 优先 + 文件名稳定排序。"""
    if not dist_dir.exists() or not dist_dir.is_dir():
        raise ValueError(f"APK 产物目录不存在或不是目录: {dist_dir}")

    apk_files = [
        entry
        for entry in dist_dir.iterdir()
        if entry.is_file() and entry.suffix.lower() == ".apk"
    ]
    if not apk_files:
        raise ValueError(f"在目录 {dist_dir} 中未找到任何有效 APK 文件")

    assets: list[ManifestAsset] = []
    for apk_path in apk_files:
        file_name = apk_path.name
        size_bytes = apk_path.stat().st_size
        if size_bytes <= 0:
            raise ValueError(f"发现空 APK 文件，无法生成发布清单: {file_name}")
        abi = detect_abi(file_name)
        sha256 = compute_sha256(apk_path)
        rel_path = f"releases/{tag}/{file_name}"
        assets.append(
            ManifestAsset(
                abi=abi,
                file_name=file_name,
                path=rel_path,
                size_bytes=size_bytes,
                sha256=sha256,
            )
        )

    assets.sort(key=lambda item: (0 if item.abi == "arm64-v8a" else 1, item.file_name))
    return assets


def build_manifest(
    *,
    dist_dir: Path,
    version: str,
    tag: str,
    version_code: int,
    notes_file: Path | None = None,
    signing_mode: str = "release",
    published_at: str | None = None,
    app_id: str = DEFAULT_APP_ID,
) -> dict[str, object]:
    """校验全部字段并构造 latest.json 字典结构。"""
    clean_app_id = validate_app_id(app_id)
    clean_version = validate_version(version)
    clean_tag = validate_tag(tag)
    clean_version_code = validate_version_code(version_code)
    clean_signing_mode = validate_signing_mode(signing_mode)
    clean_published_at = normalize_published_at(published_at)

    notes = ""
    if notes_file is not None:
        if not notes_file.is_file():
            raise ValueError(f"发布说明文件不存在: {notes_file}")
        raw_notes = notes_file.read_text(encoding="utf-8")
        notes = sanitize_notes(raw_notes)

    assets = scan_apk_assets(dist_dir, clean_tag)

    return {
        "schemaVersion": SCHEMA_VERSION,
        "appId": clean_app_id,
        "version": clean_version,
        "tag": clean_tag,
        "versionCode": clean_version_code,
        "publishedAt": clean_published_at,
        "signingMode": clean_signing_mode,
        "notes": notes,
        "assets": [asset.to_dict() for asset in assets],
    }


def write_manifest(output_path: Path, manifest: dict[str, object]) -> None:
    """以 UTF-8 无 BOM 原子写入 latest.json。"""
    output_path.parent.mkdir(parents=True, exist_ok=True)
    payload = json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    fd, tmp_name = tempfile.mkstemp(
        prefix=".latest-",
        suffix=".tmp",
        dir=str(output_path.parent),
    )
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(payload)
        os.replace(tmp_path, output_path)
    except BaseException:
        tmp_path.unlink(missing_ok=True)
        raise


def _parse_version_code_arg(raw: str) -> int:
    text = raw.strip()
    try:
        value = int(text, 10)
    except ValueError as exc:
        raise ValueError(f"非法的 versionCode: {raw!r}（必须为正整数）") from exc
    return validate_version_code(value)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="生成 MihomoTurbo 手机版 Cloudflare R2 更新清单（latest.json）"
    )
    parser.add_argument("--dist-dir", required=True, help="包含已构建 APK 的目录路径")
    parser.add_argument("--version", required=True, help="语义化版本号（例如 1.2.0）")
    parser.add_argument("--tag", required=True, help="发布标签（例如 v1.2.0）")
    parser.add_argument("--version-code", required=True, help="Android 递增 versionCode（正整数）")
    parser.add_argument("--notes-file", default="", help="中文发布说明 Markdown 文件路径（可选）")
    parser.add_argument(
        "--signing-mode",
        default="release",
        help="APK 签名模式（release 或 debug-fallback，默认 release）",
    )
    parser.add_argument("--output", required=True, help="输出的 latest.json 文件路径")
    parser.add_argument(
        "--published-at",
        default="",
        help="发布时间（UTC ISO-8601，默认当前 UTC 时间）",
    )
    parser.add_argument(
        "--app-id",
        default=DEFAULT_APP_ID,
        help=f"Android 应用包名（默认 {DEFAULT_APP_ID}）",
    )
    args = parser.parse_args(argv)

    try:
        version_code = _parse_version_code_arg(args.version_code)
        notes_path = Path(args.notes_file) if args.notes_file.strip() else None
        manifest = build_manifest(
            dist_dir=Path(args.dist_dir),
            version=args.version,
            tag=args.tag,
            version_code=version_code,
            notes_file=notes_path,
            signing_mode=args.signing_mode,
            published_at=args.published_at,
            app_id=args.app_id,
        )
        output_path = Path(args.output)
        write_manifest(output_path, manifest)
    except (ValueError, OSError) as exc:
        print(f"生成 R2 发布清单失败: {exc}", file=sys.stderr)
        return 1

    asset_count = len(manifest["assets"])  # type: ignore[arg-type]
    print(f"已生成 R2 发布清单: {output_path}（版本 {manifest['tag']}，共 {asset_count} 个 APK 产物）")
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""MihomoTurbo 手机版语义化版本自动递进与中文 Release Notes 生成脚本。

规则说明：
1. 依据仓库最新 vX.Y.Z Git 标签与增量提交历史自动计算下一个版本号：
   - 破坏性变更（提交头含 !: / ！:，或正文含 BREAKING CHANGE: / 破坏性变更:）-> 主版本号 +1（X.0.0）
   - 新增功能（提交类型为 新增 / feat）-> 次版本号 +1（x.Y.0）
   - 修复、优化、重构、构建、维护、测试、回滚或其他代码变更 -> 修订号 +1（x.y.Z）
   - 纯文档提交（全部为 文档 / docs）或含 [skip release] 标记 -> 自动推送时跳过发版
2. 若仓库尚无任何 vX.Y.Z 标签，则以根目录 version.properties 中的 VERSION_NAME 作为首个发布版本。
3. 若 version.properties 中的基线版本严格高于自动推算版本，则自动采用基线版本（支持手动跃升大版本）。
4. Android versionCode 采用无状态单调公式：major * 1_000_000 + minor * 1_000 + patch。
"""

from __future__ import annotations

import argparse
import dataclasses
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from typing import Iterable, Sequence

SEMVER_RE = re.compile(r"^[vV]?(?P<major>0|[1-9]\d*)\.(?P<minor>0|[1-9]\d*)\.(?P<patch>0|[1-9]\d*)$")

COMMIT_HEADER_RE = re.compile(
    r"^(?P<type>新增|修复|优化|重构|文档|测试|样式|构建|维护|回滚|破坏性变更|"
    r"feat|fix|perf|refactor|docs|test|style|build|chore|ci|revert)"
    r"(?:[(（](?P<scope>[^)）]+)[)）])?"
    r"(?P<breaking>[!！])?"
    r"\s*[:：]\s*"
    r"(?P<description>.+)$",
    re.IGNORECASE,
)

BREAKING_BODY_RE = re.compile(
    r"(?:^|\n)\s*(?:BREAKING[\s-]CHANGE|破坏性变更)\s*[:：]",
    re.IGNORECASE,
)

SKIP_RELEASE_RE = re.compile(r"\[(?:skip\s+release|no\s+release|release\s+skip)\]", re.IGNORECASE)

BUMP_PRIORITY = {
    "none": 0,
    "docs": 1,
    "patch": 2,
    "minor": 3,
    "major": 4,
}

BUMP_LABELS = {
    "initial": "首次发布（基线版本）",
    "major": "破坏性变更（主版本号递进）",
    "minor": "新增功能（次版本号递进）",
    "patch": "修复与优化（修订号递进）",
    "baseline": "基线跃升（读取 version.properties）",
    "tag": "手动标签触发",
    "manual": "手动指定版本",
    "skip": "跳过发布",
}

SECTION_ORDER = [
    "破坏性变更",
    "新增功能",
    "问题修复",
    "优化与重构",
    "构建与维护",
    "文档与其他",
]


@dataclasses.dataclass(frozen=True, order=True)
class SemVer:
    major: int
    minor: int
    patch: int

    @classmethod
    def parse(cls, raw: str) -> "SemVer":
        text = raw.strip()
        m = SEMVER_RE.match(text)
        if not m:
            raise ValueError(f"无效的语义化版本号: {raw!r}（预期格式 X.Y.Z 或 vX.Y.Z）")
        return cls(
            major=int(m.group("major")),
            minor=int(m.group("minor")),
            patch=int(m.group("patch")),
        )

    @property
    def version(self) -> str:
        return f"{self.major}.{self.minor}.{self.patch}"

    @property
    def tag(self) -> str:
        return f"v{self.version}"

    @property
    def version_code(self) -> int:
        if self.major < 0 or self.minor < 0 or self.patch < 0:
            raise ValueError(f"版本号不能包含负数: {self.version}")
        if self.minor > 999 or self.patch > 999:
            raise ValueError(f"次版本号与修订号不可超过 999: {self.version}")
        code = self.major * 1_000_000 + self.minor * 1_000 + self.patch
        if code <= 0 or code > 2_147_483_647:
            raise ValueError(f"计算得到的 Android versionCode 超出 32 位正整数范围: {code}")
        return code

    def bump(self, kind: str) -> "SemVer":
        if kind == "major":
            return SemVer(self.major + 1, 0, 0)
        if kind == "minor":
            return SemVer(self.major, self.minor + 1, 0)
        if kind == "patch":
            return SemVer(self.major, self.minor, self.patch + 1)
        raise ValueError(f"不支持的版本递进类型: {kind!r}")


@dataclasses.dataclass(frozen=True)
class CommitInfo:
    full_hash: str
    short_hash: str
    subject: str
    body: str = ""


@dataclasses.dataclass(frozen=True)
class ParsedCommit:
    commit: CommitInfo
    commit_type: str
    scope: str
    description: str
    bump: str
    section: str
    breaking: bool


@dataclasses.dataclass(frozen=True)
class ReleasePlan:
    should_release: bool
    skip_reason: str
    version: str
    tag: str
    version_code: int
    bump_type: str
    prev_tag: str
    commit_count: int
    parsed_commits: tuple[ParsedCommit, ...]


def parse_commit(commit: CommitInfo) -> ParsedCommit:
    subject = commit.subject.strip()
    body = commit.body or ""
    body_breaking = bool(BREAKING_BODY_RE.search(body))

    m = COMMIT_HEADER_RE.match(subject)
    if not m:
        if body_breaking or subject.startswith("破坏性变更"):
            return ParsedCommit(
                commit=commit,
                commit_type="breaking",
                scope="",
                description=subject,
                bump="major",
                section="破坏性变更",
                breaking=True,
            )
        return ParsedCommit(
            commit=commit,
            commit_type="other",
            scope="",
            description=subject,
            bump="patch",
            section="文档与其他",
            breaking=False,
        )

    raw_type = m.group("type").lower()
    scope = (m.group("scope") or "").strip()
    description = m.group("description").strip()
    header_breaking = bool(m.group("breaking")) or raw_type == "破坏性变更"
    is_breaking = header_breaking or body_breaking

    if is_breaking:
        return ParsedCommit(
            commit=commit,
            commit_type=raw_type,
            scope=scope,
            description=description,
            bump="major",
            section="破坏性变更",
            breaking=True,
        )

    if raw_type in ("新增", "feat"):
        return ParsedCommit(
            commit=commit,
            commit_type=raw_type,
            scope=scope,
            description=description,
            bump="minor",
            section="新增功能",
            breaking=False,
        )

    if raw_type in ("修复", "fix"):
        return ParsedCommit(
            commit=commit,
            commit_type=raw_type,
            scope=scope,
            description=description,
            bump="patch",
            section="问题修复",
            breaking=False,
        )

    if raw_type in ("优化", "重构", "样式", "perf", "refactor", "style"):
        return ParsedCommit(
            commit=commit,
            commit_type=raw_type,
            scope=scope,
            description=description,
            bump="patch",
            section="优化与重构",
            breaking=False,
        )

    if raw_type in ("构建", "维护", "测试", "回滚", "build", "chore", "ci", "revert"):
        return ParsedCommit(
            commit=commit,
            commit_type=raw_type,
            scope=scope,
            description=description,
            bump="patch",
            section="构建与维护",
            breaking=False,
        )

    if raw_type in ("文档", "docs"):
        return ParsedCommit(
            commit=commit,
            commit_type=raw_type,
            scope=scope,
            description=description,
            bump="docs",
            section="文档与其他",
            breaking=False,
        )

    return ParsedCommit(
        commit=commit,
        commit_type=raw_type,
        scope=scope,
        description=description,
        bump="patch",
        section="文档与其他",
        breaking=False,
    )


def has_skip_marker(commit: CommitInfo | None) -> bool:
    if commit is None:
        return False
    combined = f"{commit.subject}\n{commit.body}"
    return bool(SKIP_RELEASE_RE.search(combined))


def read_baseline_version(version_props_path: Path) -> SemVer:
    if version_props_path.is_file():
        for raw_line in version_props_path.read_text(encoding="utf-8").splitlines():
            line = raw_line.strip()
            if not line or line.startswith("#"):
                continue
            if "=" in line:
                key, value = line.split("=", 1)
                if key.strip() == "VERSION_NAME" and value.strip():
                    return SemVer.parse(value.strip())
    return SemVer(1, 0, 0)


def is_doc_only_path(path_str: str) -> bool:
    normalized = path_str.replace("\\", "/").lstrip("./")
    lower = normalized.lower()
    if lower.startswith("docs/") or lower.endswith(".md"):
        return True
    return False


def git_changed_files(repo_dir: Path, since_tag: str) -> list[str]:
    out = _run_git(repo_dir, ["diff", "--name-only", f"{since_tag}..HEAD"])
    return [line.strip() for line in out.splitlines() if line.strip()]


def compute_release_plan(
    *,
    event: str,
    ref_name: str,
    bump_override: str,
    custom_version: str,
    baseline: SemVer,
    latest_reachable_tag: tuple[SemVer, str] | None,
    latest_global_tag: tuple[SemVer, str] | None,
    head_tags: Sequence[tuple[SemVer, str]],
    commits: Sequence[CommitInfo],
    head_commit: CommitInfo | None,
    changed_files: Sequence[str] | None = None,
) -> ReleasePlan:
    parsed = tuple(parse_commit(c) for c in commits)
    prev_tag_name = latest_reachable_tag[1] if latest_reachable_tag else ""

    # 1. 标签推送触发：直接使用推送的 vX.Y.Z 标签版本
    if event == "tag":
        target = SemVer.parse(ref_name)
        return ReleasePlan(
            should_release=True,
            skip_reason="",
            version=target.version,
            tag=target.tag,
            version_code=target.version_code,
            bump_type="tag",
            prev_tag=prev_tag_name,
            commit_count=len(parsed),
            parsed_commits=parsed,
        )

    # 2. 手动指定自定义版本号（优先于自动递进）
    if custom_version.strip():
        target = SemVer.parse(custom_version)
        return ReleasePlan(
            should_release=True,
            skip_reason="",
            version=target.version,
            tag=target.tag,
            version_code=target.version_code,
            bump_type="manual",
            prev_tag=prev_tag_name,
            commit_count=len(parsed),
            parsed_commits=parsed,
        )

    # 3. 分支推送保护：若 HEAD 已打有 vX.Y.Z 标签，交给 tag 触发器处理，避免重复发版
    if event == "push" and head_tags:
        existing_ver, existing_tag = head_tags[0]
        return ReleasePlan(
            should_release=False,
            skip_reason=f"当前提交已绑定发布标签 {existing_tag}，将由标签触发器发布以避免重复构包",
            version=existing_ver.version,
            tag=existing_tag,
            version_code=existing_ver.version_code,
            bump_type="skip",
            prev_tag=prev_tag_name,
            commit_count=len(parsed),
            parsed_commits=parsed,
        )

    # 4. 分支推送跳过标记检查
    if event == "push" and has_skip_marker(head_commit):
        fallback = latest_global_tag[0] if latest_global_tag else baseline
        return ReleasePlan(
            should_release=False,
            skip_reason="最新提交包含 [skip release] 跳过发布标记",
            version=fallback.version,
            tag=fallback.tag,
            version_code=fallback.version_code,
            bump_type="skip",
            prev_tag=prev_tag_name,
            commit_count=len(parsed),
            parsed_commits=parsed,
        )

    # 5. 仓库尚无历史发布标签：首次发布采用基线版本（如 1.0.0）
    if latest_global_tag is None:
        return ReleasePlan(
            should_release=True,
            skip_reason="",
            version=baseline.version,
            tag=baseline.tag,
            version_code=baseline.version_code,
            bump_type="initial",
            prev_tag="",
            commit_count=len(parsed),
            parsed_commits=parsed,
        )

    base_ver = latest_global_tag[0]
    if latest_reachable_tag is not None and latest_reachable_tag[0] > base_ver:
        base_ver = latest_reachable_tag[0]

    # 6. 显式指定递进级别（major / minor / patch）
    if bump_override in ("major", "minor", "patch"):
        target = base_ver.bump(bump_override)
        bump_type = bump_override
        if baseline > target:
            target = baseline
            bump_type = "baseline"
        return ReleasePlan(
            should_release=True,
            skip_reason="",
            version=target.version,
            tag=target.tag,
            version_code=target.version_code,
            bump_type=bump_type,
            prev_tag=prev_tag_name,
            commit_count=len(parsed),
            parsed_commits=parsed,
        )

    # 7. 自动推算递进级别
    if (
        event == "push"
        and bump_override == "auto"
        and changed_files is not None
        and len(changed_files) > 0
        and all(is_doc_only_path(p) for p in changed_files)
    ):
        return ReleasePlan(
            should_release=False,
            skip_reason="自上次发布以来仅修改了文档文件，跳过自动发版",
            version=base_ver.version,
            tag=base_ver.tag,
            version_code=base_ver.version_code,
            bump_type="skip",
            prev_tag=prev_tag_name,
            commit_count=len(parsed),
            parsed_commits=parsed,
        )

    if not parsed:
        if event == "workflow_dispatch":
            target = base_ver.bump("patch")
            bump_type = "patch"
            if baseline > target:
                target = baseline
                bump_type = "baseline"
            return ReleasePlan(
                should_release=True,
                skip_reason="",
                version=target.version,
                tag=target.tag,
                version_code=target.version_code,
                bump_type=bump_type,
                prev_tag=prev_tag_name,
                commit_count=0,
                parsed_commits=(),
            )
        return ReleasePlan(
            should_release=False,
            skip_reason=f"自上次发布 {prev_tag_name or latest_global_tag[1]} 以来无新增提交",
            version=base_ver.version,
            tag=base_ver.tag,
            version_code=base_ver.version_code,
            bump_type="skip",
            prev_tag=prev_tag_name,
            commit_count=0,
            parsed_commits=(),
        )

    highest = "none"
    for item in parsed:
        if BUMP_PRIORITY[item.bump] > BUMP_PRIORITY[highest]:
            highest = item.bump

    if highest == "docs":
        if event == "workflow_dispatch":
            highest = "patch"
        else:
            return ReleasePlan(
                should_release=False,
                skip_reason="增量提交仅包含文档变更，跳过自动发版",
                version=base_ver.version,
                tag=base_ver.tag,
                version_code=base_ver.version_code,
                bump_type="skip",
                prev_tag=prev_tag_name,
                commit_count=len(parsed),
                parsed_commits=parsed,
            )

    if highest not in ("major", "minor", "patch"):
        highest = "patch"

    target = base_ver.bump(highest)
    bump_type = highest
    if baseline > target:
        target = baseline
        bump_type = "baseline"

    return ReleasePlan(
        should_release=True,
        skip_reason="",
        version=target.version,
        tag=target.tag,
        version_code=target.version_code,
        bump_type=bump_type,
        prev_tag=prev_tag_name,
        commit_count=len(parsed),
        parsed_commits=parsed,
    )


def render_release_notes(plan: ReleasePlan, repo_slug: str = "") -> str:
    lines: list[str] = []
    lines.append("## 版本概览")
    lines.append("")
    lines.append(f"- 版本号：`{plan.tag}`（`versionCode: {plan.version_code}`）")
    lines.append(f"- 递进类型：{BUMP_LABELS.get(plan.bump_type, plan.bump_type)}")
    if plan.prev_tag:
        lines.append(f"- 对比基线：`{plan.prev_tag}` -> `{plan.tag}`")
    else:
        lines.append("- 对比基线：首个正式发布版本")
    lines.append("")
    lines.append("## 更新内容")
    lines.append("")

    grouped: dict[str, list[ParsedCommit]] = {sec: [] for sec in SECTION_ORDER}
    for item in plan.parsed_commits:
        grouped.setdefault(item.section, []).append(item)

    has_any = False
    for section in SECTION_ORDER:
        items = grouped.get(section) or []
        if not items:
            continue
        has_any = True
        lines.append(f"### {section}")
        lines.append("")
        for item in items:
            scope_prefix = f"**{item.scope}**：" if item.scope else ""
            if repo_slug:
                commit_ref = f"[`{item.commit.short_hash}`](https://github.com/{repo_slug}/commit/{item.commit.full_hash})"
            else:
                commit_ref = f"`{item.commit.short_hash}`"
            lines.append(f"- {scope_prefix}{item.description}（{commit_ref}）")
        lines.append("")

    if not has_any:
        lines.append("- 例行版本构建与发布。")
        lines.append("")

    if repo_slug and plan.prev_tag:
        lines.append("---")
        lines.append(f"完整提交对比：https://github.com/{repo_slug}/compare/{plan.prev_tag}...{plan.tag}")
        lines.append("")

    return "\n".join(lines).rstrip() + "\n"


def _run_git(repo_dir: Path, args: Sequence[str]) -> str:
    proc = subprocess.run(
        ["git", *args],
        cwd=str(repo_dir),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"git {' '.join(args)} 执行失败: {proc.stderr.strip()}")
    return proc.stdout


def _parse_semver_tags(tag_lines: Iterable[str]) -> list[tuple[SemVer, str]]:
    result: list[tuple[SemVer, str]] = []
    for raw in tag_lines:
        name = raw.strip()
        if not name:
            continue
        try:
            ver = SemVer.parse(name)
        except ValueError:
            continue
        result.append((ver, name))
    result.sort(key=lambda pair: pair[0], reverse=True)
    return result


def git_list_tags(repo_dir: Path, merged_only: bool = False) -> list[tuple[SemVer, str]]:
    args = ["tag", "--list"]
    if merged_only:
        args.extend(["--merged", "HEAD"])
    output = _run_git(repo_dir, args)
    return _parse_semver_tags(output.splitlines())


def git_head_tags(repo_dir: Path) -> list[tuple[SemVer, str]]:
    output = _run_git(repo_dir, ["tag", "--points-at", "HEAD"])
    return _parse_semver_tags(output.splitlines())


def git_read_head_commit(repo_dir: Path) -> CommitInfo | None:
    try:
        out = _run_git(repo_dir, ["log", "-1", "--format=%H%x1f%h%x1f%s%x1f%b"])
    except RuntimeError:
        return None
    if not out.strip():
        return None
    parts = out.split("\x1f", 3)
    if len(parts) < 3:
        return None
    return CommitInfo(
        full_hash=parts[0].strip(),
        short_hash=parts[1].strip(),
        subject=parts[2].strip(),
        body=parts[3].strip() if len(parts) > 3 else "",
    )


def git_read_commits(repo_dir: Path, since_tag: str | None, max_initial: int = 50) -> list[CommitInfo]:
    def _query(extra_args: Sequence[str]) -> list[CommitInfo]:
        args = ["log", "--format=%H%x1f%h%x1f%s%x1f%b%x1e", *extra_args]
        if since_tag:
            args.append(f"{since_tag}..HEAD")
        else:
            args.extend(["-n", str(max_initial), "HEAD"])
        raw = _run_git(repo_dir, args)
        commits: list[CommitInfo] = []
        for record in raw.split("\x1e"):
            rec = record.strip("\r\n")
            if not rec:
                continue
            parts = rec.split("\x1f", 3)
            if len(parts) < 3:
                continue
            commits.append(
                CommitInfo(
                    full_hash=parts[0].strip(),
                    short_hash=parts[1].strip(),
                    subject=parts[2].strip(),
                    body=parts[3].strip() if len(parts) > 3 else "",
                )
            )
        return commits

    commits = _query(["--no-merges"])
    if not commits and since_tag:
        commits = _query([])
    return commits


def write_github_outputs(output_path: Path, plan: ReleasePlan) -> None:
    clean_reason = plan.skip_reason.replace("\r", " ").replace("\n", " ").strip()
    lines = [
        f"should_release={'true' if plan.should_release else 'false'}",
        f"skip_reason={clean_reason}",
        f"version={plan.version}",
        f"tag={plan.tag}",
        f"version_code={plan.version_code}",
        f"bump_type={plan.bump_type}",
        f"prev_tag={plan.prev_tag}",
        f"commit_count={plan.commit_count}",
    ]
    with output_path.open("a", encoding="utf-8", newline="\n") as fh:
        for line in lines:
            fh.write(line + "\n")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="计算 MihomoTurbo 手机版自动递增版本号并生成中文发布说明")
    parser.add_argument("--repo-dir", default=".", help="Git 仓库根目录（默认当前目录）")
    parser.add_argument(
        "--event",
        choices=("push", "tag", "workflow_dispatch", "local"),
        default="local",
        help="触发事件类型",
    )
    parser.add_argument("--ref-name", default="", help="分支名或标签名（tag 事件必填）")
    parser.add_argument(
        "--bump",
        choices=("auto", "major", "minor", "patch"),
        default="auto",
        help="版本递进策略（默认 auto）",
    )
    parser.add_argument("--custom-version", default="", help="显式指定版本号（如 1.2.0）")
    parser.add_argument("--repo-slug", default="", help="GitHub 仓库标识（如 owner/repo），用于生成提交对比链接")
    parser.add_argument("--notes-file", default="", help="输出中文 Release Notes 的 Markdown 文件路径")
    parser.add_argument("--github-output", default="", help="写入 GitHub Actions GITHUB_OUTPUT 文件路径")
    parser.add_argument("--json", action="store_true", help="以 JSON 格式输出计算结果")
    args = parser.parse_args(argv)

    repo_dir = Path(args.repo_dir).resolve()
    baseline = read_baseline_version(repo_dir / "version.properties")

    all_tags = git_list_tags(repo_dir, merged_only=False)
    merged_tags = git_list_tags(repo_dir, merged_only=True)
    head_tags = git_head_tags(repo_dir)
    head_commit = git_read_head_commit(repo_dir)

    latest_global_tag = all_tags[0] if all_tags else None
    latest_reachable_tag = merged_tags[0] if merged_tags else None

    if args.event == "tag" and args.ref_name:
        current_tag_ver = SemVer.parse(args.ref_name)
        older_merged = [t for t in merged_tags if t[0] < current_tag_ver]
        latest_reachable_tag = older_merged[0] if older_merged else None

    since_tag = latest_reachable_tag[1] if latest_reachable_tag else None
    commits = git_read_commits(repo_dir, since_tag=since_tag)
    changed_files = git_changed_files(repo_dir, since_tag=since_tag) if since_tag else None

    plan = compute_release_plan(
        event=args.event,
        ref_name=args.ref_name,
        bump_override=args.bump,
        custom_version=args.custom_version,
        baseline=baseline,
        latest_reachable_tag=latest_reachable_tag,
        latest_global_tag=latest_global_tag,
        head_tags=head_tags,
        commits=commits,
        head_commit=head_commit,
        changed_files=changed_files,
    )

    notes = render_release_notes(plan, repo_slug=args.repo_slug)
    if args.notes_file:
        notes_path = Path(args.notes_file)
        notes_path.parent.mkdir(parents=True, exist_ok=True)
        notes_path.write_text(notes, encoding="utf-8", newline="\n")

    if args.github_output:
        write_github_outputs(Path(args.github_output), plan)

    payload = {
        "should_release": plan.should_release,
        "skip_reason": plan.skip_reason,
        "version": plan.version,
        "tag": plan.tag,
        "version_code": plan.version_code,
        "bump_type": plan.bump_type,
        "prev_tag": plan.prev_tag,
        "commit_count": plan.commit_count,
    }

    if args.json:
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        print(f"should_release={payload['should_release']}")
        if plan.skip_reason:
            print(f"skip_reason={plan.skip_reason}")
        print(f"version={plan.version}")
        print(f"tag={plan.tag}")
        print(f"version_code={plan.version_code}")
        print(f"bump_type={plan.bump_type}")
        print(f"prev_tag={plan.prev_tag or '(无)'}")
        print(f"commit_count={plan.commit_count}")

    return 0


if __name__ == "__main__":
    sys.exit(main())

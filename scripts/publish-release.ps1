<#
.SYNOPSIS
    MihomoTurbo 手机版一键版本预览、UTF-8 中文提交与触发 GitHub 编译发布脚本。
.DESCRIPTION
    普通 git push 仅同步分支代码，不会触发 GitHub Actions 编译与发布。
    执行本脚本可完成：
    1. 预览下一次自动递进的版本号与中文 Release Notes（-DryRun）。
    2. 按项目 UTF-8 中文规范安全提交代码，推送分支并自动创建/推送 vX.Y.Z 发布标签，触发 GitHub Actions 编译并发布 Release。
    3. 支持通过 -Bump / -Version 显式指定版本递进或目标版本号，或通过 -LocalBuild 带自动版本号执行本地 APK 打包。
.EXAMPLE
    # 预览下次发布将生成的版本号与发布说明（不修改仓库、不打标、不推送）
    .\scripts\publish-release.ps1 -DryRun
.EXAMPLE
    # 暂存全部改动、以 UTF-8 中文提交、推送 main 并自动打标推送，触发 GitHub Actions 编译发布
    .\scripts\publish-release.ps1 -All -CommitMessage "新增(诊断): 上线出口 IP 纯净度检测与 20 站分流诊断"
.EXAMPLE
    # 将当前已提交的 main 分支推送并自动打标，触发 GitHub Actions 编译发布
    .\scripts\publish-release.ps1
.EXAMPLE
    # 显式跃升次版本号并打标推送触发编译发布
    .\scripts\publish-release.ps1 -Bump minor
#>
[CmdletBinding()]
param(
    [string]$CommitMessage = "",

    [switch]$All,

    [ValidateSet("auto", "major", "minor", "patch")]
    [string]$Bump = "auto",

    [string]$Version = "",

    [switch]$Tag,

    [switch]$LocalBuild,

    [switch]$DryRun,

    [switch]$Offline,

    [string]$Branch = "main",

    [string]$Remote = "origin",

    [switch]$AllowDirty,

    [switch]$NoPause
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$versionScript = Join-Path $PSScriptRoot "release_version.py"
$buildApkScript = Join-Path $PSScriptRoot "build-apk.ps1"

function Wait-BeforeExit {
    if ($NoPause) { return }
    if (-not [Environment]::UserInteractive) { return }
    try {
        if ([Console]::IsInputRedirected) { return }
    } catch {
        # 部分宿主不支持查询输入重定向状态，继续尝试暂停
    }
    Write-Host ""
    try {
        [void](Read-Host "执行完毕，按回车键退出")
    } catch {
        # 非交互宿主忽略读取异常
    }
}

function Resolve-PythonExe {
    foreach ($candidate in @("python", "python3", "py")) {
        $cmd = @(Get-Command $candidate -ErrorAction SilentlyContinue)
        if ($cmd.Count -gt 0) {
            return $cmd[0].Source
        }
    }
    throw "未找到 Python 3 运行时，请先安装 Python 3。"
}

function Invoke-Git {
    param([string[]]$GitArgs)
    & git -C $repoRoot @GitArgs
    if ($LASTEXITCODE -ne 0) {
        throw "git $($GitArgs -join ' ') 执行失败，退出码 $LASTEXITCODE"
    }
}

function Get-RepoSlug {
    $url = (& git -C $repoRoot remote get-url $Remote 2>$null | Select-Object -First 1)
    if (-not $url) { return "" }
    $trimmed = $url.Trim()
    if ($trimmed -match 'github\.com[:/]([^/\s]+/[^/\s]+?)(?:\.git)?$') {
        return $Matches[1]
    }
    return ""
}

function Get-VersionPlan {
    param(
        [string]$PythonExe,
        [string]$RepoSlug,
        [string]$NotesOutPath,
        [string]$EventMode = "local"
    )

    $pyArgs = New-Object System.Collections.Generic.List[string]
    $pyArgs.Add($versionScript)
    $pyArgs.Add("--repo-dir")
    $pyArgs.Add($repoRoot)
    $pyArgs.Add("--event")
    $pyArgs.Add($EventMode)
    $pyArgs.Add("--ref-name")
    $pyArgs.Add($Branch)
    $pyArgs.Add("--bump")
    $pyArgs.Add($Bump)
    if ($Version) {
        $pyArgs.Add("--custom-version")
        $pyArgs.Add($Version)
    }
    if ($RepoSlug) {
        $pyArgs.Add("--repo-slug")
        $pyArgs.Add($RepoSlug)
    }
    if ($NotesOutPath) {
        $pyArgs.Add("--notes-file")
        $pyArgs.Add($NotesOutPath)
    }
    $pyArgs.Add("--json")

    $rawJson = (& $PythonExe @pyArgs)
    if ($LASTEXITCODE -ne 0) {
        throw "执行 release_version.py 失败，退出码 $LASTEXITCODE"
    }
    return (($rawJson -join "`n") | ConvertFrom-Json)
}

$scriptExitCode = 0
$tempNotes = Join-Path ([System.IO.Path]::GetTempPath()) ("mihomoturbo_notes_" + [guid]::NewGuid().ToString("N") + ".md")

try {
    if (-not (Test-Path $versionScript)) {
        throw "未找到版本计算脚本: $versionScript"
    }

    $pythonExe = Resolve-PythonExe
    $repoSlug = Get-RepoSlug
    $currentBranch = (& git -C $repoRoot rev-parse --abbrev-ref HEAD).Trim()

    Write-Host "============================================================"
    Write-Host "MihomoTurbo 自动版本递进与 GitHub 发布助手"
    Write-Host "当前分支: $currentBranch | 目标远程: $Remote/$Branch"
    if ($repoSlug) {
        Write-Host "GitHub 仓库: https://github.com/$repoSlug"
    }
    Write-Host "============================================================"

    # 1. 同步远端标签，确保本地预览与 GitHub 最新 Release 标签完全一致
    if (-not $Offline) {
        Write-Host "[步骤 1] 同步远端 Git 标签 ($Remote)..."
        & git -C $repoRoot fetch --tags $Remote 2>$null
        if ($LASTEXITCODE -ne 0) {
            Write-Warning "同步远端标签失败（可能离线），将继续使用本地标签计算。可传入 -Offline 跳过同步。"
        }
    }

    # 2. 若指定了提交说明，按 UTF-8 无 BOM 临时文件安全提交（防 Windows 终端中文乱码）
    if ($CommitMessage) {
        if ($DryRun) {
            Write-Host "[DryRun] 将使用提交信息: $CommitMessage"
        } else {
            if ($All) {
                Write-Host "[步骤 2] 暂存全部改动 (git add -A)..."
                Invoke-Git -GitArgs @("add", "-A")
            }

            $staged = @(& git -C $repoRoot diff --cached --name-only)
            if ($staged.Count -eq 0) {
                throw "暂存区为空，没有可提交的文件。请先执行 git add 或附加 -All 参数。"
            }

            $msgFile = Join-Path $repoRoot ".commit_msg_publish.txt"
            try {
                $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
                [System.IO.File]::WriteAllText($msgFile, $CommitMessage.Trim() + "`n", $utf8NoBom)
                Write-Host "[步骤 2] 执行 UTF-8 中文提交 ($($staged.Count) 个文件)..."
                Invoke-Git -GitArgs @("commit", "-F", $msgFile)
            } finally {
                if (Test-Path $msgFile) {
                    Remove-Item -Force $msgFile
                }
            }
        }
    }

    # 3. 计算本次发布计划与中文 Release Notes
    # -LocalBuild 允许在当前提交已打标的情况下本地构包；-DryRun 与正式发布均使用 push 判定规则以保证预测一致
    $eventMode = if ($LocalBuild) { "local" } else { "push" }
    $plan = Get-VersionPlan -PythonExe $pythonExe -RepoSlug $repoSlug -NotesOutPath $tempNotes -EventMode $eventMode

    Write-Host ""
    Write-Host "---------------- 版本递进预测结果 ----------------"
    Write-Host "是否触发发布 : $($plan.should_release)"
    if ($plan.skip_reason) {
        Write-Host "跳过原因     : $($plan.skip_reason)"
    }
    Write-Host "目标版本号   : $($plan.tag) (versionName=$($plan.version), versionCode=$($plan.version_code))"
    Write-Host "递进类型     : $($plan.bump_type)"
    Write-Host "上次发布标签 : $(if ($plan.prev_tag) { $plan.prev_tag } else { '(无历史标签，将作为首个版本发布)' })"
    Write-Host "增量提交数   : $($plan.commit_count)"
    Write-Host "--------------------------------------------------"

    if (Test-Path $tempNotes) {
        Write-Host ""
        Write-Host "---------------- 发布说明预览 ----------------"
        Get-Content -Path $tempNotes -Encoding UTF8 | ForEach-Object { Write-Host $_ }
        Write-Host "----------------------------------------------"
    }

    if ($DryRun) {
        Write-Host ""
        Write-Host "[DryRun] 预览完成，未执行任何提交、打标或推送操作。"
    } elseif ($LocalBuild) {
        Write-Host ""
        Write-Host "[本地构建] 使用计算版本 $($plan.tag) (code=$($plan.version_code)) 启动 scripts/build-apk.ps1..."
        & $buildApkScript -VersionName $plan.version -VersionCode ([int]$plan.version_code)
        if ($LASTEXITCODE -ne 0) {
            throw "本地构建失败，退出码 $LASTEXITCODE"
        }
    } else {
        # 4. 推送前分支、工作区与发布资格检查
        if ($currentBranch -ne $Branch) {
            throw "当前所在分支为 '$currentBranch'，与目标发布分支 '$Branch' 不一致。请切换分支或显式传入 -Branch $currentBranch。"
        }

        if (-not $AllowDirty) {
            $dirty = @(& git -C $repoRoot status --porcelain)
            if ($dirty.Count -gt 0) {
                throw "工作区仍有未提交改动（$($dirty.Count) 项）。请先提交、通过 -All -CommitMessage 一键提交，或传入 -AllowDirty 继续。"
            }
        }

        if (-not $plan.should_release) {
            $reason = if ($plan.skip_reason) { $plan.skip_reason } else { "当前不满足自动发版条件" }
            throw "本次未触发发布：$reason。若仅需同步代码（不触发 GitHub 编译），请直接使用 git push；若需强制发版，请显式传入 -Bump patch 或 -Version X.Y.Z。"
        }

        # 保留 -Tag 开关兼容旧用法；当前发布模式默认始终由本脚本打标并推送标签以触发 GitHub 编译发布
        $null = $Tag.IsPresent
        $tagName = $plan.tag

        $existingLocalTag = @(& git -C $repoRoot tag --list $tagName)
        if ($existingLocalTag.Count -gt 0 -and -not [string]::IsNullOrWhiteSpace($existingLocalTag[0])) {
            throw "本地标签 $tagName 已存在，请检查版本或通过 -Version 指定新版本号。"
        }

        if (-not $Offline) {
            $remoteTagCheck = @(& git -C $repoRoot ls-remote --tags $Remote "refs/tags/$tagName" 2>$null)
            if ($LASTEXITCODE -eq 0 -and $remoteTagCheck.Count -gt 0 -and -not [string]::IsNullOrWhiteSpace($remoteTagCheck[0])) {
                throw "远端 $Remote 已存在标签 $tagName，请先同步标签或通过 -Version 指定新版本号。"
            }
        }

        Write-Host ""
        Write-Host "[步骤 3] 先推送分支 $Branch 至 $Remote（普通分支推送不触发 GitHub 编译）..."
        Invoke-Git -GitArgs @("push", $Remote, $Branch)

        Write-Host "[步骤 4] 创建附注发布标签 $tagName 并推送至 $Remote，触发 GitHub Actions 编译发布..."
        Invoke-Git -GitArgs @("tag", "-a", $tagName, "-m", "发布 $tagName")
        try {
            Invoke-Git -GitArgs @("push", $Remote, $tagName)
        } catch {
            Write-Warning "分支 $Branch 已推送且本地已创建标签 $tagName，但推送标签失败。网络恢复后可执行 'git push $Remote $tagName' 重试，或执行 'git tag -d $tagName' 撤销本地标签。"
            throw
        }
        Write-Host "[完成] 已推送分支 $Branch 与发布标签 $tagName，GitHub Actions 已开始自动编译并发布 Release。"

        if ($repoSlug) {
            Write-Host ""
            Write-Host "查看构建进度 : https://github.com/$repoSlug/actions"
            Write-Host "查看发布页面 : https://github.com/$repoSlug/releases"
        }
    }
} catch {
    $scriptExitCode = 1
    Write-Host ""
    Write-Host ("[错误] {0}" -f $_.Exception.Message) -ForegroundColor Red
} finally {
    if (Test-Path $tempNotes) {
        Remove-Item -Force $tempNotes
    }
    Wait-BeforeExit
}

exit $scriptExitCode

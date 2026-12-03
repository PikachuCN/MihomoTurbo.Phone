#!/usr/bin/env bash
# 交叉编译 MihomoTurbo 内嵌 Go 核心为 Android JNI 共享库 (libmihomocore.so)
# 适用于 GitHub Actions (Linux) 及 macOS 本地构建，与 scripts/build-core.ps1 保持严格一致的编译参数与校验规则。

set -euo pipefail

ABI="arm64-v8a"
NDK_PATH=""
TARGET_PKG="./cmd/androidlib"
API_LEVEL="26"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --abi)
      ABI="${2:-}"
      shift 2
      ;;
    --ndk-path)
      NDK_PATH="${2:-}"
      shift 2
      ;;
    --target-pkg)
      TARGET_PKG="${2:-}"
      shift 2
      ;;
    --api-level)
      API_LEVEL="${2:-}"
      shift 2
      ;;
    -h|--help)
      cat <<'EOF'
用法: ./scripts/build-core.sh [--abi arm64-v8a|x86_64|all] [--ndk-path <dir>] [--api-level 26]
EOF
      exit 0
      ;;
    *)
      echo "[build-core] 未知参数: $1" >&2
      exit 1
      ;;
  esac
done

case "$ABI" in
  arm64-v8a|x86_64|all) ;;
  *)
    echo "[build-core] 不支持的目标 ABI: $ABI（仅支持 arm64-v8a / x86_64 / all）" >&2
    exit 1
    ;;
esac

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
CORE_DIR="$REPO_ROOT/core"
ANDROID_DIR="$REPO_ROOT/android"
JNILIBS_ROOT="$ANDROID_DIR/app/src/main/jniLibs"

UNAME_S="$(uname -s)"
case "$UNAME_S" in
  Linux*)  HOST_TAG="linux-x86_64" ;;
  Darwin*) HOST_TAG="darwin-x86_64" ;;
  *)
    echo "[build-core] 当前宿主系统 ($UNAME_S) 不受此脚本支持，Windows 请使用 scripts/build-core.ps1" >&2
    exit 1
    ;;
esac

resolve_ndk_dir() {
  local explicit="$1"
  local candidate
  for candidate in "$explicit" "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}"; do
    if [[ -n "$candidate" && -d "$candidate/toolchains/llvm/prebuilt/$HOST_TAG/bin" ]]; then
      echo "$candidate"
      return 0
    fi
  done

  local sdk_dir=""
  for candidate in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" "$HOME/Library/Android/sdk"; do
    if [[ -n "$candidate" && -d "$candidate" ]]; then
      sdk_dir="$candidate"
      break
    fi
  done

  if [[ -n "$sdk_dir" ]]; then
    # 优先使用项目基线 NDK r27c (27.2.12479018)
    if [[ -d "$sdk_dir/ndk/27.2.12479018/toolchains/llvm/prebuilt/$HOST_TAG/bin" ]]; then
      echo "$sdk_dir/ndk/27.2.12479018"
      return 0
    fi
    if [[ -d "$sdk_dir/ndk" ]]; then
      local best=""
      local d
      while IFS= read -r d; do
        if [[ -n "$d" && -d "$d/toolchains/llvm/prebuilt/$HOST_TAG/bin" ]]; then
          best="$d"
          break
        fi
      done < <(find "$sdk_dir/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V -r)
      if [[ -n "$best" ]]; then
        echo "$best"
        return 0
      fi
    fi
    if [[ -d "$sdk_dir/ndk-bundle/toolchains/llvm/prebuilt/$HOST_TAG/bin" ]]; then
      echo "$sdk_dir/ndk-bundle"
      return 0
    fi
  fi

  echo "[build-core] 未找到可用的 Android NDK。请安装 NDK r27c (27.2.12479018) 或通过 --ndk-path / ANDROID_NDK_HOME 指定。" >&2
  return 1
}

build_core_for_abi() {
  local target_abi="$1"
  local toolchain_bin="$2"
  local go_arch cc_name cxx_name

  case "$target_abi" in
    arm64-v8a)
      go_arch="arm64"
      cc_name="aarch64-linux-android${API_LEVEL}-clang"
      cxx_name="aarch64-linux-android${API_LEVEL}-clang++"
      ;;
    x86_64)
      go_arch="amd64"
      cc_name="x86_64-linux-android${API_LEVEL}-clang"
      cxx_name="x86_64-linux-android${API_LEVEL}-clang++"
      ;;
    *)
      echo "[build-core] 不支持的目标 ABI: $target_abi" >&2
      return 1
      ;;
  esac

  local cc_path="$toolchain_bin/$cc_name"
  local cxx_path="$toolchain_bin/$cxx_name"
  if [[ ! -x "$cc_path" ]]; then
    echo "[build-core] 未找到可执行的 NDK Clang 编译器: $cc_path" >&2
    return 1
  fi

  local out_dir="$JNILIBS_ROOT/$target_abi"
  mkdir -p "$out_dir"
  local out_so="$out_dir/libmihomocore.so"
  local out_header="$out_dir/libmihomocore.h"

  echo "[build-core] 开始编译 ABI=$target_abi (GOARCH=$go_arch, API=$API_LEVEL)..."
  echo "[build-core] CC=$cc_path"

  (
    cd "$CORE_DIR"
    CGO_ENABLED=1 \
    GOOS=android \
    GOARCH="$go_arch" \
    CC="$cc_path" \
    CXX="$cxx_path" \
    CGO_LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,--pack-dyn-relocs=android" \
    go build \
      -buildmode=c-shared \
      -tags "with_gvisor,cmfa,with_low_memory,no_fake_tcp" \
      -trimpath \
      "-ldflags=-s -w -buildid= -extldflags=-Wl,-z,max-page-size=16384" \
      -o "$out_so" \
      "$TARGET_PKG"
  )

  # 清理 c-shared 生成的头文件，保持 jniLibs 目录仅包含 .so 产物
  rm -f "$out_header"

  if [[ ! -f "$out_so" ]]; then
    echo "[build-core] 未生成预期产物: $out_so" >&2
    return 1
  fi

  local size_bytes size_mb
  size_bytes="$(wc -c < "$out_so" | tr -d '[:space:]')"
  size_mb="$(awk -v b="$size_bytes" 'BEGIN { printf "%.2f", b / (1024 * 1024) }')"
  echo "[build-core] 编译完成: $out_so (${size_mb} MB / ${size_bytes} bytes)"

  # 1. 严格校验 ELF LOAD 段 16KB (0x4000) 页对齐（Android 15/16 红线）
  local readelf="$toolchain_bin/llvm-readelf"
  if [[ -x "$readelf" ]]; then
    local readelf_out load_lines bad_lines
    readelf_out="$("$readelf" -l "$out_so")"
    load_lines="$(grep -E '^[[:space:]]*LOAD[[:space:]]+' <<< "$readelf_out" || true)"
    if [[ -z "$load_lines" ]]; then
      echo "[build-core] 未检测到 ELF LOAD 段，校验失败: $out_so" >&2
      return 1
    fi
    bad_lines="$(grep -vE '0x4000[[:space:]]*$' <<< "$load_lines" || true)"
    if [[ -n "$bad_lines" ]]; then
      echo "[build-core] 检测到非 16KB (0x4000) 对齐的 LOAD 段:" >&2
      echo "$bad_lines" >&2
      return 1
    fi
    echo "[build-core] ELF 16KB 页对齐校验通过 (全部 LOAD 段 Align=0x4000)"
  fi

  # 2. 严格校验 5 个必需的 JNI 导出符号完整性
  local llvm_nm="$toolchain_bin/llvm-nm"
  if [[ -x "$llvm_nm" ]]; then
    local exported
    exported="$("$llvm_nm" -D --defined-only "$out_so")"
    local sym
    for sym in \
      "JNI_OnLoad" \
      "Java_com_mihomoturbo_phone_core_CoreBridge_nativeInit" \
      "Java_com_mihomoturbo_phone_core_CoreBridge_nativeCall" \
      "Java_com_mihomoturbo_phone_core_CoreBridge_nativeStartCore" \
      "Java_com_mihomoturbo_phone_core_CoreBridge_nativeStopCore"; do
      if ! grep -qE "[[:space:]]${sym}$" <<< "$exported"; then
        echo "[build-core] 缺少必需的 JNI 导出符号: $sym" >&2
        return 1
      fi
    done
    echo "[build-core] JNI 导出符号校验通过 (5/5 完整)"
  fi
}

if [[ ! -f "$CORE_DIR/go.mod" ]]; then
  echo "[build-core] 未找到 Go 核心模块: $CORE_DIR/go.mod" >&2
  exit 1
fi

target_rel="${TARGET_PKG#./}"
if [[ ! -d "$CORE_DIR/$target_rel" ]]; then
  echo "[build-core] 未找到 JNI 编译入口目录: $CORE_DIR/$target_rel" >&2
  exit 1
fi

RESOLVED_NDK="$(resolve_ndk_dir "$NDK_PATH")"
TOOLCHAIN_BIN="$RESOLVED_NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
echo "[build-core] 使用 Android NDK: $RESOLVED_NDK"

if [[ "$ABI" == "all" ]]; then
  build_core_for_abi "arm64-v8a" "$TOOLCHAIN_BIN"
  build_core_for_abi "x86_64" "$TOOLCHAIN_BIN"
else
  build_core_for_abi "$ABI" "$TOOLCHAIN_BIN"
fi

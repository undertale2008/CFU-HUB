#!/usr/bin/env bash
set -euo pipefail

# 从仓库根目录构建 debug APK：bash scripts/build-debug.sh [Gradle 参数]
# 依赖环境变量：JAVA_HOME（JDK 17）、ANDROID_HOME 或 ANDROID_SDK_ROOT（Android SDK）。
# 工程路径含中文等非 ASCII 字符时，AGP 可能拒绝构建；请先通过 Windows 目录联接
# 或 Linux / macOS 符号链接映射到 ASCII 路径后再运行本脚本。

if [[ -z "${JAVA_HOME:-}" ]]; then
  echo "错误：未设置 JAVA_HOME，请指向 JDK 17 安装目录，例如 export JAVA_HOME=\"<JDK 17 安装目录>\"。" >&2
  exit 1
fi
if [[ ! -x "$JAVA_HOME/bin/java" && ! -x "$JAVA_HOME/bin/java.exe" ]]; then
  echo "错误：JAVA_HOME 无效：找不到可执行的 $JAVA_HOME/bin/java（或 java.exe）。" >&2
  exit 1
fi

ANDROID_SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$ANDROID_SDK" ]]; then
  echo "错误：未设置 ANDROID_HOME（或 ANDROID_SDK_ROOT），请指向 Android SDK 安装目录。" >&2
  exit 1
fi
if [[ ! -d "$ANDROID_SDK" ]]; then
  echo "错误：Android SDK 目录不存在：$ANDROID_SDK" >&2
  exit 1
fi
export ANDROID_HOME="$ANDROID_SDK"
export ANDROID_SDK_ROOT="$ANDROID_SDK"
export PATH="$JAVA_HOME/bin:$PATH"

cd "$(dirname "${BASH_SOURCE[0]}")/.."
bash ./gradlew :app:assembleDebug "$@"

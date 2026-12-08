#!/bin/bash
# ink-chat 构建脚本（本机 DSH Debian 运行时；在 linux_bash / linux_session 里执行）
# 用法：
#   bash build.sh                            # debug APK
#   bash build.sh :app:assembleRelease       # release APK
#   bash build.sh :app:testDebugUnitTest     # 单元测试
#
# 本机三个固定点（踩过的坑，别改回去）：
#   1) JAVA_HOME 指到 Debian 的 openjdk（17 不存在时退到 21）；
#   2) GRADLE_USER_HOME 用工作区里的缓存（离线可构建、依赖齐全）；
#   3) aapt2 用 /root/aapt2-bin/aapt2 包装脚本：x86-64 二进制 + 保留 DSH 预加载的
#      libbionilux_preload.so + 补 unixfix.so（proot 下 unix socket 绝对路径绑定，
#      aapt2 daemon 依赖它）。该路径已写进 $GRADLE_USER_HOME/gradle.properties。
#   4) TMPDIR 必须落盘可执行目录（fuse 上跑 gradle 会怪死）。
set -o pipefail

PROJ="$(cd "$(dirname "$0")" && pwd)"
if [ -d /usr/lib/jvm/java-17-openjdk-arm64 ]; then
  export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
else
  export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}"
fi
export ANDROID_HOME="${ANDROID_HOME:-/storage/emulated/0/WORK/02-工具链/android-sdk}"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-/storage/emulated/0/WORK/02-工具链/android-user-home}"
export TMPDIR=/tmp
export LD_PRELOAD=/root/unixfix.so

GRADLE=/storage/emulated/0/WORK/02-工具链/toolchain/gradle-8.11.1/bin/gradle
AAPT2=/root/aapt2-bin/aapt2
if [ $# -eq 0 ]; then TASK=(":app:assembleDebug"); else TASK=("$@"); fi
LOG="/tmp/ink-build.log"

echo "== ink-chat 构建：${TASK[*]}"
echo "== 工程：$PROJ"
echo "== JAVA_HOME=$JAVA_HOME"
cd "$PROJ" || exit 1

bash "$GRADLE" --offline \
  -Pandroid.aapt2FromMavenOverride="$AAPT2" \
  "${TASK[@]}" 2>&1 | tee "$LOG"
RC=${PIPESTATUS[0]}
echo "== 退出码：$RC（日志：$LOG）"
exit $RC

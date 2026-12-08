#!/bin/bash
# 纯 Kotlin 片段编译 + 运行（用于函数解析、SSE 解析等纯逻辑自测；不碰 AGP）
# 用法：bash tools/kt-run.sh <输出目录> <主类全名> <待编译的 .kt 文件...>
# 例：  bash tools/kt-run.sh /tmp/plotchk com.ink.chat.plot.PlotCheckKt \
#            app/src/main/java/com/ink/chat/ui/plot/FunctionExpr.kt /tmp/PlotCheck.kt
set -o pipefail
OUT="$1"; MAIN="$2"; shift 2
if [ -z "$OUT" ] || [ -z "$MAIN" ] || [ $# -eq 0 ]; then
  echo "用法: bash tools/kt-run.sh <输出目录> <主类全名> <kt 文件...>"; exit 2
fi
GH=/storage/emulated/0/WORK/02-工具链/android-user-home
CACHE=$GH/caches/modules-2/files-2.1
SDK=/storage/emulated/0/WORK/02-工具链/android-sdk
KC=$CACHE/org.jetbrains.kotlin/kotlin-compiler-embeddable/2.0.21/79346ed53db48b18312a472602eb5c057070c54d/kotlin-compiler-embeddable-2.0.21.jar
STD=$CACHE/org.jetbrains.kotlin/kotlin-stdlib/2.0.21/618b539767b4899b4660a83006e052b63f1db551/kotlin-stdlib-2.0.21.jar
CORO=$CACHE/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.7.3/2b09627576f0989a436a00a4a54b55fa5026fb86/kotlinx-coroutines-core-jvm-1.7.3.jar
ANN=$CACHE/org.jetbrains/annotations/23.0.0/8cc20c07506ec18e0834947b84a864bfc094484e/annotations-23.0.0.jar
TROVE=$CACHE/org.jetbrains.intellij.deps/trove4j/1.0.20200330/3afb14d5f9ceb459d724e907a21145e8ff394f02/trove4j-1.0.20200330.jar
EXTRA=$(find $GH/caches/8.11.1/transforms -path "*/transformed/*" -name "classes.jar" 2>/dev/null | tr '\n' ':')
CP="$SDK/platforms/android-36/android.jar:$STD:$(find $CACHE -name '*.jar' ! -name 'kotlin-compiler*' ! -name '*-sources.jar' ! -path '*kotlin-stdlib/2.*' ! -path '*kotlin-stdlib-jdk*' ! -path '*kotlin-reflect*' 2>/dev/null | tr '\n' ':')$EXTRA"
rm -rf "$OUT" && mkdir -p "$OUT"
java -cp "$KC:$STD:$CORO:$TROVE:$ANN" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -nowarn -jvm-target 17 -classpath "$CP" -d "$OUT" "$@" > /tmp/kt-run-compile.log 2>&1
RC=$?
if [ $RC -ne 0 ]; then
  grep -E "error:" /tmp/kt-run-compile.log | head -20
  echo "== 编译失败（日志 /tmp/kt-run-compile.log）=="; exit $RC
fi
java -cp "$OUT:$CP" "$MAIN"

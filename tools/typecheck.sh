#!/bin/bash
# ink-chat 纯 Kotlin 类型检查（跳过 AGP/aapt2/kapt，约 1-2 分钟）
# 在 linux_bash / linux_session 里跑：bash tools/typecheck.sh
PROJ="${1:-$(cd "$(dirname "$0")/.." && pwd)}"
GH=/storage/emulated/0/WORK/02-工具链/android-user-home
CACHE=$GH/caches/modules-2/files-2.1
SDK=/storage/emulated/0/WORK/02-工具链/android-sdk
KC=$CACHE/org.jetbrains.kotlin/kotlin-compiler-embeddable/2.0.21/79346ed53db48b18312a472602eb5c057070c54d/kotlin-compiler-embeddable-2.0.21.jar
CCP=$CACHE/org.jetbrains.kotlin/kotlin-compose-compiler-plugin-embeddable/2.0.21/e14f003d962fb25693b461de59490c91072a7979/kotlin-compose-compiler-plugin-embeddable-2.0.21.jar
STD=$CACHE/org.jetbrains.kotlin/kotlin-stdlib/2.0.21/618b539767b4899b4660a83006e052b63f1db551/kotlin-stdlib-2.0.21.jar
CORO=$CACHE/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.7.3/2b09627576f0989a436a00a4a54b55fa5026fb86/kotlinx-coroutines-core-jvm-1.7.3.jar
ANN=$CACHE/org.jetbrains/annotations/23.0.0/8cc20c07506ec18e0834947b84a864bfc094484e/annotations-23.0.0.jar
TROVE=$CACHE/org.jetbrains.intellij.deps/trove4j/1.0.20200330/3afb14d5f9ceb459d724e907a21145e8ff394f02/trove4j-1.0.20200330.jar
EXTRA=$(find $GH/caches/8.11.1/transforms -path "*/transformed/*" -name "classes.jar" 2>/dev/null | tr '\n' ':')
CP="$SDK/platforms/android-36/android.jar:$STD:$(find $CACHE -name '*.jar' ! -name 'kotlin-compiler*' ! -name '*-sources.jar' ! -path '*kotlin-stdlib/2.*' ! -path '*kotlin-stdlib-jdk*' ! -path '*kotlin-reflect*' 2>/dev/null | tr '\n' ':')$EXTRA"
# 自动生成 R / BuildConfig 桩（AGP 生成类，纯 kotlinc 拿不到）
gen_stubs() {
  python3 - "$PROJ" <<'PYEOF'
import re, pathlib, sys
root = pathlib.Path(sys.argv[1]); stubs = pathlib.Path("/tmp/ink-stubs"); stubs.mkdir(exist_ok=True)
r_hits, b_hits = {}, set()
for p in (root / "app/src/main/java").rglob("*.kt"):
    t = p.read_text(encoding="utf-8", errors="ignore")
    for m in re.finditer(r'\bR\.([a-z]+)\.([A-Za-z0-9_]+)', t):
        r_hits.setdefault(m.group(1), set()).add(m.group(2))
    b_hits |= set(re.findall(r'\bBuildConfig\.([A-Za-z0-9_]+)', t))
lines = ["package com.ink.chat", "", "object BuildConfig {"]
for k in sorted(b_hits):
    if k in ("VERSION_NAME", "APPLICATION_ID", "BUILD_TYPE"):
        lines.append(f'  const val {k}: String = "x"')
    elif k in ("DEBUG", "IS_DEBUG"):
        lines.append(f'  const val {k}: Boolean = false')
    else:
        lines.append(f'  const val {k}: Int = 1')
lines += ["}", "", "object R {"]
for typ, names in sorted(r_hits.items()):
    lines.append(f"  object {typ} {{")
    lines += [f"    const val {n}: Int = 1" for n in sorted(names)]
    lines.append("  }")
lines.append("}")
(stubs / "Stubs.kt").write_text("\n".join(lines), encoding="utf-8")
PYEOF
}
gen_stubs

OUT=/tmp/ink-tc-out-$$
LOG=/tmp/ink-tc-$$.log
rm -rf $OUT && mkdir -p $OUT
SRC=$(find "$PROJ/app/src/main/java" -name '*.kt' 2>/dev/null)
echo "== 编译 $(echo "$SRC" | wc -l) 个文件 =="
java -cp "$KC:$STD:$CORO:$TROVE:$ANN" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -nowarn -jvm-target 17 -Xplugin="$CCP" \
  -classpath "$CP" -d $OUT $SRC /tmp/ink-stubs/Stubs.kt > $LOG 2>&1
RC=$?
grep -E "error:" $LOG | head -40
echo "== 退出码：$RC（全日志 $LOG）=="
exit $RC

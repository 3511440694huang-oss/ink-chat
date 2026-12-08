package com.ink.chat.util

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 正则字面量静态体检（0.9.4 新增）。
 *
 * 为什么要单测：Android 的 java.util.regex 由 ICU 实现，且随系统版本收紧——
 * **未转义的 `}` 在 Android 16/17 上直接抛 `PatternSyntaxException`**，
 * 而 OpenJDK 单元测试把它当字面量，一路绿灯。v0.9.3 的真机闪退就是这么来的：
 * `Regex("_\\{[^}]*}")` 在 Compose 绘制期炸掉主线程（见 /sdcard/Download/ink-crash-*.txt）。
 *
 * 规则（与 docs/TEAM-CONTRACT.md §二.1 一致）：
 * 1) 字符类外：`{` 只有构成合法量词 `{n}` / `{n,}` / `{n,m}` 才允许，`}` 必须转义；
 * 2) 字符类内：`{` `}` 一律转义（ICU 更严格，转义永远不会错）；
 * 3) 转义写法即在源码里写 `\\{` / `\\}`。
 *
 * 只扫 `app/src/main/java`（产物代码）；测试代码允许构造反例。
 */
class RegexLintTest {

    @Test
    fun regexLiteralsMustEscapeBraces() {
        val offenders = scan(sourceRoot())
        assertTrue(
            buildString {
                append("以下正则字面量含未转义的花括号，真机（ICU）会抛 PatternSyntaxException：\n")
                offenders.forEach { append("  ").append(it).append('\n') }
                append("改法：源码里写 \\\\{ 与 \\\\}，或用 SafeRegex.of(...) 构造。")
            },
            offenders.isEmpty()
        )
    }

    companion object {

        /** 源码根目录（Gradle 测试工作目录 = app 模块目录；直接跑脚本时也可能是仓库根） */
        fun sourceRoot(): File {
            val candidates = listOf(
                File("src/main/java"),
                File("app/src/main/java"),
            )
            candidates.firstOrNull { it.isDirectory }?.let { return it }
            var dir: File? = File(System.getProperty("user.dir") ?: ".")
            while (dir != null) {
                val f = File(dir, "app/src/main/java")
                if (f.isDirectory) return f
                dir = dir.parentFile
            }
            error("找不到 app/src/main/java（当前目录 " + System.getProperty("user.dir") + "）")
        }

        /** 返回问题清单（空 = 通过） */
        fun scan(root: File): List<String> {
            val out = ArrayList<String>()
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .forEach { file ->
                    val rel = file.absolutePath.substringAfter(root.absolutePath).trimStart(File.separatorChar)
                    val src = file.readText()
                    literals(src).forEach { (offset, pattern) ->
                        val line = src.take(offset).count { it == '\n' } + 1
                        checkPattern(pattern).forEach { problem ->
                            out.add("$rel:$line  $problem  pattern=$pattern")
                        }
                    }
                }
            return out
        }

        /** 抽取 Regex("…") / Regex("""…""") 的字符串字面量（跳过方法名后缀等干扰） */
        fun literals(src: String): List<Pair<Int, String>> {
            val out = ArrayList<Pair<Int, String>>()
            var i = 0
            while (i < src.length) {
                val at = src.indexOf("Regex", i)
                if (at < 0) break
                val prev = if (at > 0) src[at - 1] else ' '
                if (prev.isLetterOrDigit() || prev == '_' || prev == '.') {
                    i = at + 5
                    continue
                }
                var j = at + 5
                while (j < src.length && src[j].isWhitespace()) j++
                if (j >= src.length || src[j] != '(') {
                    i = at + 5
                    continue
                }
                j++
                while (j < src.length && src[j].isWhitespace()) j++
                if (j >= src.length || src[j] != '"') {
                    i = at + 5
                    continue
                }
                val triple = j + 2 < src.length && src[j + 1] == '"' && src[j + 2] == '"'
                if (triple) {
                    val end = src.indexOf("\"\"\"", j + 3)
                    if (end < 0) {
                        i = at + 5
                        continue
                    }
                    out.add(at to src.substring(j + 3, end))
                    i = end + 3
                } else {
                    val sb = StringBuilder()
                    var k = j + 1
                    var closed = false
                    while (k < src.length) {
                        val c = src[k]
                        if (c == '\\' && k + 1 < src.length) {
                            sb.append(c).append(src[k + 1])
                            k += 2
                            continue
                        }
                        if (c == '"') {
                            closed = true
                            break
                        }
                        sb.append(c)
                        k++
                    }
                    if (!closed) {
                        i = at + 5
                        continue
                    }
                    out.add(at to unescape(sb.toString()))
                    i = k + 1
                }
            }
            return out
        }

        /** Kotlin 普通字符串转义还原（与编译器看到的运行时值一致） */
        fun unescape(raw: String): String {
            val sb = StringBuilder()
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c != '\\' || i + 1 >= raw.length) {
                    sb.append(c)
                    i++
                    continue
                }
                when (val n = raw[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    'b' -> { sb.append('\b'); i += 2 }
                    '\\', '"', '\'', '$' -> { sb.append(n); i += 2 }
                    'u' -> {
                        val hex = raw.substring(i + 2, minOf(i + 6, raw.length))
                        val code = hex.toIntOrNull(16)
                        if (code != null) {
                            sb.append(code.toChar())
                            i += 6
                        } else {
                            sb.append(c)
                            i++
                        }
                    }
                    else -> { sb.append(c).append(n); i += 2 }
                }
            }
            return sb.toString()
        }

        /** 单条模式的问题列表（只报花括号问题） */
        fun checkPattern(pattern: String): List<String> {
            val bad = ArrayList<String>()
            var i = 0
            var inClass = false
            while (i < pattern.length) {
                val c = pattern[i]
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (inClass) {
                    if (c == ']') {
                        inClass = false
                    } else if (c == '{' || c == '}') {
                        bad.add("字符类内花括号未转义（位置 $i：$c）")
                    }
                    i++
                    continue
                }
                when (c) {
                    '[' -> {
                        inClass = true
                        i++
                    }
                    '{' -> {
                        val len = quantifierLength(pattern, i)
                        if (len > 0) {
                            i += len
                        } else {
                            bad.add("未转义的 {（位置 $i）")
                            i++
                        }
                    }
                    '}' -> {
                        bad.add("未转义的 }（位置 $i）")
                        i++
                    }
                    else -> i++
                }
            }
            return bad
        }

        /** `{n}` / `{n,}` / `{n,m}` 的长度；不是合法量词返回 0 */
        private fun quantifierLength(p: String, start: Int): Int {
            var j = start + 1
            var digits = 0
            while (j < p.length && p[j].isDigit()) {
                j++
                digits++
            }
            if (digits == 0) return 0
            if (j < p.length && p[j] == ',') {
                j++
                while (j < p.length && p[j].isDigit()) j++
            }
            return if (j < p.length && p[j] == '}') j - start + 1 else 0
        }
    }
}

/** 命令行自检入口（Gradle 不执行）：`bash tools/kt-run.sh /tmp/lint com.ink.chat.util.RegexLintTestKt` */
fun main(args: Array<String>) {
    val root = if (args.isNotEmpty()) File(args[0]) else RegexLintTest.sourceRoot()
    val bad = RegexLintTest.scan(root)
    bad.forEach { println(it) }
    println("正则花括号体检：问题 " + bad.size + " 处（根目录 " + root.absolutePath + "）")
    if (bad.isNotEmpty()) kotlin.system.exitProcess(1)
}

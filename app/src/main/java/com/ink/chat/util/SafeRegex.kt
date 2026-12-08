package com.ink.chat.util

import android.util.Log

/**
 * 安全正则工厂（真机 ICU 兼容）。
 *
 * 背景：Android 的 java.util.regex 由 ICU 实现，且随版本收紧（Android 16/17 实测）：
 * 未转义的 `}` 在 OpenJDK 上被当作字面量，在真机上直接抛
 * `PatternSyntaxException: Syntax error in regexp pattern`。该异常若发生在 Compose
 * 组合/绘制期间会「闪退」（ink-chat v0.9.3 实测，见 /sdcard/Download/ink-crash-*.txt）。
 *
 * 约定（全仓强制）：
 * 1) 正则字面量里出现花括号时一律转义：`\{`、`\}`（字符类内也建议转义，ICU 更严格）；
 * 2) 任何 `Regex(...)` 都必须经由 [SafeRegex.of]：构造失败退化为「永不匹配」，
 *    宁可功能失效也不能崩界面；
 * 3) 空模式同样退化为永不匹配。
 */
object SafeRegex {

    private const val TAG = "SafeRegex"

    /** 永不匹配（`[^\s\S]` 对任何字符都为假；ICU 与 JVM 均合法） */
    private val NEVER_MATCH: Regex = Regex("[^\\s\\S]")

    fun of(pattern: String): Regex = of(pattern, emptySet())

    fun of(pattern: String, option: RegexOption): Regex = of(pattern, setOf(option))

    fun of(pattern: String, options: Set<RegexOption>): Regex {
        if (pattern.isBlank()) return NEVER_MATCH
        return try {
            if (options.isEmpty()) Regex(pattern) else Regex(pattern, options)
        } catch (t: Throwable) {
            Log.e(TAG, "非法正则（已退化为永不匹配）: $pattern", t)
            NEVER_MATCH
        }
    }

    /** 安全替换：模式非法时原样返回，绝不抛异常 */
    fun replaceAll(input: CharSequence, pattern: String, replacement: String): String = try {
        of(pattern).replace(input, replacement)
    } catch (t: Throwable) {
        input.toString()
    }

    /** 安全查找：模式非法时返回空列表 */
    fun findAll(input: CharSequence, pattern: String): List<MatchResult> = try {
        of(pattern).findAll(input).toList()
    } catch (t: Throwable) {
        emptyList()
    }

    /** 是否命中（模式非法时恒为 false） */
    fun contains(input: CharSequence, pattern: String): Boolean = try {
        of(pattern).containsMatchIn(input)
    } catch (t: Throwable) {
        false
    }
}

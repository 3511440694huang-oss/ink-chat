package com.ink.chat.ui.study

import com.ink.chat.domain.model.StudyCard
import com.ink.chat.domain.model.StudyOption
import com.ink.chat.domain.model.StudyWord
import com.ink.chat.util.SafeRegex

/**
 * 学习卡片解析器（M6.0）。
 *
 * 把模型输出解析成结构化题卡。支持三种来源：
 * 1. 协议格式（[com.ink.chat.domain.model.StudyMode] 的提示词要求的）：
 *    `【题目】…  A. …  【答案】B  【解析】…  【知识点】…  【难度】…`；
 * 2. 宽松格式：小节标题换成 `**题目**：` / `题目：` 同样能认；
 * 3. 无标题格式：一段文字里有 ≥2 个选项行 + 答案 / 解析小节，整段当一道题。
 *
 * 小节内容支持**多行**：`【解析】` 后面换行继续写的内容都归解析，不会被当成题干。
 *
 * 纯 Kotlin、无 Android 依赖，可直接单测。
 */
object StudyCardParser {

    /** 解析结果片段：普通 Markdown 文本 或 一张题卡 */
    sealed interface Segment {
        data class Prose(val markdown: String) : Segment
        data class Card(val card: StudyCard) : Segment
    }

    private enum class Kind { STEM, ANSWER, EXPLAIN, TAGS, DIFF, PASSAGE, VOCAB }

    /** 小节标题：`【题目】` / `**题目**：` / `题目：` 三种写法 */
    private val MARKER = SafeRegex.of(
        "^\\s*(?:【\\s*([^】]{1,10})\\s*】" +
            "|\\*\\*\\s*([^*]{1,10}?)\\s*\\*\\*\\s*[:：]?" +
            "|([\\u4e00-\\u9fa5A-Za-z]{1,6})\\s*[:：])\\s*(.*)$"
    )

    /** 选项行：`A. …` / `A、…` / `A．…` / `A) …` / `A：…` / `(A) …` */
    private val OPTION = SafeRegex.of("^\\s*(?:[（(]?\\s*([A-Ha-h])\\s*[)）]?\\s*[.、．:：)）]\\s*)(.+)$")

    /** 行内选项标号：`A.` / `B、` / `C) ` / `D．`（前面只能是行首或空白 / 逗号） */
    private val INLINE_OPTION = SafeRegex.of("""(?:^|[\s，,;；])([A-H])[.、．)）]\s*""")

    /** 标签分隔符 */
    private val TAG_SPLIT = SafeRegex.of("[·•|｜、,，/／;；]+")

    private fun markerWord(m: MatchResult): String =
        m.groupValues[1].ifBlank { m.groupValues[2].ifBlank { m.groupValues[3] } }

    private fun kindOf(raw: String): Kind? {
        val t = raw.trim().trim('*', '【', '】', ':', '：', ' ')
        return when {
            t.isEmpty() -> null
            t.startsWith("题目") || t.startsWith("题干") || t.startsWith("问题") ||
                t.startsWith("Question") || t.equals("Q", true) -> Kind.STEM
            t.startsWith("答案") || t.startsWith("正确选项") || t.startsWith("Answer") -> Kind.ANSWER
            t.startsWith("解析") || t.startsWith("详解") || t.startsWith("分析") ||
                t.startsWith("点拨") || t.startsWith("思路") -> Kind.EXPLAIN
            t.startsWith("知识点") || t.startsWith("考点") || t.startsWith("标签") ||
                t.startsWith("分类") || t.startsWith("Topics") -> Kind.TAGS
            t.startsWith("难度") || t.startsWith("Level") -> Kind.DIFF
            t.startsWith("原文") || t.startsWith("阅读材料") || t.startsWith("文章") ||
                t.startsWith("Passage") -> Kind.PASSAGE
            t.startsWith("词汇") || t.startsWith("生词") || t.startsWith("重点词") ||
                t.startsWith("Vocabulary") -> Kind.VOCAB
            else -> null
        }
    }

    /**
     * 把一条消息切成「散文 / 题卡」片段序列。
     * 没有识别出任何题卡时返回单个 Prose 片段（原样交给 Markdown 渲染）。
     */
    fun segments(text: String): List<Segment> {
        if (text.isBlank()) return emptyList()
        return try {
            segmentsUnsafe(text)
        } catch (t: Throwable) {
            // 解析异常一律退化为普通 Markdown：宁可没有题卡，也不能吞掉正文 / 崩界面
            listOf(Segment.Prose(text))
        }
    }

    private fun segmentsUnsafe(text: String): List<Segment> {
        val lines = text.split('\n')

        // 预扫描：材料里是否有「题目」小节。
        // 有 → 【原文】【词汇】可以开启一张题卡（英语精读形态）；
        // 没有 → 只有「≥2 个选项行 + 答案/解析小节」才整段当作一道题。
        val hasStemMarker0 = lines.any { line ->
            MARKER.find(line)?.let { kindOf(markerWord(it)) } == Kind.STEM
        }
        val optionLines = lines.count { OPTION.matches(it.trim()) }
        val hasAnswerish = lines.any { line ->
            MARKER.find(line)?.let { kindOf(markerWord(it)) } in listOf(Kind.ANSWER, Kind.EXPLAIN)
        }
        val synthesize = !hasStemMarker0 && optionLines >= 2 && hasAnswerish
        val hasStemMarker = hasStemMarker0 || synthesize
        // 合成一个「题目」小节放在最前，后续按协议路径统一处理
        val workLines = if (synthesize) listOf("【题目】") + lines else lines

        val out = mutableListOf<Segment>()
        val prose = StringBuilder()
        var card: CardBuilder? = null
        // 同一篇材料下的后续小题：把原文 / 生词带下去（渲染时默认折叠）
        var carryPassage: String? = null
        var carryVocab: String? = null
        /** 多行小节：标记行内容为空时，后续行归入该小节 */
        var section: Kind? = null

        fun flushProse() {
            val s = prose.toString().trim('\n')
            if (s.isNotBlank()) out += Segment.Prose(s)
            prose.setLength(0)
        }

        fun flushCard() {
            card?.let { b ->
                val built = b.build()
                if (built != null) {
                    if (!built.passage.isNullOrBlank()) {
                        carryPassage = built.passage
                        carryVocab = b.vocab
                    }
                    out += Segment.Card(built)
                } else {
                    // 解析不出题干：原样退回正文，绝不吞字
                    val raw = b.rawText()
                    if (raw.isNotBlank()) out += Segment.Prose(raw)
                }
            }
            card = null
            section = null
        }

        workLines.forEach { raw ->
            val line = raw.trimEnd()
            val m = MARKER.find(line)
            val kind = m?.let { kindOf(markerWord(it)) }
            val rest = m?.groupValues?.get(4)?.trim().orEmpty()

            when {
                kind == null -> {
                    when {
                        section == Kind.PASSAGE -> card!!.appendPassage(line)
                        section == Kind.VOCAB -> card!!.appendVocab(line)
                        section == Kind.EXPLAIN -> card!!.appendExplanation(line)
                        card != null -> card!!.body += line
                        else -> prose.append(line).append('\n')
                    }
                }
                kind == Kind.STEM -> {
                    if (card != null && card!!.body.isEmpty()) {
                        // 前面已有【原文】【词汇】材料：沿用同一张卡
                        if (rest.isNotEmpty()) card!!.body += rest
                    } else {
                        flushCard()
                        flushProse()
                        card = CardBuilder().also { b ->
                            if (rest.isNotEmpty()) b.body += rest
                            // 多小题共用一篇材料：原文 / 生词下沉，标记为后续小题（折叠显示）
                            if (carryPassage != null) {
                                b.passage = carryPassage
                                b.vocab = carryVocab
                                b.followUp = true
                            }
                        }
                    }
                    section = if (rest.isEmpty()) Kind.STEM else null
                }
                kind == Kind.PASSAGE || kind == Kind.VOCAB -> {
                    if (card == null) {
                        if (hasStemMarker) {
                            card = CardBuilder()
                        } else {
                            // 纯材料、没有题目：按普通正文处理
                            prose.append(line).append('\n')
                            return@forEach
                        }
                    }
                    if (rest.isNotEmpty()) {
                        if (kind == Kind.PASSAGE) card!!.passage = rest else card!!.vocab = rest
                    }
                    // 材料小节允许多行：后续非标记行继续归入本节
                    section = kind
                }
                else -> {
                    if (card == null) {
                        // 答案 / 解析先出现（没有题干）：不进卡片，交回正文
                        prose.append(line).append('\n')
                    } else {
                        when (kind) {
                            Kind.ANSWER -> card!!.answer = rest.ifEmpty { card!!.answer }
                            Kind.EXPLAIN -> {
                                if (rest.isNotEmpty()) card!!.explanation = rest
                            }
                            Kind.TAGS -> card!!.tags = rest.ifEmpty { card!!.tags }
                            Kind.DIFF -> card!!.difficulty = rest.ifEmpty { card!!.difficulty }
                            else -> Unit
                        }
                        // 解析经常多行：后续非标记行继续归入解析
                        section = if (kind == Kind.EXPLAIN) Kind.EXPLAIN else null
                    }
                }
            }
        }
        flushCard()
        flushProse()
        return out.ifEmpty { listOf(Segment.Prose(text)) }
    }

    /** 只要题卡（没有时返回空） */
    fun cards(text: String): List<StudyCard> =
        segments(text).filterIsInstance<Segment.Card>().map { it.card }

    /** 解析整段文本中的第一张题卡 */
    fun firstCard(text: String): StudyCard? = cards(text).firstOrNull()

    // —— 卡片构建 ——

    private class CardBuilder {
        val body = mutableListOf<String>()
        var answer: String? = null
        var explanation: String? = null
        var tags: String? = null
        var difficulty: String? = null
        var passage: String? = null
        var vocab: String? = null
        var followUp: Boolean = false

        fun appendPassage(line: String) {
            passage = listOfNotNull(passage, line).joinToString("\n").trim()
        }

        fun appendVocab(line: String) {
            vocab = listOfNotNull(vocab, line).joinToString("\n")
        }

        fun appendExplanation(line: String) {
            explanation = listOfNotNull(explanation, line).joinToString("\n").trim()
        }

        /** 解析失败时把原始内容拼回去（保证不丢字） */
        fun rawText(): String = buildString {
            body.forEach { append(it).append('\n') }
            passage?.let { append("原文：").append(it).append('\n') }
            vocab?.let { append("词汇：").append(it).append('\n') }
            answer?.let { append("答案：").append(it).append('\n') }
            explanation?.let { append("解析：").append(it).append('\n') }
        }.trim()

        fun build(): StudyCard? {
            val stemLines = mutableListOf<String>()
            val options = mutableListOf<StudyOption>()
            var started = false
            // AI 常把选项写在同一行（「A. … B. … C. …」）：先按标号拆成多行，再逐行识别
            body.flatMap { splitInlineOptions(it) }.forEach { line ->
                val om = OPTION.find(line)
                val text = om?.groupValues?.get(2)?.trim()
                if (om != null && !text.isNullOrEmpty()) {
                    // 选项行（第一个出现后进入「选项区」，之后的非选项行不再并入题干）
                    options += StudyOption(om.groupValues[1].uppercase(), text)
                    started = true
                } else if (!started) {
                    stemLines += line
                }
            }
            val stem = stemLines.joinToString("\n").trim()
            if (stem.isEmpty() && options.isEmpty()) return null

            val tagList = tags?.split(TAG_SPLIT)?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
            val words = vocab?.let { v -> v.split('\n').mapNotNull { parseWord(it) } }
                ?: parseWordsFrom(body).takeIf { it.isNotEmpty() }

            val card = StudyCard(
                stem = stem.ifEmpty { options.joinToString("\n") { "${it.label}. ${it.text}" } },
                passage = passage?.trim()?.takeIf { it.isNotEmpty() },
                options = options,
                answer = normalizeAnswer(answer),
                explanation = explanation?.trim()?.takeIf { it.isNotEmpty() },
                tags = tagList,
                difficulty = difficulty?.trim()?.takeIf { it.isNotEmpty() },
                vocab = words.orEmpty(),
                followUp = followUp,
            )
            return card.copy(subject = StudyClassifier.classify(card))
        }

        /** 把「A. … B. … C. …」一行拆成多行；不足两个标号时原样返回 */
        private fun splitInlineOptions(line: String): List<String> {
            val marks = INLINE_OPTION.findAll(line).toList()
            if (marks.size < 2) return listOf(line)
            val out = mutableListOf<String>()
            val head = line.substring(0, marks.first().range.first).trim()
            if (head.isNotEmpty()) out += head
            marks.forEachIndexed { i, m ->
                val end = if (i + 1 < marks.size) marks[i + 1].range.first else line.length
                val piece = line.substring(m.range.first, end).trim()
                if (piece.isNotEmpty()) out += piece
            }
            return out
        }

        /** 生词行：「word 词性 释义」。首词必须是拉丁字母，避免把中文题干当生词 */
        private fun parseWord(line: String): StudyWord? {
            val t = line.trim().trim('-', '·', '•', ' ').removePrefix("【").removeSuffix("】")
            if (t.isEmpty()) return null
            val parts = t.split(SafeRegex.of("\\s+"), limit = 2)
            if (parts.size < 2) return null
            val word = parts[0].trim()
            if (word.isEmpty() || word.length > 24) return null
            val latin = word.all { it in 'a'..'z' || it in 'A'..'Z' || it == '-' || it == '\'' }
            if (!latin) return null
            return StudyWord(word, parts[1].trim())
        }

        private fun parseWordsFrom(lines: List<String>): List<StudyWord> =
            lines.mapNotNull { parseWord(it) }.take(8)
    }

    /**
     * 答案归一化：只留大写选项字母（多选保持顺序、去重）。
     * 「B」「(B)」「选 B」「B、C」→ "B" / "BC"；不是选项字母（如「4.5」）原样保留。
     */
    fun normalizeAnswer(raw: String?): String? {
        if (raw == null) return null
        val t = raw.trim()
        if (t.isEmpty()) return null
        val letters = t.uppercase().filter { it in 'A'..'H' }.toList().distinct()
        // 答案里常见「因为 A 所以 B」之类的长句：只在答案形式足够短时才当选项
        return if (letters.isNotEmpty() && t.length <= 12) letters.joinToString("") else t
    }
}

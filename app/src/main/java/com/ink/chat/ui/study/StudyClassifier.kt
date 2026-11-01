package com.ink.chat.ui.study

import com.ink.chat.domain.model.StudyCard

/**
 * 学科 / 知识点自动分类（M6.0）。
 *
 * 两层策略：
 * 1. 优先用模型给的【知识点】标签（[StudyCard.tags]）；
 * 2. 没有标签时，用语料关键词做本地兜底推断，保证每道错题都有「学科」可用于筛选。
 *
 * 纯规则实现，不耗 token、离线可用。
 */
object StudyClassifier {

    private val SUBJECT_KEYWORDS: List<Pair<String, List<String>>> = listOf(
        "数学" to listOf(
            "函数", "导数", "微分", "积分", "极限", "数列", "三角", "向量", "不等式", "方程",
            "概率", "统计", "排列", "组合", "复数", "矩阵", "解析几何", "立体几何", "圆锥", "椭圆",
            "抛物线", "双曲线", "对数", "指数", "集合", "充要条件", "二项式",
        ),
        "物理" to listOf(
            "速度", "加速度", "牛顿", "受力", "动量", "能量", "功", "功率", "电场", "磁场",
            "电流", "电阻", "电路", "感应", "洛伦兹", "安培", "浮力", "压强", "波长", "频率",
            "折射", "反射", "质点", "位移", "向心",
        ),
        "化学" to listOf(
            "化学式", "反应", "摩尔", "元素", "离子", "溶液", "氧化", "还原", "酸", "碱", "盐",
            "有机物", "烃", "酯", "苯", "化学键", "电解", "平衡常数", "配平", "催化剂",
        ),
        "英语" to listOf(
            "阅读理解", "完形填空", "语法填空", "词汇", "单词", "从句", "时态", "被动语态",
            "定语从句", "非谓语", "passage", "reading", "meaning of the word", "paragraph",
        ),
        "生物" to listOf(
            "细胞", "基因", "蛋白", "光合", "呼吸作用", "遗传", "染色体", "酶", "免疫", "种群",
            "生态系统", "减数分裂", "转录", "翻译",
        ),
        "语文" to listOf(
            "文言文", "古诗", "修辞", "记叙文", "议论文", "说明文", "病句", "成语", "拼音",
            "字形", "字音", "默写",
        ),
        "历史" to listOf("朝代", "革命", "变法", "战争", "条约", "改革", "世纪"),
        "地理" to listOf("气候", "地形", "洋流", "季风", "经纬", "板块", "人口迁移"),
        "政治" to listOf("市场经济", "宏观调控", "法治", "价值观", "唯物"),
    )

    /** 从题卡推断学科：先看标签，再看题干 + 选项文本 */
    fun classify(card: StudyCard): String {
        val tagHit = classifyByText(card.tags.joinToString(" "))
        if (tagHit != "综合") return tagHit
        val body = buildString {
            append(card.stem)
            card.options.forEach { append(' ').append(it.text) }
            card.passage?.let { append(' ').append(it.take(120)) }
        }
        return classifyByText(body)
    }

    /** 纯文本 → 学科（命中最多关键词者胜；全不命中返回「综合」） */
    fun classifyByText(text: String): String {
        if (text.isBlank()) return "综合"
        val lower = text.lowercase()
        var best = "综合"
        var bestScore = 0
        SUBJECT_KEYWORDS.forEach { (subject, words) ->
            var score = 0
            words.forEach { w -> if (lower.contains(w.lowercase())) score++ }
            if (score > bestScore) {
                bestScore = score
                best = subject
            }
        }
        // 英文占比高的材料默认按英语处理（阅读理解场景）
        if (best == "综合") {
            val asciiLetters = text.count { it in 'a'..'z' || it in 'A'..'Z' }
            if (asciiLetters > text.length * 0.5 && asciiLetters > 40) best = "英语"
        }
        return best
    }

    /** 从题干里补充知识点标签（模型没给标签时用） */
    fun inferTags(text: String, limit: Int = 3): List<String> {
        if (text.isBlank()) return emptyList()
        val hits = mutableListOf<String>()
        SUBJECT_KEYWORDS.forEach { (_, words) ->
            words.forEach { w -> if (text.contains(w) && hits.size < limit) hits += w }
        }
        return hits.distinct()
    }
}

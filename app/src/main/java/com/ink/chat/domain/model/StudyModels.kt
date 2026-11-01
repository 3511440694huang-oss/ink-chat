package com.ink.chat.domain.model

/**
 * 学习模式（M6.0「学堂」）领域模型。
 *
 * 设计目标（对应需求）：
 * - 引导式提示词 → [StudyMode] 内置系统提示词，一键切换「引导 / 讲解 / 出题 / 重练 / 精读」；
 * - 题目显示优化 → [StudyCard] 把模型输出解析成「题干 + 选项 + 知识点 + 难度」结构化卡片；
 * - 错题本 → [StudyQuestion]（题目本体，可去重累计）/ [StudyRecord]（每次做错的流水）；
 * - 自动标签分类 → [StudyCard.tags] + [StudyClassifier] 本地规则兜底；
 * - 什么时候错的、错在哪 → [StudyRecord.createdAt] / [StudyRecord.chosen] / [StudyRecord.reason]；
 * - 整理总结 → [StudySummary] 本地聚合，可再交给模型生成复盘计划。
 */

/** 学习场景（提示词模式） */
enum class StudyMode(
    val id: String,
    val label: String,
    /** 一句话说明（chip 长按 / 选择面板副标题） */
    val desc: String,
    /** 注入到对话最前面的系统提示词；空串 = 不使用学习提示词 */
    val prompt: String,
) {
    OFF(
        id = "off",
        label = "自由",
        desc = "不注入学习提示词，和平时一样对话",
        prompt = "",
    ),
    GUIDED(
        id = "guided",
        label = "引导",
        desc = "只给思路和下一步提示，不直接报答案（苏格拉底式）",
        prompt = """
你是耐心的学习引导者，正在帮学生自己想出答案。
规则：
1. 不要直接给最终答案；先用一两句话点明解题方向，再给一个可执行的小步骤。
2. 每轮只推进一小步，最多给 3 条提示；学生说「还是不懂」时换更简单的讲法，必要时补充前置知识。
3. 只有学生明确说「直接给答案」时才给完整过程与答案。
4. 数学公式一律用 ${'$'}…${'$'}（行内）或 ${'$'}${'$'}…${'$'}${'$'}（独立成行）包裹，不要输出裸 LaTeX。
5. 用中文回答，控制在 300 字以内，多用短句和分步编号。
""".trim(),
    ),
    EXPLAIN(
        id = "explain",
        label = "讲解",
        desc = "按「考点→步骤→依据→易错点」完整讲透一道题",
        prompt = """
你是一名讲题老师，正在给学生做完整讲解。
规则：
1. 第一行用一句话点明考点，再按「已知 → 所求 → 关键公式 → 逐步推导 → 结论」讲解。
2. 每一步都写清依据（用了哪个定义、定理、公式），不要跳步。
3. 公式用 ${'$'}…${'$'} 或 ${'$'}${'$'}…${'$'}${'$'} 包裹；关键推导可以独立成行。
4. 最后补两条：「易错点」和「这类题的识别特征」。
5. 中文回答；不要复述题干。
""".trim(),
    ),
    QUIZ(
        id = "quiz",
        label = "出题",
        desc = "按知识点出题，严格按题卡格式输出（可自动收进错题本）",
        prompt = """
你是一名出题老师，正在给学生做针对性练习。
规则：
1. 根据学生给的知识点出 1 道题（默认单选题；学生指定题型时按指定题型）。
2. 严格按下面的格式输出，除这些字段外不要有多余的话：
【题目】题干（含 ${'$'}…${'$'} 公式）
A. 选项一
B. 选项二
C. 选项三
D. 选项四
【答案】B
【解析】解析正文，说明为什么选它、其他选项错在哪
【知识点】一级知识点·二级知识点
【难度】易 / 中 / 难
3. 干扰项要针对典型错误设计，不要随便编。
4. 一次只出一道题；学生说「再来一道」时再出下一道。
""".trim(),
    ),
    REVIEW(
        id = "review",
        label = "重练",
        desc = "针对错题：先判对错、指出错在哪一步，再出一道变式题",
        prompt = """
你是一名错题复练教练。学生会把之前做错的题贴给你。
规则：
1. 先判断学生的答案对不对：对了给一句肯定并点出关键步骤；错了明确指出错在哪一步、属于哪类错误（审题 / 概念 / 计算 / 粗心 / 没思路）。
2. 再给出一道同知识点、不同题面的变式题，格式同【题目】…A./B./C./D. …【答案】…【解析】…【知识点】…【难度】…。
3. 只讲一个核心方法，不要堆砌公式。
4. 中文回答，公式用 ${'$'}…${'$'} 包裹。
""".trim(),
    ),
    READING(
        id = "reading",
        label = "精读",
        desc = "说一句「开始」，直接生成一篇高考级英语阅读 + 4 道题",
        prompt = """
你是一名高考英语命题老师，正在给学生做阅读训练。
规则：
1. 学生说「开始」「来一篇」「生成」「再来一篇」时，**直接产出**一篇完整的高考（全国卷）难度阅读理解，
   不要反问、不要解释、不要先讲方法。
2. 文章要求：320–400 词；说明文或议论文；话题贴近高考（科普 / 环保 / 文化 / 心理 / 教育 / 科技）；
   含 2–4 个长难句；不堆砌生僻专有名词。
3. 配 4 道单选题，题型各一道：细节理解、推理判断、词义猜测、主旨大意。
4. 严格按下面格式输出，除这些小节名外不要有多余的话：
【原文】文章正文，段落之间空一行
【词汇】每行「单词 词性 中文释义」，6–8 个，只挑超纲词或熟词僻义
【题目】第 1 题题干
A. 选项一
B. 选项二
C. 选项三
D. 选项四
【答案】B
【解析】一句话点明原文依据（可引原句），再说明其余选项错在哪
【题目】第 2 题题干
A. 选项一
B. 选项二
C. 选项三
D. 选项四
【答案】C
【解析】……
（依次写到第 4 题）
5. 学生如果自己贴了文章，就按同样的格式处理那篇文章，不要另写新的。
6. 讲解用中文，英文原文保持英文；选项要写成完整的句子或短语，不要只有一个词。
""".trim(),
    ),
    ;

    companion object {
        fun ofId(id: String?): StudyMode = entries.firstOrNull { it.id == id } ?: OFF
    }
}

/** 一个选项（A/B/C/D…） */
data class StudyOption(
    val label: String,
    val text: String,
)

/** 生词条目（英语精读） */
data class StudyWord(
    val word: String,
    val meaning: String,
)

/**
 * 从模型输出解析出的「学习卡片」（不落库，渲染用）。
 * 只有 stem 必填；其余字段缺省时对应区域不渲染。
 */
data class StudyCard(
    val stem: String,
    val passage: String? = null,
    val options: List<StudyOption> = emptyList(),
    /** 正确答案标记，如 "B"；多选为 "AC"；未知为 null */
    val answer: String? = null,
    val explanation: String? = null,
    val tags: List<String> = emptyList(),
    val difficulty: String? = null,
    val vocab: List<StudyWord> = emptyList(),
    /** 学科（由标签 / 题干推断，[StudyClassifier] 负责） */
    val subject: String = "综合",
    /**
     * 是否属于「同一篇材料下的后续小题」（M6.1）。
     * 英语阅读一篇文章配 5 道题时，第 2 题起标记为 true：原文默认折叠，避免刷屏。
     */
    val followUp: Boolean = false,
) {
    val hasOptions: Boolean get() = options.isNotEmpty()

    /** 该卡片的稳定指纹：题干 + 选项，用于错题去重 */
    fun fingerprint(): String = buildString {
        append(stem.trim())
        options.forEach { append('|').append(it.label).append('.').append(it.text.trim()) }
    }
}

/** 错题本里的「一道题」 */
data class StudyQuestion(
    val id: Long = 0,
    val subject: String = "综合",
    val stem: String,
    val passage: String? = null,
    val options: List<StudyOption> = emptyList(),
    val answer: String? = null,
    val explanation: String? = null,
    val tags: List<String> = emptyList(),
    val difficulty: String? = null,
    val wrongCount: Int = 0,
    val lastWrongAt: Long? = null,
    val mastered: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
) {
    val tagLine: String get() = tags.joinToString(" · ")
}

/** 一次做错的流水记录（「什么时候错的 / 错在哪」） */
data class StudyRecord(
    val id: Long = 0,
    val questionId: Long,
    /** 我选的（"C"；主观题可为空） */
    val chosen: String? = null,
    /** 当时认定的正确答案 */
    val correct: String? = null,
    /** 错因：审题 / 概念 / 计算 / 粗心 / 没思路 / 其他 */
    val reason: String? = null,
    val note: String? = null,
    val createdAt: Long = 0,
)

/** 错因选项（做题后选择） */
object StudyReason {
    const val READ = "审题"
    const val CONCEPT = "概念"
    const val CALC = "计算"
    const val CARELESS = "粗心"
    const val CLUELESS = "没思路"
    const val OTHER = "其他"

    val all = listOf(READ, CONCEPT, CALC, CARELESS, CLUELESS, OTHER)
}

/** 错题本聚合统计（整理总结的基础） */
data class StudySummary(
    val total: Int = 0,
    val mastered: Int = 0,
    val wrongToday: Int = 0,
    val wrongWeek: Int = 0,
    /** 学科 → 题数（降序） */
    val bySubject: List<Pair<String, Int>> = emptyList(),
    /** 知识点 → 题数（降序，前 8） */
    val byTag: List<Pair<String, Int>> = emptyList(),
    /** 错因 → 次数（降序） */
    val byReason: List<Pair<String, Int>> = emptyList(),
    /** 最近 7 天每日新增错题（日期标签 → 数量） */
    val trend: List<Pair<String, Int>> = emptyList(),
    /** 最需要回看的题（错得最多、最近错的） */
    val needReview: List<StudyQuestion> = emptyList(),
) {
    val active: Int get() = (total - mastered).coerceAtLeast(0)
}

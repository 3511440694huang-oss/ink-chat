package com.ink.chat.ui.markdown

/**
 * TeX 命令符号总表（M6.0「渲染残缺归零」）。
 *
 * 背景：M5.5–M5.9 的符号表是按「遇到再补」的方式长出来的，漏掉了大量
 * DeepSeek 实际会用到的命令（\tag / \colon / \leqslant / \textbf / \mathbb …），
 * 未命中时旧实现会把命令原样吐回（`\tag`、`\alpha` 之类「漏网之鱼」）。
 *
 * 本表以 KaTeX 常用符号集为基准重建，覆盖：
 * 希腊字母（含变体）/ 二元运算符 / 关系符 / 箭头 / 逻辑与集合 / 杂项 / 大运算符 /
 * 函数名 / 定界符 / 空白 / 文本模式命令。
 *
 * 两套渲染器共用本表：
 * - 块级几何排版 [TexRender]（TexParser.SYMBOLS 即本表）；
 * - 行内 Unicode 近似 [TexUnicode]。
 *
 * 表项用「码点字形串」录入（`name=U+03B1`，多码点用 `+` 连接），
 * 便于一次成段维护，也避免源码里出现难以核对的隐式字符。
 */
internal object TexSymbols {

    /** 命令 → (显示文本, 是否数学斜体) */
    val map: Map<String, Pair<String, Boolean>> = LinkedHashMap<String, Pair<String, Boolean>>().apply {
        // —— 希腊字母：小写斜体 ——
        bulk(
            "alpha=U+03B1 beta=U+03B2 gamma=U+03B3 delta=U+03B4 epsilon=U+03F5 varepsilon=U+03B5 " +
                "zeta=U+03B6 eta=U+03B7 theta=U+03B8 vartheta=U+03D1 iota=U+03B9 kappa=U+03BA varkappa=U+03F0 " +
                "lambda=U+03BB mu=U+03BC nu=U+03BD xi=U+03BE omicron=U+03BF pi=U+03C0 varpi=U+03D6 " +
                "rho=U+03C1 varrho=U+03F1 sigma=U+03C3 varsigma=U+03C2 tau=U+03C4 upsilon=U+03C5 " +
                "phi=U+03D5 varphi=U+03C6 chi=U+03C7 psi=U+03C8 omega=U+03C9",
            italic = true,
        )
        // —— 希腊字母：大写直立 ——
        bulk(
            "Alpha=U+0391 Beta=U+0392 Gamma=U+0393 Delta=U+0394 Epsilon=U+0395 Zeta=U+0396 Eta=U+0397 " +
                "Theta=U+0398 Iota=U+0399 Kappa=U+039A Lambda=U+039B Mu=U+039C Nu=U+039D Xi=U+039E " +
                "Omicron=U+039F Pi=U+03A0 Rho=U+03A1 Sigma=U+03A3 Tau=U+03A4 Upsilon=U+03A5 Phi=U+03A6 " +
                "Chi=U+03A7 Psi=U+03A8 Omega=U+03A9",
        )
        // —— 二元运算符 ——
        bulk(
            "pm=U+00B1 mp=U+2213 times=U+00D7 div=U+00F7 cdot=U+22C5 ast=U+2217 star=U+22C6 " +
                "circ=U+2218 bullet=U+2022 oplus=U+2295 ominus=U+2296 otimes=U+2297 oslash=U+2298 " +
                "odot=U+2299 bigcirc=U+25EF odotb=U+2299 " +
                "wedge=U+2227 vee=U+2228 land=U+2227 lor=U+2228 cap=U+2229 cup=U+222A " +
                "setminus=U+2216 smallsetminus=U+2216 sqcap=U+2293 sqcup=U+2294 uplus=U+228E " +
                "triangleleft=U+25C3 triangleright=U+25B9 lhd=U+22B2 rhd=U+22B3 unlhd=U+22B4 unrhd=U+22B5 " +
                "amalg=U+2A3F wr=U+2240 dagger=U+2020 ddagger=U+2021 dag=U+2020 ddag=U+2021 " +
                "boxplus=U+229E boxminus=U+229F boxtimes=U+22A0 boxdot=U+22A1 dotplus=U+2214 " +
                "divideontimes=U+22C7 ltimes=U+22C9 rtimes=U+22CA leftthreetimes=U+22CB rightthreetimes=U+22CC " +
                "curlywedge=U+22CF curlyvee=U+22CE doublecap=U+22D2 doublecup=U+22D3 " +
                "intercal=U+22BA circledast=U+229B circledcirc=U+229A circleddash=U+229D " +
                "ltimes=U+22C9 centerdot=U+00B7",
        )
        // —— 关系符 ——
        bulk(
            "le=U+2264 leq=U+2264 leqslant=U+2A7D ge=U+2265 geq=U+2265 geqslant=U+2A7E " +
                "leqq=U+2266 geqq=U+2267 lneq=U+2A87 gneq=U+2A88 lneqq=U+2268 gneqq=U+2269 " +
                "lt=U+003C gt=U+003E nless=U+226E ngtr=U+226F nleq=U+2270 ngeq=U+2271 " +
                "nleqslant=U+2A7D+U+0338 ngeqslant=U+2A7E+U+0338 " +
                "ne=U+2260 neq=U+2260 approx=U+2248 approxeq=U+224A equiv=U+2261 sim=U+223C " +
                "simeq=U+2243 cong=U+2245 propto=U+221D ll=U+226A gg=U+226B " +
                "doteq=U+2250 fallingdotseq=U+2252 risingdotseq=U+2253 asymp=U+224D " +
                "prec=U+227A succ=U+227B preceq=U+2AAF succeq=U+2AB0 precsim=U+227E succsim=U+227F " +
                "preccurlyeq=U+227C succcurlyeq=U+227D curlyeqprec=U+22DE curlyeqsucc=U+22DF " +
                "nprec=U+2280 nsucc=U+2281 nsim=U+2241 ncong=U+2247 napprox=U+2249 nequiv=U+2262 " +
                "in=U+2208 notin=U+2209 ni=U+220B owns=U+220B " +
                "subset=U+2282 supset=U+2283 subseteq=U+2286 supseteq=U+2287 " +
                "subsetneq=U+228A supsetneq=U+228B subsetneqq=U+2ACB supsetneqq=U+2ACC " +
                "nsubseteq=U+2288 nsupseteq=U+2289 nsubset=U+2284 nsupset=U+2285 " +
                "parallel=U+2225 nparallel=U+2226 perp=U+22A5 mid=U+2223 nmid=U+2224 " +
                "vdash=U+22A2 dashv=U+22A3 models=U+22A8 vDash=U+22A8 Vdash=U+22A9 nvdash=U+22AC " +
                "smile=U+2323 frown=U+2322 bowtie=U+22C8 Join=U+22C8 " +
                "coloneqq=U+2254 eqqcolon=U+2255 coloneq=U+2254 eqcolon=U+2255 " +
                "triangleq=U+225C bumpeq=U+224E Bumpeq=U+224F circeq=U+2257 doteqdot=U+2251 eqcirc=U+2256 " +
                "llcorner=U+231E lrcorner=U+231F ulcorner=U+231C urcorner=U+231D " +
                "npreceq=U+22E0 nsucceq=U+22E1 " +
                "gtrless=U+2277 lessgtr=U+2276 gtreqless=U+22DB lesseqgtr=U+22DA " +
                "gtreqqless=U+2A8C lesseqqgtr=U+2A8B varpropto=U+221D " +
                "precneqq=U+2AB5 succneqq=U+2AB6 colonsim=U+003A simcolon=U+003A vcentcolon=U+003A",
        )
        // —— 箭头 ——
        bulk(
            "to=U+2192 rightarrow=U+2192 leftarrow=U+2190 gets=U+2190 leftrightarrow=U+2194 " +
                "Leftarrow=U+21D0 Rightarrow=U+21D2 Leftrightarrow=U+21D4 " +
                "iff=U+27FA implies=U+27F9 impliedby=U+27F8 " +
                "Longleftarrow=U+27F8 Longrightarrow=U+27F9 Longleftrightarrow=U+27FA " +
                "longleftarrow=U+27F5 longrightarrow=U+27F6 longleftrightarrow=U+27F7 " +
                "mapsto=U+21A6 longmapsto=U+27FC " +
                "uparrow=U+2191 downarrow=U+2193 updownarrow=U+2195 " +
                "Uparrow=U+21D1 Downarrow=U+21D3 Updownarrow=U+21D5 " +
                "nearrow=U+2197 searrow=U+2198 swarrow=U+2199 nwarrow=U+2196 " +
                "hookleftarrow=U+21A9 hookrightarrow=U+21AA " +
                "rightharpoonup=U+21C0 rightharpoondown=U+21C1 leftharpoonup=U+21BC leftharpoondown=U+21BD " +
                "rightleftharpoons=U+21CC leftrightharpoons=U+21CB " +
                "leftrightarrows=U+21C6 rightleftarrows=U+21C4 upuparrows=U+21C8 downdownarrows=U+21CA " +
                "twoheadrightarrow=U+21A0 twoheadleftarrow=U+219E " +
                "rightsquigarrow=U+21DD leadsto=U+21DD dashrightarrow=U+21E2 dashleftarrow=U+21E0 " +
                "nleftarrow=U+219A nrightarrow=U+219B nLeftarrow=U+21CD nRightarrow=U+21CF " +
                "nleftrightarrow=U+2194+U+0338 nLeftrightarrow=U+21CE " +
                "curvearrowleft=U+21B6 curvearrowright=U+21B7 circlearrowleft=U+21BA circlearrowright=U+21BB " +
                "longrightarrow=U+27F6 longleftarrow2=U+27F5",
        )
        // —— 逻辑 / 集合 / 杂项 ——
        bulk(
            "forall=U+2200 exists=U+2203 nexists=U+2204 neg=U+00AC lnot=U+00AC " +
                "top=U+22A4 bot=U+22A5 emptyset=U+2205 varnothing=U+2205 infty=U+221E " +
                "aleph=U+2135 beth=U+2136 gimel=U+2137 daleth=U+2138 " +
                "therefore=U+2234 because=U+2235 complement=U+2201 mho=U+2127 eth=U+00F0 " +
                "hbar=U+210F hslash=U+210F ell=U+2113 wp=U+2118 Re=U+211C Im=U+2111 " +
                "partial=U+2202 nabla=U+2207 " +
                "angle=U+2220 measuredangle=U+2221 sphericalangle=U+2222 " +
                "triangle=U+25B3 vartriangle=U+25B3 blacktriangle=U+25B2 blacktriangledown=U+25BC " +
                "square=U+25A1 blacksquare=U+25A0 lozenge=U+25CA blacklozenge=U+29EB " +
                "bigstar=U+2605 star2=U+2606 Box=U+25A1 Diamond=U+25C7 " +
                "checkmark=U+2713 maltese=U+2720 clubsuit=U+2663 diamondsuit=U+2666 " +
                "heartsuit=U+2665 spadesuit=U+2660 flat=U+266D natural=U+266E sharp=U+266F " +
                "club=U+2663 diamond=U+22C4 heart=U+2665 spade=U+2660 " +
                "degree=U+00B0 prime=U+2032 backprime=U+2035 surd=U+221A " +
                "vdots=U+22EE ddots=U+22F1 cdots=U+22EF ldots=U+2026 dots=U+2026 " +
                "dotsb=U+22EF dotsc=U+2026 dotsi=U+22EF dotsm=U+22EF dotso=U+2026 " +
                "imath=U+0131 jmath=U+0237 " +
                "copyright=U+00A9 pounds=U+00A3 yen=U+00A5 textregistered=U+00AE texttrademark=U+2122 " +
                "S=U+00A7 P=U+00B6 textsection=U+00A7 textparagraph=U+00B6 " +
                "colon=U+003A backslash=U+005C setminus2=U+2216 " +
                "textbackslash=U+005C textasciitilde=U+007E textasciicircum=U+005E " +
                "textbar=U+007C textless=U+003C textgreater=U+003E " +
                "textquotesingle=U+0027 textquotedbl=U+0022 textbullet=U+2022 " +
                "nobreakspace=U+00A0 space=U+0020 quad2=U+2003",
        )
        // —— 大运算符 ——
        bulk(
            "sum=U+2211 prod=U+220F coprod=U+2210 " +
                "int=U+222B iint=U+222C iiint=U+222D iiiint=U+2A0C oint=U+222E " +
                "oiint=U+222F oiiint=U+2230 intop=U+222B " +
                "bigcup=U+22C3 bigcap=U+22C2 bigvee=U+22C1 bigwedge=U+22C0 " +
                "bigoplus=U+2A01 bigotimes=U+2A02 bigodot=U+2A00 biguplus=U+2A04 bigsqcup=U+2A06 " +
                "bigsqcap=U+2A05",
        )
        // —— 函数名（直立）——
        bulk(
            "sin=sin cos=cos tan=tan cot=cot sec=sec csc=csc " +
                "arcsin=arcsin arccos=arccos arctan=arctan arccot=arccot " +
                "sinh=sinh cosh=cosh tanh=tanh coth=coth " +
                "log=log ln=ln lg=lg exp=exp det=det dim=dim gcd=gcd hom=hom ker=ker " +
                "arg=arg deg=deg mod=mod bmod=mod sgn=sgn Pr=Pr tr=tr diag=diag " +
                "lim=lim limsup=limsup liminf=liminf varlimsup=varlimsup varliminf=varliminf " +
                "injlim=injlim projlim=projlim varinjlim=varinjlim varprojlim=varprojlim",
        )
        // —— 定界符 ——
        bulk(
            "lbrace=U+007B rbrace=U+007D {=U+007B }=U+007D " +
                "langle=U+27E8 rangle=U+27E9 lvert=U+007C rvert=U+007C vert=U+007C Vert=U+2016 " +
                "lVert=U+2016 rVert=U+2016 lfloor=U+230A rfloor=U+230B lceil=U+2308 rceil=U+2309 " +
                "lgroup=U+27EE rgroup=U+27EF lBrack=U+27E6 rBrack=U+27E7 " +
                "lbrack=U+005B rbrack=U+005D " +
                "lparen=U+0028 rparen=U+0029 ulcorner2=U+231C",
        )
    }

    /** 允许随后带 ^ / _ 上下限的大运算符（块级按显示风格叠放） */
    val bigOps: Set<String> = setOf(
        "sum", "prod", "coprod", "int", "iint", "iiint", "iiiint", "oint", "oiint", "oiiint",
        "bigcup", "bigcap", "bigvee", "bigwedge", "bigoplus", "bigotimes", "bigodot",
        "biguplus", "bigsqcup", "bigsqcap", "lim", "limsup", "liminf", "max", "min",
        "sup", "inf", "det", "gcd", "Pr",
    )

    /** 文本模式命令：内容按原文字渲染（不做数学斜体） */
    val textCommands: Set<String> = setOf(
        "text", "textrm", "textnormal", "textup", "textmd", "textbf", "textit", "textsl",
        "textsf", "texttt", "emph", "mbox", "hbox", "textord", "operatorname",
        "mathrm", "mathsf", "mathtt", "mathnormal", "mathop", "mathrel", "mathbin",
        "mathord", "mathpunct", "mathopen", "mathclose", "mathinner",
        "cancel", "bcancel", "xcancel", "sout",
    )

    /** 字体样式命令（内容按对应 Unicode 数学字母映射） */
    val styleCommands: Set<String> = setOf(
        "mathbb", "Bbb", "mathcal", "mathscr", "mathfrak", "mathbf", "boldsymbol", "bm",
        "mathit", "mathsf2", "mathbfit", "mathbbm", "mathds", "mathscr2",
    )

    /** 直接丢弃（不产字形、不产空白）的命令 */
    val droppedCommands: Set<String> = setOf(
        "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle",
        "limits", "nolimits", "label", "nonumber", "notag", "tagstar",
        "hline", "vline", "toprule", "midrule", "bottomrule", "noalign",
        "begingroup", "endgroup", "allowbreak", "relax", "protect", "null",
        "lefteqn", "hfill", "vfill", "centering", "par", "nolimits2",
    )

    /** 旧式字体声明（\bf 等）：声明本身丢弃，不影响后续内容 */
    val oldStyleDeclarations: Set<String> = setOf(
        "bf", "rm", "it", "sf", "tt", "cal", "frak", "mit", "sl", "sc", "em",
    )

    /** 空白命令 → 宽度（单位 em） */
    val spacing: Map<String, Float> = mapOf(
        "," to 0.17f, ";" to 0.28f, ":" to 0.22f, ">" to 0.22f, " " to 0.33f,
        "quad" to 1.0f, "qquad" to 2.0f, "enspace" to 0.5f, "thinspace" to 0.17f,
        "medspace" to 0.22f, "thickspace" to 0.28f,
        "!" to -0.17f, "negthinspace" to -0.17f, "negmedspace" to -0.22f,
        "negthickspace" to -0.28f, "\\" to 0.0f, "newline" to 0.0f,
    )

    fun of(name: String): Pair<String, Boolean>? = map[name]

    fun charOf(name: String): String? = map[name]?.first

    /**
     * 字体样式命令的逐字映射。
     * 未覆盖字符（空格 / 标点 / 中文 / 希腊）原样返回，绝不丢内容。
     */
    fun styleChar(name: String, ch: Char, italic: Boolean): String {
        val base = STYLE_BASE[name] ?: return ch.toString()
        val (upperBase, lowerBase, digitBase) = base
        val cp = when {
            ch in 'A'..'Z' && upperBase > 0 -> upperBase + (ch - 'A')
            ch in 'a'..'z' && lowerBase > 0 -> lowerBase + (ch - 'a')
            ch in '0'..'9' && digitBase > 0 -> digitBase + (ch - '0')
            else -> return ch.toString()
        }
        val resolved = HOLES[cp] ?: cp
        return String(Character.toChars(resolved))
    }

    /** 样式命令 → (大写基码点, 小写基码点, 数字基码点)；0 = 该样式不提供 */
    private val STYLE_BASE: Map<String, Triple<Int, Int, Int>> = mapOf(
        "mathbb" to Triple(0x1D538, 0x1D552, 0x1D7D8),
        "Bbb" to Triple(0x1D538, 0x1D552, 0x1D7D8),
        "mathbbm" to Triple(0x1D538, 0x1D552, 0x1D7D8),
        "mathds" to Triple(0x1D538, 0x1D552, 0x1D7D8),
        "mathcal" to Triple(0x1D49C, 0x1D4B6, 0),
        "mathscr" to Triple(0x1D49C, 0x1D4B6, 0),
        "mathscr2" to Triple(0x1D49C, 0x1D4B6, 0),
        "mathfrak" to Triple(0x1D504, 0x1D51E, 0),
        "mathbf" to Triple(0x1D400, 0x1D41A, 0x1D7CE),
        "boldsymbol" to Triple(0x1D468, 0x1D482, 0x1D7CE),
        "bm" to Triple(0x1D468, 0x1D482, 0x1D7CE),
        "mathit" to Triple(0x1D434, 0x1D44E, 0),
        "mathsf2" to Triple(0x1D5A0, 0x1D5BA, 0x1D7E2),
        "mathbfit" to Triple(0x1D468, 0x1D482, 0x1D7CE),
    )

    /**
     * Unicode 数学字母数字符号区的「空洞码点」（官方未分配，需改用字母式符号）。
     * 不处理会在部分字体上出现空白（PUA 缺失），故显式映射到 Letterlike Symbols。
     */
    private val HOLES: Map<Int, Int> = mapOf(
        0x1D455 to 0x210E, // 𝓱 h → ℎ
        0x1D49D to 0x212C, // ℬ
        0x1D4A0 to 0x2130, // ℰ
        0x1D4A1 to 0x2131, // ℱ
        0x1D4A3 to 0x210B, // ℋ
        0x1D4A4 to 0x2110, // ℐ
        0x1D4A7 to 0x2112, // ℒ
        0x1D4A8 to 0x2133, // ℳ
        0x1D4AD to 0x211B, // ℛ
        0x1D4BA to 0x212F, // ℯ
        0x1D4BC to 0x210A, // ℊ
        0x1D4C4 to 0x2134, // ℴ
        0x1D53A to 0x2102, // ℂ
        0x1D53F to 0x210D, // ℍ
        0x1D545 to 0x2115, // ℕ
        0x1D547 to 0x2119, // ℙ
        0x1D548 to 0x211A, // ℚ
        0x1D549 to 0x211D, // ℝ
        0x1D551 to 0x2124, // ℤ
        0x1D6A4 to 0x0131, // 𝚤 ı
        0x1D6A5 to 0x0237, // 𝚥 ȷ
    )

    // —— 内部工具 ——

    /** 把 `name=U+03B1` 形式的字面条目并入表（多码点以 + 连接） */
    private fun MutableMap<String, Pair<String, Boolean>>.bulk(spec: String, italic: Boolean = false) {
        spec.trim().split(Regex("\\s+")).forEach { tok ->
            if (tok.isBlank()) return@forEach
            val eq = tok.indexOf('=')
            if (eq <= 0) return@forEach
            val name = tok.substring(0, eq)
            val glyphs = tok.substring(eq + 1)
            // `U+03B1` / `U+2A7D+U+0338` = 码点字形；其它写法（sin / lim / mod）按字面量处理
            val text = if (glyphs.startsWith("U+")) {
                buildString {
                    glyphs.split('+').forEach { h ->
                        runCatching { append(String(Character.toChars(h.trim().toInt(16)))) }
                    }
                }
            } else {
                glyphs
            }
            if (text.isNotEmpty()) put(name, text to italic)
        }
    }
}

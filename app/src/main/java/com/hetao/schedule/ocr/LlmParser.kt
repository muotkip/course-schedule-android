package com.hetao.schedule.ocr

import com.hetao.schedule.util.WeekPattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * AI 复核结果:大模型对本地规则解析结果做的"校对单"。
 *
 * 关键设计:**不让模型从头重新解析**,而是只指出与 OCR 原文不符的地方,并给出原值/新值。
 * 从头重解析会把本来已经正确的部分也重写一遍,反而引入新错误;
 * 逐条校对 + 用户确认后才应用,即使模型判断错也不会污染数据。
 */
@Serializable
data class ReviewFix(
    /** 对应本地课程列表的下标(从 0 开始) */
    val index: Int = -1,
    /** 出错的字段:name / teacher / location / dayOfWeek / startSection / endSection / startWeek / endWeek / weekPattern */
    val field: String = "",
    /** 当前(错误)的值,便于用户对照 */
    val oldValue: String = "",
    /** 建议改成 */
    val newValue: String = "",
    /** 判断依据:取自 OCR 原文的哪一行 */
    val reason: String = "",
    /** 模型自评把握度:high / medium / low(没给就按 medium) */
    val confidence: String = "",
    /**
     * 这条修正针对**哪门课**(模型填该课当前的名字)。
     *
     * 比下标可靠得多:下标是"复核那一刻"的列表位置,用户在采纳前只要删过或加过课程,
     * 下标就会指向别的课 —— 于是"采纳"把修正应用到了无关的课上,
     * 表现就是"AI 修正之后课程信息还是错的"(其实是改错了对象)。
     * 所以默认用课名定位,下标只作备选。
     */
    val courseName: String = ""
) {
    /**
     * 本地二次判定:**只凭 OCR 字面差异就要改课名**的那一类修正。
     *
     * 这是踩过的最阴的一个坑。复核的原材料是 OCR 原文,而**原文本身就有错字**;
     * 本地解析层对课名做过全表统一(见 `CourseParser.canonicalizeNames`),
     * 所以「本地正确、原文读错」是常态。模型照原文一比,就会提出把
     * 「软件工程」改成「软件程」这种"修正"—— 用户一旦点「采纳全部」,
     * 就把本来对的名字改错了,表现正是"AI 修正之后反而错得更多"。
     *
     * 所以这类修正一律标记风险:批量采纳时跳过,必须逐条点,并在界面上写明原因。
     *
     * 注意 `this.field`:在自定义 getter 里,裸写 `field` 会被 Kotlin 当成
     * backing field 关键字而不是这个属性,编译直接报错。
     */
    val risky: Boolean get() = this.field == "name" && looksLikeOcrVariant(oldValue, newValue)
}

/**
 * 两个课名是不是"同一门课被 OCR 读出的两种写法"。
 *
 * 例:「软件工程」↔「软件程」(漏字)、「微处理器原理及应用」↔「八微处理器原理及应用」(粘连笔形)。
 * 刻意排除数字/字母差异,否则「形势与政策5」与「形势与政策6」会被误判成同一门课。
 */
internal fun looksLikeOcrVariant(a: String, b: String): Boolean {
    val x = a.trim()
    val y = b.trim()
    if (x.isEmpty() || y.isEmpty() || x == y) return false
    if (x.length < 3 || y.length < 3) return false
    val short = if (x.length <= y.length) x else y
    val long = if (x.length <= y.length) y else x

    // 情形一:一个是另一个的前后缀扩展,多出的是数字或标点(把节次序号粘进了课名)
    val extra = when {
        long.startsWith(short) -> long.substring(short.length)
        long.endsWith(short) -> long.substring(0, long.length - short.length)
        else -> null
    }
    if (extra != null && extra.isNotEmpty() && extra.length <= 2 &&
        extra.all { it.isDigit() || it in "一二三四五六七八九十" || !it.isLetterOrDigit() }
    ) {
        return true
    }

    // 情形二:只差一个汉字(漏字/多字)
    if (long.length - short.length == 1) {
        for (i in long.indices) {
            if (long.removeRange(i, i + 1) == short) return long[i] in '\u4e00'..'\u9fff'
        }
    }
    return false
}

/** AI 认为"OCR 里有、但本地完全没解析出来"的课程 */
@Serializable
data class ReviewAddition(
    val name: String = "",
    val teacher: String = "",
    val location: String = "",
    val dayOfWeek: Int = 1,
    val startSection: Int = 1,
    val endSection: Int = 1,
    val startWeek: Int = 1,
    val endWeek: Int = 20,
    val weekType: Int = 0,
    val weekPattern: String = "",
    val reason: String = ""
)

@Serializable
data class ReviewResult(
    val additions: List<ReviewAddition> = emptyList(),
    val fixes: List<ReviewFix> = emptyList(),
    /** 一句话总结 */
    val notes: String = "",
    /**
     * 「OCR 原文读错、但本地结果其实是对的」的地方,只用于**展示**。
     *
     * 有了它用户才能分清责任:课表上某个字显示不对,到底是识别读错了(没法从原文救回来),
     * 还是解析填错了(可以修)。这类问题改成 fix 只会把对的改错,所以单独列出来说明。
     */
    val ocrNoise: List<String> = emptyList()
) {
    val isEmpty: Boolean get() = additions.isEmpty() && fixes.isEmpty()
    val issueCount: Int get() = additions.size + fixes.size
}

/**
 * 常见大模型服务商的一键预设(BaseUrl + 默认模型),
 * 免去用户自己拼接口地址 —— 拼错端点是最常见的失败原因。
 */
data class LlmPreset(
    val label: String,
    val baseUrl: String,
    val model: String,
    val hint: String
)

/**
 * 可选的大模型结构化解析 / 复核。
 *
 * 两种用法:
 *  1. [parse]  —— 本地规则完全解析不出东西时的兜底,让模型从零抽取;
 *  2. [verify] —— 主力用法。本地已经解析出一版结果,让模型**对照 OCR 原文校对**,
 *     指出漏掉的课和写错的字段。这才是真正能兜住"某节课没录上"的一环:
 *     只要 OCR 文本里存在那门课,模型就能发现本地结果里缺了它。
 */
class LlmParser {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    companion object {
        private val WEEKDAYS = listOf("一", "二", "三", "四", "五", "六", "日")

        /** 供设置页一键填入的常见服务商(均为 OpenAI 兼容端点) */
        val PRESETS = listOf(
            LlmPreset(
                "DeepSeek", "https://api.deepseek.com", "deepseek-chat",
                "便宜、中文好,推荐首选"
            ),
            LlmPreset(
                "通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus",
                "阿里云百炼,有免费额度"
            ),
            LlmPreset(
                "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4-flash",
                "flash 版免费,速度最快"
            ),
            LlmPreset(
                "Kimi", "https://api.moonshot.cn/v1", "moonshot-v1-8k",
                "月之暗面,长文本强"
            ),
            LlmPreset(
                "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini",
                "需能直连,国内要挂代理"
            )
        )

        /** 输出上限。复核类任务要给足,否则 JSON 会被截断在半句话上 */
        private const val MAX_TOKENS = 8000

        private const val SYSTEM_PARSE =
            "你是课程表解析助手。根据输入文本抽取课程信息。" +
                "你的全部回复必须是一个 JSON 数组:第一个字符就是 [ ,最后一个字符就是 ] 。" +
                "禁止输出解释、开场白、markdown 代码块,也不要只输出单个课程对象。"

        private const val SYSTEM_REVIEW = (
            "你是课程表识别结果的校对员。你的任务是拿 OCR 原文逐格核对程序解析出的课程列表," +
                "找出漏掉的课和写错的字段。只输出 JSON 对象,不要任何解释文字。"
            )

        /** 两种任务共用的背景知识 —— 教务系统"大节课表"的结构说明 */
        private fun domainHint(totalWeeks: Int) = """
背景知识(山东第一医科大学教务系统「大节课表」的特征,务必按此理解输入):
- 表结构:行是节次(第1节 / 第2节 ...),列是星期(周一~周日)。表格是"大节"制:
  一个大节覆盖连续的两小节,所以「第1节」和「第2节」两行里会出现完全相同的内容 ——
  这不是重复课程,也不是录入错误。
- 一个格子里可以并排**多门课**,每门课固定由几行组成:
  `<<课程名>>;学分` / 地点 / 教师 / 周次 / 学时类型(讲课学时/实验学时)。
  课程名可能被 OCR 把 `<<` 吃掉,只剩纯课名。
- 连上两节或更多节的课,会在**每个节次行重复出现**,要合并成一条,不要把重复当新课。
- 同一门课可能按「讲课 / 实验」或「换教室」拆成多条,它们的周次不同、地点可能不同 ——
  这些必须各自保留,不能合并成一条。
- 周次写法:"第17周" = 只在第 17 周上;"第1-10双周" = 第 1~10 周里的双周;
  "12.14.16周" = 仅这 3 周;"1,2,4,6,8,10,12,14,15,16" = 这些离散周次;
  "1-11周" = 第 1~11 周每周。
- **特别注意**:`>>;3` 里的 3、`>>;1` 里的 1 是**学分**,不是周次。
- 左侧最窄的一列是节次编号(第1节…第9节),最上面的表头是星期与日期,它们都不是课程。
- 本校常见地点写法:"教学北楼B-08"、"泰山图书馆机房"、"机房C"、"机房D"、"E1307" 这类;
  教师通常是 2~3 个汉字的人名,也可能是「冯敏、彭磊」这样两人并列。
- 本学期总周数 = $totalWeeks 周。
""".trimIndent()

        private fun buildParsePrompt(rawText: String, totalWeeks: Int): String = """
${domainHint(totalWeeks)}

以下是从课程表图片 OCR 得到的文本(按版面还原:同一行的内容用 " | " 分隔):
---
$rawText
---
请抽取每一门课程,输出**一个** JSON 数组,每个元素字段:
{"name":"课程名","teacher":"教师","location":"地点","dayOfWeek":1-7,"startSection":开始节次,"endSection":结束节次,"startWeek":起始周,"endWeek":结束周,"weekType":0}
说明:
- dayOfWeek:周一=1 ... 周日=7
- startSection/endSection:第几节课(整数,从 1 开始)
- weekType:0=每周,1=单周,2=双周
- 字段无法确定时:startWeek=1,endWeek=$totalWeeks,weekType=0
- 教师/地点缺失时用空字符串
- 一个格子里的课按上面「大节课表」的规则合并,不要输出重复条目

输出格式(务必遵守):
- 整个回复**只有一个 JSON 数组**,以 [ 开头、以 ] 结尾;
- 不要把数组拆成多个独立对象依次输出,也不要包在 {"courses":...} 里;
- 不要输出 markdown 代码块,不要任何解释文字。
""".trimIndent()

        private fun buildReviewPrompt(readingText: String, localList: String, totalWeeks: Int): String = """
${domainHint(totalWeeks)}

【A】OCR 原文(按版面还原:同一行的内容用 " | " 分隔,顺序与图片上下一致)
---
$readingText
---

【B】程序当前解析出的课程(方括号里是序号,回填修正时要用它)
---
$localList
---

请逐格核对【A】与【B】,找出所有不一致,输出 JSON 对象:

{
  "additions": [
    {"name":"漏掉的课程名","teacher":"","location":"","dayOfWeek":1,"startSection":1,"endSection":1,
     "startWeek":1,"endWeek":$totalWeeks,"weekType":0,"weekPattern":"","reason":"依据 A 里的哪几行判断"}
  ],
  "fixes": [
    {"index":0,"courseName":"这门课在【B】里的课名","field":"location","oldValue":"旧值","newValue":"正确值",
     "reason":"依据 A 里的哪一行","confidence":"high"}
  ],
  "ocrNoise": [
    "第7行「八微处理器原理及应用」是 OCR 粘连,本地结果「微处理器原理及应用」是对的,不要改"
  ],
  "notes": "一句话总结(可以提到无法确定的地方)"
}

严格规则(按重要性排序):
- **最重要的一条:不要拿 OCR 的错字去改【B】。** 【A】是 OCR 原文,本身就会有错字
  (粘连笔形、漏字、形近字:例如把「微处理器原理及应用」读成「八微处理器原理及应用」、
  把「软件工程」读成「软件程」)。程序对同一门课的多处读数做过全表统一,
  所以**课名往往是【B】比【A】更准**。凡是"课名比【A】多一个字或少一个字"这类差异,
  **不要**提修正 —— 放进 ocrNoise 里说明即可。
- 只有下面三类才提 fix:
  ① 字段**张冠李戴**(【B】把教师填成了地点、把地点填成了教师,或两个字段的值互换);
  ② 星期/节次与【A】里该课所在的**行列位置**明显对不上(差得整行整列,不是一两节之差);
  ③ 【A】里明确写了某字段,而【B】是空的(教师/地点/周次漏填)。
- confidence:high(有明确依据)/ medium / low(不太确定)。拿不准就写 low。
- additions 只填【A】中**确实存在**、但【B】里**完全没有**的课。不确定就不要填。
- 若【B】是空的(程序一门都没解析出来),就把【A】里所有能确认的课都写进 additions。
- fixes 的 index 必须是【B】列表里的序号;**同时必须填 courseName**(这门课在【B】里的课名)——
  程序优先按课名定位,填错课名比填错下标更容易被发现。
- field 只能取这几个之一:
  name / teacher / location / dayOfWeek / startSection / endSection / startWeek / endWeek / weekPattern
- weekPattern 用紧凑表达式:"1-16" 每周、"1-10|E" 双周、"1-10|O" 单周、"12,14,16" 离散。
  不确定就留空,不要瞎猜。
- 没有问题时,两个数组都返回空数组 []。
- **控制输出长度(重要)**:问题超过 25 处时,只列最确定的 25 条,剩余数量写在 notes 里。
  reason 限 12 个字以内(例如"原文第5行"),**不要引用整行原文** ——
  回复太长会被截断,反而一条都读不出来。
- 只输出 JSON 对象本身,不要 markdown 代码块,不要任何解释文字。
""".trimIndent()
    }

    // ==================================================================
    // 用法一:本地规则完全失败时的兜底解析
    // ==================================================================

    /**
     * @return 解析出的课程列表;失败时抛出带中文说明的异常
     */
    suspend fun parse(
        rawText: String,
        baseUrl: String,
        apiKey: String,
        model: String,
        totalWeeks: Int
    ): List<ParsedCourse> {
        if (rawText.isBlank()) throw IllegalArgumentException("没有可解析的文本")
        val content = chat(
            baseUrl, apiKey, model, SYSTEM_PARSE,
            buildParsePrompt(rawText, totalWeeks), jsonMode = true
        )
        val items = readCourseObjects(content)
        if (items.isEmpty()) {
            throw IllegalStateException(
                "模型返回的内容里没有找到课程数据。回复开头是:${content.trim().take(120)}"
            )
        }
        val list = items.mapNotNull { it.toParsedCourse(totalWeeks) }
        if (list.isEmpty()) {
            throw IllegalStateException("模型返回了 ${items.size} 个条目,但没有一条带课程名")
        }
        return list
    }

    // ==================================================================
    // 用法二(主力):对照 OCR 原文复核本地结果
    // ==================================================================

    /**
     * 复核本地解析结果。
     *
     * @param readingText 由 [CourseParser.toReadingText] 还原出来的表格文本
     * @param local 本地规则解析出的课程;**顺序即 index**,模型按这个顺序回填修正
     */
    suspend fun verify(
        readingText: String,
        local: List<ParsedCourse>,
        baseUrl: String,
        apiKey: String,
        model: String,
        totalWeeks: Int
    ): ReviewResult {
        if (readingText.isBlank()) throw IllegalArgumentException("没有可复核的文本")

        val localList = local.mapIndexed { i, c ->
            "[$i] ${c.name} | 周${WEEKDAYS.getOrElse(c.dayOfWeek - 1) { "?" }}" +
                " | 第${c.startSection}-${c.endSection}节" +
                " | 地点=${c.location.ifBlank { "-" }}" +
                " | 教师=${c.teacher.ifBlank { "-" }}" +
                " | 周次=${c.weekPattern.ifBlank { "${c.startWeek}-${c.endWeek}" }}"
        }.joinToString("\n").ifBlank { "(程序一门课都没解析出来)" }

        val content = chat(
            baseUrl, apiKey, model, SYSTEM_REVIEW,
            buildReviewPrompt(readingText, localList, totalWeeks), jsonMode = true
        )
        return parseReview(content)
    }

    /**
     * 连通性测试:发一个极小的请求,验证「接口地址 + API Key + 模型名」三者是否可用。
     * 这样用户在设置页就能立刻知道配错了没有,而不是等导入时才发现。
     *
     * @return 模型回显的一小段文本(用于提示"通了")
     * @throws IllegalStateException / IllegalArgumentException 带中文原因的失败
     */
    suspend fun testConnection(baseUrl: String, apiKey: String, model: String): String {
        val content = chat(
            baseUrl, apiKey, model,
            "你是接口连通性测试助手,只需按要求回复。",
            "请只回复四个字:连接正常"
        )
        return content.trim().lines().firstOrNull()?.trim().orEmpty().take(60)
    }

    // ==================================================================
    // HTTP
    // ==================================================================

    /**
     * 发一次 chat/completions 请求。
     *
     * **必须在 IO 线程上执行**:OkHttp 的 `execute()` 是阻塞调用,
     * 而两个调用方(`SettingsViewModel.testLlmConnection` / `ImportViewModel.runAiReview`)
     * 都在 `viewModelScope.launch` 里 —— 默认跑在主线程。直接在这里做网络请求会抛
     * `NetworkOnMainThreadException`,而它的 message 是 null,于是用户看到的是
     * "网络请求失败:未知错误",完全看不出真实原因。
     */
    private suspend fun chat(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemHint: String,
        userPrompt: String,
        jsonMode: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw IllegalArgumentException("未填写 API Key(设置 → AI 辅助解析)")
        if (model.isBlank()) throw IllegalArgumentException("未填写模型名(设置 → AI 辅助解析)")

        // BaseUrl 允许两种写法:填到根域名,或已经填到 /v1 —— 都能拼出正确端点
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank()) throw IllegalArgumentException("未填写接口地址(设置 → AI 辅助解析)")
        val endpoint = if (base.endsWith("/v1")) "$base/chat/completions" else "$base/v1/chat/completions"

        fun payload(wantJson: Boolean, wantTokens: Boolean): String = JSONObject().apply {
            put("model", model)
            put("temperature", 0.1)
            put("stream", false)
            // 显式给出输出上限。不写这一项时,部分服务商的默认值只有一两千 token,
            // 而"复核几十门课的修正单"很容易超出 —— 表现就是回复在半句话上被截断
            // (JSON 缺右括号),用户看到"模型返回无法解析"却完全不知道是长度问题。
            if (wantTokens) put("max_tokens", MAX_TOKENS)
            if (wantJson) {
                // OpenAI 兼容的"强制 JSON"开关,能显著减少模型加开场白/markdown 围栏的概率。
                put("response_format", JSONObject().put("type", "json_object"))
            }
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", systemHint)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }.toString()

        var usedJsonMode = jsonMode
        var usedTokens = true
        var (code, raw) = send(endpoint, apiKey, payload(usedJsonMode, usedTokens), model)

        // 400 的两个常见成因:①服务商不认 response_format;②该模型的最大输出上限
        // 小于我们请求的 max_tokens。逐个去掉重试,不要因为多带了一个可选参数
        // 就把用户的请求直接判死。
        if (code == 400 && usedTokens) {
            usedTokens = false
            val retry = send(endpoint, apiKey, payload(usedJsonMode, false), model)
            code = retry.first
            raw = retry.second
        }
        if (code == 400 && usedJsonMode) {
            usedJsonMode = false
            val retry = send(endpoint, apiKey, payload(false, usedTokens), model)
            code = retry.first
            raw = retry.second
        }

        val stripped = usedJsonMode != jsonMode || usedTokens
        if (code !in 200..299) throw IllegalStateException(explainHttpCode(code, raw.take(300), model, stripped))

        val obj = runCatching { JSONObject(raw) }.getOrElse {
            throw IllegalStateException("返回内容不是 JSON:${raw.take(200)}")
        }
        runCatching {
            obj.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        }.getOrElse {
            val msg = obj.optJSONObject("error")?.optString("message").orEmpty()
            throw IllegalStateException(
                if (msg.isNotEmpty()) "接口返回错误:$msg"
                else "返回格式无法识别:${raw.take(200)}"
            )
        }
    }

    /**
     * 发一次请求,返回「状态码 + 响应体」。
     *
     * 刻意不在非 2xx 时直接抛异常:调用方需要在 400 时判断"是不是因为
     * response_format 不被支持",从而决定要不要去掉该字段重试。
     * 网络层异常(超时、DNS、代理)统一翻译成中文,不用 "未知错误" 糊弄。
     */
    private fun send(
        endpoint: String,
        apiKey: String,
        bodyText: String,
        model: String
    ): Pair<Int, String> {
        val request = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(bodyText.toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            client.newCall(request).execute().use { resp ->
                resp.code to (resp.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            throw IllegalStateException(
                "网络请求失败:${describe(e)}(检查网络/代理;国内直连 OpenAI 等海外服务需要梯子;模型名「$model」)"
            )
        }
    }

    /**
     * 把异常翻译成人能看懂的一句话。
     *
     * 很多系统异常(最常见的就是 `NetworkOnMainThreadException`)的 `message` 是 null,
     * 直接写 `e.message` 会得到"未知错误",等于没提示 —— 所以这里退回类名。
     */
    private fun describe(e: Throwable): String =
        e.message?.takeIf { it.isNotBlank() } ?: (e.javaClass.simpleName)

    /** 把常见 HTTP 状态码翻译成人话,省得用户对着 401/404 猜 */
    private fun explainHttpCode(code: Int, body: String, model: String, retried: Boolean): String = when (code) {
        400 -> "请求被拒绝(400):最常见的原因是**模型名不对**。当前填的是「$model」," +
            "DeepSeek 请填 deepseek-chat 或 deepseek-reasoner" +
            (if (retried) "(已自动去掉强制 JSON 参数重试过一次)" else "") + "。$body"
        401, 403 -> "鉴权失败($code):API Key 不对,或没有该模型的权限。$body"
        404 -> "接口不存在(404):接口地址一般填到 /v1 为止,例如 https://api.deepseek.com/v1。$body"
        429 -> "请求过于频繁或额度不足(429),稍后再试。$body"
        in 500..599 -> "服务端错误($code),稍后重试。$body"
        else -> "请求失败($code):$body"
    }

    // ==================================================================
    // 解析模型输出
    // ==================================================================

    /**
     * 从模型回复里把**所有**课程对象抠出来。
     *
     * 这里是踩过坑的地方:原来要求回复必须是 `[ ... ]` 数组,只要模型稍微不听话
     * (只输出一个对象、或把多个对象换行依次排开、或包一层 `{"courses":[...]}`),
     * 就会整份失败并弹出"模型返回的 JSON 无法解析",用户看到的一坨 JSON 其实完全可用。
     *
     * 所以改成"能在回复里找到几个课程对象就用几个",三种形态都吃:
     *  1. 标准数组            `[ {...}, {...} ]`
     *  2. 被包装的数组        `{"courses": [ ... ]}`
     *  3. 对象序列(JSONL)    `{...}\n{...}` —— 逐个按大括号配对抠出来
     */
    internal fun readCourseObjects(content: String): List<JSONObject> {
        val s = stripFence(content)
        val out = mutableListOf<JSONObject>()

        // 1) 优先按"最外层数组"整体解析(最规范的情况)
        val arrText = sliceBalanced(s, '[', ']')
        if (arrText != null) {
            runCatching { JSONArray(arrText) }.getOrNull()?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out += it }
            }
            if (out.isNotEmpty()) return out
        }

        // 2) 退化成逐个大括号对象
        for (blob in collectBalanced(s, '{', '}')) {
            val o = runCatching { JSONObject(blob) }.getOrNull() ?: continue
            val keys = listOf("courses", "data", "list", "items", "result", "coursesList")
            val wrapped = keys.firstNotNullOfOrNull { k -> o.optJSONArray(k) }
            if (wrapped != null) {
                for (i in 0 until wrapped.length()) wrapped.optJSONObject(i)?.let { out += it }
                continue
            }
            if (looksLikeCourseObject(o)) out += o
        }
        return out
    }

    private fun looksLikeCourseObject(o: JSONObject): Boolean =
        listOf("name", "courseName", "课程名", "课程").any { o.has(it) }

    /** 字段取值:容忍模型把数字写成字符串、把缺失写成 null、或换个字段名 */
    private fun JSONObject.text(vararg keys: String): String {
        for (k in keys) {
            if (!has(k) || isNull(k)) continue
            val v = optString(k, "").trim()
            if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) return v
        }
        return ""
    }

    /** 语义化数字:同时能吃 1 / "1" / 1.0 / "第1节" 这类写法 */
    private fun JSONObject.number(vararg keys: String): Int? =
        text(*keys).let { raw ->
            Regex("""\d+""").find(raw)?.value?.toIntOrNull()
        }

    private fun JSONObject.toParsedCourse(totalWeeks: Int): ParsedCourse? {
        val raw = text("name", "courseName", "课程名", "课程")
        // 模型偶尔会把 << >> 《》 一起带出来,这里顺手洗掉
        val n = raw.replace(Regex("""[<《][<《]?"""), "").replace(Regex("""[>》][>》]?"""), "")
            .replace(Regex("""^[\s;；,，、]+"""), "")
            .trim()
        if (n.isBlank()) return null
        val ss = (number("startSection", "开始节次", "start") ?: 1).coerceAtLeast(1)
        val ee = (number("endSection", "结束节次", "end") ?: ss).coerceAtLeast(ss)
        val sw = (number("startWeek", "起始周") ?: 1).coerceIn(1, 40)
        val ew = (number("endWeek", "结束周") ?: totalWeeks).coerceIn(sw, 40)
        // 模型若直接给了周次表达式,优先用它(比 start/end + weekType 精确得多)
        val pattern = WeekPattern.normalize(text("weekPattern", "周次表达式", "weeks")).orEmpty()
        val bounds = WeekPattern.bounds(pattern)
        return ParsedCourse(
            name = n,
            teacher = text("teacher", "教师", "instructor"),
            location = text("location", "地点", "room", "classroom"),
            dayOfWeek = (number("dayOfWeek", "weekday", "星期") ?: 1).coerceIn(1, 7),
            startSection = ss,
            endSection = ee,
            startWeek = bounds?.first ?: sw,
            endWeek = bounds?.last ?: ew,
            weekType = when (number("weekType", "周次类型")) {
                1 -> 1; 2 -> 2; else -> 0
            },
            weekPattern = pattern,
            confidence = 0.9f,
            sourceText = ""
        )
    }

    /**
     * 解析复核结果。
     *
     * 刻意用 org.json 手工取值而不是序列化框架:模型经常把 index 写成字符串 "0"、
     * 少给某个字段或给个 null,严格反序列化会整份失败 —— 而这里只要有一项读不出来,
     * 其余正确的项也应该保留给用户看。
     */
    private fun parseReview(raw: String): ReviewResult {
        val s = stripFence(raw)

        // ---- 常规路径:回复是一份完整的 JSON 对象 ----
        val root = pickRootObject(s)
        if (root != null && (root.has("additions") || root.has("fixes"))) {
            return ReviewResult(
                additions = readAdditions(root),
                fixes = readFixes(root),
                notes = root.text("notes", "说明", "summary"),
                ocrNoise = readNoise(root)
            )
        }

        // ---- 兜底一:回复被截断 ----
        // 输出长度用尽时 JSON 会停在半句话上:sliceBalanced 拿不到平衡的对象,
        // collectBalanced 一个也收不到 —— 老代码就在这里整份失败,把"已经正确写好的
        // 前十几条修正"全部丢掉,只弹一句"无法解析"(真机截图里正是这个形态)。
        // 改成**按 key 抠取**:从 "additions" 的 [ 开始逐个吃掉完整的 {...},
        // 末尾那个没写完的对象自然被丢弃,能救几条算几条。
        val adds = salvageItems(s, "additions").mapNotNull { toAddition(it) }
        val fixes = salvageItems(s, "fixes").mapNotNull { toFix(it) }
        if (adds.isNotEmpty() || fixes.isNotEmpty()) {
            return ReviewResult(adds, fixes, "模型回复被截断,只解析出前一部分可用结果")
        }

        // ---- 兜底二:模型不用外壳,直接把课程对象列出来 ----
        val bare = collectBalanced(s, '{', '}')
            .mapNotNull { blob -> runCatching { JSONObject(blob) }.getOrNull() }
            .filter { looksLikeCourseObject(it) }
            .mapNotNull { readAddition(it) }
        if (bare.isNotEmpty()) {
            return ReviewResult(bare, emptyList(), "模型直接列出了课程,已作为「漏掉的课」处理")
        }

        throw IllegalStateException(
            if (looksTruncated(s))
                "模型回复不完整(输出太长被截断了),没解析出可用的校对结果。" +
                    "建议:①再点一次「开始复核」;②本地列表里明显重复的项先删掉再复核;" +
                    "③或在设置里换用 deepseek-chat。回复开头是:${s.trim().take(120)}"
            else
                "模型没返回可识别的校对结果。回复开头是:${s.trim().take(160)}"
        )
    }

    /** 读 fixes(容忍模型把数组写成一个单独的对象) */
    private fun readFixes(obj: JSONObject): List<ReviewFix> {
        val out = mutableListOf<ReviewFix>()
        obj.optJSONArray("fixes")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { o -> readFix(o)?.let { out += it } }
        }
        if (out.isEmpty()) obj.optJSONObject("fixes")?.let { o -> readFix(o)?.let { out += it } }
        return out
    }

    /** 读 additions(同上) */
    private fun readAdditions(obj: JSONObject): List<ReviewAddition> {
        val out = mutableListOf<ReviewAddition>()
        obj.optJSONArray("additions")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { o -> readAddition(o)?.let { out += it } }
            }
        }
        if (out.isEmpty()) obj.optJSONObject("additions")?.let { o -> readAddition(o)?.let { out += it } }
        return out
    }

    private fun readFix(o: JSONObject): ReviewFix? {
        val idx = o.number("index", "课程序号", "序号") ?: -1
        val field = canonicalField(o.text("field", "字段").lowercase())
        val nv = o.text("newValue", "新值", "value")
        if (field.isBlank() || nv.isBlank()) return null
        val cn = o.text("courseName", "course", "课程名", "课名")
            .replace(Regex("""[<《>》]"""), "").trim()
        // 必须能定位到某门课:要么给了课名,要么给了合法下标。两个都没有就丢弃,
        // 否则"采纳"会落到随便一门课上 —— 那比不修还糟。
        if (cn.isBlank() && idx < 0) return null
        return ReviewFix(
            index = idx,
            field = field,
            oldValue = o.text("oldValue", "旧值"),
            newValue = nv,
            reason = o.text("reason", "依据", "说明"),
            confidence = o.text("confidence", "把握", "置信度").lowercase(),
            courseName = cn
        )
    }

    /** 读 ocrNoise:模型可能给字符串数组,也可能给对象数组,两种都接 */
    private fun readNoise(obj: JSONObject): List<String> {
        val out = mutableListOf<String>()
        obj.optJSONArray("ocrNoise")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                val s = if (o != null) o.text("note", "detail", "reason", "desc", "ocrText")
                else arr.optString(i, "").trim()
                if (s.isNotEmpty()) out += s
            }
        }
        obj.optJSONObject("ocrNoise")?.let { o ->
            val s = o.text("note", "detail", "reason", "desc")
            if (s.isNotEmpty()) out += s
        }
        return out
    }

    private fun readAddition(o: JSONObject): ReviewAddition? {
        val n = o.text("name", "courseName", "课程名", "课程")
            .replace(Regex("""[<《>》]"""), "")
            .replace(Regex("""^[\s;；,，、]+"""), "")
            .trim()
        if (n.isBlank()) return null
        val ss = (o.number("startSection", "开始节次", "start") ?: 1).coerceAtLeast(1)
        return ReviewAddition(
            name = n,
            teacher = o.text("teacher", "教师", "instructor"),
            location = o.text("location", "地点", "room", "classroom"),
            dayOfWeek = (o.number("dayOfWeek", "weekday", "星期") ?: 1).coerceIn(1, 7),
            startSection = ss,
            endSection = (o.number("endSection", "结束节次", "end") ?: ss).coerceAtLeast(ss),
            startWeek = (o.number("startWeek", "起始周") ?: 1).coerceIn(1, 40),
            endWeek = (o.number("endWeek", "结束周") ?: 20).coerceIn(1, 40),
            weekType = o.number("weekType", "周次类型") ?: 0,
            weekPattern = o.text("weekPattern", "周次表达式", "weeks"),
            reason = o.text("reason", "依据", "说明")
        )
    }

    /** 模型有时把字段名写成中文,统一成内部使用的英文名 */
    private fun canonicalField(f: String): String = when (f) {
        "课名", "课程名", "name" -> "name"
        "教师", "老师", "teacher" -> "teacher"
        "地点", "教室", "location" -> "location"
        "星期", "dayofweek", "weekday" -> "dayOfWeek"
        "开始节次", "startsection" -> "startSection"
        "结束节次", "endsection" -> "endSection"
        "起始周", "startweek" -> "startWeek"
        "结束周", "endweek" -> "endWeek"
        "周次", "周次表达式", "weekpattern" -> "weekPattern"
        else -> f
    }

    private fun toFix(blob: String): ReviewFix? =
        runCatching { JSONObject(blob) }.getOrNull()?.let { readFix(it) }

    private fun toAddition(blob: String): ReviewAddition? =
        runCatching { JSONObject(blob) }.getOrNull()?.let { readAddition(it) }

    /** 括号明显没配对 = 回复在中间被截断(足以区分"截断"与"格式不对") */
    internal fun looksTruncated(s: String): Boolean =
        s.count { it == '{' } > s.count { it == '}' } || s.count { it == '[' } > s.count { it == ']' }

    /**
     * 从(可能被截断的)回复里,按 key 抠出数组中的**所有完整对象**。
     *
     * 纯字符串操作,不依赖 org.json —— 便于单元测试。
     * 这是"回复被截断"时唯一的抢救手段:结构化解析必然整份失败。
     */
    internal fun salvageItems(s: String, key: String): List<String> {
        val out = mutableListOf<String>()
        var cursor = 0
        while (true) {
            val k = s.indexOf("\"$key\"", cursor)
            if (k < 0) break
            cursor = k + key.length + 2
            val arr = s.indexOf('[', k)
            val obj = s.indexOf('{', k)
            when {
                arr >= 0 && (obj < 0 || arr < obj) ->
                    out += collectBalanced(arrayBody(s, arr), '{', '}')
                obj >= 0 ->
                    out += collectBalanced(s.substring(obj), '{', '}').take(1)
            }
        }
        return out
    }

    /**
     * 截出 [openIndex] 处 `[` 所对应的内容(不含方括号本身)。
     *
     * 数组没有闭合(回复被截断)时返回剩余全部文本 —— 交给 [collectBalanced]
     * 去捡完整的对象,末尾那个写了一半的自然会被丢掉。
     */
    internal fun arrayBody(s: String, openIndex: Int): String {
        var depth = 0
        var inStr = false
        var escaped = false
        for (i in openIndex until s.length) {
            val c = s[i]
            if (inStr) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inStr = false
                }
                continue
            }
            when (c) {
                '"' -> inStr = true
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return s.substring(openIndex + 1, i)
                }
            }
        }
        return s.substring(openIndex + 1)
    }

    /**
     * 挑出承载校对结果的根对象。
     *
     * 优先找**含 fixes/additions 关键字**的那一个:模型有时会先输出一段自己写的
     * 摘要对象,再输出真正的校对结果,直接取"第一个大括号"会取错。
     */
    private fun pickRootObject(raw: String): JSONObject? {
        val s = stripFence(raw)
        sliceBalanced(s, '{', '}')?.let { blob ->
            runCatching { JSONObject(blob) }.getOrNull()?.let { o ->
                if (o.has("fixes") || o.has("additions")) return o
            }
        }
        val blobs = collectBalanced(s, '{', '}')
        for (blob in blobs) {
            val o = runCatching { JSONObject(blob) }.getOrNull() ?: continue
            if (o.has("fixes") || o.has("additions")) return o
        }
        return blobs.firstNotNullOfOrNull { runCatching { JSONObject(it) }.getOrNull() }
    }

    // ==================================================================
    // JSON 抠取(全部是纯字符串操作,不依赖 org.json,便于单元测试)
    // ==================================================================

    /**
     * 截出 [open] 与它配对的 [close] 之间**完整平衡**的那一段。
     *
     * 不能用 `indexOf('[')..lastIndexOf(']')`:模型常在 JSON 后面再补一段解释,
     * 那段的方括号会被一起圈进来,结果又是一份非法 JSON。
     * 这里按括号配对 + 字符串状态机扫描,遇到第一个平衡点就收工。
     */
    internal fun sliceBalanced(s: String, open: Char, close: Char): String? {
        val start = s.indexOf(open)
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var escaped = false
        for (i in start until s.length) {
            val c = s[i]
            if (inStr) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inStr = false
                }
                continue
            }
            when (c) {
                '"' -> inStr = true
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return s.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /**
     * 抠出所有**顶层**的 { ... } 片段,用于"模型把多个对象依次排开"的情况。
     *
     * 同一层里嵌套的对象(例如 additions 里每一项)不会被单独算成一条 ——
     * 深度回零才收,这样每个片段本身都是合法 JSON。
     */
    internal fun collectBalanced(s: String, open: Char, close: Char): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        var start = -1
        var inStr = false
        var escaped = false
        for (i in s.indices) {
            val c = s[i]
            if (inStr) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inStr = false
                }
                continue
            }
            when (c) {
                '"' -> inStr = true
                open -> {
                    if (depth == 0) start = i
                    depth++
                }
                close -> {
                    depth--
                    if (depth == 0 && start >= 0) {
                        out += s.substring(start, i + 1)
                        start = -1
                    }
                    if (depth < 0) depth = 0
                }
            }
        }
        return out
    }

    /** 去掉 ```json ... ``` 代码块包裹,并丢掉数组前面那句开场白 */
    internal fun stripFence(content: String): String {
        val s = content.trim()
        val fence = Regex("```(?:json)?\\s*([\\s\\S]*?)\\s*```").find(s)
        return if (fence != null) fence.groupValues[1].trim() else s
    }
}

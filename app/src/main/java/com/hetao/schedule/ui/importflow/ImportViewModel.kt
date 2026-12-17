package com.hetao.schedule.ui.importflow

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hetao.schedule.ScheduleApp
import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.ocr.CourseParser
import com.hetao.schedule.ocr.LlmParser
import com.hetao.schedule.ocr.MlKitOcrEngine
import com.hetao.schedule.ocr.OcrLine
import com.hetao.schedule.ocr.ParseResult
import com.hetao.schedule.ocr.ParsedCourse
import com.hetao.schedule.ocr.ReviewFix
import com.hetao.schedule.ocr.ReviewResult
import com.hetao.schedule.util.TextMatch
import com.hetao.schedule.util.WeekPattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ImportUiState(
    val imageUri: Uri? = null,
    val isLoading: Boolean = false,
    val progressText: String = "",
    val result: ParseResult? = null,
    val courses: List<ParsedCourse> = emptyList(),
    val error: String? = null,
    val importedCount: Int = 0,
    /** 设置里已经配好 AI(开关打开 + 填了 Key),可以走大模型解析/复核 */
    val llmAvailable: Boolean = false,
    /** 导入时是否清掉本学期的旧课程(默认开:课表截图本身就是完整的一周) */
    val replaceExisting: Boolean = true,
    /**
     * 排错用的完整识别数据:OCR 每一行(含坐标)+ 解析出的每条课程。
     *
     * 手机上的 OCR 引擎(ML Kit)和电脑上的(RapidOCR)对同一张图的结果并不相同,
     * 只看"识别到的课程"无法判断是哪一格读错。把这份数据导出来,
     * 就能在电脑上原样重跑一遍解析,精确定位到具体格子。
     */
    val rawDump: String = "",
    /** 还原成表格版面的 OCR 文本,给 AI 复核当"原文",也可用于人工比对 */
    val readingText: String = "",
    /** AI 复核中的忙碌标记 */
    val aiReviewBusy: Boolean = false,
    /** AI 复核结果(校对单),为空表示还没跑过或已关闭 */
    val aiReview: ReviewResult? = null,
    /** 已经采纳的修正项(存的是它在 aiReview.fixes 里的下标) */
    val aiAppliedFixes: Set<Int> = emptySet(),
    /** 已经补上的漏课(存的是它在 aiReview.additions 里的下标) */
    val aiAppliedAdditions: Set<Int> = emptySet()
)

class ImportViewModel(private val app: ScheduleApp) : ViewModel() {

    private val ocr = MlKitOcrEngine()
    private val llm = LlmParser()

    private val _state = MutableStateFlow(ImportUiState())
    val state: StateFlow<ImportUiState> = _state

    private var lastLines: List<OcrLine> = emptyList()
    private var totalWeeks = 20

    fun setImage(uri: Uri) {
        _state.update {
            it.copy(
                imageUri = uri, result = null, courses = emptyList(),
                error = null, importedCount = 0, rawDump = "",
                readingText = "", aiReview = null,
                aiAppliedFixes = emptySet(), aiAppliedAdditions = emptySet()
            )
        }
    }

    /** 本地 OCR + 规则解析 */
    fun recognize(context: Context, uri: Uri) {
        viewModelScope.launch {
            _state.update {
                it.copy(isLoading = true, progressText = "正在识别文字…", error = null)
            }
            runCatching {
                totalWeeks = app.repository.getCurrentTerm()?.totalWeeks ?: 20
                val times = app.settings.sectionTimes.first()
                val aiReady = app.settings.llmEnabled.first() && app.settings.llmApiKey.first().isNotBlank()
                val bitmap = withContext(Dispatchers.IO) { loadBitmap(context, uri) }
                if (bitmap == null) throw IllegalStateException("无法读取图片")
                val lines = ocr.recognize(context, bitmap)
                bitmap.recycle()
                lastLines = lines
                val result = CourseParser.parse(lines, times, totalWeeks)
                Triple(result, aiReady, CourseParser.toReadingText(lines))
            }.onSuccess { (result, aiReady, reading) ->
                val dump = buildDump(lastLines, result, reading)
                _state.update {
                    it.copy(
                        isLoading = false,
                        progressText = "",
                        result = result,
                        courses = result.courses.map { c -> c.copy() },
                        llmAvailable = aiReady,
                        rawDump = dump,
                        readingText = reading,
                        aiReview = null,
                        aiAppliedFixes = emptySet(),
                        aiAppliedAdditions = emptySet()
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        progressText = "",
                        error = "识别失败:${e.message ?: e.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    /**
     * 组装排错数据。
     *
     * 依次是:表格版面还原文本 → OCR 原始行(`文本/left/top/right/bottom`,制表符分隔,
     * 与电脑端调试样本格式完全一致) → 解析结果 → 警告。
     * 拿到后可以直接喂给 CourseParser 的单元测试原样复现,不必靠猜。
     */
    private fun buildDump(lines: List<OcrLine>, result: ParseResult, reading: String): String = buildString {
        appendLine("### 表格版面还原(AI 复核用的就是这段)")
        appendLine(reading)
        appendLine()
        appendLine("### OCR 原始行 ${lines.size} 条  (text\\tleft\\ttop\\tright\\tbottom)")
        lines.sortedWith(compareBy({ it.box.top }, { it.box.left })).forEach { l ->
            appendLine("${l.text}\t${l.box.left}\t${l.box.top}\t${l.box.right}\t${l.box.bottom}")
        }
        appendLine()
        appendLine("### 解析结果 ${result.courses.size} 条  (mode=${result.mode})")
        result.courses.forEach { c ->
            appendLine(
                "周${c.dayOfWeek} 第${c.startSection}-${c.endSection}节 | ${c.name} | " +
                    "地点=${c.location} | 教师=${c.teacher} | 周次=${c.weekPattern} | 源=${c.sourceText}"
            )
        }
        if (result.warnings.isNotEmpty()) {
            appendLine()
            appendLine("### 警告")
            result.warnings.forEach { appendLine("- $it") }
        }
    }

    /**
     * 从教务系统网页导入(WebView 里 JS 抽取出来的表格矩阵)。
     *
     * 这条路**完全不经过 OCR**:网页表格的行列结构是确定的,
     * 所以不会出现截图识别特有的错列、串教室、丢课。
     * 解析失败时把页面文字留下来,用户还能用「AI 复核」让大模型直接找课。
     */
    fun loadFromWeb(tablesJson: String, pageText: String) {
        viewModelScope.launch {
            _state.update {
                it.copy(isLoading = true, progressText = "正在解析网页课表…", error = null)
            }
            totalWeeks = app.repository.getCurrentTerm()?.totalWeeks ?: 20
            val aiReady = app.settings.llmEnabled.first() && app.settings.llmApiKey.first().isNotBlank()
            val tables = parseWebTables(tablesJson)
            val result = runCatching { CourseParser.parseHtmlGrid(tables, totalWeeks) }
                .getOrElse { ParseResult(emptyList(), "", "web", listOf("解析异常:${it.message}")) }
            val reading = pageText.trim().take(30000)

            if (result.courses.isEmpty()) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        progressText = "",
                        error = "没从这一页解析出课程。请确认页面显示的是**课表**" +
                            "(能看到「星期一~星期日」表头和「第1节…」的行);" +
                            "如果只看到菜单,点面板右上角的「找课表页」跳过去再提取。" +
                            "也可以点下面的「AI 复核」,让大模型直接从页面文字里找课。",
                        readingText = reading,
                        llmAvailable = aiReady
                    )
                }
                return@launch
            }
            _state.update {
                it.copy(
                    isLoading = false,
                    progressText = "",
                    error = null,
                    result = result,
                    courses = result.courses.map { c -> c.copy() },
                    readingText = reading,
                    llmAvailable = aiReady,
                    rawDump = buildWebDump(result, reading),
                    aiReview = null,
                    aiAppliedFixes = emptySet(),
                    aiAppliedAdditions = emptySet()
                )
            }
        }
    }

    /** 把 WebView 里 JS 返回的 `{tables:[[[String]]]}` 解析成三层的纯文本矩阵 */
    private fun parseWebTables(json: String): List<List<List<String>>> {
        val root = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("tables") ?: return emptyList()
        val out = mutableListOf<List<List<String>>>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONArray(i) ?: continue
            val rows = mutableListOf<List<String>>()
            for (r in 0 until t.length()) {
                val row = t.optJSONArray(r) ?: continue
                rows += (0 until row.length()).map { c -> row.optString(c, "") }
            }
            out += rows
        }
        return out
    }

    /** 网页导入的排错数据:结果 + 页面原文(抓不到课表时可据此改进提取规则) */
    private fun buildWebDump(result: ParseResult, pageText: String): String = buildString {
        appendLine("### 来源:教务系统网页(表格结构直接解析,未经 OCR)")
        appendLine("### 解析结果 ${result.courses.size} 条  (mode=${result.mode})")
        result.courses.forEach { c ->
            appendLine(
                "周${c.dayOfWeek} 第${c.startSection}-${c.endSection}节 | ${c.name} | " +
                    "地点=${c.location} | 教师=${c.teacher} | 周次=${c.weekPattern} | 源=${c.sourceText}"
            )
        }
        if (result.warnings.isNotEmpty()) {
            appendLine()
            appendLine("### 警告")
            result.warnings.forEach { appendLine("- $it") }
        }
        appendLine()
        appendLine("### 页面文字")
        appendLine(pageText)
    }

    /** 使用大模型重新解析已识别的文本(本地规则完全失败的兜底) */    fun recognizeWithLlm() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, progressText = "正在用 AI 解析…", error = null) }
            runCatching {
                val baseUrl = app.settings.llmBaseUrl.first()
                val key = app.settings.llmApiKey.first()
                val model = app.settings.llmModel.first()
                // 优先用「按版面还原」的文本:它保留了"同一行有哪些格子"的信息,
                // 模型靠这个才能判断课程属于哪一列(星期),比一串平铺的 OCR 行准得多。
                val raw = _state.value.readingText.ifBlank { _state.value.result?.rawText.orEmpty() }
                    .ifBlank { lastLines.joinToString("\n") { it.text } }
                llm.parse(raw, baseUrl, key, model, totalWeeks)
            }.onSuccess { list ->
                if (list.isEmpty()) {
                    // 不能让"AI 什么都没解析出来"把本地已经识别好的结果抹掉
                    _state.update {
                        it.copy(
                            isLoading = false,
                            progressText = "",
                            error = "AI 没有解析出任何课程,已保留本地识别结果"
                        )
                    }
                    return@onSuccess
                }
                _state.update {
                    it.copy(
                        isLoading = false,
                        progressText = "",
                        error = null,
                        courses = list,
                        result = it.result?.copy(courses = list, mode = "llm"),
                        aiReview = null,
                        aiAppliedFixes = emptySet(),
                        aiAppliedAdditions = emptySet()
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        progressText = "",
                        error = "AI 解析失败:${e.message ?: e.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    /**
     * AI 复核:把 OCR 原文和本地结果一起交给大模型,让它逐格校对。
     *
     * 这是唯一能兜住"某节课没被解析出来"的一环 ——
     * 只要 OCR 文本里存在那门课,模型就会指出本地结果里缺了它;
     * 纯靠本地规则时,漏掉的格子是无声无息的。
     */
    fun runAiReview() {
        if (_state.value.aiReviewBusy || _state.value.isLoading) return
        val state = _state.value
        if (state.readingText.isBlank()) {
            _state.update { it.copy(error = "没有可复核的文本,请先选图识别") }
            return
        }
        // 本地一门都没解析出来时**照样允许复核** —— 这正是最需要 AI 兜底的场景:
        // 复核会退化成"让模型按 OCR 原文列出所有课程",用户直接采纳补充项即可。
        viewModelScope.launch {
            _state.update { it.copy(aiReviewBusy = true, error = null) }
            runCatching {
                llm.verify(
                    readingText = state.readingText,
                    local = state.courses,
                    baseUrl = app.settings.llmBaseUrl.first(),
                    apiKey = app.settings.llmApiKey.first(),
                    model = app.settings.llmModel.first(),
                    totalWeeks = totalWeeks
                )
            }.onSuccess { review ->
                _state.update {
                    it.copy(
                        aiReviewBusy = false, aiReview = review,
                        aiAppliedFixes = emptySet(), aiAppliedAdditions = emptySet()
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        aiReviewBusy = false,
                        error = "AI 复核失败:${e.message ?: e.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    /** 关掉顶部那条错误提示(错误不再挡住课程列表,但仍要能收起) */
    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    /**
     * 找出这条修正该落在**哪一门课**上。
     *
     * 优先按课名匹配,下标只作备选。原因见 [ReviewFix.courseName]:
     * 下标是"复核那一刻"的列表位置,用户在采纳前只要删过或加过课程,就会整体错位 ——
     * 修正落到无关的课上,表现就是"AI 修正之后课程信息还是错的"。
     *
     * @return 当前列表里的下标;定位不到返回 -1
     */
    fun resolveFixTarget(fix: ReviewFix, courses: List<ParsedCourse> = _state.value.courses): Int {
        if (fix.courseName.isNotBlank()) {
            val k = TextMatch.norm(fix.courseName)
            if (k.isNotEmpty()) {
                val exact = courses.indexOfFirst { TextMatch.norm(it.name) == k }
                if (exact >= 0) return exact
                // 退回"一方包含另一方"的写法(同一门课的 OCR 变体)。只有唯一命中才敢用,
                // 命中多门说明课名不足以区分,宁可交给下标或直接放弃。
                val loose = courses.indices.filter { i ->
                    val n = TextMatch.norm(courses[i].name)
                    n.isNotEmpty() && (n.contains(k) || k.contains(n))
                }
                if (loose.size == 1) return loose.first()
            }
        }
        if (fix.index in courses.indices) return fix.index
        return -1
    }

    /** 采纳一条字段修正(AI 判断也可能错,所以一律由用户点一下才生效) */
    fun applyFix(fixIndex: Int) {
        _state.update { s ->
            val fix = s.aiReview?.fixes?.getOrNull(fixIndex) ?: return@update s
            val target = resolveFixTarget(fix, s.courses)
            if (target !in s.courses.indices) {
                // 定位不到就明说。老代码在这里静默 return,用户点了「采纳」界面毫无变化,
                // 只会觉得"AI 修复没生效"。
                return@update s.copy(
                    error = "这条修正找不到对应课程(课程可能已被删改),已跳过。可点「重新复核」拿一份新的校对单。"
                )
            }
            val list = s.courses.toMutableList()
            list[target] = normalize(applyField(list[target], fix.field, fix.newValue))
            s.copy(
                courses = CourseParser.reconsolidate(list),
                aiAppliedFixes = s.aiAppliedFixes + fixIndex,
                error = null
            )
        }
    }

    /**
     * 一键采纳全部字段修正:条目多的时候逐条点太痛苦。
     *
     * **跳过带风险的修正**(见 [ReviewFix.risky]):那类是"仅凭 OCR 字面差异就要改课名",
     * 而 OCR 原文本身就有错字,批量采纳会把本来正确的课名改成错的 ——
     * 用户反馈的"AI 修正后还是错的"很多时候就是这么来的。这一类必须逐条人工确认。
     */
    fun applyAllFixes() {
        val fixes = _state.value.aiReview?.fixes ?: return
        for (i in fixes.indices) {
            if (fixes[i].risky) continue
            applyFix(i)
        }
    }

    /** 一键补上全部漏课 */
    fun applyAllAdditions() {
        val n = _state.value.aiReview?.additions?.size ?: return
        for (i in 0 until n) applyAddition(i)
    }

    /** 采纳一条"漏掉的课"(传它在 additions 列表里的下标):追加到末尾并默认勾选 */
    fun applyAddition(additionIndex: Int) {
        val addition = _state.value.aiReview?.additions?.getOrNull(additionIndex) ?: return
        if (additionIndex in _state.value.aiAppliedAdditions) return
        val pattern = WeekPattern.normalize(addition.weekPattern).orEmpty()
        val bounds = WeekPattern.bounds(pattern)
        val course = ParsedCourse(
            name = sanitizeName(addition.name),
            teacher = addition.teacher.trim(),
            location = addition.location.trim(),
            dayOfWeek = addition.dayOfWeek.coerceIn(1, 7),
            startSection = addition.startSection.coerceAtLeast(1),
            endSection = addition.endSection.coerceAtLeast(addition.startSection),
            startWeek = bounds?.first ?: addition.startWeek,
            endWeek = bounds?.last ?: addition.endWeek,
            weekType = addition.weekType.coerceIn(0, 2),
            weekPattern = pattern,
            confidence = 0.8f,
            sourceText = "AI 复核补充:${addition.reason}"
        )
        // 补完之后重跑去重:模型报的"漏课"有时本地其实已经有了(只是教室/周次写法不同),
        // 直接追加就会多出一条重复,在课表页上叠成两张卡。
        _state.update { s ->
            s.copy(
                courses = CourseParser.reconsolidate(s.courses + course),
                aiAppliedAdditions = s.aiAppliedAdditions + additionIndex
            )
        }
    }

    /**
     * 清洗 AI 给出的课名。
     *
     * 模型有时会把标记符号或注记一起带出来(`<<软件工程>>;2`、`软件工程(讲课)`),
     * 原样写进去会显示成课名上挂着一串符号。
     */
    private fun sanitizeName(raw: String): String {
        var s = raw.replace(Regex("""[<《>》]"""), "")
        s = s.replace(Regex("""[（(]\s*(讲课|实验|上机|理论|实践|双语|全英)\s*[)）]"""), "")
        return s.replace(Regex("""^[\s;；,，、:：]+"""), "")
            .replace(Regex("""[\s;；,，、]+$"""), "")
            .trim()
    }

    /** 采纳任何改动之后都过一遍:保证字段落在合法区间,节次/周次前后不倒挂 */
    private fun normalize(c: ParsedCourse): ParsedCourse {
        val sw = c.startWeek.coerceIn(1, 40)
        val ew = c.endWeek.coerceIn(sw, 40)
        val ss = c.startSection.coerceAtLeast(1)
        return c.copy(
            dayOfWeek = c.dayOfWeek.coerceIn(1, 7),
            startSection = ss,
            endSection = c.endSection.coerceAtLeast(ss),
            startWeek = sw,
            endWeek = ew
        )
    }

    fun dismissAiReview() {
        _state.update {
            it.copy(aiReview = null, aiAppliedFixes = emptySet(), aiAppliedAdditions = emptySet())
        }
    }

    /**
     * 把一条修正写进课程。
     *
     * 数值字段一律走 [CourseParser.numberFrom] 而不是 `toIntOrNull()`:
     * AI 返回的 newValue 很少是纯数字,常见的是"周三"、"第3节"、"3-4节"、"第1-16周"。
     * 老代码用 `toIntOrNull()`,这些写法全部返回 null,于是**静默保留原值** ——
     * 用户点了「采纳」却什么都没变,看起来就像 AI 修正根本没生效。
     */
    private fun applyField(c: ParsedCourse, field: String, value: String): ParsedCourse = when (field) {
        "name" -> sanitizeName(value).takeIf { it.isNotBlank() }?.let { c.copy(name = it) } ?: c
        "teacher" -> c.copy(teacher = value.trim())
        "location" -> c.copy(location = value.trim())
        "dayOfWeek" -> CourseParser.numberFrom(value)?.let { c.copy(dayOfWeek = it.coerceIn(1, 7)) } ?: c
        "startSection" ->
            CourseParser.numberFrom(value)?.let { c.copy(startSection = it.coerceAtLeast(1)) } ?: c
        "endSection" ->
            CourseParser.numberFrom(value, last = true)?.let { c.copy(endSection = it.coerceAtLeast(1)) } ?: c
        "startWeek" -> CourseParser.numberFrom(value)?.let { c.copy(startWeek = it.coerceIn(1, 40)) } ?: c
        "endWeek" -> CourseParser.numberFrom(value, last = true)?.let { c.copy(endWeek = it.coerceIn(1, 40)) } ?: c
        "weekPattern" -> {
            // normalize 失败说明这串东西不是合法的周次表达(模型偶尔会回一句解释),
            // 那就干脆不改 —— 老代码 `?: value` 会把解释文字原样塞进 weekPattern,
            // 然后在卡片角标上显示出一串莫名其妙的话。
            val p = WeekPattern.normalize(value)
            if (p == null) c
            else {
                val b = WeekPattern.bounds(p)
                c.copy(
                    weekPattern = p,
                    startWeek = b?.first ?: c.startWeek,
                    endWeek = b?.last ?: c.endWeek
                )
            }
        }
        else -> c
    }

    fun toggleCourse(index: Int) {
        _state.update { s ->
            val list = s.courses.toMutableList()
            if (index in list.indices) {
                list[index] = list[index].copy(selected = !list[index].selected)
            }
            s.copy(courses = list)
        }
    }

    fun updateCourse(index: Int, course: ParsedCourse) {
        _state.update { s ->
            val list = s.courses.toMutableList()
            if (index in list.indices) list[index] = course
            s.copy(courses = list)
        }
    }

    fun removeCourse(index: Int) {
        _state.update { s ->
            val list = s.courses.toMutableList()
            if (index in list.indices) list.removeAt(index)
            s.copy(courses = list)
        }
    }

    fun addCourse(course: ParsedCourse) {
        _state.update { s -> s.copy(courses = s.courses + course.copy(selected = true)) }
    }

    fun setReplaceExisting(v: Boolean) {
        _state.update { it.copy(replaceExisting = v) }
    }

    /** 导入勾选的课程,返回导入数量 */
    suspend fun importSelected(replace: Boolean = _state.value.replaceExisting): Int {
        val term = app.repository.getCurrentTerm() ?: return 0
        val selected = _state.value.courses.filter { it.selected && it.name.isNotBlank() }
        if (selected.isEmpty()) return 0
        val entities = selected.map { p ->
            Course(
                termId = term.id,
                name = p.name.trim(),
                teacher = p.teacher.trim(),
                location = p.location.trim(),
                dayOfWeek = p.dayOfWeek.coerceIn(1, 7),
                startSection = p.startSection.coerceAtLeast(1),
                endSection = p.endSection.coerceAtLeast(p.startSection),
                startWeek = p.startWeek,
                endWeek = p.endWeek.coerceAtLeast(p.startWeek),
                weekType = p.weekType,
                weekPattern = p.weekPattern,
                colorIndex = (p.name.hashCode() and 0x7fffffff) % 12,
                note = ""
            )
        }
        if (replace) app.repository.replaceCourses(term.id, entities)
        else app.repository.insertCourses(entities)
        _state.update { it.copy(importedCount = entities.size) }
        return entities.size
    }

    /**
     * 解码待识别图片。
     *
     * 关键:按「总像素数」而非「长边」限制降采样。
     * 课表截图多为 1440x6112 这类长图,若按长边限制会被压到 360px 宽,
     * 单字高度只剩几个像素,OCR 必然大面积漏识。
     */
    private fun loadBitmap(context: Context, uri: Uri, maxPixels: Long = 14_000_000L): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth.toLong() * bounds.outHeight / (sample.toLong() * sample) > maxPixels) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        } catch (e: Exception) {
            null
        }
    }

    override fun onCleared() {
        ocr.close()
        super.onCleared()
    }

    companion object {
        fun factory(app: ScheduleApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return ImportViewModel(app) as T
                }
            }
    }
}

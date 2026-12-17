package com.hetao.schedule.ui.importflow

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.hetao.schedule.util.WeekPattern
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.hetao.schedule.ocr.ParsedCourse
import com.hetao.schedule.ocr.ReviewFix
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    viewModel: ImportViewModel,
    onBack: () -> Unit,
    onImported: () -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var copiedHint by remember { mutableStateOf(false) }
    /** 是否打开「从教务系统导入」面板 */
    var showWeb by remember { mutableStateOf(false) }

    var pendingPhotoUri by remember { mutableStateOf<Uri?>(null) }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.setImage(uri)
            viewModel.recognize(context, uri)
        }
    }

    val takePhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            pendingPhotoUri?.let {
                viewModel.setImage(it)
                viewModel.recognize(context, it)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("导入课程表") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    // 免识别路线:直接登录教务系统,从网页表格里取课表 ——
                    // 表格的行列结构是页面给的,不存在识别错读。
                    TextButton(onClick = { showWeb = true }) { Text("教务导入") }
                    if (state.imageUri != null) {
                        TextButton(onClick = { editingIndex = -1 }) { Text("手动添加") }
                    }
                }
            )
        },
        bottomBar = {
            if (state.courses.isNotEmpty()) {
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.setReplaceExisting(!state.replaceExisting) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = state.replaceExisting,
                                onCheckedChange = { viewModel.setReplaceExisting(it) }
                            )
                            Column(Modifier.weight(1f)) {
                                Text("替换本学期原有课表", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (state.replaceExisting) "导入前先清空旧课程,避免重复叠压(推荐)"
                                    else "追加到已有课程后面",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "已选 ${state.courses.count { it.selected && it.name.isNotBlank() }} 门",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Button(onClick = {
                                scope.launch {
                                    viewModel.importSelected()
                                    onImported()
                                }
                            }) { Text("导入课表") }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 图片区
            if (state.imageUri == null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .padding(16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(
                            1.5.dp,
                            MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(16.dp)
                        )
                        .clickable { pickImage.launch("image/*") },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("选择课程表截图或照片", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "支持教务系统课表截图、Excel 导出图等",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { pickImage.launch("image/*") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("从相册选择")
                    }
                    OutlinedButton(
                        onClick = {
                            val uri = createImageUri(context)
                            pendingPhotoUri = uri
                            takePhoto.launch(uri)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("拍照识别")
                    }
                }
                // 最省事的一条路:不用截图、不用识别,直接登录教务系统取表格。
                TextButton(
                    onClick = { showWeb = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Text("或直接登录教务系统导入(没有识别误差)", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .padding(16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    AsyncImage(
                        model = state.imageUri,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth()
                    )
                    IconButton(
                        onClick = { viewModel.setImage(Uri.EMPTY) },
                        modifier = Modifier.align(Alignment.TopEnd)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "移除图片")
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { pickImage.launch("image/*") },
                        modifier = Modifier.weight(1f)
                    ) { Text("重新选图") }
                    if (state.llmAvailable) {
                        OutlinedButton(
                            onClick = { viewModel.recognizeWithLlm() },
                            modifier = Modifier.weight(1f)
                        ) { Text("AI 重新解析") }
                    }
                }
                // 排错数据的入口**常驻**在按钮行下面。
                // 之前它放在课程列表里,而识别失败时错误提示会把整个列表替换掉 ——
                // 结果最需要这份数据的时候反而点不到它。
                if (state.rawDump.isNotBlank()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(state.rawDump))
                            copiedHint = true
                        }) {
                            Text(
                                if (copiedHint) "已复制 ✓" else "复制识别数据",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        TextButton(onClick = { shareDump(context, state.rawDump) }) {
                            Text("导出并分享识别数据", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            // 状态区
            when {
                state.isLoading -> {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(state.progressText, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                // 出错时**不能**把整个结果区顶掉:课程列表、AI 复核面板、
                // 排错数据入口都要继续可见 —— 否则 AI 一失败,用户连本地识别结果
                // 都没法导入,也没法把识别数据发出来定位问题。
                state.courses.isEmpty() && state.error != null -> {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            state.error ?: "",
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                state.courses.isEmpty() && state.result != null -> {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "未能解析出课程。可点击右上角「手动添加」录入。",
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.error != null) {
                            item {
                                ErrorBanner(
                                    text = state.error ?: "",
                                    onDismiss = { viewModel.dismissError() }
                                )
                            }
                        }
                        if (state.courses.isNotEmpty()) {
                            item {
                                Column {
                                    Text(
                                        "识别到 ${state.courses.size} 门课程,请核对后导入",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (state.result?.warnings?.isNotEmpty() == true) {
                                        state.result!!.warnings.forEach {
                                            Text(
                                                "· $it",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        // AI 复核面板**始终**显示(不再依赖"本地已解析出课程") ——
                        // 本地一门都没解析出来,恰恰是最需要靠它从 OCR 原文里捞出课程的时候。
                        if (state.llmAvailable && (state.result != null || state.readingText.isNotBlank())) {
                            item {
                                AiReviewPanel(
                                    state = state,
                                    onRun = { viewModel.runAiReview() },
                                    onApplyFix = { viewModel.applyFix(it) },
                                    onApplyAddition = { viewModel.applyAddition(it) },
                                    onApplyAllFixes = { viewModel.applyAllFixes() },
                                    onApplyAllAdditions = { viewModel.applyAllAdditions() },
                                    onDismiss = { viewModel.dismissAiReview() },
                                    resolveTarget = { viewModel.resolveFixTarget(it) }
                                )
                            }
                        }
                        itemsIndexed(state.courses) { index, course ->
                            ParsedCourseItem(
                                course = course,
                                onToggle = { viewModel.toggleCourse(index) },
                                onEdit = { editingIndex = index },
                                onDelete = { viewModel.removeCourse(index) }
                            )
                        }
                    }
                }
            }
        }
    }

    // 「从教务系统导入」面板:用独立窗口(Dialog)盖在上面,
    // 不去动页面本身的结构,退出时 WebView 一并销毁。
    //
    // decorFitsSystemWindows = false 很关键:Dialog 默认不给状态栏/导航栏留白,
    // 于是顶部会露出一条背景色不一致的空白横带 —— 看着"最上面一块很突兀"。
    // 关掉之后面板是自己铺满整屏的,状态栏区域由内容自己用 statusBarsPadding 让开。
    if (showWeb) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showWeb = false },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            WebImportSheet(
                onClose = { showWeb = false },
                onExtract = { tablesJson, pageText ->
                    showWeb = false
                    viewModel.loadFromWeb(tablesJson, pageText)
                }
            )
        }
    }

    if (editingIndex != null) {
        val idx = editingIndex!!
        val existing = state.courses.getOrNull(idx)
        EditParsedCourseDialog(
            initial = existing ?: ParsedCourse(),
            onDismiss = { editingIndex = null },
            onConfirm = { edited ->
                if (idx >= 0 && existing != null) viewModel.updateCourse(idx, edited)
                else viewModel.addCourse(edited)
                editingIndex = null
            }
        )
    }
}

/**
 * AI 复核面板。
 *
 * 这是识别流程里唯一能兜住"某节课没被解析出来"的一环:本地规则漏掉一个格子是无声无息的,
 * 而把 OCR 原文摊给大模型逐格比对,缺哪门课会被直接点出来。
 * 但 AI 判断也可能错,所以所有改动都必须由用户点「采纳」才生效。
 */
@Composable
private fun AiReviewPanel(
    state: ImportUiState,
    onRun: () -> Unit,
    onApplyFix: (Int) -> Unit,
    onApplyAddition: (Int) -> Unit,
    onApplyAllFixes: () -> Unit,
    onApplyAllAdditions: () -> Unit,
    onDismiss: () -> Unit,
    /** 按课名把一条修正定位到当前课程列表的下标(定位不到返回 -1) */
    resolveTarget: (ReviewFix) -> Int
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("AI 复核", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (state.courses.isEmpty())
                            "本地没解析出课程时,可以让 AI 直接按 OCR 原文把课程列出来"
                        else "拿 OCR 原文逐格对照这一版结果,专门找漏掉的课和写错的字段",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onRun, enabled = !state.aiReviewBusy) {
                    if (state.aiReviewBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(
                            when {
                                state.aiReview == null && state.courses.isEmpty() -> "让 AI 列课"
                                state.aiReview == null -> "开始复核"
                                else -> "重新复核"
                            }
                        )
                    }
                }
            }

            val review = state.aiReview
            if (review != null) {
                if (review.isEmpty) {
                    Text(
                        "没有发现不一致的地方。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Text(
                        "发现 ${review.issueCount} 处问题,采纳前请自行核对:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    // 一条条点太痛苦(动辄几十条),给两个批量入口。
                    // 「采纳全部修正」只覆盖**低风险**的那些,带 ⚠ 的必须逐条确认。
                    val riskyCount = review.fixes.count { it.risky }
                    val safeLeft = review.fixes.indices.count {
                        it !in state.aiAppliedFixes && !review.fixes[it].risky
                    }
                    val addLeft = review.additions.indices.count { it !in state.aiAppliedAdditions }
                    if (review.additions.size > 1 || safeLeft > 0) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (review.additions.size > 1) {
                                TextButton(onClick = onApplyAllAdditions, enabled = addLeft > 0) {
                                    Text("补上全部漏课($addLeft)", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            if (safeLeft > 0) {
                                TextButton(onClick = onApplyAllFixes) {
                                    Text("采纳全部修正($safeLeft)", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (riskyCount > 0) {
                        Text(
                            "另有 $riskyCount 条与 OCR 原文只差一两个字 —— 原文本身就有错字,本地结果可能才对," +
                                "已排除在批量采纳之外,请逐条核对。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    review.additions.forEachIndexed { i, a ->
                        ReviewRow(
                            title = "漏掉的课:${a.name}",
                            detail = "周${"一二三四五六日".getOrNull(a.dayOfWeek - 1) ?: "?"}" +
                                " 第${a.startSection}-${a.endSection}节" +
                                listOf(a.location, a.teacher).filter { it.isNotBlank() }
                                    .joinToString(" · ", prefix = " · "),
                            note = a.reason,
                            actionLabel = if (i in state.aiAppliedAdditions) "已补上" else "补上",
                            actionEnabled = i !in state.aiAppliedAdditions,
                            onAction = { onApplyAddition(i) }
                        )
                    }
                    review.fixes.forEachIndexed { i, f ->
                        // 用「按课名定位」算出的真实目标,而不是快照下标 ——
                        // 下标会随用户删改课程而错位,显示就会张冠李戴。
                        val ti = resolveTarget(f)
                        val target = state.courses.getOrNull(ti)?.name.orEmpty()
                        val warn = when {
                            ti < 0 -> "⚠ 已找不到这门课,采纳会被跳过(可重新复核)"
                            f.risky -> "⚠ 与原文只差一两个字:原文有错字,本地可能才对"
                            f.confidence == "low" -> "模型自评把握不大"
                            else -> ""
                        }
                        ReviewRow(
                            title = "「${target.ifBlank { f.courseName.ifBlank { "未定位到" } }}」" +
                                "的${fieldLabel(f.field)}写错了",
                            detail = "${prettyValue(f.field, f.oldValue).ifBlank { "(空)" }}" +
                                " → ${prettyValue(f.field, f.newValue)}",
                            note = listOf(f.reason, warn).filter { it.isNotBlank() }.joinToString(" · "),
                            actionLabel = if (i in state.aiAppliedFixes) "已采纳" else "采纳",
                            actionEnabled = i !in state.aiAppliedFixes && ti >= 0,
                            onAction = { onApplyFix(i) }
                        )
                    }
                }
                if (review.ocrNoise.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(
                                "以下几处是 OCR 原文读错了,本地结果是对的(不用改):",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            review.ocrNoise.forEach {
                                Text("· $it", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (review.notes.isNotBlank()) {
                    Text(
                        review.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text("收起", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/**
 * 失败提示条。
 *
 * 刻意做成"横幅"而不是"占满整屏的错误页":AI 出错时本地识别结果通常还在,
 * 用户需要继续能看到、能勾选、能导入,也需要能导出识别数据来定位问题。
 */
@Composable
private fun ErrorBanner(text: String, onDismiss: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.Top
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "上一步没成功",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    "下面的课程仍是本地识别的结果,可以直接核对导入;" +
                        "也可以点上方「导出并分享识别数据」把它发出来定位问题。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "关闭提示")
            }
        }
    }
}

@Composable
private fun ReviewRow(
    title: String,
    detail: String,
    note: String,
    actionLabel: String,
    actionEnabled: Boolean = true,
    onAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall)
                if (note.isNotBlank()) {
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            TextButton(onClick = onAction, enabled = actionEnabled) { Text(actionLabel) }
        }
    }
}

private fun fieldLabel(field: String): String = when (field) {
    "name" -> "课程名"
    "teacher" -> "教师"
    "location" -> "地点"
    "dayOfWeek" -> "星期"
    "startSection" -> "开始节次"
    "endSection" -> "结束节次"
    "startWeek" -> "起始周"
    "endWeek" -> "结束周"
    "weekPattern" -> "周次"
    else -> field
}

private fun prettyValue(field: String, value: String): String =
    if (field == "dayOfWeek") {
        value.toIntOrNull()?.let { "周${"一二三四五六日".getOrNull(it - 1)}" } ?: value
    } else {
        value
    }

@Composable
private fun ParsedCourseItem(
    course: ParsedCourse,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = course.selected, onCheckedChange = { onToggle() })
            Column(Modifier.weight(1f)) {
                Text(
                    course.name.ifBlank { "(未命名课程)" },
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "周${"一二三四五六日"[course.dayOfWeek - 1]} 第${course.startSection}-${course.endSection}节 · ${course.weekText()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (course.location.isNotBlank() || course.teacher.isNotBlank()) {
                    Text(
                        listOf(course.location, course.teacher).filter { it.isNotBlank() }
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, contentDescription = "编辑")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "删除")
            }
        }
    }
}

@Composable
private fun EditParsedCourseDialog(
    initial: ParsedCourse,
    onDismiss: () -> Unit,
    onConfirm: (ParsedCourse) -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var teacher by remember { mutableStateOf(initial.teacher) }
    var location by remember { mutableStateOf(initial.location) }
    var day by remember { mutableStateOf(initial.dayOfWeek) }
    var startSec by remember { mutableStateOf(initial.startSection.toString()) }
    var endSec by remember { mutableStateOf(initial.endSection.toString()) }
    var startW by remember { mutableStateOf(initial.startWeek.toString()) }
    var endW by remember { mutableStateOf(initial.endWeek.toString()) }
    var weekType by remember { mutableStateOf(initial.weekType) }
    var weekPat by remember { mutableStateOf(initial.weekPattern) }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑课程") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("课程名") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = teacher, onValueChange = { teacher = it },
                    label = { Text("教师") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = location, onValueChange = { location = it },
                    label = { Text("地点") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Text("星期", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (d in 1..7) {
                        FilterChip(
                            selected = day == d,
                            onClick = { day = d },
                            label = { Text("${"一二三四五六日"[d - 1]}") }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = startSec, onValueChange = { startSec = it.filter(Char::isDigit) },
                        label = { Text("开始节") }, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = endSec, onValueChange = { endSec = it.filter(Char::isDigit) },
                        label = { Text("结束节") }, modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = startW, onValueChange = { startW = it.filter(Char::isDigit) },
                        label = { Text("起始周") }, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = endW, onValueChange = { endW = it.filter(Char::isDigit) },
                        label = { Text("结束周") }, modifier = Modifier.weight(1f)
                    )
                }
                Text("周次类型", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = weekType == 0, onClick = { weekType = 0 }, label = { Text("每周") })
                    FilterChip(selected = weekType == 1, onClick = { weekType = 1 }, label = { Text("单周") })
                    FilterChip(selected = weekType == 2, onClick = { weekType = 2 }, label = { Text("双周") })
                }
                OutlinedTextField(
                    value = weekPat,
                    onValueChange = { weekPat = it },
                    label = { Text("周次表达式(留空则用上方范围)") },
                    supportingText = {
                        Text("1-16=每周;1-10|E=1~10周的双周;12,14,16=仅这三周")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(
                    initial.copy(
                        name = name.trim(),
                        teacher = teacher.trim(),
                        location = location.trim(),
                        dayOfWeek = day,
                        startSection = startSec.toIntOrNull() ?: 1,
                        endSection = (endSec.toIntOrNull() ?: 1).coerceAtLeast(startSec.toIntOrNull() ?: 1),
                        startWeek = startW.toIntOrNull() ?: 1,
                        endWeek = (endW.toIntOrNull() ?: 20).coerceAtLeast(startW.toIntOrNull() ?: 1),
                        weekType = weekType,
                        weekPattern = weekPat.trim(),
                        confidence = 1f
                    )
                )
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** 周次展示文本:有规范化表达式时优先使用,可准确表达离散周次 */
private fun ParsedCourse.weekText(): String =
    if (weekPattern.isNotBlank()) WeekPattern.display(weekPattern)
    else "${startWeek}-${endWeek}周" +
        when (weekType) { 1 -> "(单)"; 2 -> "(双)"; else -> "" }

/**
 * 把识别数据写成 .txt 并调起系统分享。
 *
 * 比"复制到剪贴板"可靠得多:这份数据有几百行(每行 OCR 文本 + 4 个坐标),
 * 剪贴板容易被输入法/系统截断,而文件可以直接发给我。
 * 分享失败时退回剪贴板,保证数据一定能拿到。
 */
private fun shareDump(context: Context, dump: String) {
    val fallback = {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("课表识别数据", dump))
        Toast.makeText(context, "分享失败,已复制到剪贴板", Toast.LENGTH_LONG).show()
    }
    try {
        val dir = File(context.cacheDir, "diag").apply { mkdirs() }
        val f = File(dir, "课表识别数据_${System.currentTimeMillis()}.txt")
        f.writeText(dump)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "课表识别数据")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享识别数据"))
    } catch (e: Exception) {
        fallback()
    }
}

/**
 * 从教务系统网页直接导入课表。
 *
 * 这条路是"识别不准"的根治办法:网页课表的行列结构是**页面自己给出的**
 * (表头就是星期一~星期日,首列就是节次),不需要像截图那样靠像素猜坐标 ——
 * 所以不可能出现错列、串教室、整行漏读、通篇重复。
 *
 * 登录全程由用户自己在这个 WebView 里完成,App 不接触、也不保存账号密码。
 */
@Composable
private fun WebImportSheet(
    onClose: () -> Unit,
    onExtract: (String, String) -> Unit
) {
    val context = LocalContext.current
    var url by remember { mutableStateOf(WEB_PRESETS.first().second) }
    // 地址栏默认收起来:它和下面的预设按钮占了小半屏,把网页挤得很窄,
    // 而且登录之后基本用不到 —— 需要时点右上角地址图标展开。
    var showAddress by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("正在打开教务系统…") }
    var pageTitle by remember { mutableStateOf("") }
    // 老教务系统是 frameset 版式:在「桌面版式(宽视口)」下有时整页不渲染
    // (DOM 有内容、画面全白),切成手机版式反而正常。留一个实时开关,两边各试一次即可。
    var desktopLayout by remember { mutableStateOf(true) }
    // 白屏兜底:「有内容但不显示」的另一个经典成因是 WebView 硬件加速合成异常,
    // 强制软件渲染能绕过(代价是滚动略慢,所以默认关、只按需开)。
    var softwareRender by remember { mutableStateOf(false) }
    // 「页面链接」清单:白屏时画面靠不住,靠它把各框架里的菜单入口列出来直接跳。
    var links by remember { mutableStateOf<List<Triple<String, String, String>>>(emptyList()) }
    var showLinks by remember { mutableStateOf(false) }
    // 清单里默认只显示"像课表"的入口。登录后的菜单动辄上百条,
    // 不做过滤的话「个人课表」会被淹没,用户根本找不到。
    var onlyScheduleLinks by remember { mutableStateOf(true) }
    // 浏览器式导航。这个教务系统靠 frame 一层层跳,白屏时用户完全不知道自己
    // 停在哪一层 —— 给后退/前进,至少能自己退回来。
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    // 页面上报的 JS 错误 / 失败请求,白屏时用于排错(点「排错」按钮一次性复制走)。
    val troubles = remember { mutableListOf<String>() }
    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            // false:target=_blank / window.open 的链接会在本 WebView 里直接打开。
            // 教务系统的菜单大量用 window.open,设成 true 又不处理 onCreateWindow
            // 的话点了完全没反应 —— 用户以为是白屏。
            settings.setSupportMultipleWindows(false)
            // **关键**:课表页是为电脑浏览器做的。手机 UA 常被重定向到"请用电脑访问"的
            // 提示页,或者给一个砍掉表格的精简版;用桌面 UA 才能拿到完整的表格版式。
            settings.userAgentString = DESKTOP_UA
            // 老教务系统里混着 http 的脚本/样式/图片,
            // 不放开的话 https 页面上会整片空白(内容被浏览器当混合内容拦掉)。
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress in 1..99) status = "加载中 $newProgress%…"
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) pageTitle = title.trim()
                }

                // 页面里的 JS 报错原本是看不到的;而"白屏"常见原因之一就是
                // 页面脚本在老内核上抛异常 → 内容根本没写进 DOM。这里把最后几条留下来。
                override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
                    val m = msg?.message().orEmpty()
                    // 这条是**无害噪声**:这个教务系统把 X-Frame-Options 塞进了 <meta>,
                    // 内核只是提示"该指令只能走 HTTP 头"。它既不影响渲染也不影响提取,
                    // 但老代码把它当成"脚本报过错",直接顶掉了最有价值的状态提示。
                    val harmless = m.contains("X-Frame-Options")
                    if (msg != null && !harmless &&
                        msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR
                    ) {
                        if (troubles.size > 12) troubles.removeAt(0)
                        troubles += "JS: ${m.take(200)} @${msg.sourceId()}:${msg.lineNumber()}"
                    }
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val u = request?.url?.toString().orEmpty()
                    // 非 http(s) 的 scheme(tel:/mailto:/weixin: 等)交给系统,别把 WebView 整崩。
                    if (u.isNotBlank() && !u.startsWith("http", true)) {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                        }
                        return true
                    }
                    return false
                }

                override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, startedUrl, favicon)
                    if (startedUrl != null) url = startedUrl
                    status = "加载中…"
                    // 后退/前进的可用性随时会变(老系统全靠 frame 内跳转),
                    // 每次开始加载都对齐一遍,按钮该灰就灰。
                    canBack = runCatching { view?.canGoBack() ?: false }.getOrDefault(false)
                    canForward = runCatching { view?.canGoForward() ?: false }.getOrDefault(false)
                }

                override fun onPageFinished(view: WebView?, currentUrl: String?) {
                    super.onPageFinished(view, currentUrl)
                    if (currentUrl != null) url = currentUrl
                    // 白屏从外面看不出来 —— 主动量一下:页面有没有文字、每个框架**画出来多大**。
                    // 注意**不能**因为"有过 JS 报错"就跳过这次测量:这个教务系统只是把
                    // X-Frame-Options 塞进了 <meta>(无害警告),老代码一看有报错就 return,
                    // 恰好把唯一有价值的诊断信息丢掉了。
                    view?.evaluateJavascript(RENDER_PROBE_JS) { raw ->
                        val json = runCatching {
                            org.json.JSONTokener(raw).nextValue() as? String
                        }.getOrNull()
                        val o = runCatching { org.json.JSONObject(json ?: "") }.getOrNull()
                        val len = o?.optInt("textLen") ?: -1
                        // 老式 frameset 的数量:>0 说明这个页面用的是新内核早就不渲染的布局,
                        // 画面空白和用户的操作无关 —— 只在状态栏里说明,不再触发任何自动动作。
                        val framesets = o?.optInt("framesets") ?: 0
                        val rects = o?.optJSONArray("rects")
                        val n = rects?.length() ?: 0
                        var maxH = 0
                        for (i in 0 until n) {
                            val h = rects?.optJSONObject(i)?.optInt("h") ?: 0
                            if (h > maxH) maxH = h
                        }
                        status = when {
                            len < 0 -> "页面已打开。若看不到内容,点「重载」或「排错」。"
                            len < 40 && n == 0 ->
                                "**这一页没有内容**(空白)。常见原因:登录没成功 / 该页要靠脚本生成。" +
                                    "可点「页面链接」看能否跳过去,或点「排错」把源码发我。"
                            n > 0 && len < 40 ->
                                "框架里没读到文字(frames=$n)。点「重载」,或用「页面链接」直接跳课表页。"
                            n >= 2 && maxH < 30 ->
                                "画面是白的,但页面里其实有内容(框架被压扁了)。" +
                                    "点上方「桌面版式/手机版式」再切一次试试。"
                            else ->
                                "已打开。进课表页后点右下「提取本页课表」—— " +
                                    "**读取只看页面内容,不要求画面显示正常**,白屏也能提取。"
                        }
                        // 老式 <frameset>:Chromium 内核早已不再渲染这种布局,画面多半是白的。
                        // 把原因直接说清楚,免得用户以为是自己的操作出了问题,反复重载折腾 ——
                        // 但这里**只做说明**,不再自动弹清单、不再自动跳转,一切以用户点击为准。
                        if (framesets > 0) {
                            status = "说明:这个页面用的是老式 frameset 布局,手机上可能显示不全或整片空白," +
                                "**但这不影响导入** —— 点「页面链接」选带 ★★ 的那条(一般是「个人课表」)," +
                                "跳过去后再点「提取本页课表」。"
                        }
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        val d = error?.description?.toString().orEmpty()
                        status = "页面打不开:${d.ifBlank { "错误 ${error?.errorCode}" }}。" +
                            "请检查网络,或点右上「重载」。"
                        troubles += "MAIN: $d @${request.url}"
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    super.onReceivedHttpError(view, request, errorResponse)
                    if (request?.isForMainFrame == true) {
                        status = "服务器返回 HTTP ${errorResponse?.statusCode},页面可能是空白。" +
                            "点右上「重载」或「找课表页」再试。"
                        troubles += "HTTP ${errorResponse?.statusCode} @${request.url}"
                    }
                }

                // 学校站点的证书链常有问题(缺中间证书/自签),默认策略会**直接取消请求** →
                // 表现为一片空白且没有任何提示。这里放行并提示,免得用户卡死在白屏上。
                override fun onReceivedSslError(
                    view: WebView?,
                    handler: SslErrorHandler?,
                    error: android.net.http.SslError?
                ) {
                    troubles += "SSL: ${error?.primaryError} @${error?.url}"
                    runCatching { handler?.proceed() }
                }
            }
            runCatching { loadUrl(WEB_PRESETS.first().second) }
        }
    }
    DisposableEffect(Unit) {
        onDispose { runCatching { webView.destroy() } }
    }
    // 返回键先在网页里后退,退到底了才关这个面板 —— 否则用户在教务系统里
    // 点进二级页面后一按返回就把整个导入流程关掉了。
    BackHandler(enabled = true) {
        if (runCatching { webView.canGoBack() }.getOrDefault(false)) {
            runCatching { webView.goBack() }
        } else if (showAddress) {
            showAddress = false
        } else {
            onClose()
        }
    }

    /**
     * 读取当前页面上的表格并交给解析。**唯一**的提取入口,只由「提取本页课表」按钮触发。
     *
     * v2.1 曾在这里做过"点链接之后自动跳转 + 自动读表 + 失败重试 3 次",实测反而
     * 会在用户还没准备好时就抢着解析、把菜单页当课表页,现已全部撤掉 ——
     * 什么时候读由用户点按钮决定,读不到就给明确的手动指引。
     */
    fun runExtract() {
        status = "正在读取页面…"
        webView.evaluateJavascript(EXTRACT_TABLES_JS) { raw ->
            val json = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull()
            val obj = runCatching { org.json.JSONObject(json ?: "") }.getOrNull()
            if (json.isNullOrBlank() || obj == null) {
                status = "这一页没读到内容。请等页面加载完再试;一直是空白就点「重载」或「排错」。"
                return@evaluateJavascript
            }
            val tableCount = obj.optJSONArray("tables")?.length() ?: 0
            if (tableCount == 0) {
                status = "这一页没有表格,可能不是课表页。回退一步,用「页面链接」选带 ★ 那条再试;" +
                    "或用「排错」把源码发我。"
                return@evaluateJavascript
            }
            val pageText = obj.optString("text").orEmpty()
            status = "已读取页面($tableCount 张表),正在解析…"
            onExtract(json, pageText)
        }
    }

    /** 在页面里找标着「课表」的链接并跳过去(各家菜单层级不同,让用户找不如让程序找) */
    fun openSchedulePage() {
        status = "正在页面里找「课表」入口…"
        webView.evaluateJavascript(FIND_SCHEDULE_LINK_JS) { raw ->
            val text = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull()
            val arr = runCatching { org.json.JSONArray(text ?: "[]") }.getOrNull()
            var best: String? = null
            var bestLen = Int.MAX_VALUE
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val label = o.optString("t")
                    val href = o.optString("h")
                    // 文字最短的那个最像菜单项("课表查询" 而不是 "查看我的课表详情>>")
                    if (href.isNotBlank() && label.length < bestLen) {
                        bestLen = label.length
                        best = href
                    }
                }
            }
            if (best == null) {
                status = "这一页没找到标着「课表」的链接。请点「页面链接」在完整清单里找 —— " +
                    "一般叫「个人课表 / 我的课表」,在「信息查询」或「学生选课」菜单下。"
            } else {
                // 只跳转,不自动提取 —— 跳过去之后由用户确认页面内容再点「提取本页课表」。
                status = "正在打开课表页…过去后请点右下「提取本页课表」。"
                runCatching { webView.loadUrl(best) }
            }
        }
    }

    /**
     * 把页面**各框架**里的可点入口抓出来列成清单。
     *
     * 这是白屏时的"眼睛":画面全白时没法看菜单点菜单,但 DOM 是完整的,
     * 把链接抠出来就能照样跳到课表页。含"课表"二字的排在最前面。
     */
    fun loadLinks() {
        status = "正在收集页面里的入口…"
        webView.evaluateJavascript(LIST_LINKS_JS) { raw ->
            val text = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull()
            val arr = runCatching { org.json.JSONArray(text ?: "[]") }.getOrNull()
            val out = mutableListOf<Triple<String, String, String>>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val label = o.optString("t")
                    val u = o.optString("u")
                    if (label.isBlank() || u.isBlank()) continue
                    // k:2 = 最像课表页(个人课表/我的课表/学生课表…);1 = 含"课表";0 = 普通入口
                    val mark = when (o.optInt("k")) {
                        2 -> "★★ 课表"
                        1 -> "★ 课表"
                        else -> "框架${o.optInt("d") + 1}"
                    }
                    out += Triple("$mark | $label", u, mark)
                }
            }
            links = out
            // 登录后的菜单动辄上百条,不过滤的话「个人课表」会被淹没。
            // 只有确实存在课表类入口时才默认过滤,否则退回显示全部。
            onlyScheduleLinks = out.any { it.third.startsWith("★") }
            showLinks = true
            val taps = out.count { it.third.startsWith("★") }
            status = when {
                out.isEmpty() ->
                    "没找到可点的入口。可能页面还没加载完,或菜单是脚本动态生成的 —— " +
                        "点「重载」再试,或用「排错」把源码发我。"
                taps > 0 ->
                    "找到 $taps 个课表入口。点带 ★ 的那条(优先「个人课表」)跳过去," +
                        "再点右下「提取本页课表」。"
                else ->
                    "找到 ${out.size} 个入口,但都不含「课表」字样。" +
                        "先点「重载」;仍如此就关掉「只看课表」在完整清单里找。"
            }
        }
    }

    /**
     * 白屏排错:把当前 URL / 标题 / 状态 / JS 报错 + **整页源码**一次性复制到剪贴板。
     *
     * 内置浏览器里"白屏"从外面完全看不出原因,有了这段源码就能判断到底是
     * frameset 没加载、脚本报错,还是服务器返回了错误页。也是唯一能远程定位的办法。
     */
    fun copyDiagnostics() {
        status = "正在收集排错信息…"
        webView.evaluateJavascript(DIAG_JS) { raw ->
            val json = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull()
            val o = runCatching { org.json.JSONObject(json ?: "") }.getOrNull()
            val sb = StringBuilder()
            sb.appendLine("URL: ").appendLine(url)
            sb.appendLine("TITLE: ").appendLine(pageTitle)
            sb.appendLine("STATUS: ").appendLine(status)
            sb.appendLine(
                "LAYOUT: ${if (desktopLayout) "桌面(宽视口)" else "手机"}" +
                    " / 软件渲染=${if (softwareRender) "开" else "关"}"
            )
            sb.appendLine("JS/资源问题(${troubles.size}):")
            troubles.forEach { sb.appendLine("  - $it") }
            sb.appendLine("tables=${o?.optInt("tables")} frames=${o?.optInt("frames")} " +
                "textLen=${o?.optInt("textLen")} htmlLen=${o?.optString("htmlLen")}")
            // 每个框架"画出来多大"是判断白屏的关键:能区分"没加载出来"和"加载了但被压成 0 高"。
            sb.appendLine("---- 框架明细 ----")
            sb.appendLine(o?.optString("detail").orEmpty())
            sb.appendLine("---- HTML ----")
            sb.append(o?.optString("html").orEmpty())
            val txt = sb.toString()
            val ok = runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("web-diag", txt))
                true
            }.getOrDefault(false)
            if (ok) {
                status = "排错信息已复制(${txt.length} 字)。粘贴发给我就能定位白屏原因。"
                Toast.makeText(context, "已复制排错信息", Toast.LENGTH_SHORT).show()
            } else {
                status = "复制失败,请重试。"
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // 顶部只留**一条**工具条 —— 原来地址栏 + 预设按钮 + 状态文字要占掉小半屏,
            // 网页被挤成一条,又"最上面一块很突兀"。现在地址栏默认收起。
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 2.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "教务导入",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                // 导航:这个教务系统全靠 frame 一层层往里跳,白屏时用户完全不知道
                // 自己停在哪一层 —— 有后退/前进至少能自己退回来,不用关掉重进。
                IconButton(
                    onClick = { runCatching { webView.goBack() } },
                    enabled = canBack
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "后退",
                        tint = if (canBack) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    )
                }
                IconButton(
                    onClick = { runCatching { webView.goForward() } },
                    enabled = canForward
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "前进",
                        tint = if (canForward) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    )
                }
                IconButton(onClick = { runCatching { webView.reload() } }) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "重新加载",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { showAddress = !showAddress }) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = "网址与预设",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "关闭")
                }
            }
            if (showAddress) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("教务系统网址") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        showAddress = false
                        runCatching { webView.loadUrl(url.trim()) }
                    }) { Text("打开") }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WEB_PRESETS.forEach { (label, preset) ->
                        FilterChip(
                            selected = url == preset,
                            onClick = {
                                url = preset
                                showAddress = false
                                runCatching { webView.loadUrl(preset) }
                            },
                            label = { Text(label) }
                        )
                    }
                }
                // 白屏时最有用的对照实验:同一个网址丢给手机自带浏览器。
                // 那边正常 ⇒ 问题在我们这个 WebView;那边也白 ⇒ 是教务系统自己的问题。
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "白屏时可用系统浏览器打开同一页面做对照。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }.onFailure {
                            Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("用手机浏览器打开") }
                }
                // 白屏兜底之二:强制软件渲染。部分机型/内核上"有内容但不显示"
                // 是硬件加速合成的问题,关掉它就能正常画出来。
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "白屏兜底:强制软件渲染,滚动会稍慢。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        softwareRender = !softwareRender
                        runCatching {
                            webView.setLayerType(
                                if (softwareRender) android.view.View.LAYER_TYPE_SOFTWARE
                                else android.view.View.LAYER_TYPE_NONE,
                                null
                            )
                        }
                        status = if (softwareRender) {
                            "已开启软件渲染。若画面仍空白,请点右上「重载」。"
                        } else {
                            "已关闭软件渲染。"
                        }
                    }) { Text(if (softwareRender) "软件渲染:开" else "软件渲染:关") }
                }
            }
            // 状态 + 两个"绕过画面"的工具。白屏时画面靠不住,这两个按钮必须**常驻可点**,
            // 所以放在这一行里,而不是收进需要展开的地址面板。
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                // 画面白着也能操作:把各框架里的菜单入口列出来直接跳。
                TextButton(onClick = { loadLinks() }) {
                    Text("页面链接", style = MaterialTheme.typography.bodySmall)
                }
                // 一键在页面里找「课表」入口直接跳(常用,所以留在常驻行里)
                TextButton(onClick = { openSchedulePage() }) {
                    Text("找课表", style = MaterialTheme.typography.bodySmall)
                }
                // 老 frameset 在桌面版式下可能整页不渲染;两种版式都留手动开关。
                TextButton(onClick = {
                    desktopLayout = !desktopLayout
                    applyLayoutMode(webView, desktopLayout)
                    status = "已切到「${if (desktopLayout) "桌面" else "手机"}版式」,正在重载…"
                    runCatching { webView.reload() }
                }) {
                    Text(
                        if (desktopLayout) "桌面版式" else "手机版式",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            AndroidView(
                factory = { webView },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "只读取页面上的表格文字,账号密码不会离开这台手机。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                // 白屏时点它:把页面源码和 JS 报错复制出来。
                TextButton(onClick = { copyDiagnostics() }) { Text("排错") }
                Button(onClick = { runExtract() }) { Text("提取本页课表") }
            }

            // 「页面链接」整屏清单:白屏时的逃生通道。点一条即在 WebView 里打开。
            if (showLinks) {
                androidx.compose.ui.window.Dialog(
                    onDismissRequest = { showLinks = false },
                    properties = androidx.compose.ui.window.DialogProperties(
                        usePlatformDefaultWidth = false
                    )
                ) {
                    Surface(
                        Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding()
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "页面链接(${links.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { showLinks = false }) {
                                    Icon(Icons.Default.Close, contentDescription = "关闭")
                                }
                            }
                            Text(
                                "已按「最像课表页」排好序:★★ 课表 = 个人课表 / 我的课表这类。" +
                                    "点一条就会在当前浏览器里打开它;到了课表页,再点右下「提取本页课表」。" +
                                    "画面白着也照样能用 —— 读取只看页面内容,不要求画面显示正常。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = onlyScheduleLinks,
                                    onClick = { onlyScheduleLinks = !onlyScheduleLinks },
                                    label = { Text("只看课表类") }
                                )
                            }
                            if (links.isEmpty()) {
                                Text(
                                    "没找到可点的入口。可能是这一页还没加载完," +
                                        "或菜单由脚本动态生成。回到页面点「重载」再试一次。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp)
                                )
                            } else {
                                // 默认只看课表类:登录后的菜单动辄上百条,
                                // 不过滤的话「个人课表」会被淹没在里面。
                                val shown = if (onlyScheduleLinks) {
                                    links.filter { it.third.startsWith("★") }
                                } else {
                                    links
                                }
                                if (shown.isEmpty()) {
                                    Text(
                                        "清单里没有含「课表」字样的入口。关掉上面的「只看课表类」" +
                                            "看完整清单,或回到页面点「重载」。",
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp)
                                    )
                                }
                                LazyColumn(
                                    Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                ) {
                                    itemsIndexed(shown) { _, item ->
                                        val isTable = item.third.startsWith("★")
                                        Column(
                                            Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    showLinks = false
                                                    // 只跳转,不做任何自动提取 —— 点哪条去哪条,
                                                    // 要不要解析由用户回到页面后自己决定。
                                                    status = "正在打开:${item.first}"
                                                    runCatching { webView.loadUrl(item.second) }
                                                }
                                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                item.first,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (isTable) FontWeight.Medium
                                                else FontWeight.Normal,
                                                color = if (isTable) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                item.second,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 教务系统入口。
 *
 * 山东第一医科大学用的是**优慕课在线教育**(原清华教育在线 THEOL 平台,
 * 登录页自己写着 "Copyright2017©优慕课在线教育技术支持"):
 * 学校主页与教务部官网上的「学生教务入口」都指向 `jwc.sdfmu.edu.cn/academic/`。
 * 该入口是 302 链:`/academic/` → `/academic/common/security/login.jsp` → `affairLogin.jsp`(登录页)。
 * 登录是 JS 拼 `j_acegi_security_check?j_username=..&j_password=<AES>&j_captcha=..` 后跳转,
 * **带验证码**,所以只能由用户手动登录。
 */
private val WEB_PRESETS = listOf(
    "山一大教务" to "https://jwc.sdfmu.edu.cn/academic/",
    "教务部官网" to "https://jwc.sdfmu.edu.cn/"
)

/**
 * 桌面版 UA。
 *
 * 教务系统的课表页是给电脑浏览器做的:用手机 UA 访问时,有的学校会重定向到
 * "请使用电脑访问"的提示页,有的给一个砍掉表格的极简版 —— 两种情况都拿不到课表。
 * 伪装成桌面 Chrome 才能拿到完整版式。
 */
private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

/**
 * 切换「桌面版式(宽视口)」与「手机版式」。
 *
 * 为什么必须留这个开关:优慕课登录后的首页是 `index_frame.jsp` 里套一个
 * `frameset_index.jsp`。实机排错显示——**DOM 里有 7 个框架、448 字文本,
 * 但每个框架渲染出来的高度都是 0**(见 `RENDER_PROBE_JS`)。
 * 这正是老式 frameset 页面在"按 980px 宽视口缩放"模式下的典型失效方式,
 * 换成手机版式(布局视口 = 设备宽度)通常就正常了。
 * 两个版式各有所长,所以做成**实时开关**,不让用户重新打包。
 *
 * 注意:改完必须重载页面才生效(调用方负责 `reload()`)。
 */
private fun applyLayoutMode(webView: WebView, desktop: Boolean) {
    runCatching {
        // 这两个开关一起决定"布局视口"怎么算:
        // true  → 页面按 980px 宽排版再整体缩放(桌面版式);
        // false → 布局视口就是设备宽度(手机版式),老 frameset 页面靠它才画得出来。
        webView.settings.useWideViewPort = desktop
        webView.settings.loadWithOverviewMode = desktop
    }
}

/**
 * 「这一页到底有没有内容、框架画出来多大」探针。
 *
 * 白屏是最难远程定位的故障。这里刻意把**渲染尺寸**一起量回来:
 * 因为排错实测发现,优慕课登录后的 `index_frame.jsp` 是"内容在 DOM 里、
 * 画面却是白的" —— 光看文字长度分不清"没加载"和"加载了但没画出来",
 * 而 `getBoundingClientRect()` 的高度能一眼看出来。
 */
private const val RENDER_PROBE_JS = """
(function () {
  var textLen = 0, tables = 0, framesets = 0, rects = [];
  function walk(doc, depth) {
    if (!doc || depth > 6) { return; }
    try { if (doc.body && doc.body.innerText) { textLen += doc.body.innerText.replace(/\s/g, '').length; } } catch (e) { }
    try { tables += doc.querySelectorAll('table').length; } catch (e) { }
    // 老式 <frameset> 布局:Chromium 内核早已不再渲染它。
    // 统计出来就能直接判定"这个白屏没救,不用再折腾画面了"。
    try { framesets += doc.querySelectorAll('frameset').length; } catch (e) { }
    var fs = doc.querySelectorAll('iframe,frame');
    for (var i = 0; i < fs.length; i++) {
      var w = 0, h = 0;
      try { var r = fs[i].getBoundingClientRect(); w = Math.round(r.width); h = Math.round(r.height); } catch (e) { }
      rects.push({ w: w, h: h });
      try { walk(fs[i].contentDocument, depth + 1); } catch (e) { }
    }
  }
  walk(document, 0);
  var vh = window.innerHeight || 0;
  var clientH = document.documentElement ? document.documentElement.clientHeight : -1;
  return JSON.stringify({
    textLen: textLen, frames: rects.length, tables: tables, framesets: framesets,
    vw: window.innerWidth || 0, vh: vh, clientH: clientH,
    rects: rects
  });
})()
"""

/**
 * 白屏排错用的探针:整页源码 + 每个框架的**渲染尺寸/标题/文本量** + 视口尺寸。
 *
 * 优慕课这类系统登录后是 **frameset**(左菜单 + 右内容)套在 `index_frame.jsp` 的
 * 单 iframe 里,外面看就是一片白。光看源码分不清三种情况:
 * ① 框架没加载;② 加载了但被压成 0 高;③ 服务器给了错误页。
 * 把每个框架的 `宽x高 + 标题 + 文本长度` 列出来,一次就能分辨。
 */
private const val DIAG_JS = """
(function () {
  function count(doc, out, depth) {
    if (!doc || depth > 6) { return; }
    try { out.tables += doc.querySelectorAll('table').length; } catch (e) { }
    try { if (doc.body && doc.body.innerText) { out.textLen += doc.body.innerText.replace(/\s/g, '').length; } } catch (e) { }
    var fs = doc.querySelectorAll('iframe,frame');
    out.frames += fs.length;
    for (var i = 0; i < fs.length; i++) {
      var el = fs[i], w = 0, h = 0, u = '', t = '(no-doc)', tx = -1;
      try { var r = el.getBoundingClientRect(); w = Math.round(r.width); h = Math.round(r.height); } catch (e) { }
      try { u = String(el.src || el.getAttribute('src') || '').substring(0, 100); } catch (e) { }
      try {
        var d2 = el.contentDocument;
        if (d2) { t = d2.title || '(no-title)'; tx = (d2.body && d2.body.innerText) ? d2.body.innerText.replace(/\s/g, '').length : -1; }
      } catch (e) { t = '(跨域/被拦)'; }
      out.detail.push('  框架' + (depth + 1) + '-' + (i + 1) + ' ' + w + 'x' + h +
        ' text=' + tx + ' title=' + t + ' src=' + u);
      try { count(el.contentDocument, out, depth + 1); } catch (e) { }
    }
  }
  var o = { tables: 0, frames: 0, textLen: 0, detail: [] };
  count(document, o, 0);
  var html = '';
  try { html = document.documentElement.outerHTML || ''; } catch (e) { }
  if (html.length > 20000) { html = html.substring(0, 20000) + '\n...[截断]'; }
  var de = document.documentElement;
  var head = 'viewport=' + window.innerWidth + 'x' + window.innerHeight +
    ' clientH=' + (de ? de.clientHeight : -1) +
    ' scrollH=' + (de ? de.scrollHeight : -1) +
    ' ua=' + (navigator.userAgent || '');
  return JSON.stringify({
    tables: o.tables, frames: o.frames, textLen: o.textLen,
    detail: head + '\n' + o.detail.join('\n'),
    htmlLen: html.length, html: html
  });
})()
"""

/**
 * 在页面里找标着「课表」的入口。
 *
 * 登录之后的菜单层级各家不同(信息查询 / 学生选课 / 我的课表…),
 * 与其让用户自己一层层翻,不如把页面里所有带"课表"字样的入口找出来。要点:
 * - 递归进 iframe/frame —— 优慕课的菜单就在单独的 frame 里;
 * - **不能只看 `<a href>`**:这类系统大量用 `onclick="openWin('/academic/xxx.do')"`
 *   或 `javascript:queryCourseTable('1')`,href 为空或是 `javascript:` 开头 ——
 *   老写法会把它们全部跳过,于是"怎么点都找不到课表";
 * - 从 onclick / href 里把引号包着的路径抠出来。
 */
private const val FIND_SCHEDULE_LINK_JS = """
(function () {
  function pickUrl(el, doc) {
    var h = el.getAttribute('href') || '';
    var oc = el.getAttribute('onclick') || '';
    var base = doc.baseURI || location.href;
    var cand = [h, oc];
    for (var i = 0; i < cand.length; i++) {
      var s = cand[i];
      if (!s) { continue; }
      var m = s.match(/['"]([^'"]{2,300})['"]/);
      if (m) { s = m[1]; } else { s = s.replace(/^javascript:/i, '').trim(); }
      if (!s || s.indexOf('javascript') === 0 || s.charAt(0) === '#') { continue; }
      if (s.indexOf('http') !== 0) {
        try { s = new URL(s, base).href; } catch (e) { continue; }
      }
      return s;
    }
    return '';
  }
  function scan(doc, out) {
    if (!doc) { return; }
    var els = doc.querySelectorAll('a,li,span,td,input,div');
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      // 用 textContent 而不是 innerText:innerText 会触发布局计算,
      // 菜单 frame 里几百个节点下来会卡住主线程。
      var t = (el.textContent || '').replace(/\s+/g, '');
      var v = (el.tagName === 'INPUT') ? (el.value || '') : '';
      var label = t.length > 0 ? t : v;
      if (label.length === 0 || label.length > 12 || label.indexOf('课表') < 0) { continue; }
      // 只认"叶子"节点,免得把整个菜单容器也算进去。
      if (el.children && el.children.length > 2) { continue; }
      var u = pickUrl(el, doc);
      if (u) { out.push({ t: label, h: u }); }
    }
    var fs = doc.querySelectorAll('iframe,frame');
    for (var j = 0; j < fs.length; j++) {
      try { scan(fs[j].contentDocument, out); } catch (e) { }
    }
  }
  var out = [];
  scan(document, out);
  return JSON.stringify(out);
})()
"""

/**
 * 把页面**各框架**里所有可点的入口列出来(白屏时的"眼睛")。
 *
 * 为什么必须有这个:排错实测表明,这个教务系统登录后的首页会出现
 * "DOM 里有内容、画面却全白"的情况 —— 此时"看着屏幕点菜单"这条路直接断了。
 * 但 DOM 是好的,所以把链接抠出来列成清单,照样能跳到课表页。
 *
 * 与「找课表页」的区别:那个只挑含"课表"二字的最短链接直接跳;
 * 这个把**全部**入口列给用户,含"课表"的排最前(供自动跳转失灵时兜底)。
 */
private const val LIST_LINKS_JS = """
(function () {
  function pick(el, doc) {
    var h = el.getAttribute('href') || '';
    var oc = el.getAttribute('onclick') || '';
    var base = doc.baseURI || location.href;
    var cand = [h, oc];
    for (var i = 0; i < cand.length; i++) {
      var s = cand[i];
      if (!s) { continue; }
      var m = s.match(/['"]([^'"]{2,300})['"]/);
      if (m) { s = m[1]; } else { s = s.replace(/^javascript:/i, '').trim(); }
      if (!s || s.indexOf('javascript') === 0 || s.charAt(0) === '#') { continue; }
      if (s.indexOf('http') !== 0) {
        try { s = new URL(s, base).href; } catch (e) { continue; }
      }
      return s;
    }
    return '';
  }
  var out = [];
  function scan(doc, depth) {
    if (!doc || depth > 5) { return; }
    var els = doc.querySelectorAll('a,li,span,td,input,div,button');
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      var t = (el.textContent || '').replace(/\s+/g, '');
      var v = (el.tagName === 'INPUT' || el.tagName === 'BUTTON') ? (el.value || '') : '';
      var label = (t.length > 0 ? t : v).replace(/\s+/g, '');
      if (label.length === 0 || label.length > 16) { continue; }
      // 只认"叶子"节点,免得把整个菜单容器当成一个入口。
      if (el.children && el.children.length > 2) { continue; }
      var u = pick(el, doc);
      if (!u) { continue; }
      // k 分三档,让「个人课表 / 我的课表」这类**真正的课表页**排到最前面:
      // 登录后的菜单动辄上百条,只按"含课表"排的话目标仍会被淹没。
      var k = 0;
      if (label.indexOf('课表') >= 0) {
        k = /个人|我的|学生|班级|本班|本学期/.test(label) ? 2 : 1;
      }
      out.push({ t: label, u: u, d: depth, k: k });
    }
    var fs = doc.querySelectorAll('iframe,frame');
    for (var j = 0; j < fs.length; j++) {
      try { scan(fs[j].contentDocument, depth + 1); } catch (e) { }
    }
  }
  scan(document, 0);
  var seen = {}, uniq = [];
  for (var i = 0; i < out.length; i++) {
    var key = out[i].t + '|' + out[i].u;
    if (seen[key]) { continue; }
    seen[key] = 1;
    uniq.push(out[i]);
    if (uniq.length >= 400) { break; }
  }
  uniq.sort(function (a, b) {
    return (b.k - a.k) || (a.d - b.d) || (a.t.length - b.t.length);
  });
  return JSON.stringify(uniq);
})()
"""

/**
 * 把页面上每张表格按 rowspan/colspan **展开成完整矩阵**再交给 Kotlin。
 *
 * 展开是必要的:课表里"第一大节"这类合并单元格如果原样传过去,
 * 行列对应关系就断了 —— 而"哪个格子属于星期几"正是整件事的关键。
 */
private const val EXTRACT_TABLES_JS = """
(function () {
  function matrix(table) {
    var rows = table.rows, mat = [], r, c, k;
    for (r = 0; r < rows.length; r++) {
      if (!mat[r]) { mat[r] = []; }
      c = 0;
      var cells = rows[r].cells;
      for (k = 0; k < cells.length; k++) {
        var td = cells[k];
        while (mat[r][c] !== undefined) { c++; }
        var rs = td.rowSpan || 1, cs = td.colSpan || 1;
        var txt = (td.innerText || td.textContent || '').replace(/\u00a0/g, ' ');
        txt = txt.split('\n').map(function (x) { return x.trim(); })
                 .filter(function (x) { return x.length > 0; }).join('\n');
        for (var i = 0; i < rs; i++) {
          if (!mat[r + i]) { mat[r + i] = []; }
          for (var j = 0; j < cs; j++) { mat[r + i][c + j] = txt; }
        }
        c += cs;
      }
    }
    var w = 0;
    for (r = 0; r < mat.length; r++) { if (mat[r].length > w) { w = mat[r].length; } }
    for (r = 0; r < mat.length; r++) {
      if (!mat[r]) { mat[r] = []; }
      for (c = 0; c < w; c++) { if (mat[r][c] === undefined) { mat[r][c] = ''; } }
    }
    return mat;
  }
  var tables = [];
  // 教务系统的课表常常嵌在同域 iframe 里(正方、强智的经典版式),
  // 只扫顶层 document 会一张表都找不到 —— 递归进 iframe 一起收集。
  function collectTables(doc, out) {
    if (!doc) { return; }
    var ts = doc.querySelectorAll('table');
    for (var i = 0; i < ts.length; i++) {
      try { out.push(matrix(ts[i])); } catch (e) { }
    }
    var fs = doc.querySelectorAll('iframe,frame');
    for (var j = 0; j < fs.length; j++) {
      try { collectTables(fs[j].contentDocument, out); } catch (e) { }
    }
  }
  collectTables(document, tables);

  var text = '';
  function collectText(doc) {
    if (!doc) { return; }
    if (doc.body && doc.body.innerText) { text += doc.body.innerText + '\n'; }
    var fs = doc.querySelectorAll('iframe,frame');
    for (var j = 0; j < fs.length; j++) {
      try { collectText(fs[j].contentDocument); } catch (e) { }
    }
  }
  collectText(document);

  return JSON.stringify({ tables: tables, text: text });
})()
"""

private fun createImageUri(context: Context): Uri {
    val file = File(context.cacheDir, "import_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

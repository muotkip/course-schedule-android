package com.hetao.schedule.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hetao.schedule.data.repository.SettingsRepository
import com.hetao.schedule.export.IcsExporter
import com.hetao.schedule.ocr.LlmParser
import com.hetao.schedule.ui.theme.colorFor
import com.hetao.schedule.widget.TodayPlan
import com.hetao.schedule.widget.TodayPlanner
import com.hetao.schedule.widget.WidgetCourse
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onEditTimes: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }

    val sectionTimes by viewModel.sectionTimes.collectAsState()
    val remindBefore by viewModel.remindBeforeMin.collectAsState()
    val dndEnabled by viewModel.dndEnabled.collectAsState()
    val dndStart by viewModel.dndStartHour.collectAsState()
    val dndEnd by viewModel.dndEndHour.collectAsState()
    val showWeekend by viewModel.showWeekend.collectAsState()
    val showTeacher by viewModel.showTeacher.collectAsState()
    val dim by viewModel.dimNonCurrentWeek.collectAsState()

    val llmEnabled by viewModel.llmEnabled.collectAsState()
    val llmBaseUrl by viewModel.llmBaseUrl.collectAsState()
    val llmApiKey by viewModel.llmApiKey.collectAsState()
    val llmModel by viewModel.llmModel.collectAsState()
    val llmTest by viewModel.llmTest.collectAsState()

    val widgetState by viewModel.widgetState.collectAsState()
    val previewPlan by viewModel.previewPlan.collectAsState()

    // 每次进设置页都对齐一次小组件状态与预览
    LaunchedEffect(Unit) {
        viewModel.refreshWidgetState(context)
        viewModel.loadPreview(context)
    }

    val times = sectionTimes.ifEmpty { SettingsRepository.DEFAULT_SECTION_TIMES }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {

            // 提醒
            SectionCard("上课提醒") {
                Text(
                    "提前提醒时间",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 5, 10, 15, 20, 30).forEach { m ->
                        FilterChip(
                            selected = remindBefore == m,
                            onClick = { viewModel.setRemindBefore(m) },
                            label = { Text(if (m == 0) "准点" else "${m}分") }
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                SwitchRow(
                    title = "免打扰时段",
                    subtitle = "该时段内不推送上课提醒",
                    checked = dndEnabled,
                    onCheckedChange = viewModel::setDndEnabled
                )
                if (dndEnabled) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = dndStart.toString(),
                            onValueChange = {
                                viewModel.setDndStart(it.filter(Char::isDigit).toIntOrNull()?.coerceIn(0, 23) ?: 23)
                            },
                            label = { Text("开始(时)") },
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(12.dp))
                        OutlinedTextField(
                            value = dndEnd.toString(),
                            onValueChange = {
                                viewModel.setDndEnd(it.filter(Char::isDigit).toIntOrNull()?.coerceIn(0, 23) ?: 7)
                            },
                            label = { Text("结束(时)") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 显示
            SectionCard("课表显示") {
                SwitchRow("显示周末", "周六、周日列是否展示", showWeekend, viewModel::setShowWeekend)
                SwitchRow("显示教师", "课程卡片上显示教师姓名", showTeacher, viewModel::setShowTeacher)
                SwitchRow(
                    "置灰非本周课程",
                    "不属于当前周次范围的课程以灰色显示(仅在查看对应周时生效)",
                    dim,
                    viewModel::setDimNonCurrentWeek
                )
                OutlinedButton(
                    onClick = onEditTimes,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("修改上课时间 (当前 ${times.size} 节)")
                }
                Text(
                    "左列时间应填教务系统的实际作息;点击课表左侧的节次号也可直接进入。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 桌面小组件
            SectionCard("桌面小组件") {
                Text(
                    "在桌面上显示今天还剩哪些课。上完的课会自动消失,不用手动整理。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                WidgetPreview(previewPlan ?: TodayPlanner.plan(emptyList(), emptyList(), null))
                // 一键添加的结果必须**留在界面上**。原来只用 Toast 一闪而过,
                // 而国产桌面最常见的失败姿态是"接口说成功、桌面毫无反应" ——
                // 用户看到的就是"点了按钮没反应",也没有任何可照做的下一步。
                var pinHint by remember { mutableStateOf("") }
                var showManual by remember { mutableStateOf(false) }
                // 请求发出后到桌面真正多出小组件之间有一段等待,期间按钮要禁掉,
                // 否则连点会往桌面塞好几个。
                var pinPending by remember { mutableStateOf(false) }
                val manualSteps = remember { widgetManualSteps() }

                Button(
                    onClick = {
                        if (pinPending) return@Button
                        when (val r = viewModel.requestPinWidget(context)) {
                            is PinResult.Requested -> {
                                pinPending = true
                                pinHint = "已向桌面发出添加请求,正在等桌面响应…" +
                                    "(若弹出系统确认框,请点「添加」)"
                                // 接口说成功 ≠ 桌面上真的多了。而且有的桌面会先弹一个
                                // 确认框、用户要想几秒 —— 上一版只回查一次(2 秒),很容易
                                // 把"还在等你点确认"误判成"桌面没响应"。这里分几档轮询,
                                // 最多等约 14 秒,期间界面上一直显示"等待中"。
                                scope.launch {
                                    var n = 0
                                    for (wait in listOf(1500L, 2500L, 4000L, 6000L)) {
                                        delay(wait)
                                        n = viewModel.widgetCountNow(context)
                                        if (n > 0) break
                                    }
                                    viewModel.refreshWidgetState(context)
                                    pinPending = false
                                    if (n == 0) {
                                        pinHint = "系统没有响应这次添加请求(部分国产桌面会静默忽略)。" +
                                            "请按下面的手动步骤添加,一定能成功。"
                                        showManual = true
                                    } else {
                                        pinHint = "✓ 添加成功,桌面上已有 $n 个小组件。"
                                        showManual = false
                                    }
                                }
                            }
                            is PinResult.NotSupported -> {
                                pinHint = "当前桌面不支持「一键添加」。请按下面的手动步骤添加,30 秒就能搞定。"
                                showManual = true
                            }
                            is PinResult.Error -> {
                                pinHint = "添加请求出错:${r.message}。请按下面的手动步骤添加。"
                                showManual = true
                            }
                        }
                    },
                    enabled = !pinPending,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when {
                            pinPending -> "正在等待桌面响应…"
                            widgetState.added > 0 -> "再添加一个小组件"
                            else -> "添加到桌面"
                        }
                    )
                }
                Text(
                    when {
                        widgetState.added > 0 -> "✓ 桌面上已有 ${widgetState.added} 个小组件"
                        !widgetState.listedByLauncher ->
                            "桌面还没识别到这个小组件。请先在系统设置里确认本应用已安装完成,再重开桌面。"
                        widgetState.pinSupported -> "还没添加。点上面的按钮即可,无需退出 App。"
                        else -> "还没添加。当前桌面不支持一键添加,请用「手动添加步骤」。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (widgetState.added > 0) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (pinHint.isNotBlank()) {
                    Text(
                        pinHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            pinHint.startsWith("✓") -> MaterialTheme.colorScheme.primary
                            pinHint.startsWith("已向") -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.error
                        }
                    )
                }
                // 自检:万一"一键添加"和"手动添加"都还是不行,这几行能把问题
                // 定位到具体是哪一层 —— 不用再靠"点了没反应"这种描述猜。
                val selfCheck = remember(widgetState) { widgetSelfCheck(widgetState) }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 0.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "桌面自检",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                copyToClipboard(context, selfCheck, "自检结果已复制")
                            }) { Text("复制", style = MaterialTheme.typography.bodySmall) }
                        }
                        Text(
                            selfCheck,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = { showManual = !showManual },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (showManual) "收起手动添加步骤" else "手动添加步骤")
                }
                if (showManual) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "在桌面加「今日课程」小组件",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = {
                                    copyToClipboard(
                                        context,
                                        manualSteps.joinToString("\n"),
                                        "添加步骤已复制"
                                    )
                                }) { Text("复制步骤", style = MaterialTheme.typography.bodySmall) }
                            }
                            manualSteps.forEach {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            // 桌面上一个小组件都没有时,"刷新"当然什么都不会变 ——
                            // 老实现默默刷新然后什么都不说,用户看到的就是"刷新也没用"。
                            if (viewModel.widgetCountNow(context) == 0) {
                                Toast.makeText(
                                    context,
                                    "桌面上还没有这个小组件,刷新自然不会有什么变化。" +
                                        "请先点上面的「添加到桌面」,或用「手动添加步骤」。",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                viewModel.refreshWidgetNow(context)
                                Toast.makeText(context, "已重算并刷新小组件", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("立即刷新") }
                    if (!widgetState.exactAlarm) {
                        OutlinedButton(
                            onClick = { viewModel.openExactAlarmSettings(context) },
                            modifier = Modifier.weight(1f)
                        ) { Text("开启精确定时") }
                    }
                }
                if (!widgetState.exactAlarm) {
                    Text(
                        "系统没给精确定时权限,小组件仍会正常更新,只是可能比课程结束晚几分钟。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "省电说明:小组件不轮询。它只在**下一门课开始 / 上一门课结束 / 过零点**这几个时刻醒来," +
                        "平时一天 2~6 次,没课的日子只醒 1 次;而且用的是不唤醒 CPU 的闹钟 ——" +
                        "反正只有亮屏才看得到它,等设备自然醒来再刷新就够。桌面上没有小组件时,完全不后台运行。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 大模型
            SectionCard("AI 辅助解析(可选)") {
                SwitchRow(
                    "启用 AI 辅助解析",
                    "本地规则识别不准时,可在导入页让大模型对照原文逐格复核,或直接重新解析",
                    llmEnabled,
                    viewModel::setLlmEnabled
                )
                if (llmEnabled) {
                    Text(
                        "① 选择服务商(自动填好接口地址与模型)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LlmParser.PRESETS.chunked(2).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            row.forEach { p ->
                                FilterChip(
                                    selected = llmBaseUrl.trim().trimEnd('/') == p.baseUrl.trimEnd('/') &&
                                        llmModel == p.model,
                                    onClick = { viewModel.applyPreset(p.baseUrl, p.model) },
                                    label = { Text(p.label, maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Text(
                        LlmParser.PRESETS.firstOrNull {
                            llmBaseUrl.trim().trimEnd('/') == it.baseUrl.trimEnd('/')
                        }?.hint ?: "也可手动填写下方任意 OpenAI 兼容接口",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text(
                        "② 填写密钥",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = llmBaseUrl,
                        onValueChange = viewModel::setLlmBaseUrl,
                        label = { Text("接口地址 (BaseUrl)") },
                        placeholder = { Text("https://api.deepseek.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = llmApiKey,
                        onValueChange = viewModel::setLlmApiKey,
                        label = { Text("API Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = llmModel,
                        onValueChange = viewModel::setLlmModel,
                        label = { Text("模型名称") },
                        placeholder = { Text("deepseek-chat") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "模型名必须与服务商一致:DeepSeek → deepseek-chat / deepseek-reasoner;" +
                            "通义 → qwen-plus;智谱 → glm-4-flash;Kimi → moonshot-v1-8k。" +
                            "填了不存在的模型名,接口会直接返回 400。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text(
                        "③ 验证配置",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = { viewModel.testLlmConnection() },
                        enabled = llmTest !is LlmTestState.Testing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (llmTest is LlmTestState.Testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.width(16.dp).height(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("正在测试…")
                        } else {
                            Text("测试连接")
                        }
                    }
                    when (val t = llmTest) {
                        is LlmTestState.Ok -> Text(
                            "✓ 连接正常(模型回复:${t.echo})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        is LlmTestState.Fail -> Text(
                            "✗ ${t.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        else -> Unit
                    }
                    Text(
                        "只上传识别出的**文字**,不上传图片本身;启用后导入页会出现「AI 复核」与「AI 重新解析」两个按钮。" +
                            "若无法连接,先确认手机能访问该服务商(国内直连的 DeepSeek / 通义 / 智谱 / Kimi 最省事)。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 导出
            SectionCard("导出与分享") {
                Button(
                    onClick = {
                        scope.launch {
                            val uri = viewModel.exportCurrentWeekImage(context)
                            Toast.makeText(
                                context,
                                if (uri != null) "课表长图已保存到相册" else "导出失败",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("导出本周课表长图") }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val uri = viewModel.exportIcs(context)
                            if (uri != null) {
                                context.startActivity(IcsExporter.shareIntent(context, uri).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                })
                            } else {
                                Toast.makeText(context, "导出失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("导出日历文件 (.ics)") }
            }

            // 数据管理
            SectionCard("数据管理") {
                OutlinedButton(
                    onClick = { confirmClear = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text("清空本学期课程") }
                Text(
                    "识别结果不理想时,先清空再重新导入截图。导入页默认会「替换本学期原有课表」," +
                        "多次导入同一张图也不会再出现重复叠压的卡片。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                "课程表 v2.1 · 本地 OCR 识别,数据全部保存在本机",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 24.dp)
            )
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空本学期课程?") },
            text = { Text("将删除本学期已导入/已添加的全部课程,学期与设置不受影响。此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    viewModel.clearCurrentTermCourses { n ->
                        Toast.makeText(context, "已清空 $n 门课程", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// ---------------- 桌面小组件的引导文案与自检 ----------------

/**
 * 把文本放进剪贴板(引导步骤、自检结果都要能一整段发给别人/自己留着看)。
 */
private fun copyToClipboard(context: Context, text: String, toast: String) {
    val ok = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("schedule-widget", text))
        true
    }.getOrDefault(false)
    Toast.makeText(context, if (ok) toast else "复制失败", Toast.LENGTH_SHORT).show()
}

/**
 * 按机型给「添加小组件」的手动步骤。
 *
 * 各家桌面的入口位置差别很大:小米叫「添加工具」、华为/荣耀叫「窗口小工具」、
 * OPPO/vivo 又叫「小组件 / 原子组件」。泛泛写一句"长按桌面找小组件",
 * 用户在自己手机上对不上号 —— 这里直接按 `Build.MANUFACTURER` 说清楚该点哪个词。
 */
private fun widgetManualSteps(): List<String> {
    val brand = Build.MANUFACTURER.orEmpty().lowercase()
    val entry = when {
        brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ->
            "「添加工具」→ 切到上面的「小部件 / 小组件」一栏"
        brand.contains("huawei") -> "「窗口小工具」→ 左右翻到「课程表」那一页"
        brand.contains("honor") -> "「窗口小工具」或「桌面小工具」→ 找到「课程表」"
        brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme") ->
            "「卡片 / 小组件」→ 选择应用「课程表」"
        brand.contains("vivo") || brand.contains("iqoo") ->
            "「桌面挂件 / 原子组件」→ 找到「课程表」"
        brand.contains("samsung") -> "「小组件」→ 选择应用「课程表」"
        else -> "「小组件 / 窗口小工具 / 桌面工具」→ 找到应用「课程表」"
    }
    return listOf(
        "1. 回到桌面:按 Home 键,或从屏幕底部上滑(手势导航)。",
        "2. 长按桌面**空白处**,等底部弹出菜单;桌面太满就改用**双指捏合**。",
        "3. 点 $entry。",
        "4. 列表里找到应用「课程表」(我们只有一个小部件,名字叫「今日课程」)。",
        "5. 按住「今日课程」拖到桌面空白处松手;拉成 4×3 左右最贴合设计。",
        "6. 实在找不到入口?长按某个应用图标 →「更多」,从这里也能进小组件列表。",
        "7. 已经加过一次却看不到?检查它是不是被挤到别的桌面页了,或先删掉旧的再加一次。"
    )
}

/**
 * 小组件的自检结果。
 *
 * 这张单子把"添加失败"拆成四层,每一层都能独立判断 —— 用户只要把这几行发过来,
 * 就能知道是"桌面不支持这个能力""小组件没被桌面收录"(要重装)还是别的。
 */
private fun widgetSelfCheck(s: WidgetState): String = buildString {
    append("已添加 ")
    append(s.added)
    append(" 个 · 桌面支持一键添加:")
    append(if (s.pinSupported) "是" else "否")
    append(" · 桌面清单已收录:")
    append(if (s.listedByLauncher) "是" else "否")
    append(" · 精确定时:")
    append(if (s.exactAlarm) "有" else "无")
    append("\n机型:")
    append(Build.MANUFACTURER)
    append(" ")
    append(Build.MODEL)
    append(" / Android ")
    append(Build.VERSION.RELEASE)
    append(" (API ")
    append(Build.VERSION.SDK_INT)
    append(")")
    append("\n小组件规格:今日课程 4×3 格(min 250×180dp,updatePeriodMillis=0)")
    if (!s.listedByLauncher) {
        append("\n→ 桌面清单里没有这个小组件:多半是这次安装不完整,")
        append("卸载后重新安装一次 APK 即可。")
    }
}

// ---------------- 桌面小组件预览 ----------------

/**
 * 桌面小组件的外观预览。
 *
 * 用真实的今日课表渲染,所见即所得 —— 免得用户添加完才发现"跟想的不一样"。
 * 配色与排版刻意与 [com.hetao.schedule.widget.ScheduleWidget] 保持一致。
 */
@Composable
private fun WidgetPreview(plan: TodayPlan) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFFF8E3EF))
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "课程表",
                color = Color(0xFF45405C),
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp
            )
            Spacer(Modifier.width(8.dp))
            Text(
                TodayPlanner.headerDate(plan.date),
                color = Color(0xFF6E6BB0),
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp
            )
        }

        if (plan.isEmpty) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("( ˘'▽'˘ )", color = Color(0xFF9A93A8), fontSize = 19.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "今天没有课啦",
                    color = Color(0xFF7E7689),
                    fontWeight = FontWeight.Medium,
                    fontSize = 17.sp
                )
            }
        } else {
            Spacer(Modifier.height(10.dp))
            plan.courses.take(3).forEachIndexed { i, c ->
                if (i > 0) Spacer(Modifier.height(6.dp))
                WidgetPreviewRow(c)
            }
        }
    }
}

@Composable
private fun WidgetPreviewRow(c: WidgetCourse) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (c.ongoing) Color(0xA6FFFFFF) else Color(0x73FFFFFF))
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(colorFor(c.colorIndex).bottom)
        )
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    c.name,
                    color = Color(0xFF3F3A52),
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (c.ongoing) {
                    Spacer(Modifier.width(6.dp))
                    Text("进行中", color = Color(0xFF6E6BB0), fontWeight = FontWeight.Bold, fontSize = 9.sp)
                }
            }
            Text(
                buildString {
                    append(c.timeRange)
                    if (c.location.isNotBlank()) append("  ·  ").append(c.location)
                },
                color = Color(0xFF8A8398),
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

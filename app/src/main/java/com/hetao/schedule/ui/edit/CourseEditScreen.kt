package com.hetao.schedule.ui.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hetao.schedule.ui.theme.COURSE_PALETTE
import com.hetao.schedule.ui.theme.colorFor
import kotlinx.coroutines.launch

private val WEEKDAY_SHORT = listOf("一", "二", "三", "四", "五", "六", "日")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseEditScreen(
    courseId: Long,
    viewModel: CourseEditViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(courseId) { viewModel.load(courseId) }

    if (!state.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("加载中…")
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (courseId > 0L) "编辑课程" else "添加课程") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (courseId > 0L) {
                        IconButton(onClick = {
                            scope.launch {
                                if (viewModel.delete()) onBack()
                            }
                        }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "删除",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    IconButton(onClick = {
                        scope.launch {
                            if (viewModel.save()) onBack()
                        }
                    }) {
                        Icon(Icons.Default.Check, contentDescription = "保存")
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
            }

            OutlinedTextField(
                value = state.name,
                onValueChange = { viewModel.update { s -> s.copy(name = it) } },
                label = { Text("课程名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = state.teacher,
                onValueChange = { viewModel.update { s -> s.copy(teacher = it) } },
                label = { Text("教师") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = state.location,
                onValueChange = { viewModel.update { s -> s.copy(location = it) } },
                label = { Text("上课地点") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            FieldLabel("星期")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (d in 1..7) {
                    FilterChip(
                        selected = state.dayOfWeek == d,
                        onClick = { viewModel.update { s -> s.copy(dayOfWeek = d) } },
                        label = { Text(WEEKDAY_SHORT[d - 1]) }
                    )
                }
            }

            FieldLabel("开始节次")
            SectionChips(
                selected = state.startSection,
                onSelect = {
                    viewModel.update { s ->
                        s.copy(
                            startSection = it,
                            endSection = maxOf(it, s.endSection)
                        )
                    }
                }
            )

            FieldLabel("结束节次")
            SectionChips(
                selected = state.endSection,
                onSelect = {
                    viewModel.update { s ->
                        s.copy(
                            endSection = it,
                            startSection = minOf(it, s.startSection)
                        )
                    }
                }
            )

            FieldLabel("周次范围")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.startWeek.toString(),
                    onValueChange = { v ->
                        val n = v.filter(Char::isDigit).toIntOrNull() ?: 1
                        viewModel.update { s -> s.copy(startWeek = n.coerceIn(1, 40)) }
                    },
                    label = { Text("起始周") },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(12.dp))
                OutlinedTextField(
                    value = state.endWeek.toString(),
                    onValueChange = { v ->
                        val n = v.filter(Char::isDigit).toIntOrNull() ?: 20
                        viewModel.update { s -> s.copy(endWeek = n.coerceIn(1, 40)) }
                    },
                    label = { Text("结束周") },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.weekType == 0,
                    onClick = { viewModel.update { s -> s.copy(weekType = 0) } },
                    label = { Text("每周") }
                )
                FilterChip(
                    selected = state.weekType == 1,
                    onClick = { viewModel.update { s -> s.copy(weekType = 1) } },
                    label = { Text("单周") }
                )
                FilterChip(
                    selected = state.weekType == 2,
                    onClick = { viewModel.update { s -> s.copy(weekType = 2) } },
                    label = { Text("双周") }
                )
            }
            OutlinedTextField(
                value = state.weekPattern,
                onValueChange = { v -> viewModel.update { s -> s.copy(weekPattern = v) } },
                label = { Text("周次表达式(留空则用上方范围)") },
                supportingText = {
                    Text("仅在第12、14、16周上课就填 12,14,16;仅双周填 1-16|E")
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            FieldLabel("卡片颜色")
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                COURSE_PALETTE.forEachIndexed { index, c ->
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.verticalGradient(listOf(c.top, c.bottom)))
                            .then(
                                if (state.colorIndex == index) {
                                    Modifier.border(
                                        2.dp,
                                        MaterialTheme.colorScheme.primary,
                                        RoundedCornerShape(10.dp)
                                    )
                                } else Modifier
                            )
                            .clickable { viewModel.update { s -> s.copy(colorIndex = index) } },
                        contentAlignment = Alignment.Center
                    ) {
                        if (state.colorIndex == index) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = c.onBg,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.credit,
                    onValueChange = { viewModel.update { s -> s.copy(credit = it) } },
                    label = { Text("学分") },
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = state.note,
                onValueChange = { viewModel.update { s -> s.copy(note = it) } },
                label = { Text("备注") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("上课提醒", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "课前在设置中指定的时间推送通知",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.remindEnabled,
                    onCheckedChange = { viewModel.update { s -> s.copy(remindEnabled = it) } }
                )
            }

            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    scope.launch { if (viewModel.save()) onBack() }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("保存") }

            if (courseId > 0L) {
                OutlinedButton(
                    onClick = { scope.launch { if (viewModel.delete()) onBack() } },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("删除课程", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SectionChips(selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (i in 1..12) {
            FilterChip(
                selected = selected == i,
                onClick = { onSelect(i) },
                label = { Text("$i") }
            )
        }
    }
}

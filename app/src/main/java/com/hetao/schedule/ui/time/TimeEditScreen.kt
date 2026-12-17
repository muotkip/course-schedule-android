package com.hetao.schedule.ui.time

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.data.repository.SettingsRepository
import com.hetao.schedule.ui.settings.SettingsViewModel
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * 上课时间编辑页。
 *
 * App 里的节次时间必须用**本学校教务系统的真实时间**,否则左列时间、课程详情里的
 * 「上课时段」以及上课提醒都会偏。这里提供:预设一键套用 / 逐节精确改 / 增删节次。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeEditScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val stored by viewModel.sectionTimes.collectAsState()
    val times = stored.ifEmpty { SettingsRepository.DEFAULT_SECTION_TIMES }

    /** 正在编辑的字段:第几节(下标) + 是否开始时间 */
    var editing by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("上课时间") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = {
                        viewModel.setSectionTimes(SettingsRepository.DEFAULT_SECTION_TIMES)
                    }) {
                        Icon(Icons.Default.Restore, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("恢复默认")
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
            Surface(
                shape = RoundedCornerShape(14.dp),
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "这里的时间会用在课表左侧、课程详情和上课提醒上。" +
                        "不同学校作息不同,请按教务系统课表左列的实际时间填写;" +
                        "点击任意时间即可修改。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }

            Text("快速套用", style = MaterialTheme.typography.titleMedium)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsRepository.PRESETS.forEach { (label, slots) ->
                    FilterChip(
                        selected = slots == times,
                        onClick = { viewModel.setSectionTimes(slots) },
                        label = { Text(label) }
                    )
                }
            }

            Text("逐节设置(${times.size} 节)", style = MaterialTheme.typography.titleMedium)

            times.forEachIndexed { idx, slot ->
                SectionTimeRow(
                    slot = slot,
                    onStart = { editing = idx to true },
                    onEnd = { editing = idx to false },
                    onRemove = if (times.size > 1) {
                        {
                            val list = times.toMutableList()
                            list.removeAt(idx)
                            viewModel.setSectionTimes(reindex(list))
                        }
                    } else null
                )
            }

            OutlinedButton(
                onClick = { viewModel.setSectionTimes(reindex(times + nextSlot(times))) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("添加一节")
            }

            Spacer(Modifier.padding(bottom = 24.dp))
        }
    }

    editing?.let { (idx, isStart) ->
        val slot = times.getOrNull(idx)
        if (slot != null) {
            TimePickDialog(
                title = "第 ${slot.index} 节 · ${if (isStart) "开始" else "结束"}时间",
                initial = if (isStart) slot.start else slot.end,
                onDismiss = { editing = null },
                onConfirm = { value ->
                    val list = times.toMutableList()
                    if (idx in list.indices) {
                        list[idx] = if (isStart) list[idx].copy(start = value)
                        else list[idx].copy(end = value)
                        viewModel.setSectionTimes(list)
                    }
                    editing = null
                }
            )
        }
    }
}

@Composable
private fun SectionTimeRow(
    slot: TimeSlot,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    onRemove: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(56.dp)) {
                Column {
                    Text(
                        "第${slot.index}节",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            TimePill(slot.start, onClick = onStart)
            Text(
                "—",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            TimePill(slot.end, onClick = onEnd)

            Spacer(Modifier.weight(1f))

            if (onRemove != null) {
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "删除本节",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TimePill(value: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            value,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val parsed = parseTime(initial)
    val state = rememberTimePickerState(
        initialHour = parsed.first,
        initialMinute = parsed.second,
        is24Hour = true
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimeInput(state = state) },
        confirmButton = {
            TextButton(onClick = { onConfirm(formatTime(state.hour, state.minute)) }) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun parseTime(raw: String): Pair<Int, Int> {
    val parts = raw.trim().split(":")
    val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 8
    val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    return h to m
}

private fun formatTime(hour: Int, minute: Int): String =
    "%02d:%02d".format(hour, minute)

/** 重新编号 1..N,保证节次连续 */
private fun reindex(list: List<TimeSlot>): List<TimeSlot> =
    list.mapIndexed { i, s -> s.copy(index = i + 1) }

/** 依据最后一节的结束时间追加一节(默认 45 分钟) */
private fun nextSlot(times: List<TimeSlot>): TimeSlot {
    val last = times.lastOrNull()
    val fallbackFmt = DateTimeFormatter.ofPattern("HH:mm")
    var start = LocalTime.of(8, 0)
    if (last != null) {
        start = runCatching { LocalTime.parse(last.end, fallbackFmt) }
            .getOrDefault(start)
            .plusMinutes(10)
    }
    return TimeSlot(times.size + 1, start.format(fallbackFmt), start.plusMinutes(45).format(fallbackFmt))
}

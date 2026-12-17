package com.hetao.schedule.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.ui.theme.CourseColor
import com.hetao.schedule.ui.theme.FrostedSurface
import com.hetao.schedule.ui.theme.OnFrosted
import com.hetao.schedule.ui.theme.ScheduleBackground
import com.hetao.schedule.ui.theme.TodayPillBg
import com.hetao.schedule.ui.theme.TodayPillFg
import com.hetao.schedule.ui.theme.colorFor
import com.hetao.schedule.util.SlotLayout
import com.hetao.schedule.util.WeekCalculator
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 每个节次行的高度(与左侧节次列一一对齐) */
private val SECTION_HEIGHT = 70.dp
/** 顶部日期条的高度 */
private val DATE_STRIP_HEIGHT = 46.dp
/** 左侧节次列宽度 */
private val SECTION_COL_WIDTH = 44.dp
/** 卡片四周留出的缝隙,让相邻卡片不粘连 */
private val CARD_GAP = 2.5.dp
/** 卡片圆角 —— 参考图是"大圆角 + 无描边",越圆润越显高级 */
private val CARD_RADIUS = 14.dp

// Shape 提前建好并复用。Compose 里每帧 new 一个 RoundedCornerShape 会造成
// Modifier 比较失败、节点每次重组都重新设置一遍,滑动时白白多算。
private val CARD_SHAPE = RoundedCornerShape(CARD_RADIUS)
private val BADGE_SHAPE = RoundedCornerShape(7.dp)
private val PILL_SHAPE = RoundedCornerShape(26.dp)
private val CELL_SHAPE = RoundedCornerShape(8.dp)
private val ICON_BLOCK_SHAPE = RoundedCornerShape(13.dp)
private val CHIP_SHAPE = RoundedCornerShape(14.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(
    viewModel: ScheduleViewModel,
    onAddCourse: () -> Unit,
    onEditCourse: (Long) -> Unit,
    onImport: () -> Unit,
    onManageTerms: () -> Unit,
    onSettings: () -> Unit,
    onEditTimes: () -> Unit
) {
    val term by viewModel.currentTerm.collectAsState()
    val courses by viewModel.courses.collectAsState()
    val sectionTimes by viewModel.sectionTimes.collectAsState()
    val showWeekend by viewModel.showWeekend.collectAsState()
    val showTeacher by viewModel.showTeacher.collectAsState()
    val dimNonCurrentWeek by viewModel.dimNonCurrentWeek.collectAsState()
    val todayWeek by viewModel.todayWeek.collectAsState()
    val isReady by viewModel.isReady.collectAsState()

    if (!isReady || term == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("加载中…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    val t = term!!
    val dayCount = if (showWeekend) 7 else 5
    val pagerState = rememberPagerState(
        initialPage = (todayWeek - 1).coerceIn(0, (t.totalWeeks - 1).coerceAtLeast(0)),
        pageCount = { t.totalWeeks }
    )
    var selectedCourse by remember { mutableStateOf<Course?>(null) }
    val sheetState = rememberModalBottomSheetState()

    val today = LocalDate.now()

    LaunchedEffect(Unit) { viewModel.refreshTerm() }

    // 一次性把整学期每一周的卡片布局都算出来(30 门课 × 20 周,总耗时只有几毫秒)。
    // 早先是每页各自 remember:滑动时每进入一页就要现场跑一遍收敛算法,
    // 20 页课表就会有明显的一次次小卡顿。现在滑动只是从这个表里取一行,零计算。
    val weekCards = remember(courses, t.totalWeeks) {
        (1..t.totalWeeks).map { SlotLayout.cards(courses, it) }
    }

    // 背景渐变铺满整屏(而不是只铺内容区),这样顶栏与底栏不会再露出突兀的白色
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(ScheduleBackground))
    ) {
        Scaffold(containerColor = Color.Transparent) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // 顶栏 / 日期条 / 底部导航都**直接接收 pagerState**,在各自内部读取
                // currentPage。这是滑动流畅的关键:如果在本层读 `pagerState.currentPage`,
                // 左右滑动时整个 ScheduleScreen(含 20 页课表)每一帧都要重组,必掉帧;
                // 下移之后,滑动只重组这三条窄组件,课表页本身保持不变。
                ScheduleTopBar(
                    pagerState = pagerState,
                    totalWeeks = t.totalWeeks,
                    todayWeek = todayWeek,
                    today = today,
                    onManageTerms = onManageTerms,
                    onAddCourse = onAddCourse,
                    onImport = onImport,
                    onSettings = onSettings
                )

                WeekDateStrip(term = t, pagerState = pagerState, dayCount = dayCount, today = today)

                Row(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    // 左侧节次列(点击任意节次可修改上课时间)
                    Column(Modifier.width(SECTION_COL_WIDTH)) {
                        sectionTimes.forEach { slot ->
                            SectionLabel(slot, onClick = onEditTimes)
                        }
                    }

                    // 周课表:左右滑动切换周次。
                    // BoxWithConstraints 提到 Pager 外面 —— 放在页内的话 20 页会各建一次
                    // 子组合,而且每页都要重新解一次约束;挪出来只算一次列宽。
                    BoxWithConstraints(Modifier.weight(1f)) {
                        val colWidth = maxWidth / dayCount
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.height(SECTION_HEIGHT * sectionTimes.size),
                            // 预组合左右各一页:滑动开始时页面已经就绪,不会先卡一下再补上
                            beyondViewportPageCount = 1,
                            // 稳定页标识:滑动/滚动重建时不会把内容当成新页面重新组合
                            key = { it }
                        ) { page ->
                            // 直接查预计算好的表,页内不做任何收敛运算
                            val pageCards = weekCards.getOrElse(page) { emptyList() }
                            val dimmed = dimNonCurrentWeek && page + 1 != todayWeek
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(SECTION_HEIGHT * sectionTimes.size)
                            ) {
                                pageCards.forEach { course ->
                                    if (course.dayOfWeek <= dayCount) {
                                        CourseCard(
                                            course = course,
                                            colWidth = colWidth,
                                            showTeacher = showTeacher,
                                            totalWeeks = t.totalWeeks,
                                            dimmed = dimmed,
                                            onClick = { selectedCourse = course }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                WeekNavBar(
                    pagerState = pagerState,
                    totalWeeks = t.totalWeeks,
                    todayWeek = todayWeek
                )
            }
        }
    }

    selectedCourse?.let { course ->
        ModalBottomSheet(
            onDismissRequest = { selectedCourse = null },
            sheetState = sheetState
        ) {
            CourseDetailSheet(
                course = course,
                sectionTimes = sectionTimes,
                onEdit = {
                    selectedCourse = null
                    onEditCourse(course.id)
                },
                onDelete = {
                    viewModel.deleteCourse(course)
                    selectedCourse = null
                },
                onEditTimes = {
                    selectedCourse = null
                    onEditTimes()
                },
                modifier = Modifier.padding(bottom = 24.dp)
            )
        }
    }
}

/**
 * 顶部标题栏。
 *
 * 刻意不用 Material 的 TopAppBar:它默认带一层 surface 底色,压在半透明渐变上会
 * 出现"上白下彩"的割裂感。这里用裸 Row + 半透明圆角块,和目标课表的观感一致。
 * 容器色一律取 [FrostedSurface](跟随明暗主题),不再硬编码白色。
 */
@Composable
private fun ScheduleTopBar(
    pagerState: androidx.compose.foundation.pager.PagerState,
    totalWeeks: Int,
    todayWeek: Int,
    today: LocalDate,
    onManageTerms: () -> Unit,
    onAddCourse: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit
) {
    val week = pagerState.currentPage + 1
    val onToday = week == todayWeek
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(ICON_BLOCK_SHAPE)
                .background(FrostedSurface)
                .clickable(onClick = onManageTerms),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.CalendarMonth,
                contentDescription = "学期管理",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (onToday) {
                    "第 $week 周 · ${WEEKDAY_LABELS[today.dayOfWeek.value - 1]}"
                } else {
                    "第 $week 周"
                },
                fontSize = 21.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
                color = OnFrosted,
                maxLines = 1
            )
            Text(
                if (onToday) "${today.year}/${today.monthValue}/${today.dayOfMonth} · 本周"
                else "${today.year}/${today.monthValue}/${today.dayOfMonth} · 共 $totalWeeks 周",
                fontSize = 11.sp,
                color = OnFrosted.copy(alpha = 0.62f),
                maxLines = 1
            )
        }
        RoundIconButton(Icons.Default.Add, "添加课程", onAddCourse)
        RoundIconButton(Icons.Default.PhotoLibrary, "图片导入", onImport)
        RoundIconButton(Icons.Default.Settings, "设置", onSettings)
    }
}

@Composable
private fun RoundIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .padding(start = 6.dp)
            .size(34.dp)
            .clip(CircleShape)
            .background(FrostedSurface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = OnFrosted,
            modifier = Modifier.size(18.dp)
        )
    }
}

/**
 * 顶部日期条:左侧月份 + 各星期与日期,今天用深色圆角块高亮。
 * 列宽与下方课表逐列对齐,不再有额外的水平内边距。
 */
@Composable
private fun WeekDateStrip(
    term: Term,
    pagerState: androidx.compose.foundation.pager.PagerState,
    dayCount: Int,
    today: LocalDate
) {
    val week = pagerState.currentPage + 1
    val first = WeekCalculator.dateOfWeek(term, week, 1)
    Row(Modifier.fillMaxWidth().height(DATE_STRIP_HEIGHT)) {
        Box(
            Modifier
                .width(SECTION_COL_WIDTH)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "${first.monthValue}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OnFrosted
                )
                Text(
                    "月",
                    fontSize = 10.sp,
                    color = OnFrosted.copy(alpha = 0.62f)
                )
            }
        }
        Row(Modifier.weight(1f).fillMaxHeight()) {
            for (d in 1..dayCount) {
                val date = WeekCalculator.dateOfWeek(term, week, d)
                val isToday = date == today
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        WEEKDAY_LABELS[d - 1].removePrefix("周"),
                        fontSize = 11.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                        color = if (isToday) OnFrosted else OnFrosted.copy(alpha = 0.62f)
                    )
                    Spacer(Modifier.height(2.dp))
                    Box(
                        Modifier
                            .size(23.dp)
                            .clip(CELL_SHAPE)
                            .background(if (isToday) TodayPillBg else Color.Transparent),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "${date.dayOfMonth}",
                            fontSize = 11.sp,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) TodayPillFg else OnFrosted.copy(alpha = 0.62f)
                        )
                    }
                }
            }
        }
    }
}

/** 左侧节次标签:大号节次号 + 上课起止时间,点击进入时间编辑页 */
@Composable
private fun SectionLabel(slot: TimeSlot, onClick: () -> Unit) {
    Box(
        Modifier
            .height(SECTION_HEIGHT)
            .fillMaxWidth()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "${slot.index}",
                fontSize = 15.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(1.dp))
            Text(
                slot.start,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                slot.end,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CourseCard(
    course: Course,
    colWidth: Dp,
    showTeacher: Boolean,
    totalWeeks: Int,
    dimmed: Boolean,
    onClick: () -> Unit
) {
    val palette = colorFor(course.colorIndex)
    val span = (course.endSection - course.startSection + 1).coerceAtLeast(1)
    val alpha = if (dimmed) 0.5f else 1f
    // 角标与渐变刷都缓存:滑动时每帧重建 Brush/重算周次展开是白白的开销
    val badge = remember(course.weekPattern, totalWeeks) { course.weekBadge(totalWeeks) }
    val brush = remember(palette) {
        Brush.verticalGradient(listOf(palette.top, palette.bottom))
    }
    Box(
        Modifier
            .offset(
                x = colWidth * (course.dayOfWeek - 1),
                y = SECTION_HEIGHT * (course.startSection - 1)
            )
            .width(colWidth)
            .height(SECTION_HEIGHT * span)
            .padding(CARD_GAP)
            .clip(CARD_SHAPE)
            .background(brush)
            .clickable(onClick = onClick)
    ) {
        // 文字层:底部留出角标的位置
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 5.dp, end = 5.dp, top = 4.dp, bottom = if (badge.isNotBlank()) 14.dp else 4.dp)
        ) {
            CourseCardText(
                text = course.name,
                color = palette.onBg.copy(alpha = alpha),
                fontSize = if (span >= 2) 11.sp else 10.sp,
                lineHeight = if (span >= 2) 12.sp else 11.sp,
                maxLines = if (span >= 2) 6 else 3,
                weight = FontWeight.SemiBold
            )
            if (course.location.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                CourseCardText(
                    text = "@${course.location}",
                    color = palette.onBg.copy(alpha = 0.88f * alpha),
                    fontSize = 8.sp,
                    lineHeight = 9.5.sp,
                    maxLines = if (span >= 2) 4 else 2
                )
            }
            if (showTeacher && course.teacher.isNotBlank()) {
                CourseCardText(
                    text = course.teacher,
                    color = palette.onBg.copy(alpha = 0.88f * alpha),
                    fontSize = 8.sp,
                    lineHeight = 9.5.sp,
                    maxLines = if (span >= 2) 2 else 1
                )
            }
        }
        // 角标浮在卡片左下角,不占文字的行高
        if (badge.isNotBlank()) {
            WeekBadge(
                text = badge,
                palette = palette,
                alpha = alpha,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 5.dp, bottom = 3.dp)
            )
        }
    }
}

@Composable
private fun CourseCardText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    maxLines: Int,
    weight: FontWeight = FontWeight.Normal
) {
    // 刻意**不加文字投影**。Compose 的文字阴影走 Android 的软件离屏渲染,
    // 一屏上百个标题在左右滑动时每帧都要重画一遍,是最主要的掉帧来源。
    // 白字的清晰度改由"把卡片渐变整体压深一档"来保证(见 CourseColors)。
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontWeight = weight,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis
    )
}

/** 卡片左下角的周次角标(整学期每周都上的课不显示) */
@Composable
private fun WeekBadge(
    text: String,
    palette: CourseColor,
    alpha: Float,
    modifier: Modifier = Modifier
) {
    Box(
        modifier
            .clip(BADGE_SHAPE)
            .background(Color.White.copy(alpha = 0.9f * alpha))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text,
            fontSize = 8.5.sp,
            lineHeight = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.bottom.copy(alpha = alpha),
            maxLines = 1
        )
    }
}

/**
 * 底部周次导航。
 *
 * 同样是"浮在渐变上的半透明胶囊",而不是通栏白底 —— 之前底栏的白色横条
 * 和顶栏一样突兀,把整屏切成了三块。
 */
@Composable
private fun WeekNavBar(
    pagerState: androidx.compose.foundation.pager.PagerState,
    totalWeeks: Int,
    todayWeek: Int
) {
    val week = pagerState.currentPage + 1
    val onToday = week == todayWeek
    val scope = rememberCoroutineScope()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp)
            .clip(PILL_SHAPE)
            .background(FrostedSurface)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = {
                scope.launch {
                    if (pagerState.currentPage > 0) {
                        pagerState.animateScrollToPage(pagerState.currentPage - 1)
                    }
                }
            },
            enabled = week > 1
        ) {
            Text("上一周", fontSize = 13.sp)
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (onToday) {
                Text(
                    "第 $week / $totalWeeks 周",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OnFrosted
                )
            } else {
                Text(
                    "第 $week / $totalWeeks 周 · 回到本周",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(CHIP_SHAPE)
                        .clickable {
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    (todayWeek - 1).coerceIn(
                                        0,
                                        (totalWeeks - 1).coerceAtLeast(0)
                                    )
                                )
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        TextButton(
            onClick = {
                scope.launch {
                    if (pagerState.currentPage < totalWeeks - 1) {
                        pagerState.animateScrollToPage(pagerState.currentPage + 1)
                    }
                }
            },
            enabled = week < totalWeeks
        ) {
            Text("下一周", fontSize = 13.sp)
        }
    }
}

@Composable
private fun CourseDetailSheet(
    course: Course,
    sectionTimes: List<TimeSlot>,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onEditTimes: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = colorFor(course.colorIndex)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Brush.verticalGradient(listOf(palette.top, palette.bottom)))
            )
            Spacer(Modifier.width(10.dp))
            Text(course.name, style = MaterialTheme.typography.titleLarge)
        }

        DetailRow("时间", "${WEEKDAY_LABELS[course.dayOfWeek - 1]} ${course.sectionText()}")
        val start = sectionTimes.getOrNull(course.startSection - 1)
        val end = sectionTimes.getOrNull(course.endSection - 1)
        if (start != null && end != null) {
            DetailRow("上课时段", "${start.start} - ${end.end}")
        }
        DetailRow("周次", course.weekText())
        if (course.teacher.isNotBlank()) DetailRow("教师", course.teacher)
        if (course.location.isNotBlank()) DetailRow("地点", course.location)
        if (course.credit > 0f) DetailRow("学分", "${course.credit}")
        if (course.note.isNotBlank()) DetailRow("备注", course.note)

        Spacer(Modifier.height(8.dp))
        TextButton(
            onClick = onEditTimes,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Schedule, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("修改上课时间")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                onClick = onDelete,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.width(6.dp))
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
            Button(
                onClick = onEdit,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Edit, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("编辑")
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            modifier = Modifier.width(72.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

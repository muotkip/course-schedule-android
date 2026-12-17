package com.hetao.schedule.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.hetao.schedule.MainActivity
import com.hetao.schedule.ui.theme.colorFor
import java.time.LocalTime

/**
 * 桌面小组件的接收器。
 *
 * 这里刻意**不做**任何周期性刷新:`schedule_widget_info.xml` 里的
 * `updatePeriodMillis` 已归零,刷新全部交给 [WidgetUpdater] 的定点闹钟。
 */
class ScheduleWidgetReceiver : GlanceAppWidgetReceiver() {

    override val glanceAppWidget: GlanceAppWidget = ScheduleWidget()

    /** 添加 / 尺寸变化 / 开机后的首次更新,顺手把唤醒计划重排一遍 */
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WidgetUpdater.requestRefresh(context)
    }

    /** 删掉一个实例后重算:桌面上已经没有小组件了就把闹钟一并撤掉 */
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        WidgetUpdater.requestRefresh(context)
    }

    /** 最后一个实例也没了 —— 停掉全部后台活动 */
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetUpdater.requestRefresh(context)
    }
}

class ScheduleWidget : GlanceAppWidget() {

    /** 要拿到实际尺寸才知道这个高度塞得下几行课 */
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // 小组件里一旦抛异常,桌面上的表现就是"一片空白"或"一直转圈" ——
        // 用户在外面完全看不到原因,只会觉得"加了没用"。这里兜一层:
        // 数据取不出来就退化成"今天没有课啦",至少是个看得懂的界面。
        val plan = runCatching { WidgetUpdater.loadPlan(context) }.getOrNull()
            ?: TodayPlanner.plan(emptyList(), emptyList(), null)
        provideContent {
            WidgetContent(plan, LocalTime.now())
        }
    }
}

// ---------------- 配色(对齐参考图:浅粉卡片 + 灰紫文字) ----------------

private val CardBg = ColorProvider(Color(0xFFF8E3EF))
private val TitleInk = ColorProvider(Color(0xFF45405C))
private val DateInk = ColorProvider(Color(0xFF6E6BB0))
private val NameInk = ColorProvider(Color(0xFF3F3A52))
private val MetaInk = ColorProvider(Color(0xFF8A8398))
private val KaomojiInk = ColorProvider(Color(0xFF9A93A8))
private val EmptyInk = ColorProvider(Color(0xFF7E7689))
private val RowBg = ColorProvider(Color(0x73FFFFFF))
private val RowOngoingBg = ColorProvider(Color(0xA6FFFFFF))
private val FootInk = ColorProvider(Color(0xFFA99FB4))

/** 没课时的表情。想换的话改这一行就行。 */
private const val KAOMOJI = "( ˘'▽'˘ )"

@Composable
private fun WidgetContent(plan: TodayPlan, renderedAt: LocalTime) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(CardBg)
            .appWidgetBackground()
            .cornerRadius(26.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            // 点整块回 App;App 启动时也会顺手把小组件刷新一次。
            .clickable(actionStartActivity<MainActivity>())
    ) {
        Header(plan)
        Spacer(GlanceModifier.height(10.dp))

        if (plan.isEmpty) {
            EmptyBody(GlanceModifier.fillMaxWidth().defaultWeight())
        } else {
            CourseListBody(plan, GlanceModifier.fillMaxWidth().defaultWeight())
        }

        Footer(renderedAt)
    }
}

@Composable
private fun Header(plan: TodayPlan) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Text(
            "课程表",
            style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TitleInk)
        )
        // 把日期顶到最右边(对齐参考图:左"课程表" 右"9.19 周六")
        Spacer(GlanceModifier.defaultWeight())
        Text(
            TodayPlanner.headerDate(plan.date),
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, color = DateInk)
        )
    }
}

@Composable
private fun EmptyBody(modifier: GlanceModifier) {
    Column(
        modifier = modifier,
        verticalAlignment = Alignment.Vertical.CenterVertically,
        horizontalAlignment = Alignment.Horizontal.CenterHorizontally
    ) {
        Text(KAOMOJI, style = TextStyle(fontSize = 19.sp, color = KaomojiInk))
        Spacer(GlanceModifier.height(8.dp))
        Text(
            "今天没有课啦",
            style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium, color = EmptyInk)
        )
    }
}

@Composable
private fun CourseListBody(plan: TodayPlan, modifier: GlanceModifier) {
    val size: DpSize = LocalSize.current
    val maxRows = rowsThatFit(size)

    // 装不下就少显示一行,把最后一行让给"还有 N 节",免得硬撑到被裁掉。
    val shown = if (plan.courses.size > maxRows) maxOf(1, maxRows - 1) else plan.courses.size

    Column(modifier = modifier) {
        plan.courses.take(shown).forEachIndexed { i, c ->
            if (i > 0) Spacer(GlanceModifier.height(6.dp))
            CourseRow(c)
        }
        if (plan.courses.size > shown) {
            Spacer(GlanceModifier.height(6.dp))
            Text(
                "还有 ${plan.courses.size - shown} 节…",
                style = TextStyle(fontSize = 11.sp, color = MetaInk)
            )
        }
    }
}

@Composable
private fun CourseRow(c: WidgetCourse) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(if (c.ongoing) RowOngoingBg else RowBg)
            .cornerRadius(14.dp)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        // 小圆点沿用课程配色,既区分课程又不破坏粉色底
        Box(
            modifier = GlanceModifier
                .size(8.dp)
                .background(ColorProvider(colorFor(c.colorIndex).bottom))
                .cornerRadius(4.dp)
        ) {}
        Spacer(GlanceModifier.width(9.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                Text(
                    c.name,
                    style = TextStyle(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = NameInk
                    ),
                    maxLines = 1
                )
                if (c.ongoing) {
                    Spacer(GlanceModifier.width(6.dp))
                    Text(
                        "进行中",
                        style = TextStyle(
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = DateInk
                        )
                    )
                }
            }
            Text(
                buildString {
                    append(c.timeRange)
                    if (c.location.isNotBlank()) append("  ·  ").append(c.location)
                },
                style = TextStyle(fontSize = 10.5.sp, color = MetaInk),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun Footer(renderedAt: LocalTime) {
    // Glance 的 Row 没有 Arrangement,靠 weight 把内容顶到右边
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.Vertical.Bottom
    ) {
        Spacer(GlanceModifier.defaultWeight())
        Text(
            "更新于 ${TodayPlanner.format(renderedAt)}",
            style = TextStyle(fontSize = 9.sp, color = FootInk)
        )
    }
}

/**
 * 按当前高度决定放几行课(单行约 40dp,表头 + 页脚约 60dp)。
 *
 * 尺寸拿不到时必须兜底:个别国产桌面在 `SizeMode.Exact` 下回调的是
 * "未指定 / 0 / 无穷大"这种尺寸,直接拿它比大小会让 [rowsThatFit] 返回 1 ——
 * 表现就是"桌面上只显示一节课,其余全被折叠成'还有 N 节…'"。
 * 这种情况下按 3 行显示,总比只显示一行强。
 */
private fun rowsThatFit(size: DpSize): Int {
    val h = size.height.value
    // Dp.Unspecified 的值是 NaN,而 NaN 与任何数比较都是 false ——
    // 不先挡掉的话会一路落到最后一个分支,反而显示最多行。
    if (!h.isFinite() || h <= 0f || h > 2000f) return 3
    return when {
        h < 100f -> 1
        h < 140f -> 2
        h < 185f -> 3
        h < 235f -> 4
        else -> 5
    }
}

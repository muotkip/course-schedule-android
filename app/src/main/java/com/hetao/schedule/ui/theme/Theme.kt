package com.hetao.schedule.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 配色方案。
 *
 * 说明:刻意不使用 Material You 动态取色 —— 动态取色会从壁纸抽取主色,
 * 壁纸偏灰白时整个 App 就变得寡淡。这里固定一套有明确色彩倾向的方案。
 */
private val Primary = Color(0xFF4A5FE0)          // 靛蓝
private val OnPrimary = Color(0xFFFFFFFF)
private val PrimaryContainer = Color(0xFFDCE3FF)
private val OnPrimaryContainer = Color(0xFF16255F)
private val Secondary = Color(0xFF7B5AD6)        // 蓝紫
private val OnSecondary = Color(0xFFFFFFFF)
private val SecondaryContainer = Color(0xFFE9E1FB)
private val OnSecondaryContainer = Color(0xFF33205E)
private val Tertiary = Color(0xFFE0663F)         // 暖橙,用于强调
private val OnTertiary = Color(0xFFFFFFFF)
private val TertiaryContainer = Color(0xFFFDE2D8)
private val OnTertiaryContainer = Color(0xFF6B2409)
private val Background = Color(0xFFF3F5FD)
private val Surface = Color(0xFFFFFFFF)
private val SurfaceVariant = Color(0xFFECF0FA)
private val OnSurfaceVariant = Color(0xFF444B5C)

private val LightColors = lightColorScheme(
    primary = Primary,
    onPrimary = OnPrimary,
    primaryContainer = PrimaryContainer,
    onPrimaryContainer = OnPrimaryContainer,
    secondary = Secondary,
    onSecondary = OnSecondary,
    secondaryContainer = SecondaryContainer,
    onSecondaryContainer = OnSecondaryContainer,
    tertiary = Tertiary,
    onTertiary = OnTertiary,
    tertiaryContainer = TertiaryContainer,
    onTertiaryContainer = OnTertiaryContainer,
    background = Background,
    surface = Surface,
    surfaceVariant = SurfaceVariant,
    onBackground = Color(0xFF14181F),
    onSurface = Color(0xFF14181F),
    onSurfaceVariant = OnSurfaceVariant,
    outline = Color(0xFFD3D9E8),
    outlineVariant = Color(0xFFE3E7F2)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFAEC0FF),
    onPrimary = Color(0xFF10205C),
    primaryContainer = Color(0xFF2C3D8F),
    onPrimaryContainer = Color(0xFFDCE3FF),
    secondary = Color(0xFFC9B8F5),
    onSecondary = Color(0xFF2C1B52),
    secondaryContainer = Color(0xFF463277),
    onSecondaryContainer = Color(0xFFE9E1FB),
    tertiary = Color(0xFFFFB59A),
    onTertiary = Color(0xFF571D07),
    background = Color(0xFF101319),
    surface = Color(0xFF171B23),
    surfaceVariant = Color(0xFF222834),
    onBackground = Color(0xFFE6E9F0),
    onSurface = Color(0xFFE6E9F0),
    onSurfaceVariant = Color(0xFFC2C9D8),
    outline = Color(0xFF39404E),
    outlineVariant = Color(0xFF2C333F)
)

private val AppTypography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelSmall = TextStyle(fontSize = 11.sp)
)

@Composable
fun CourseTableTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = AppTypography,
        content = content
    )
}

/**
 * 课表页背景渐变。
 * 取自参考图实测:淡紫(顶部)→ 淡蓝灰(底部),整体明度很高,只为托住彩色卡片。
 * 深色模式用带蓝紫的深灰,而不是近黑 —— 近黑会让粉彩卡片像是在"黑板上漂着",
 * 也容易和被系统渲染成纯黑的系统栏连成一片。
 */
val ScheduleBackground: List<Color>
    @Composable get() = if (isSystemInDarkTheme()) {
        listOf(Color(0xFF171C29), Color(0xFF242E45))
    } else {
        listOf(Color(0xFFEDEEF7), Color(0xFFCBD6E9))
    }

/**
 * 浮在背景渐变上的容器色(顶栏按钮 / 日期条 / 底部导航条)。
 *
 * 必须**跟随主题**。早先这里硬编码成白色 `0x8AFFFFFF`,
 * 深色模式下就变成一块浅色方块压在整个深色页面上 ——
 * 也就是反馈里说的"最上面和主题颜色不统一"。
 */
val FrostedSurface: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0x26FFFFFF) else Color(0x8AFFFFFF)

/** 压在 [FrostedSurface] 上的文字与图标色 */
val OnFrosted: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFFE9ECF5) else Color(0xFF1B1F28)

/** 日期条上「今天」的选中底色(浅色主题深底白字,深色主题反过来) */
val TodayPillBg: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFFE6E9F0) else Color(0xFF3A3D45)

/** 「今天」选中块上的文字色 */
val TodayPillFg: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFF14181F) else Color(0xFFFFFFFF)

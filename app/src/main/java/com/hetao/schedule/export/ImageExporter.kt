package com.hetao.schedule.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.ui.theme.COURSE_PALETTE
import com.hetao.schedule.util.WeekCalculator
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 将周课表渲染为长图并保存到相册 */
object ImageExporter {

    private const val WIDTH = 1080
    private const val TITLE_H = 132f
    private const val DATE_H = 88f
    private const val LEFT_W = 112f
    private const val RIGHT_PAD = 24f
    private const val SEC_H = 118f
    private const val BOTTOM_PAD = 40f

    fun render(
        term: Term,
        week: Int,
        courses: List<Course>,
        sectionTimes: List<TimeSlot>,
        dayCount: Int
    ): Bitmap {
        val height = (TITLE_H + DATE_H + SEC_H * sectionTimes.size + BOTTOM_PAD).toInt()
        val bmp = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val gridW = WIDTH - LEFT_W - RIGHT_PAD
        val colW = gridW / dayCount

        // 标题
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#14181F")
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        }
        canvas.drawText(term.name, 44f, 66f, titlePaint)
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B7280")
            textSize = 27f
        }
        canvas.drawText("第 $week 周 · 共 ${term.totalWeeks} 周", 44f, 108f, subPaint)

        // 日期行
        val labels = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
        val gridTop = TITLE_H
        val bodyTop = TITLE_H + DATE_H
        val today = LocalDate.now()
        val fmt = DateTimeFormatter.ofPattern("M/d")

        val headTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#14181F"); textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        }
        val headSubPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B7280"); textSize = 22f
        }

        for (d in 1..dayCount) {
            val cx = LEFT_W + colW * (d - 1) + colW / 2f
            val date = WeekCalculator.dateOfWeek(term, week, d)
            val isToday = date == today
            if (isToday) {
                val bg = RectF(
                    LEFT_W + colW * (d - 1) + 6f,
                    gridTop + 6f,
                    LEFT_W + colW * d - 6f,
                    gridTop + DATE_H - 6f
                )
                canvas.drawRoundRect(
                    bg, 14f, 14f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#DCE6FF") }
                )
            }
            drawCenterText(canvas, labels[d - 1], cx, gridTop + 36f, headTextPaint)
            drawCenterText(canvas, date.format(fmt), cx, gridTop + 68f, headSubPaint)
        }

        // 网格线(极淡,仅作列/行参考)
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E8F3"); strokeWidth = 1.5f
        }
        val totalGridH = SEC_H * sectionTimes.size
        for (i in 0..dayCount) {
            val x = LEFT_W + colW * i
            canvas.drawLine(x, gridTop, x, bodyTop + totalGridH, linePaint)
        }
        for (i in 0..sectionTimes.size) {
            val y = bodyTop + SEC_H * i
            canvas.drawLine(LEFT_W, y, WIDTH - RIGHT_PAD, y, linePaint)
        }

        // 节次列
        val secNumPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#14181F"); textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        }
        val secTimePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9AA3B2"); textSize = 19f
        }
        sectionTimes.forEachIndexed { idx, slot ->
            val cy = bodyTop + SEC_H * idx
            drawCenterText(canvas, "${slot.index}", LEFT_W / 2f, cy + 44f, secNumPaint)
            drawCenterText(canvas, slot.start, LEFT_W / 2f, cy + 74f, secTimePaint)
            drawCenterText(canvas, slot.end, LEFT_W / 2f, cy + 98f, secTimePaint)
        }

        // 课程卡片
        val weekCourses = courses.filter { it.occursOnWeek(week) && it.dayOfWeek <= dayCount }
        for (course in weekCourses) {
            val palette = COURSE_PALETTE[course.colorIndex % COURSE_PALETTE.size]
            val span = (course.endSection - course.startSection + 1).coerceAtLeast(1)
            val left = LEFT_W + colW * (course.dayOfWeek - 1) + 3f
            val top = bodyTop + SEC_H * (course.startSection - 1) + 3f
            val right = LEFT_W + colW * course.dayOfWeek - 3f
            val bottom = bodyTop + SEC_H * (course.startSection - 1 + span) - 3f

            canvas.drawRoundRect(
                RectF(left, top, right, bottom), 18f, 18f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f, top, 0f, bottom,
                        palette.top.toArgbInt(), palette.bottom.toArgbInt(),
                        Shader.TileMode.CLAMP
                    )
                }
            )

            val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.onBg.toArgbInt(); textSize = 24f
                typeface = Typeface.create(Typeface.DEFAULT_BOLD, Typeface.BOLD)
            }
            val infoPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.onBg.copyCompat(0.75f).toArgbInt(); textSize = 20f
            }

            var y = top + 12f
            val maxTextW = (right - left - 20f).toInt()
            if (maxTextW > 10) {
                val sl = StaticLayout.Builder
                    .obtain(course.name, 0, course.name.length, namePaint, maxTextW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setMaxLines(3)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build()
                canvas.save()
                canvas.translate(left + 10f, y)
                sl.draw(canvas)
                canvas.restore()
                y += sl.height.toFloat() + 4f
            }
            val info = listOf(course.location, course.teacher).filter { it.isNotBlank() }
                .joinToString(" · ")
            if (info.isNotBlank() && y < bottom - 12f) {
                val clipped = TextUtils.ellipsize(
                    info, infoPaint, maxTextW.toFloat(), TextUtils.TruncateAt.END
                ).toString()
                canvas.drawText(clipped, left + 10f, y + 20f, infoPaint)
            }

            // 周次角标(整学期每周都上的课不显示)
            val badge = course.weekBadge(term.totalWeeks)
            if (badge.isNotBlank() && bottom - top > 74f) {
                val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = palette.onBg.toArgbInt(); textSize = 19f
                }
                val bw = badgePaint.measureText(badge) + 18f
                val bh = 28f
                val bx = left + 10f
                val by = bottom - bh - 10f
                canvas.drawRoundRect(
                    RectF(bx, by, bx + bw, by + bh), 8f, 8f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(115, 255, 255, 255)
                    }
                )
                canvas.drawText(badge, bx + 9f, by + bh - 9f, badgePaint)
            }
        }

        return bmp
    }

    fun saveToGallery(context: Context, bitmap: Bitmap, displayName: String): Uri? {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "$displayName.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CourseTable")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return null
            resolver.openOutputStream(uri)?.use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            null
        }
    }

    private fun drawCenterText(canvas: Canvas, text: String, cx: Float, baselineY: Float, paint: Paint) {
        val w = paint.measureText(text)
        canvas.drawText(text, cx - w / 2f, baselineY, paint)
    }

    private fun androidx.compose.ui.graphics.Color.toArgbInt(): Int =
        android.graphics.Color.argb(
            (alpha * 255).toInt(),
            (red * 255).toInt(),
            (green * 255).toInt(),
            (blue * 255).toInt()
        )

    private fun androidx.compose.ui.graphics.Color.copyCompat(alpha: Float) = copy(alpha = alpha)
}

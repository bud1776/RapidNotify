package com.rapidnotify.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** Month grid that marks relapse days with a filled red circle and today with an outline. */
class RelapseCalendarView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    var month: YearMonth = YearMonth.now()
        set(v) { field = v; requestLayout(); invalidate() }
    /** Relapse count per day. */
    var relapses: Map<LocalDate, Int> = emptyMap()
        set(v) { field = v; invalidate() }
    var onDayClick: ((LocalDate) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val firstDow: DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    private val headerH = 28 * density
    private val rowH = 46 * density

    private val textColor = ContextCompat.getColor(ctx, R.color.text_primary)
    private val mutedColor = ContextCompat.getColor(ctx, R.color.muted)
    private val red = ContextCompat.getColor(ctx, R.color.alert_red)

    private val dayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; textSize = 15 * density
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; textSize = 12 * density; color = mutedColor
        typeface = Typeface.DEFAULT_BOLD
    }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = red }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(ctx, R.color.alert_red_dark) }
    private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; textSize = 10 * density; color = 0xFFFFFFFF.toInt()
        typeface = Typeface.DEFAULT_BOLD
    }
    private val todayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2 * density; color = red
    }

    private fun leadingBlanks() = (month.atDay(1).dayOfWeek.value - firstDow.value + 7) % 7
    private fun rows() = (leadingBlanks() + month.lengthOfMonth() + 6) / 7

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (headerH + rows() * rowH).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val cellW = width / 7f
        for (i in 0 until 7) {
            val dow = firstDow.plus(i.toLong())
            canvas.drawText(
                dow.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                cellW * i + cellW / 2, headerH * 0.7f, headPaint
            )
        }
        val today = LocalDate.now()
        val blanks = leadingBlanks()
        val radius = minOf(cellW, rowH) * 0.38f
        for (day in 1..month.lengthOfMonth()) {
            val idx = blanks + day - 1
            val cx = cellW * (idx % 7) + cellW / 2
            val cy = headerH + rowH * (idx / 7) + rowH / 2
            val date = month.atDay(day)
            val n = relapses[date] ?: 0
            val marked = n > 0
            if (marked) canvas.drawCircle(cx, cy, radius, markPaint)
            if (date == today) canvas.drawCircle(cx, cy, radius, todayPaint)
            dayPaint.color = when {
                marked -> 0xFFFFFFFF.toInt()
                date.isAfter(today) -> mutedColor
                else -> textColor
            }
            dayPaint.typeface = if (marked || date == today) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            canvas.drawText(day.toString(), cx, cy - (dayPaint.descent() + dayPaint.ascent()) / 2, dayPaint)
            if (n > 1) {
                // Count badge for days with more than one relapse.
                val bx = cx + radius * 0.8f
                val by = cy - radius * 0.8f
                val br = 8 * density
                canvas.drawCircle(bx, by, br, badgePaint)
                canvas.drawText(if (n > 9) "9+" else n.toString(), bx, by - (badgeText.descent() + badgeText.ascent()) / 2, badgeText)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action != MotionEvent.ACTION_UP || e.y < headerH) return false
        val col = (e.x / (width / 7f)).toInt().coerceIn(0, 6)
        val row = ((e.y - headerH) / rowH).toInt()
        val day = row * 7 + col - leadingBlanks() + 1
        if (day in 1..month.lengthOfMonth()) {
            performClick()
            onDayClick?.invoke(month.atDay(day))
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}

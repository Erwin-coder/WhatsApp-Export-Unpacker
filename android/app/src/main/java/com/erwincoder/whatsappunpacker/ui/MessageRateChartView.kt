package com.erwincoder.whatsappunpacker.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.text.TextPaint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.erwincoder.whatsappunpacker.model.TimeSeriesPoint
import kotlin.math.roundToInt

class MessageRateChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var points: List<TimeSeriesPoint> = emptyList()
    private var rateUnit: String = "msgs/day"
    private var selectedIndex: Int = -1
    var onPointSelected: ((TimeSeriesPoint?) -> Unit)? = null

    private val density = resources.displayMetrics.density

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0E0E0")
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }

    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CCCCCC")
        strokeWidth = 1f * density
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#075E54")
        strokeWidth = 2.4f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#25D366")
        style = Paint.Style.FILL
    }

    private val dotStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
    }

    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#128C7E")
        strokeWidth = 1.3f * density
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(3f * density, 3f * density), 0f)
    }

    private val selectedHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4425D366")
        style = Paint.Style.FILL
    }

    private val selectedDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#075E54")
        style = Paint.Style.FILL
    }

    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#667781")
        textSize = 10f * density
    }

    private val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#075E54")
        textSize = 10f * density
        isFakeBoldText = true
    }

    private val emptyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#667781")
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
    }

    fun setData(data: List<TimeSeriesPoint>, unitLabel: String) {
        points = data
        rateUnit = unitLabel
        selectedIndex = if (data.isNotEmpty()) {
            // Default highlight to the peak bucket
            data.indices.maxByOrNull { data[it].count } ?: -1
        } else {
            -1
        }
        onPointSelected?.invoke(points.getOrNull(selectedIndex))
        invalidate()
    }

    private fun chartRect(): FloatArray {
        val left = 44f * density
        val top = 20f * density
        val right = (width - 14f * density).coerceAtLeast(left + 10f)
        val bottom = (height - 26f * density).coerceAtLeast(top + 10f)
        return floatArrayOf(left, top, right, bottom)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.isEmpty()) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val rect = chartRect()
                val left = rect[0]
                val right = rect[2]
                val chartW = (right - left).coerceAtLeast(1f)
                val clampedX = event.x.coerceIn(left, right)
                val idx = if (points.size == 1) {
                    0
                } else {
                    (((clampedX - left) / chartW) * (points.size - 1)).roundToInt()
                        .coerceIn(0, points.size - 1)
                }
                if (idx != selectedIndex) {
                    selectedIndex = idx
                    onPointSelected?.invoke(points[idx])
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        if (points.isEmpty()) {
            canvas.drawText("No dated messages to plot", width / 2f, height / 2f, emptyPaint)
            return
        }

        val rect = chartRect()
        val left = rect[0]
        val top = rect[1]
        val right = rect[2]
        val bottom = rect[3]
        val chartW = right - left
        val chartH = bottom - top

        val maxVal = (points.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)

        // Y-axis label (rateUnit) at top-left
        canvas.drawText(rateUnit, 4f * density, 12f * density, unitPaint)

        // Horizontal grid lines & Y ticks: 0, mid, max
        val yTicks = listOf(0, (maxVal / 2.0).roundToInt(), maxVal).distinct()
        for (tick in yTicks) {
            val y = bottom - (tick.toFloat() / maxVal.toFloat()) * chartH
            canvas.drawLine(left, y, right, y, if (tick == 0) axisPaint else gridPaint)
            val tickStr = tick.toString()
            val tw = labelPaint.measureText(tickStr)
            canvas.drawText(tickStr, (left - tw - 6f * density).coerceAtLeast(0f), y + 3.5f * density, labelPaint)
        }

        // Compute XY coordinates
        val xs = FloatArray(points.size)
        val ys = FloatArray(points.size)
        for (i in points.indices) {
            xs[i] = if (points.size == 1) {
                left + chartW / 2f
            } else {
                left + (i.toFloat() / (points.size - 1).toFloat()) * chartW
            }
            ys[i] = bottom - (points[i].count.toFloat() / maxVal.toFloat()) * chartH
        }

        // Gradient Area Fill
        if (points.size >= 2) {
            val areaPath = Path().apply {
                moveTo(xs[0], bottom)
                for (i in points.indices) {
                    lineTo(xs[i], ys[i])
                }
                lineTo(xs.last(), bottom)
                close()
            }
            areaPaint.shader = LinearGradient(
                0f, top, 0f, bottom,
                Color.parseColor("#5525D366"),
                Color.parseColor("#0825D366"),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(areaPath, areaPaint)

            // Line path
            val linePath = Path().apply {
                moveTo(xs[0], ys[0])
                for (i in 1 until points.size) {
                    lineTo(xs[i], ys[i])
                }
            }
            canvas.drawPath(linePath, linePaint)
        } else {
            // Single point bar + dot
            canvas.drawLine(xs[0], bottom, xs[0], ys[0], linePaint)
        }

        // Data point dots when readable (<= 45 points)
        if (points.size <= 45) {
            val r = 3.2f * density
            for (i in points.indices) {
                canvas.drawCircle(xs[i], ys[i], r, dotPaint)
                canvas.drawCircle(xs[i], ys[i], r, dotStrokePaint)
            }
        }

        // Highlight selected point
        if (selectedIndex in points.indices) {
            val sx = xs[selectedIndex]
            val sy = ys[selectedIndex]
            canvas.drawLine(sx, top, sx, bottom, crosshairPaint)
            canvas.drawCircle(sx, sy, 9f * density, selectedHaloPaint)
            canvas.drawCircle(sx, sy, 4.8f * density, selectedDotPaint)
            canvas.drawCircle(sx, sy, 4.8f * density, dotStrokePaint)
        }

        // X-axis time labels (first, middle, last)
        val yText = bottom + 15f * density
        val firstLabel = points.first().label
        canvas.drawText(firstLabel, left, yText, labelPaint)

        if (points.size >= 3) {
            val midLabel = points[points.size / 2].label
            val mw = labelPaint.measureText(midLabel)
            val midX = (left + chartW / 2f - mw / 2f)
            if (midX > left + labelPaint.measureText(firstLabel) + 8f * density) {
                canvas.drawText(midLabel, midX, yText, labelPaint)
            }
        }

        if (points.size >= 2) {
            val lastLabel = points.last().label
            val lw = labelPaint.measureText(lastLabel)
            val lastX = (right - lw).coerceAtLeast(left + labelPaint.measureText(firstLabel) + 8f * density)
            canvas.drawText(lastLabel, lastX, yText, labelPaint)
        }
    }
}

package com.juggernaut.iptv.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TimeRulerView(
    context: Context,
    private val dpPerMin: Float,
    private val startMs: Long
) : View(context) {
    private val paintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 10f * resources.displayMetrics.scaledDensity
    }
    private val paintTick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#334155")
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private val fmt = SimpleDateFormat("h:mm a", Locale.US)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        val d = resources.displayMetrics.density
        canvas.drawLine(0f, h - 1f, width.toFloat(), h - 1f, paintTick)

        // 48 slots of 30 minutes = 24 hours
        for (slot in 0 until 48) {
            val mins = slot * 30
            val x = mins * dpPerMin * d
            canvas.drawLine(x, h - 10f * d, x, h, paintTick)
            val labelMs = startMs + mins * 60_000L
            canvas.drawText(fmt.format(Date(labelMs)), x + 4f * d, h - 12f * d, paintText)
        }
    }
}

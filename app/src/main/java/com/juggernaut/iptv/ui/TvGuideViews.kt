package com.juggernaut.iptv.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class TimeRulerView(context: Context, private val dpPerMin: Float) : View(context) {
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
        for (slot in 0 until 48) {
            val mins = slot * 30
            val x = mins * dpPerMin * d
            canvas.drawLine(x, h - 10f * d, x, h, paintTick)
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, mins / 60)
                set(Calendar.MINUTE, mins % 60)
            }
            canvas.drawText(fmt.format(cal.time), x + 4f * d, h - 12f * d, paintText)
        }
    }
}

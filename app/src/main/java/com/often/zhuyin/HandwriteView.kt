package com.often.zhuyin

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View

class HandwriteView(ctx: Context) : View(ctx) {
    class Pt(val x: Float, val y: Float, val t: Long)

    val strokes = ArrayList<ArrayList<Pt>>()
    private val paths = ArrayList<Path>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    var onIdle: (() -> Unit)? = null
    var idleDelayMs = 700L

    init {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 8f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
    }

    fun setInkColor(c: Int) {
        paint.color = c
        invalidate()
    }

    fun clear() {
        strokes.clear()
        paths.clear()
        handler.removeCallbacksAndMessages(null)
        invalidate()
    }

    private val idleRunnable = Runnable { onIdle?.invoke() }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                handler.removeCallbacks(idleRunnable)
                val s = ArrayList<Pt>()
                s.add(Pt(e.x, e.y, e.eventTime))
                strokes.add(s)
                val p = Path()
                p.moveTo(e.x, e.y)
                paths.add(p)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (strokes.isNotEmpty()) {
                    strokes[strokes.size - 1].add(Pt(e.x, e.y, e.eventTime))
                    paths[paths.size - 1].lineTo(e.x, e.y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (strokes.isNotEmpty()) {
                    strokes[strokes.size - 1].add(Pt(e.x, e.y, e.eventTime))
                    paths[paths.size - 1].lineTo(e.x, e.y)
                }
                handler.postDelayed(idleRunnable, idleDelayMs)
            }
        }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        for (p in paths) canvas.drawPath(p, paint)
    }
}

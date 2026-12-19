package com.example.honormidiprobe

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class PianoKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    // C3 (48) 到 C6 (84)，共 37 键，适合电视远距离看清
    private val minNote = 48
    private val maxNote = 84
    private val activeNotes = HashSet<Int>()
    private val noteVelocities = HashMap<Int, Int>()

    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC") }
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A") }
    private val activeWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8") }
    private val activeBlackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F97316") }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#334155")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#475569")
        textSize = 20f
        textAlign = Paint.Align.CENTER
    }

    fun setNoteState(note: Int, on: Boolean, velocity: Int = 0) {
        if (note !in minNote..maxNote) return
        if (on && velocity > 0) {
            activeNotes.add(note)
            noteVelocities[note] = velocity
        } else {
            activeNotes.remove(note)
            noteVelocities.remove(note)
        }
        postInvalidateOnAnimation()
    }

    private fun isBlackKey(note: Int): Boolean = when (note % 12) {
        1, 3, 6, 8, 10 -> true
        else -> false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val whiteNotes = (minNote..maxNote).filter { !isBlackKey(it) }
        val whiteWidth = w / whiteNotes.size
        val whiteRects = HashMap<Int, RectF>()

        whiteNotes.forEachIndexed { idx, note ->
            val left = idx * whiteWidth
            val rect = RectF(left, 0f, left + whiteWidth, h)
            whiteRects[note] = rect
            val paint = if (activeNotes.contains(note)) activeWhitePaint else whitePaint
            canvas.drawRect(rect, paint)
            canvas.drawRect(rect, borderPaint)
            if (note % 12 == 0) {
                canvas.drawText("C${(note / 12) - 1}", left + whiteWidth / 2f, h - 14f, textPaint)
            }
        }

        val blackWidth = whiteWidth * 0.62f
        val blackHeight = h * 0.62f
        for (note in minNote..maxNote) {
            if (!isBlackKey(note)) continue
            val prevWhite = whiteRects[note - 1] ?: continue
            val left = prevWhite.right - blackWidth / 2f
            val rect = RectF(left, 0f, left + blackWidth, blackHeight)
            val paint = if (activeNotes.contains(note)) activeBlackPaint else blackPaint
            canvas.drawRoundRect(rect, 6f, 6f, paint)
        }
    }
}

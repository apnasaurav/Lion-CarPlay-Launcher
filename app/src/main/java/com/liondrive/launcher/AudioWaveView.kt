package com.liondrive.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

/**
 * Lightweight 20-bar Canvas audio waveform visualizer featuring cyan and amber bars
 * that animate smoothly during active playback and stay zero-allocation in onDraw().
 */
class AudioWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val barRect = RectF()
    private val glowRect = RectF()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // 20 balanced bars with dynamic symmetric crest
    private val baseAmplitudes = floatArrayOf(
        0.22f, 0.36f, 0.52f, 0.42f, 0.68f,
        0.84f, 0.64f, 0.96f, 0.78f, 0.92f,
        0.86f, 0.98f, 0.74f, 0.88f, 0.60f,
        0.72f, 0.46f, 0.54f, 0.34f, 0.22f
    )

    private val barColors = intArrayOf(
        Color.parseColor("#F59E0B"),
        Color.parseColor("#FBBF24"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#7DD3FC"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#7DD3FC"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#FBBF24"),
        Color.parseColor("#7DD3FC"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#FBBF24"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#7DD3FC"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#7DD3FC"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#FBBF24"),
        Color.parseColor("#F59E0B")
    )

    private val glowColors = intArrayOf(
        Color.parseColor("#33F59E0B"),
        Color.parseColor("#3AFBBF24"),
        Color.parseColor("#3838BDF8"),
        Color.parseColor("#3838BDF8"),
        Color.parseColor("#4D38BDF8"),
        Color.parseColor("#3838BDF8"),
        Color.parseColor("#4D38BDF8"),
        Color.parseColor("#3838BDF8"),
        Color.parseColor("#44F59E0B"),
        Color.parseColor("#4D38BDF8"),
        Color.parseColor("#3838BDF8"),
        Color.parseColor("#44F59E0B"),
        Color.parseColor("#3838BDF8"),
        Color.parseColor("#4D38BDF8"),
        Color.parseColor("#3838BDF8"),
        Color.parseColor("#4D38BDF8"),
        Color.parseColor("#3838BDF8"),
        Color.parseColor("#3838BDF8"),
        Color.parseColor("#3AFBBF24"),
        Color.parseColor("#33F59E0B")
    )

    private var phase = 0f
    private var isPlaying = false
    private var visible = false
    private var playAnimator: ValueAnimator? = null

    fun setPlaying(playing: Boolean) {
        if (isPlaying == playing) return
        isPlaying = playing
        if (playing && visible) startAnimator() else stopAnimator()
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        if (isPlaying && visible) startAnimator() else stopAnimator()
    }

    override fun onDetachedFromWindow() {
        visible = false
        stopAnimator()
        super.onDetachedFromWindow()
    }

    private fun startAnimator() {
        if (playAnimator?.isRunning == true) return
        playAnimator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                phase = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopAnimator() {
        playAnimator?.cancel()
        playAnimator = null
        phase = 0f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val availW = (width - paddingLeft - paddingRight).toFloat()
        val availH = (height - paddingTop - paddingBottom).toFloat()
        if (availW <= 0f || availH <= 0f) return

        val count = baseAmplitudes.size
        val stepW = availW / count
        val barW = (stepW * 0.44f).coerceIn(2.5f * density, 5f * density)
        val radius = barW / 2f
        val centerY = paddingTop + availH / 2f
        val minBarH = 4.5f * density

        for (i in 0 until count) {
            val scale = if (isPlaying) {
                val wave = sin((phase + i * 0.58f).toDouble()).toFloat()
                (baseAmplitudes[i] * (0.68f + 0.36f * wave)).coerceIn(0.16f, 1.0f)
            } else {
                0.14f
            }

            val barH = (availH * scale).coerceAtLeast(minBarH)
            val cx = paddingLeft + stepW * (i + 0.5f)
            val left = cx - barW / 2f
            val right = cx + barW / 2f
            val top = centerY - barH / 2f
            val bottom = centerY + barH / 2f

            glowPaint.color = glowColors[i]
            glowRect.set(left - 1.3f * density, top - 1.3f * density, right + 1.3f * density, bottom + 1.3f * density)
            canvas.drawRoundRect(glowRect, radius + density, radius + density, glowPaint)

            barPaint.color = barColors[i]
            barRect.set(left, top, right, bottom)
            canvas.drawRoundRect(barRect, radius, radius, barPaint)
        }
    }
}

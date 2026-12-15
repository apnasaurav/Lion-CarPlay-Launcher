package com.liondrive.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * 12dp-tall rounded capsule ECO track (#111620 fill, 1dp #2E3A4E border)
 * enclosing a centered 6dp-tall glowing cyan progress bar (#38BDF8 to #67E8F9).
 */
class EcoBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#111620")
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.parseColor("#2E3A4E")
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#4D38BDF8")
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val trackRect = RectF()
    private val fillRect = RectF()
    private val glowRect = RectF()

    private var animatedRatio = 0.65f
    private var targetRatio = 0.65f
    private var animator: ValueAnimator? = null

    fun setProgress(ratio: Float, animate: Boolean = true) {
        val clamped = ratio.coerceIn(0.06f, 1f)
        if (clamped == targetRatio && (animator?.isRunning != true)) return
        targetRatio = clamped

        animator?.cancel()
        if (!animate || !isAttachedToWindow) {
            animatedRatio = clamped
            invalidate()
            return
        }

        animator = ValueAnimator.ofFloat(animatedRatio, clamped).apply {
            duration = 400L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                animatedRatio = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
        animator = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val halfBorder = 0.5f * density
        trackRect.set(halfBorder, halfBorder, w - halfBorder, h - halfBorder)
        fillPaint.shader = LinearGradient(
            0f,
            0f,
            w.toFloat(),
            0f,
            Color.parseColor("#38BDF8"),
            Color.parseColor("#67E8F9"),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val trackRadius = trackRect.height() / 2f
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackPaint)
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, borderPaint)

        val innerHeight = (6f * density).coerceAtMost((height - 4f * density).coerceAtLeast(2f * density))
        val hInset = 3f * density
        val maxInnerWidth = (width - hInset * 2f).coerceAtLeast(innerHeight)
        val fillWidth = (maxInnerWidth * animatedRatio).coerceAtLeast(innerHeight)
        val fillTop = (height - innerHeight) * 0.5f
        val fillBottom = fillTop + innerHeight
        val fillRadius = innerHeight * 0.5f

        fillRect.set(hInset, fillTop, hInset + fillWidth, fillBottom)
        glowRect.set(
            fillRect.left - 1.5f * density,
            fillRect.top - 1.5f * density,
            fillRect.right + 1.5f * density,
            fillRect.bottom + 1.5f * density
        )
        canvas.drawRoundRect(glowRect, fillRadius + 1.5f * density, fillRadius + 1.5f * density, glowPaint)
        canvas.drawRoundRect(fillRect, fillRadius, fillRadius, fillPaint)
    }
}

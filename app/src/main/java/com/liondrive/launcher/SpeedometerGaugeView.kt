package com.liondrive.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class SpeedometerGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private val channelWidthPx = 26f * density
    private val borderWidthPx = 1f * density
    private val outerRimWidthPx = 3.5f * density
    private val needleWidthPx = 3.5f * density
    private val majorTickLenPx = 12f * density
    private val minorTickLenPx = 6f * density
    private val glowPaddingPx = 8f * density

    private val labelTextSizePx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        15f,
        resources.displayMetrics
    )

    private val channelFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeWidth = channelWidthPx
        color = Color.parseColor("#161E2B")
    }

    private val channelBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeWidth = borderWidthPx
        color = Color.parseColor("#334155")
    }

    private val speedGradientFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeWidth = channelWidthPx
    }

    private val outerRimBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 6f * density
        color = Color.parseColor("#7A5CE1E6")
        maskFilter = BlurMaskFilter(5.5f * density, BlurMaskFilter.Blur.NORMAL)
    }

    private val outerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = outerRimWidthPx
        color = Color.parseColor("#5CE1E6")
    }

    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.2f * density
        color = Color.parseColor("#F1F5F9")
    }

    private val minorActiveTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.4f * density
        color = Color.parseColor("#F1F5F9")
    }

    private val minorInactiveTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.4f * density
        color = Color.parseColor("#64748B")
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = labelTextSizePx
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        color = Color.parseColor("#E2E8F0")
    }

    private val needleBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 6f * density
        color = Color.parseColor("#805CE1E6")
        maskFilter = BlurMaskFilter(5f * density, BlurMaskFilter.Blur.NORMAL)
    }

    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = needleWidthPx
        color = Color.parseColor("#5CE1E6")
    }

    private val channelCenterRect = RectF()
    private val outerBorderRect = RectF()
    private val innerBorderRect = RectF()
    private val labelFontMetrics = labelPaint.fontMetrics

    private var cx = 0f
    private var cy = 0f
    private var centerRadius = 0f

    private var targetSpeed = 0f
    private var displayedSpeed = 0f
    private var speedAnimator: ValueAnimator? = null

    init {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }
    }

    fun setSpeed(speedKmh: Float, animate: Boolean = true) {
        val clamped = speedKmh.coerceIn(0f, MAX_SPEED)
        if (clamped == targetSpeed && animate) return
        targetSpeed = clamped

        speedAnimator?.cancel()
        if (!animate) {
            displayedSpeed = clamped
            invalidate()
            return
        }

        speedAnimator = ValueAnimator.ofFloat(displayedSpeed, clamped).apply {
            duration = ANIM_DURATION_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { animator ->
                displayedSpeed = animator.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val usableWidth = (w - paddingLeft - paddingRight).toFloat()
        val usableHeight = (h - paddingTop - paddingBottom).toFloat()

        val maxRadiusByWidth =
            (usableWidth - channelWidthPx - borderWidthPx * 2f - glowPaddingPx * 2f) / 2f
        val maxRadiusByHeight =
            (usableHeight - channelWidthPx - borderWidthPx * 2f - glowPaddingPx * 2f) / ARC_HEIGHT_FACTOR

        centerRadius = min(maxRadiusByWidth, maxRadiusByHeight).coerceAtLeast(40f * density)

        val totalArcHeight = centerRadius * ARC_HEIGHT_FACTOR + channelWidthPx + borderWidthPx * 2f
        val topMargin = ((usableHeight - totalArcHeight) * 0.48f).coerceAtLeast(glowPaddingPx)

        cx = paddingLeft + usableWidth * 0.5f
        cy = paddingTop + topMargin + channelWidthPx * 0.5f + borderWidthPx + centerRadius

        val halfChannel = channelWidthPx * 0.5f
        val outerR = centerRadius + halfChannel
        val innerR = centerRadius - halfChannel

        channelCenterRect.set(
            cx - centerRadius,
            cy - centerRadius,
            cx + centerRadius,
            cy + centerRadius
        )
        outerBorderRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
        innerBorderRect.set(cx - innerR, cy - innerR, cx + innerR, cy + innerR)

        // Radial translucent cyan fill across the 26dp channel: 25% alpha inner -> 60% alpha outer
        val innerStop = (innerR / outerR).coerceIn(0.05f, 0.95f)
        speedGradientFillPaint.shader = RadialGradient(
            cx,
            cy,
            outerR,
            intArrayOf(
                Color.parseColor("#4038BDF8"),
                Color.parseColor("#9938BDF8")
            ),
            floatArrayOf(innerStop, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (centerRadius <= 0f) return

        val halfChannel = channelWidthPx * 0.5f
        val innerEdgeR = centerRadius - halfChannel
        val outerEdgeR = centerRadius + halfChannel

        // 1. 26dp dark channel fill + double 1dp #334155 inner/outer borders + closed end caps
        canvas.drawArc(channelCenterRect, START_ANGLE_DEG, SWEEP_ANGLE_DEG, false, channelFillPaint)
        canvas.drawArc(outerBorderRect, START_ANGLE_DEG, SWEEP_ANGLE_DEG, false, channelBorderPaint)
        canvas.drawArc(innerBorderRect, START_ANGLE_DEG, SWEEP_ANGLE_DEG, false, channelBorderPaint)
        drawRadialLine(canvas, START_ANGLE_DEG, innerEdgeR, outerEdgeR, channelBorderPaint)
        drawRadialLine(canvas, START_ANGLE_DEG + SWEEP_ANGLE_DEG, innerEdgeR, outerEdgeR, channelBorderPaint)

        // 2. Full-width 26dp translucent cyan gradient fill + 3.5dp #5CE1E6 glowing outer rim
        val clampedFraction = (displayedSpeed / MAX_SPEED).coerceIn(0f, 1f)
        val progressSweep = clampedFraction * SWEEP_ANGLE_DEG
        if (progressSweep > 0.5f) {
            canvas.drawArc(
                channelCenterRect,
                START_ANGLE_DEG,
                progressSweep,
                false,
                speedGradientFillPaint
            )
            canvas.drawArc(
                outerBorderRect,
                START_ANGLE_DEG,
                progressSweep,
                false,
                outerRimBloomPaint
            )
            canvas.drawArc(
                outerBorderRect,
                START_ANGLE_DEG,
                progressSweep,
                false,
                outerRimPaint
            )
        }

        // 3. Ticks inside the 26dp channel (12dp major / 6dp minor) + 15sp bold #E2E8F0 numbers inside inner rim
        val tickInnerAnchor = innerEdgeR + 2.5f * density
        val majorOuterEnd = tickInnerAnchor + majorTickLenPx
        val minorOuterEnd = tickInnerAnchor + minorTickLenPx
        val labelRadius = innerEdgeR - 20f * density
        val textCenterOffset = -(labelFontMetrics.ascent + labelFontMetrics.descent) * 0.5f

        for (stepSpeed in 0..MAX_SPEED.toInt() step MINOR_STEP) {
            val angleDeg = START_ANGLE_DEG + (stepSpeed / MAX_SPEED) * SWEEP_ANGLE_DEG
            val angleRad = Math.toRadians(angleDeg.toDouble())
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()

            if (stepSpeed % MAJOR_STEP == 0) {
                canvas.drawLine(
                    cx + tickInnerAnchor * cosA,
                    cy + tickInnerAnchor * sinA,
                    cx + majorOuterEnd * cosA,
                    cy + majorOuterEnd * sinA,
                    majorTickPaint
                )
                canvas.drawText(
                    MAJOR_LABELS[stepSpeed / MAJOR_STEP],
                    cx + labelRadius * cosA,
                    cy + labelRadius * sinA + textCenterOffset,
                    labelPaint
                )
            } else {
                val minorPaint = if (stepSpeed <= displayedSpeed) {
                    minorActiveTickPaint
                } else {
                    minorInactiveTickPaint
                }
                canvas.drawLine(
                    cx + tickInnerAnchor * cosA,
                    cy + tickInnerAnchor * sinA,
                    cx + minorOuterEnd * cosA,
                    cy + minorOuterEnd * sinA,
                    minorPaint
                )
            }
        }

        // 4. Solid 3.5dp #5CE1E6 radial needle bar cutting across the 26dp channel at current speed
        val activeAngleDeg = START_ANGLE_DEG + progressSweep
        val needleStartR = innerEdgeR + 1f * density
        val needleEndR = outerEdgeR - 0.5f * density
        drawRadialLine(canvas, activeAngleDeg, needleStartR, needleEndR, needleBloomPaint)
        drawRadialLine(canvas, activeAngleDeg, needleStartR, needleEndR, needlePaint)
    }

    private fun drawRadialLine(
        canvas: Canvas,
        angleDeg: Float,
        innerR: Float,
        outerR: Float,
        paint: Paint
    ) {
        val rad = Math.toRadians(angleDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        canvas.drawLine(
            cx + innerR * c,
            cy + innerR * s,
            cx + outerR * c,
            cy + outerR * s,
            paint
        )
    }

    override fun onDetachedFromWindow() {
        speedAnimator?.cancel()
        speedAnimator = null
        super.onDetachedFromWindow()
    }

    private companion object {
        const val START_ANGLE_DEG = 135f
        const val SWEEP_ANGLE_DEG = 270f
        const val MAX_SPEED = 180f
        const val MAJOR_STEP = 20
        const val MINOR_STEP = 10
        val MAJOR_LABELS = Array(MAX_SPEED.toInt() / MAJOR_STEP + 1) { (it * MAJOR_STEP).toString() }
        const val ARC_HEIGHT_FACTOR = 1.7071068f
        const val ANIM_DURATION_MS = 380L
    }
}

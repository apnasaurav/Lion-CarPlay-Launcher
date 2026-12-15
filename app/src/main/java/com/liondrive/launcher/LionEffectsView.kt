package com.liondrive.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

class LionEffectsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private val reflectionBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val ambientPawGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private var glowAlpha = 165
    private var streakStrength = 0f
    private var animPhase = 0f

    private val streakShaders: Array<LinearGradient?> = arrayOfNulls(STREAK_SPECS.size)
    private var barCx = 0f
    private var barCy = 0f
    private var barRx = 0f
    private var barRy = 0f
    private var ambientRx = 0f
    private var ambientRy = 0f

    internal fun setFrame(pulse: Float, strength: Float, streakPhase: Float) {
        val alpha = 165 + (90f * pulse).toInt()
        if (strength == 0f && streakStrength == 0f && glowAlpha == alpha) return
        glowAlpha = alpha
        streakStrength = strength
        animPhase = streakPhase
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        // 180dp wide x 4dp tall soft glowing #38BDF8 radial reflection bar directly beneath paws
        barCx = w * 0.50f
        barCy = h - 8f * density
        barRx = 90f * density
        barRy = 2f * density

        reflectionBarPaint.shader = RadialGradient(
            0f,
            0f,
            barRx.coerceAtLeast(1f),
            intArrayOf(
                Color.parseColor("#E638BDF8"),
                Color.parseColor("#8838BDF8"),
                Color.parseColor("#2438BDF8"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )

        ambientRx = 104f * density
        ambientRy = 10f * density
        ambientPawGlowPaint.shader = RadialGradient(
            0f,
            0f,
            ambientRx.coerceAtLeast(1f),
            intArrayOf(
                Color.parseColor("#5938BDF8"),
                Color.parseColor("#2238BDF8"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )

        val streakSpan = w * 0.36f
        for (i in STREAK_SPECS.indices) {
            streakShaders[i] = LinearGradient(
                0f,
                0f,
                streakSpan,
                0f,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.parseColor("#B338BDF8"),
                    Color.parseColor("#E667E8F9"),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.42f, 0.80f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || barRx <= 0f) return

        // Soft ambient paw glow halo + crisp 180dp x 4dp horizontal #38BDF8 reflection bar
        ambientPawGlowPaint.alpha = (glowAlpha * 0.85f).toInt()
        canvas.save()
        canvas.translate(barCx, barCy)
        canvas.scale(1f, ambientRy / ambientRx)
        canvas.drawCircle(0f, 0f, ambientRx, ambientPawGlowPaint)
        canvas.restore()

        reflectionBarPaint.alpha = glowAlpha
        canvas.save()
        canvas.translate(barCx, barCy)
        canvas.scale(1f, barRy / barRx)
        canvas.drawCircle(0f, 0f, barRx, reflectionBarPaint)
        canvas.restore()

        if (streakStrength == 0f) return

        // 4 sleek horizontal cyan (#38BDF8) speed-streak lines trailing behind the lion
        val travelSpan = w * 0.44f
        val streakSpan = w * 0.36f
        for (i in STREAK_SPECS.indices) {
            val spec = STREAK_SPECS[i]
            val localPhase = (animPhase + spec.phaseOffset) % 1f
            val y = h * spec.yFraction
            val endX = w * spec.maxEndXFraction - localPhase * travelSpan
            val length = streakSpan * spec.lengthFactor
            val startX = endX - length

            val edgeFade = when {
                localPhase < 0.16f -> localPhase / 0.16f
                localPhase > 0.72f -> (1f - localPhase) / 0.28f
                else -> 1f
            }.coerceIn(0f, 1f)

            streakPaint.shader = streakShaders[i]
            streakPaint.strokeWidth = spec.strokeDp * density
            streakPaint.alpha = (230 * spec.alphaFactor * edgeFade * streakStrength).toInt()

            canvas.save()
            canvas.translate(startX, 0f)
            canvas.drawLine(0f, y, length, y, streakPaint)
            canvas.restore()
        }
    }

    private data class StreakSpec(
        val yFraction: Float,
        val maxEndXFraction: Float,
        val lengthFactor: Float,
        val strokeDp: Float,
        val alphaFactor: Float,
        val phaseOffset: Float
    )

    private companion object {
        val STREAK_SPECS = arrayOf(
            StreakSpec(yFraction = 0.24f, maxEndXFraction = 0.52f, lengthFactor = 0.88f, strokeDp = 2.0f, alphaFactor = 0.90f, phaseOffset = 0.00f),
            StreakSpec(yFraction = 0.40f, maxEndXFraction = 0.44f, lengthFactor = 1.00f, strokeDp = 2.5f, alphaFactor = 1.00f, phaseOffset = 0.25f),
            StreakSpec(yFraction = 0.56f, maxEndXFraction = 0.49f, lengthFactor = 0.80f, strokeDp = 1.9f, alphaFactor = 0.85f, phaseOffset = 0.52f),
            StreakSpec(yFraction = 0.72f, maxEndXFraction = 0.42f, lengthFactor = 0.92f, strokeDp = 2.1f, alphaFactor = 0.92f, phaseOffset = 0.76f)
        )
    }
}

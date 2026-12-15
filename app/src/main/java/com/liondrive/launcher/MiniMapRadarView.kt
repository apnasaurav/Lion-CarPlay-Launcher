package com.liondrive.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Custom Canvas automotive mini-map radar graphic with dark city blocks, glowing electric cyan
 * route path, and a rotating vehicle heading arrow synced smoothly to Location.getBearing().
 */
class MiniMapRadarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#111722")
    }

    private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#17202E")
    }

    private val parkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#13262C")
    }

    private val streetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        color = Color.parseColor("#222D3F")
    }

    private val arterialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.2f * density
        color = Color.parseColor("#2C3A50")
    }

    private val routeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 11f * density
        color = Color.parseColor("#4438BDF8")
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val routeCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.8f * density
        color = Color.parseColor("#38BDF8")
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val routeHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = Color.parseColor("#BAE6FD")
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val radarRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.parseColor("#2838BDF8")
    }

    private val arrowAuraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#3638BDF8")
    }

    private val arrowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#F8FAFC")
        strokeJoin = Paint.Join.ROUND
    }

    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#38BDF8")
    }

    private val blockRects = ArrayList<RectF>(8)
    private val parkRects = ArrayList<RectF>(2)
    private val routePath = Path()
    private val arrowPath = Path()

    private var centerX = 0f
    private var centerY = 0f
    private var currentBearing = 0f
    private var targetBearing = 0f
    private var bearingAnimator: ValueAnimator? = null

    fun setBearing(bearingDegrees: Float, animate: Boolean = true) {
        val normalized = ((bearingDegrees % 360f) + 360f) % 360f
        if (normalized == targetBearing && bearingAnimator?.isRunning != true) return
        targetBearing = normalized

        bearingAnimator?.cancel()
        if (!animate || !isAttachedToWindow) {
            currentBearing = normalized
            invalidate()
            return
        }

        // Shortest-arc angular delta across 0/360 boundary
        var delta = normalized - currentBearing
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f

        val startAngle = currentBearing
        bearingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                currentBearing = ((startAngle + delta * f) % 360f + 360f) % 360f
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        bearingAnimator?.cancel()
        bearingAnimator = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val fw = w.toFloat()
        val fh = h.toFloat()
        centerX = fw * 0.5f
        centerY = fh * 0.64f

        blockRects.clear()
        blockRects.add(RectF(fw * 0.04f, fh * 0.08f, fw * 0.24f, fh * 0.36f))
        blockRects.add(RectF(fw * 0.29f, fh * 0.08f, fw * 0.48f, fh * 0.38f))
        blockRects.add(RectF(fw * 0.53f, fh * 0.06f, fw * 0.74f, fh * 0.35f))
        blockRects.add(RectF(fw * 0.79f, fh * 0.09f, fw * 0.96f, fh * 0.38f))
        blockRects.add(RectF(fw * 0.05f, fh * 0.44f, fw * 0.25f, fh * 0.86f))
        blockRects.add(RectF(fw * 0.30f, fh * 0.46f, fw * 0.49f, fh * 0.90f))
        blockRects.add(RectF(fw * 0.54f, fh * 0.44f, fw * 0.75f, fh * 0.88f))
        blockRects.add(RectF(fw * 0.80f, fh * 0.46f, fw * 0.96f, fh * 0.88f))

        parkRects.clear()
        parkRects.add(RectF(fw * 0.08f, fh * 0.52f, fw * 0.21f, fh * 0.76f))
        parkRects.add(RectF(fw * 0.81f, fh * 0.14f, fw * 0.93f, fh * 0.31f))

        routePath.reset()
        routePath.moveTo(fw * 0.49f, fh * 1.02f)
        routePath.lineTo(centerX, centerY)
        routePath.lineTo(fw * 0.58f, fh * 0.44f)
        routePath.lineTo(fw * 0.48f, fh * 0.32f)
        routePath.lineTo(fw * 0.65f, fh * 0.02f)

        val r = 11.5f * density
        arrowPath.reset()
        arrowPath.moveTo(0f, -r)
        arrowPath.lineTo(r * 0.82f, r * 0.85f)
        arrowPath.lineTo(0f, r * 0.42f)
        arrowPath.lineTo(-r * 0.82f, r * 0.85f)
        arrowPath.close()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val blockRadius = 4f * density
        for (i in 0 until blockRects.size) {
            canvas.drawRoundRect(blockRects[i], blockRadius, blockRadius, blockPaint)
        }
        for (i in 0 until parkRects.size) {
            canvas.drawRoundRect(parkRects[i], blockRadius, blockRadius, parkPaint)
        }

        // Secondary street grid
        canvas.drawLine(0f, h * 0.22f, w, h * 0.24f, streetPaint)
        canvas.drawLine(0f, h * 0.62f, w, h * 0.58f, streetPaint)
        canvas.drawLine(0f, h * 0.83f, w, h * 0.79f, streetPaint)
        canvas.drawLine(w * 0.14f, 0f, w * 0.11f, h, streetPaint)
        canvas.drawLine(w * 0.38f, 0f, w * 0.35f, h, streetPaint)
        canvas.drawLine(w * 0.66f, 0f, w * 0.63f, h, streetPaint)
        canvas.drawLine(w * 0.86f, 0f, w * 0.84f, h, streetPaint)

        // Arterial avenues
        canvas.drawLine(0f, h * 0.41f, w, h * 0.38f, arterialPaint)
        canvas.drawLine(w * 0.27f, 0f, w * 0.25f, h, arterialPaint)
        canvas.drawLine(w * 0.51f, 0f, w * 0.49f, h, arterialPaint)
        canvas.drawLine(w * 0.77f, 0f, w * 0.75f, h, arterialPaint)

        // Subtle radar range rings around vehicle position
        canvas.drawCircle(centerX, centerY, 24f * density, radarRingPaint)
        canvas.drawCircle(centerX, centerY, 44f * density, radarRingPaint)

        // Glowing electric cyan route path
        canvas.drawPath(routePath, routeGlowPaint)
        canvas.drawPath(routePath, routeCorePaint)
        canvas.drawPath(routePath, routeHighlightPaint)

        // Rotating vehicle heading pointer
        canvas.drawCircle(centerX, centerY, 16f * density, arrowAuraPaint)
        canvas.save()
        canvas.translate(centerX, centerY)
        canvas.rotate(currentBearing)
        canvas.drawPath(arrowPath, arrowStrokePaint)
        canvas.drawPath(arrowPath, arrowFillPaint)
        canvas.restore()
    }
}

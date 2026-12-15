package com.liondrive.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LightingColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Joint positions and overlapping texture masks are in the original 680 x 382 artwork. */
internal class LionGait(walk: Bitmap, run: Bitmap) {
    private val gold = texture(walk)
    private val bronze = Paint(gold).apply {
        colorFilter = LightingColorFilter(0xFF878184.toInt(), 0x0004080C)
    }
    private val sprint = texture(run)
    private val torso = mask(
        222, 110, 270, 91, 390, 6, 670, 6, 670, 219, 550, 219, 524, 247, 484, 260,
        380, 262, 326, 237, 300, 228, 269, 227, 236, 239, 206, 220, 185, 185, 194, 152
    )
    private val lowTorso = mask(
        222, 131, 265, 109, 420, 43, 635, 43, 635, 211, 548, 211, 510, 228, 468, 247,
        373, 250, 307, 224, 280, 223, 248, 235, 209, 212, 186, 190, 197, 160
    )
    private val tail = Bitmap.createBitmap(240, 114, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.translate(0f, -94f)
        canvas.drawPath(mask(4, 126, 150, 130, 236, 95, 210, 126, 187, 149, 153, 207, 4, 207), gold)
    }
    private val tailVertices = FloatArray(2 * 2 * (TAIL_SEGMENTS + 1))
    private val filtered = Paint(Paint.FILTER_BITMAP_FLAG)
    private val paw = mask(94, 342, 106, 330, 130, 331, 138, 340, 158, 345, 158, 375, 94, 375)
    private val thigh = Bone(231, 176, 210, 245,
        185, 194, 202, 161, 232, 144, 259, 156, 277, 174, 256, 252, 210, 277, 175, 260)
    private val shin = Bone(210, 245, 141, 279,
        187, 211, 223, 215, 245, 248, 222, 279, 156, 306, 121, 300, 117, 258, 159, 234)
    private val hock = Bone(141, 279, 116, 345,
        118, 266, 152, 257, 170, 282, 144, 322, 132, 350, 98, 351, 92, 329)
    private val shoulder = Bone(465, 182, 483, 256,
        421, 146, 453, 151, 502, 173, 516, 236, 518, 275, 490, 284, 423, 279, 430, 238)
    private val forearm = Bone(483, 256, 570, 315,
        460, 248, 482, 236, 516, 238, 579, 281, 594, 316, 578, 336, 552, 328, 532, 308,
        477, 284, 450, 280)

    fun draw(canvas: Canvas, cycle: Float, gallop: Float, pace: Float, pitch: Float) {
        val angle = cycle * TAU
        val transfer = sin(2f * angle) * (1f - gallop)
        val extension = cos(angle + 1.6f) * gallop
        val hipX = 231f - 8f * extension
        val hipY = 176f + 4f * transfer - 9f * extension
        val chestX = 465f + 10f * extension
        val chestY = 182f - 2.5f * transfer + 5f * sin(angle + 0.3f) * gallop
        val reach = 55f + 35f * pace + 11f * gallop
        val slope = pitch / DEGREES

        // Lateral four-beat walk, gathering the back pair ahead of the front pair for a bound.
        leg(canvas, bronze, false, hipX, hipY, cycle + 0.78f - 0.04f * gallop, reach, gallop, slope)
        leg(canvas, bronze, true, chestX, chestY, cycle + 0.5f - 0.25f * gallop, reach, gallop, slope)

        val save = canvas.save()
        canvas.translate(hipX, hipY)
        canvas.rotate(atan2(chestY - hipY - 6f, chestX - hipX) * DEGREES)
        canvas.scale((chestX - hipX) / 234f, 1f)
        canvas.translate(-231f, -176f)
        drawTail(canvas, angle, gallop)
        if (gallop < 1f) {
            gold.alpha = ((1f - gallop * gallop) * 255).toInt()
            canvas.drawPath(torso, gold)
            gold.alpha = 255
        }
        if (gallop > 0f) {
            canvas.scale(1.1f, 1f, 231f, 176f)
            canvas.translate(0f, -16f)
            sprint.alpha = (gallop * 255).toInt()
            canvas.drawPath(lowTorso, sprint)
        }
        canvas.restoreToCount(save)

        leg(canvas, gold, false, hipX, hipY, cycle + 0.28f + 0.31f * gallop, reach, gallop, slope)
        leg(canvas, gold, true, chestX, chestY, cycle + 0.1f * gallop, reach, gallop, slope)
    }

    private fun drawTail(canvas: Canvas, angle: Float, gallop: Float) {
        val row = (TAIL_SEGMENTS + 1) * 2
        for (i in 0..TAIL_SEGMENTS) {
            val lag = 1f - i.toFloat() / TAIL_SEGMENTS
            val x = i * tail.width.toFloat() / TAIL_SEGMENTS + 6f * lag * lag
            val y = 94f + lag * (24f - gallop * 34f + 17f * sin(angle - 1.8f * lag))
            tailVertices[2 * i] = x
            tailVertices[2 * i + 1] = y
            tailVertices[row + 2 * i] = x
            tailVertices[row + 2 * i + 1] = y + tail.height
        }
        canvas.drawBitmapMesh(tail, TAIL_SEGMENTS, 1, tailVertices, 0, null, 0, filtered)
    }

    private fun leg(
        canvas: Canvas, ink: Paint, front: Boolean, rootX: Float, rootY: Float,
        phase: Float, reach: Float, gallop: Float, slope: Float
    ) {
        val t = phase % 1f
        val stance = 0.61f - 0.34f * gallop
        val swing = ((t - stance) / (1f - stance)).coerceAtLeast(0f)
        // Match the backward ground speed at both ends of the airborne return arc.
        val sweep = if (t < stance) 1f - 2f * t / stance else {
            val arc = swing * (1f - swing)
            2f * swing * swing * (3f - 2f * swing) - 1f -
                2f * (1f - stance) / stance * arc * (1f - 2f * swing)
        }
        val arc = 0.5f - 0.5f * cos(swing * TAU)
        val lift = arc * (1f + gallop * (1f - arc))
        val x = (if (front) 473f else 221f) + reach * sweep
        val floor = if (ink === bronze) 346f else 357f
        val strideHeight = if (front) 44f + 33f * gallop else 34f + 26f * gallop
        val y = floor - lift * strideHeight - (x - 340f) * slope
        val save = canvas.save()
        canvas.translate(x, y)
        canvas.rotate(24f * sin(swing * TAU) * lift - slope * DEGREES)
        canvas.translate(-116f, -345f)
        canvas.drawPath(paw, ink)
        canvas.restoreToCount(save)

        val endX = if (front) x else x + 0.42f * (rootX - x) - 18f - 17f * lift
        val endY = if (front) y else y - minOf(72f - 0.005f * (endX - x) * (endX - x), (y - rootY) * 0.58f)
        if (!front) hock.draw(canvas, ink, endX, endY, x, y)

        // Solve the two links from the planted paw back to the shoulder or hip.
        val upper = if (front) shoulder else thigh
        val lower = if (front) forearm else shin
        val dx = endX - rootX
        val dy = endY - rootY
        val lengthSq = dx * dx + dy * dy
        val along = (lengthSq + upper.lengthSq - lower.lengthSq) / (2f * lengthSq)
        // Round off full extension so an almost straight leg never snaps at the knee.
        val curvature = upper.lengthSq / lengthSq - along * along
        val bend = sqrt(0.5f * (curvature + sqrt(curvature * curvature + 0.0016f))) *
            if (front) -1f else 1f
        val jointX = rootX + along * dx + bend * dy
        val jointY = rootY + along * dy - bend * dx
        lower.draw(canvas, ink, jointX, jointY, endX, endY)
        upper.draw(canvas, ink, rootX, rootY, jointX, jointY)
    }

    private class Bone(
        private val x: Int, private val y: Int, endX: Int, endY: Int, vararg outline: Int
    ) {
        private val path = mask(*outline)
        private val length = hypot((endX - x).toFloat(), (endY - y).toFloat())
        val lengthSq = length * length
        private val tilt = atan2((endY - y).toFloat(), (endX - x).toFloat()) * DEGREES

        fun draw(canvas: Canvas, paint: Paint, ax: Float, ay: Float, bx: Float, by: Float) {
            val save = canvas.save()
            canvas.translate(ax, ay)
            canvas.rotate(atan2(by - ay, bx - ax) * DEGREES)
            canvas.scale(hypot(bx - ax, by - ay) / length, 1f)
            canvas.rotate(-tilt)
            canvas.translate(-x.toFloat(), -y.toFloat())
            canvas.drawPath(path, paint)
            canvas.restoreToCount(save)
        }
    }

    companion object {
        const val WIDTH = 680f
        const val HEIGHT = 382f
        private const val TAIL_SEGMENTS = 8
        private const val DEGREES = (180.0 / PI).toFloat()
        private const val TAU = (2.0 * PI).toFloat()

        private fun texture(bitmap: Bitmap) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(WIDTH / bitmap.width, HEIGHT / bitmap.height) })
            }
        }

        private fun mask(vararg points: Int) = Path().apply {
            moveTo(points[0].toFloat(), points[1].toFloat())
            for (i in 2 until points.size step 2) lineTo(points[i].toFloat(), points[i + 1].toFloat())
            close()
        }
    }
}

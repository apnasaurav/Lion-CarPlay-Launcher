package com.liondrive.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.view.Choreographer
import android.view.View
import androidx.annotation.DrawableRes
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

class LionMotionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    private enum class Pose(val standing: Float, val gallop: Float) {
        PARKED(0f, 0f),
        CRUISING(1f, 0f),
        SPORT(1f, 1f)
    }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dissolve = Paint(paint).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val bounds = RectF()
    private val blendBounds = RectF(-24f, -12f, 704f, 398f)
    private val postureMesh = FloatArray((MESH_COLUMNS + 1) * (MESH_ROWS + 1) * 2)
    private val interpolator = FastOutSlowInInterpolator()
    private val choreographer = Choreographer.getInstance()
    private val seated = bitmap(R.drawable.ic_lion_sit)
    private val walk = bitmap(R.drawable.ic_lion_walk, texture = true)
    private val run = bitmap(R.drawable.ic_lion_run, texture = true)
    private val gait = LionGait(walk, run)
    private var rising = listOfNotNull(optionalBitmap(drawableId("ic_lion_rise")))
    private var walking = optionalBitmap(drawableId("ic_lion_walk_2"))?.let { listOf(walk, it) }.orEmpty()
    private var running = optionalBitmap(drawableId("ic_lion_run_2"))?.let { listOf(run, it) }.orEmpty()
    private val numberedIds = IntArray(40) { index ->
        drawableId("ic_lion_frame_${index.toString().padStart(2, '0')}")
    }
    private var framesLoaded = numberedIds.all { it == 0 }
    private var frameLoader: Thread? = null

    internal var effects: LionEffectsView? = null
    private var pose = Pose.PARKED
    private var standing = 0f
    private var gallop = 0f
    private val eyeX get() = SEATED_EYE + (WALKING_EYE - SEATED_EYE) * standing
    private var startStanding = 0f
    private var startGallop = 0f
    private var transitionStartMs = 0L
    private var cycle = 0f
    private var streakPhase = 0f
    private var cadenceHz = 0f
    private val pace get() = cadenceHz / MAX_CADENCE_HZ
    private var startCadence = 0f
    private var targetCadence = 0f
    private var cadenceStartMs = 0L
    private var lastFrameNanos = 0L
    private var framePending = false
    private var pageActive = false
    private var visible = false

    internal fun setSpeed(speedKmh: Int) {
        val rate = footfallsPerSecond(speedKmh)
        if (rate == targetCadence) return
        val next = when {
            speedKmh < 2 -> Pose.PARKED
            speedKmh <= SPRINT_AFTER_KMH -> Pose.CRUISING
            else -> Pose.SPORT
        }
        val now = SystemClock.uptimeMillis()
        startCadence = cadenceHz
        targetCadence = rate
        cadenceStartMs = now
        if (next != pose) {
            // Reversals start at the visible posture, never at the previous destination.
            startStanding = standing
            startGallop = gallop
            transitionStartMs = now
            pose = next
        }
        if (!visible || !pageActive) {
            startStanding = pose.standing
            startGallop = pose.gallop
            startCadence = rate
            updatePose(now, 0f)
        }
        scheduleFrame()
    }

    internal fun setPageActive(active: Boolean) {
        pageActive = active
        scheduleFrame()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        scheduleFrame()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!framesLoaded) loadNumberedFrames()
    }

    override fun onDetachedFromWindow() {
        visible = false
        scheduleFrame()
        frameLoader?.interrupt()
        frameLoader = null
        super.onDetachedFromWindow()
    }

    private fun scheduleFrame() {
        val shouldRun = pageActive && visible && (pose != Pose.PARKED || standing > 0f)
        if (!shouldRun) {
            if (framePending) choreographer.removeFrameCallback(this)
            framePending = false
            lastFrameNanos = 0L
        } else if (!framePending) {
            framePending = true
            choreographer.postFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!framePending) return
        framePending = false
        if (lastFrameNanos != 0L && frameTimeNanos / FRAME_INTERVAL_NS == lastFrameNanos / FRAME_INTERVAL_NS) {
            scheduleFrame()
            return
        }
        val seconds = if (lastFrameNanos == 0L) 0f else
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastFrameNanos = frameTimeNanos
        updatePose(frameTimeNanos / 1_000_000L, seconds)
        scheduleFrame()
    }

    private fun updatePose(nowMs: Long, seconds: Float) {
        val elapsed = ((nowMs - transitionStartMs) / TRANSITION_MS.toFloat()).coerceIn(0f, 1f)
        val blend = interpolator.getInterpolation(elapsed)
        standing = startStanding + (pose.standing - startStanding) * blend
        gallop = startGallop + (pose.gallop - startGallop) * smoothStep(elapsed)
        val previousRate = cadenceHz
        val rateBlend = interpolator.getInterpolation((nowMs - cadenceStartMs) / CADENCE_MS.toFloat())
        cadenceHz = startCadence + (targetCadence - startCadence) * rateBlend
        if (standing == 0f) {
            cycle = 0f
            streakPhase = 0f
        } else {
            // Four paw contacts per complete gait. Integrate the rate without restarting the step.
            cycle = (cycle + (previousRate + cadenceHz) * 0.5f * seconds / 4f) % 1f
            streakPhase = (streakPhase + seconds * (0.8f + cadenceHz * 0.1f)) % 1f
        }
        val pulse = standing * (1f + sin(cycle * 8.0 * PI).toFloat()) * 0.5f
        effects?.setFrame(pulse, gallop * standing * pace, streakPhase)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = minOf(width / LionGait.WIDTH, (height - 6f * density) / LionGait.HEIGHT)
        if (scale <= 0f) return
        val save = canvas.save()
        canvas.translate(
            (width - LionGait.WIDTH * scale) * 0.5f,
            height - LionGait.HEIGHT * scale - standing * 6f * density
        )
        canvas.scale(scale, scale)
        val pitch = -1.5f * standing - 2.5f * gallop * pace
        canvas.rotate(pitch, 340f, 320f)
        when (standing) {
            0f -> {
                bounds.set(0f, 0f, LionGait.WIDTH, LionGait.HEIGHT)
                canvas.drawBitmap(seated, null, bounds, paint)
            }
            1f -> drawGait(canvas, pitch)
            else -> dissolvePosture(canvas, pitch)
        }
        canvas.restoreToCount(save)
    }

    private fun dissolvePosture(canvas: Canvas, pitch: Float) {
        val position = standing * (rising.size + 1)
        val index = position.toInt().coerceAtMost(rising.size)
        val alpha = (smoothStep(position - index) * 255f).roundToInt()
        // API 28 bitmap meshes do not reliably honor paint alpha. Blend their layers instead.
        val layer = canvas.saveLayer(blendBounds, null)
        if (alpha < 255) {
            val from = canvas.saveLayerAlpha(blendBounds, 255 - alpha)
            drawRestPose(canvas, index)
            canvas.restoreToCount(from)
        }
        if (alpha > 0) {
            dissolve.alpha = alpha
            val to = canvas.saveLayer(blendBounds, dissolve)
            if (index < rising.size) drawRestPose(canvas, index + 1) else drawGait(canvas, pitch)
            canvas.restoreToCount(to)
        }
        canvas.restoreToCount(layer)
    }

    private fun drawRestPose(canvas: Canvas, index: Int) {
        // Lead with the head, unfold the haunches and keep the planted paws near the floor.
        val image = if (index == 0) seated else rising[index - 1]
        val width = minOf(710f, (eyeX + 22f) / RISING_EYE_FRACTION)
        var vertex = 0
        for (row in 0..MESH_ROWS) {
            val v = row.toFloat() / MESH_ROWS
            val feet = smoothStep(((v - 0.58f) / 0.38f).coerceIn(0f, 1f))
            for (column in 0..MESH_COLUMNS) {
                val u = column.toFloat() / MESH_COLUMNS
                val y = v * LionGait.HEIGHT
                val nod = 24f * standing * (1f - feet) * smoothStep(((u - 0.46f) / 0.24f).coerceIn(0f, 1f))
                if (index == 0) {
                    val rear = ((0.7f - u) / 0.33f).coerceIn(0f, 1f)
                    val tail = ((0.4f - u) / 0.18f).coerceIn(0f, 1f)
                    postureMesh[vertex++] = u * LionGait.WIDTH + (eyeX - SEATED_EYE) *
                        (1f - rear) * (1f - 0.8f * feet) - standing * 110f * tail
                    postureMesh[vertex++] = y + nod - standing * (92f * rear * (1f - feet) + 125f * tail)
                } else {
                    val rear = ((0.72f - u) / 0.66f).coerceIn(0f, 1f)
                    val tail = ((0.35f - u) / 0.24f).coerceIn(0f, 1f)
                    val reach = ((u - 0.68f) / 0.27f).coerceIn(0f, 1f)
                    val fold = (1f - standing) * rear * (1f - standing * tail)
                    postureMesh[vertex++] = eyeX + (u - RISING_EYE_FRACTION) * width +
                        (1f - standing) * 150f * rear - 85f * reach * feet
                    postureMesh[vertex++] = y + nod - 34f * standing * tail +
                        fold * (LionGait.HEIGHT - y) * 0.77f
                }
            }
        }
        canvas.drawBitmapMesh(image, MESH_COLUMNS, MESH_ROWS, postureMesh, 0, null, 0, paint)
    }

    private fun drawGait(canvas: Canvas, pitch: Float) {
        val save = canvas.save()
        canvas.scale(eyeX / WALKING_EYE, 1f)
        val walkWeight = if (walking.isEmpty()) 0f else 1f - gallop
        val runWeight = if (running.isEmpty()) 0f else gallop
        val rigWeight = 1f - walkWeight - runWeight
        if (rigWeight > 0f) {
            val layer = if (rigWeight < 1f) {
                canvas.saveLayerAlpha(0f, -12f, 680f, 398f, (255f * rigWeight).roundToInt())
            } else -1
            gait.draw(canvas, cycle, gallop, pace, pitch)
            if (layer >= 0) canvas.restoreToCount(layer)
        }
        if (walkWeight > 0f) drawCycle(canvas, walking, walkWeight)
        if (runWeight > 0f) drawCycle(canvas, running, runWeight)
        canvas.restoreToCount(save)
    }

    private fun drawCycle(canvas: Canvas, frames: List<Bitmap>, weight: Float) {
        val position = cycle * frames.size
        val index = position.toInt()
        val fraction = position - index
        bounds.set(0f, 0f, LionGait.WIDTH, LionGait.HEIGHT)
        val save = canvas.saveLayerAlpha(0f, 0f, LionGait.WIDTH, LionGait.HEIGHT, (255f * weight).roundToInt())
        paint.alpha = (255f * (1f - fraction)).roundToInt()
        canvas.drawBitmap(frames[index], null, bounds, paint)
        dissolve.alpha = 255 - paint.alpha
        canvas.drawBitmap(frames[(index + 1) % frames.size], null, bounds, dissolve)
        canvas.restoreToCount(save)
        paint.alpha = 255
    }

    @SuppressLint("DiscouragedApi")
    private fun drawableId(name: String): Int =
        resources.getIdentifier(name, "drawable", context.packageName)

    private fun optionalBitmap(@DrawableRes id: Int): Bitmap? {
        if (id == 0) return null
        return try {
            bitmap(id)
        } catch (error: Resources.NotFoundException) {
            Log.w("LionMotionView", "Optional pose unavailable for this display: $id", error)
            null
        }
    }

    private fun bitmap(@DrawableRes id: Int, texture: Boolean = false): Bitmap {
        val drawable = ResourcesCompat.getDrawable(resources, id, null)
            ?: throw Resources.NotFoundException("Missing lion drawable: $id")
        val w = drawable.intrinsicWidth
        val h = drawable.intrinsicHeight
        if (w <= 0 || h <= 0) {
            return drawable.toBitmap((275f * density).roundToInt(), (148f * density).roundToInt())
        }
        val resolution = if (texture) maxOf(density, 2f) else density
        val scale = minOf(1f, 275f * resolution / w, 148f * resolution / h)
        return drawable.toBitmap((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
    }

    private fun loadNumberedFrames() {
        frameLoader = thread(name = "LionFrames") {
            val loader = Thread.currentThread()
            val rise = ArrayList<Bitmap>()
            val walk = ArrayList<Bitmap>()
            val run = ArrayList<Bitmap>()
            for (index in numberedIds.indices) {
                if (loader.isInterrupted) return@thread
                val image = optionalBitmap(numberedIds[index]) ?: continue
                val frames = when (index) {
                    in 0..7 -> rise
                    in 8..23 -> walk
                    else -> run
                }
                frames.add(image)
            }
            post {
                if (frameLoader !== loader) return@post
                if (rise.isNotEmpty()) rising = rise
                if (walk.isNotEmpty()) walking = walk
                if (run.isNotEmpty()) running = run
                framesLoaded = true
                frameLoader = null
            }
        }
    }

    companion object {
        internal const val SPRINT_AFTER_KMH = 20
        private const val MAX_CADENCE_KMH = 100
        private const val MAX_CADENCE_HZ = 10.5f
        private const val SEATED_EYE = 475f
        private const val WALKING_EYE = 610f
        private const val RISING_EYE_FRACTION = 0.875f
        private const val MESH_COLUMNS = 12
        private const val MESH_ROWS = 8
        private const val TRANSITION_MS = 450L
        private const val CADENCE_MS = 300L
        private const val FRAME_INTERVAL_NS = 1_000_000_000L / 60

        private fun smoothStep(t: Float): Float = t * t * (3f - 2f * t)

        private fun footfallsPerSecond(speedKmh: Int): Float {
            fun rampFrom(startKmh: Int, startHz: Float): Float {
                val progress = (speedKmh.coerceAtMost(MAX_CADENCE_KMH) - startKmh).toFloat() /
                    (MAX_CADENCE_KMH - startKmh)
                return startHz + (MAX_CADENCE_HZ - startHz) * progress
            }

            return when {
                speedKmh < 2 -> 0f
                speedKmh < 5 -> 3.5f * speedKmh / 5f
                speedKmh <= SPRINT_AFTER_KMH -> rampFrom(5, 3.5f)
                else -> rampFrom(SPRINT_AFTER_KMH + 1, 6.5f)
            }
        }
    }
}

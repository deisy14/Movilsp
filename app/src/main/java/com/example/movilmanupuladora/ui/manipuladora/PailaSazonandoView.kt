package com.example.movilmanupuladora.ui.manipuladora

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Animación personalizada de una paila sazonando ingredientes mientras cargan el menú y componente asignado.
 */
class PailaSazonandoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var phase = 0f
    private var animator: ValueAnimator? = null

    private val pailaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1E293B.toInt()
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF5B81F.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2B5424.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val steamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF94A3B8.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pailaRect = RectF()
    private val steamPath = Path()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        iniciarAnimacion()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
        animator = null
    }

    private fun iniciarAnimacion() {
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.46f
        val cy = h * 0.50f
        val panW = w * 0.50f
        val panH = h * 0.24f

        val tilt = sin(phase * 2f * PI.toFloat()) * 7f
        val lift = -abs(sin(phase * 2f * PI.toFloat())) * (h * 0.03f)

        // 1. Partículas de sazón cayendo desde arriba
        val sazonColors = intArrayOf(0xFFF5B81F.toInt(), 0xFF2B5424.toInt(), 0xFFDC2626.toInt(), 0xFFF59E0B.toInt())
        for (i in 0 until 6) {
            val pPhase = (phase + i * 0.17f) % 1f
            val px = cx - panW * 0.30f + (i * panW * 0.12f)
            val py = h * 0.14f + pPhase * (cy - h * 0.20f)
            particlePaint.color = sazonColors[i % sazonColors.size]
            particlePaint.alpha = ((1f - pPhase * 0.65f) * 230).toInt().coerceIn(40, 255)
            canvas.drawCircle(px, py, w * 0.018f, particlePaint)
        }

        // 2. Ingredientes saltando al saltear
        val ingColors = intArrayOf(0xFFF5B81F.toInt(), 0xFF65A30D.toInt(), 0xFFEA580C.toInt(), 0xFF2B5424.toInt())
        for (i in 0 until 4) {
            val jPhase = (phase * 2f + i * 0.25f) % 1f
            val jump = sin(jPhase * PI.toFloat()) * (h * 0.22f)
            val ix = cx - panW * 0.26f + i * (panW * 0.17f)
            val iy = cy - panH * 0.15f - jump + lift
            particlePaint.color = ingColors[i]
            particlePaint.alpha = 255
            canvas.drawCircle(ix, iy, w * 0.034f, particlePaint)
        }

        // 3. Vapor suave subiendo
        steamPaint.strokeWidth = w * 0.022f
        for (i in 0..1) {
            val sPhase = (phase + i * 0.5f) % 1f
            val sx = cx - panW * 0.14f + i * (panW * 0.28f)
            val sy = cy - panH * 0.65f - sPhase * (h * 0.14f)
            steamPaint.alpha = ((1f - sPhase) * 140).toInt().coerceIn(0, 140)
            steamPath.reset()
            steamPath.moveTo(sx, sy)
            steamPath.quadTo(sx - w * 0.03f, sy - h * 0.05f, sx + w * 0.02f, sy - h * 0.10f)
            canvas.drawPath(steamPath, steamPaint)
        }

        // 4. Paila inclinándose suavemente
        canvas.save()
        canvas.rotate(tilt, cx, cy + lift)

        // Mango verde SIRAE
        handlePaint.strokeWidth = h * 0.065f
        canvas.drawLine(
            cx + panW * 0.44f,
            cy + lift,
            cx + panW * 0.86f,
            cy - panH * 0.35f + lift,
            handlePaint
        )

        // Cuerpo de la paila (semicírculo / cuenco)
        pailaRect.set(
            cx - panW * 0.50f,
            cy - panH * 0.45f + lift,
            cx + panW * 0.50f,
            cy + panH * 0.95f + lift
        )
        canvas.drawArc(pailaRect, 0f, 180f, true, pailaPaint)

        // Borde dorado superior de la paila
        rimPaint.strokeWidth = h * 0.032f
        canvas.drawLine(
            cx - panW * 0.50f,
            cy + panH * 0.24f + lift,
            cx + panW * 0.50f,
            cy + panH * 0.24f + lift,
            rimPaint
        )

        canvas.restore()
    }
}

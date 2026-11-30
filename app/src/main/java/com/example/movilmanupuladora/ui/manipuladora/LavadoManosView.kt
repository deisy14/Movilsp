package com.example.movilmanupuladora.ui.manipuladora

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

/**
 * Ícono animado e interactivo de bioseguridad y cuidado (escudo dorado pulsante con corazón y destellos).
 */
class LavadoManosView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var boostScale = 0f

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFDE68A.toInt()
        style = Paint.Style.FILL
    }
    private val shieldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF5B81F.toInt()
        style = Paint.Style.FILL
    }
    private val shieldStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF92400E.toInt()
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val heartPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD97706.toInt()
        style = Paint.Style.FILL
    }
    private val shieldPath = Path()
    private val heartPath = Path()

    init {
        isClickable = true
        setOnClickListener {
            boostScale = 0.16f
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1800L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    if (boostScale > 0.005f) boostScale *= 0.88f else boostScale = 0f
                    invalidate()
                }
                start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
        animator = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val pulse = 1f + sin(phase * 2f * PI.toFloat()) * 0.05f + boostScale

        // Halo suave pulsante
        haloPaint.alpha = (110 + (sin(phase * 2f * PI.toFloat()) * 45).toInt()).coerceIn(60, 170)
        canvas.drawCircle(cx, cy, w * 0.45f * pulse, haloPaint)

        // Escudo dorado centrado
        canvas.save()
        canvas.scale(pulse, pulse, cx, cy)
        shieldPath.reset()
        shieldPath.moveTo(cx, h * 0.16f)
        shieldPath.lineTo(w * 0.78f, h * 0.27f)
        shieldPath.quadTo(w * 0.78f, h * 0.64f, cx, h * 0.84f)
        shieldPath.quadTo(w * 0.22f, h * 0.64f, w * 0.22f, h * 0.27f)
        shieldPath.close()

        shieldStrokePaint.strokeWidth = w * 0.045f
        canvas.drawPath(shieldPath, shieldPaint)
        canvas.drawPath(shieldPath, shieldStrokePaint)

        // Corazón blanco dentro del escudo
        heartPath.reset()
        heartPath.moveTo(cx, h * 0.64f)
        heartPath.cubicTo(w * 0.30f, h * 0.52f, w * 0.33f, h * 0.35f, cx, h * 0.43f)
        heartPath.cubicTo(w * 0.67f, h * 0.35f, w * 0.70f, h * 0.52f, cx, h * 0.64f)
        heartPath.close()
        canvas.drawPath(heartPath, heartPaint)
        canvas.restore()

        // Destellos animados alrededor
        val s1 = ((phase + 0.0f) % 1f)
        val s2 = ((phase + 0.5f) % 1f)
        sparklePaint.alpha = (sin(s1 * PI.toFloat()) * 220).toInt().coerceIn(0, 220)
        canvas.drawCircle(w * 0.16f, h * 0.22f, w * 0.045f, sparklePaint)
        sparklePaint.alpha = (sin(s2 * PI.toFloat()) * 220).toInt().coerceIn(0, 220)
        canvas.drawCircle(w * 0.84f, h * 0.20f, w * 0.04f, sparklePaint)
    }
}

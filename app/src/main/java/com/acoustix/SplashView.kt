package com.acoustix

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/** Opening animation: the Soniq-X waveform, drawn entirely in code. Tap to skip. */
class SplashView(context: Context) : View(context) {
    // Measured on a 63-unit wide grid: x centre and full height of each bar.
    private val xs = floatArrayOf(5.3f, 10.8f, 16.4f, 21.6f, 26.7f, 32.4f, 37.5f, 42.7f, 48f, 53.3f, 58.4f)
    private val heights = floatArrayOf(6f, 12f, 18f, 8f, 4f, 28f, 12f, 8f, 16f, 4f, 6f)
    private val barWidth = 2.8f

    private val cyan = 0xFF33FFFE.toInt()
    private val bars = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan }

    private val total = 1000f
    private var time = 0f
    private val animator = ValueAnimator.ofFloat(0f, total).apply {
        duration = total.toLong()
        interpolator = LinearInterpolator()
        addUpdateListener {
            time = it.animatedValue as Float
            alpha = 1f - phase(800f, 200f)
            invalidate()
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                post { (parent as? ViewGroup)?.removeView(this@SplashView) }
            }
        })
    }

    init {
        setBackgroundColor(0xFF000000.toInt())
        isClickable = true // keeps taps away from the screen underneath
        setOnClickListener { animator.end() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); animator.start() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    /** Progress 0..1 of a step that begins at [start] ms and lasts [length] ms. */
    private fun phase(start: Float, length: Float) = ((time - start) / length).coerceIn(0f, 1f)
    private fun easeOut(t: Float) = 1f - (1f - t).pow(3)

    override fun onDraw(canvas: Canvas) {
        val unit = min(width, height) * 0.56f / 63f
        val midX = width / 2f
        val midY = height / 2f
        val w = barWidth * unit

        // The mark settles in gently, then eases forward as the screen fades out.
        val scale = 0.96f + 0.04f * easeOut(phase(0f, 700f)) + 0.04f * phase(800f, 200f)
        canvas.scale(scale, scale, midX, midY)
        bars.alpha = (phase(0f, 180f) * 255).toInt()

        for (i in xs.indices) {
            // Bars open from the centre outwards, with no bounce.
            val grow = easeOut(phase(80f + abs(i - 5) * 35f, 450f))
            val h = w + (heights[i] * unit - w) * grow
            val x = midX + (xs[i] - 31.85f) * unit
            canvas.drawRoundRect(x - w / 2, midY - h / 2, x + w / 2, midY + h / 2, w / 2, w / 2, bars)
        }
    }
}

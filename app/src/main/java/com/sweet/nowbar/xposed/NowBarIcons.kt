package com.sweet.nowbar.xposed

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * Crisp Canvas-drawn vector icons matching Samsung One UI 7 Now Bar aesthetics.
 */
object NowBarIcons {

    private fun icon(iconColor: Int, drawBlock: (Canvas, Float, Float, Paint) -> Unit): Drawable {
        return object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = iconColor
                style = Paint.Style.FILL
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }

            override fun draw(canvas: Canvas) {
                val w = bounds.width().toFloat()
                val h = bounds.height().toFloat()
                if (w <= 0f || h <= 0f) return
                drawBlock(canvas, w, h, paint)
            }

            override fun setAlpha(alpha: Int) {
                paint.alpha = alpha
            }

            override fun setColorFilter(cf: ColorFilter?) {
                paint.colorFilter = cf
            }

            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun play(color: Int = Color.WHITE): Drawable = icon(color) { c, w, h, p ->
        val path = Path().apply {
            moveTo(w * 0.26f, h * 0.18f)
            lineTo(w * 0.26f, h * 0.82f)
            lineTo(w * 0.82f, h * 0.50f)
            close()
        }
        c.drawPath(path, p)
    }

    fun pause(color: Int = Color.WHITE): Drawable = icon(color) { c, w, h, p ->
        val r = w * 0.08f
        c.drawRoundRect(RectF(w * 0.24f, h * 0.20f, w * 0.42f, h * 0.80f), r, r, p)
        c.drawRoundRect(RectF(w * 0.58f, h * 0.20f, w * 0.76f, h * 0.80f), r, r, p)
    }

    fun next(color: Int = Color.WHITE): Drawable = icon(color) { c, w, h, p ->
        val path = Path().apply {
            moveTo(w * 0.18f, h * 0.22f)
            lineTo(w * 0.18f, h * 0.78f)
            lineTo(w * 0.64f, h * 0.50f)
            close()
        }
        c.drawPath(path, p)
        val r = w * 0.06f
        c.drawRoundRect(RectF(w * 0.68f, h * 0.22f, w * 0.82f, h * 0.78f), r, r, p)
    }

    fun prev(color: Int = Color.WHITE): Drawable = icon(color) { c, w, h, p ->
        val r = w * 0.06f
        c.drawRoundRect(RectF(w * 0.18f, h * 0.22f, w * 0.32f, h * 0.78f), r, r, p)
        val path = Path().apply {
            moveTo(w * 0.82f, h * 0.22f)
            lineTo(w * 0.82f, h * 0.78f)
            lineTo(w * 0.36f, h * 0.50f)
            close()
        }
        c.drawPath(path, p)
    }

    fun bolt(color: Int = Color.parseColor("#30D158")): Drawable = icon(color) { c, w, h, p ->
        val path = Path().apply {
            moveTo(w * 0.56f, h * 0.10f)
            lineTo(w * 0.22f, h * 0.54f)
            lineTo(w * 0.48f, h * 0.54f)
            lineTo(w * 0.40f, h * 0.90f)
            lineTo(w * 0.78f, h * 0.44f)
            lineTo(w * 0.52f, h * 0.44f)
            close()
        }
        c.drawPath(path, p)
    }

    fun timer(color: Int = Color.parseColor("#FF9F0A")): Drawable = icon(color) { c, w, h, p ->
        val s = min(w, h)
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.11f
        c.drawCircle(w * 0.5f, h * 0.54f, s * 0.32f, p)
        c.drawLine(w * 0.5f, h * 0.54f, w * 0.5f, h * 0.34f, p)
        c.drawLine(w * 0.5f, h * 0.54f, w * 0.65f, h * 0.54f, p)
        c.drawLine(w * 0.40f, h * 0.14f, w * 0.60f, h * 0.14f, p)
    }

    fun musicNote(color: Int = Color.parseColor("#0A84FF")): Drawable = icon(color) { c, w, h, p ->
        p.style = Paint.Style.FILL
        c.drawCircle(w * 0.36f, h * 0.72f, w * 0.14f, p)
        val r = w * 0.05f
        c.drawRoundRect(RectF(w * 0.44f, h * 0.20f, w * 0.54f, h * 0.72f), r, r, p)
        val flag = Path().apply {
            moveTo(w * 0.48f, h * 0.20f)
            lineTo(w * 0.76f, h * 0.30f)
            lineTo(w * 0.76f, h * 0.44f)
            lineTo(w * 0.48f, h * 0.34f)
            close()
        }
        c.drawPath(flag, p)
    }

    fun cameraDot(color: Int = Color.parseColor("#34D17A")): Drawable = icon(color) { c, w, h, p ->
        val s = min(w, h)
        p.style = Paint.Style.FILL
        p.alpha = 70
        c.drawCircle(w * 0.5f, h * 0.5f, s * 0.38f, p)
        p.alpha = 255
        c.drawCircle(w * 0.5f, h * 0.5f, s * 0.22f, p)
    }

    fun bluetooth(color: Int = Color.parseColor("#0A84FF")): Drawable = icon(color) { c, w, h, p ->
        val s = min(w, h)
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.10f
        val path = Path().apply {
            moveTo(w * 0.32f, h * 0.32f)
            lineTo(w * 0.68f, h * 0.68f)
            lineTo(w * 0.50f, h * 0.84f)
            lineTo(w * 0.50f, h * 0.16f)
            lineTo(w * 0.68f, h * 0.32f)
            lineTo(w * 0.32f, h * 0.68f)
        }
        c.drawPath(path, p)
    }

    fun bell(color: Int = Color.parseColor("#FFD60A")): Drawable = icon(color) { c, w, h, p ->
        val s = min(w, h)
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.10f
        val body = Path().apply {
            moveTo(w * 0.26f, h * 0.66f)
            lineTo(w * 0.30f, h * 0.42f)
            arcTo(RectF(w * 0.30f, h * 0.20f, w * 0.70f, h * 0.60f), 180f, 180f, false)
            lineTo(w * 0.74f, h * 0.66f)
            close()
        }
        c.drawPath(body, p)
        p.style = Paint.Style.FILL
        c.drawCircle(w * 0.50f, h * 0.76f, s * 0.08f, p)
    }
}

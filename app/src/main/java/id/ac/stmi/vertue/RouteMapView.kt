package id.ac.stmi.vertue

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.hypot

/**
 * Peta sederhana (tanpa Google Maps SDK): blok kota, jalan, garis rute, pin tujuan,
 * dan kendaraan yang bergerak pelan di sepanjang rute.
 */
class RouteMapView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    /** true = tampilkan rute + kendaraan. false = hanya pin workshop di tengah. */
    var showRoute: Boolean = true
        set(value) { field = value; invalidate() }

    var baseProgress: Float = 0.3f

    private val dn = resources.displayMetrics.density
    private val navy = 0xFF1F2A44.toInt()
    private val gold = 0xFFC6A75E.toInt()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    // Garis tepi blok (pecahan lebar/tinggi). Celah antar blok = jalan.
    private val xs = floatArrayOf(0f, 0.15f, 0.38f, 0.55f, 0.78f, 1f)
    private val ys = floatArrayOf(0f, 0.30f, 0.46f, 0.62f, 0.78f, 1f)

    // Rute: titik-titik yang jatuh tepat di tengah jalan
    private val routeFrac = arrayOf(
        floatArrayOf(0.15f, 0.30f),
        floatArrayOf(0.38f, 0.30f),
        floatArrayOf(0.38f, 0.62f),
        floatArrayOf(0.55f, 0.62f),
        floatArrayOf(0.55f, 0.78f)
    )
    private var px = FloatArray(0)
    private var py = FloatArray(0)
    private var cum = FloatArray(0)
    private var total = 1f
    private var progress = 0.3f
    private var anim: ValueAnimator? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        px = FloatArray(routeFrac.size) { routeFrac[it][0] * w }
        py = FloatArray(routeFrac.size) { routeFrac[it][1] * h }
        cum = FloatArray(routeFrac.size)
        for (i in 1 until routeFrac.size) {
            cum[i] = cum[i - 1] + hypot(px[i] - px[i - 1], py[i] - py[i - 1])
        }
        total = cum.last().coerceAtLeast(1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 22_000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                progress = baseProgress + (0.92f - baseProgress) * (it.animatedValue as Float)
                if (showRoute) invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()

        // Latar putih = jalan
        canvas.drawColor(0xFFFFFFFF.toInt())

        // Blok kota
        val gap = 7 * dn
        for (i in 0 until xs.size - 1) for (j in 0 until ys.size - 1) {
            fill.color = when {
                i == 3 && j == 0 -> 0xFFD6E5D2.toInt()           // taman
                (i + j) % 2 == 0 -> 0xFFE3E8EF.toInt()
                else -> 0xFFE9EDF3.toInt()
            }
            canvas.drawRoundRect(
                xs[i] * w + gap, ys[j] * h + gap, xs[i + 1] * w - gap, ys[j + 1] * h - gap,
                10 * dn, 10 * dn, fill
            )
        }

        if (!showRoute) {
            drawPin(canvas, w * 0.5f, h * 0.62f)
            return
        }

        // Rute (garis putih tebal sebagai tepi, lalu navy)
        val path = Path().apply {
            moveTo(px[0], py[0])
            for (i in 1 until px.size) lineTo(px[i], py[i])
        }
        stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = 10 * dn
        canvas.drawPath(path, stroke)
        stroke.color = navy; stroke.strokeWidth = 5 * dn
        canvas.drawPath(path, stroke)

        // Titik awal
        fill.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(px[0], py[0], 11 * dn, fill)
        stroke.color = gold; stroke.strokeWidth = 3.5f * dn
        canvas.drawCircle(px[0], py[0], 11 * dn, stroke)
        fill.color = navy
        canvas.drawCircle(px[0], py[0], 4 * dn, fill)

        // Pin tujuan
        drawPin(canvas, px.last(), py.last())

        // Kendaraan
        val (vx, vy) = pointAt(progress)
        fill.color = navy
        canvas.drawCircle(vx, vy, 14 * dn, fill)
        stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = 3 * dn
        canvas.drawCircle(vx, vy, 14 * dn, stroke)
        fill.color = gold
        canvas.drawCircle(vx, vy, 5 * dn, fill)
    }

    private fun drawPin(canvas: Canvas, x: Float, y: Float) {
        val r = 13 * dn
        val cy = y - 24 * dn
        fill.color = navy
        canvas.drawCircle(x, cy, r, fill)
        val tri = Path().apply {
            moveTo(x - 9 * dn, cy + 8 * dn)
            lineTo(x + 9 * dn, cy + 8 * dn)
            lineTo(x, y)
            close()
        }
        canvas.drawPath(tri, fill)
        fill.color = gold
        canvas.drawCircle(x, cy, 5.5f * dn, fill)
    }

    private fun pointAt(f: Float): Pair<Float, Float> {
        val d = f.coerceIn(0f, 1f) * total
        for (i in 1 until cum.size) {
            if (d <= cum[i]) {
                val seg = (cum[i] - cum[i - 1]).coerceAtLeast(1f)
                val t = (d - cum[i - 1]) / seg
                return Pair(px[i - 1] + (px[i] - px[i - 1]) * t, py[i - 1] + (py[i] - py[i - 1]) * t)
            }
        }
        return Pair(px.last(), py.last())
    }
}
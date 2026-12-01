package id.ac.stmi.vertue

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import kotlin.math.abs

/**
 * Peta OpenStreetMap sungguhan (tanpa API key).
 * - Marker driver bergerak halus mengikuti posisi GPS terbaru, kamera ikut driver
 * - Panah di marker menunjukkan arah hadap driver (bila sedang bergerak)
 * - Marker tujuan + garis antara driver dan tujuan
 * - [arrived] = true bila driver sudah dalam radius Geo.ARRIVE_RADIUS_M dari tujuan
 *
 * Di HP driver, peta otomatis mengikuti GPS sendiri lewat [LocationBus].
 * Di HP pelanggan, panggil [setDriver] dengan posisi dari Firebase.
 */
class RouteMapView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    /** true = tampilkan driver + tujuan. false = hanya pin workshop di tengah peta. */
    var showRoute: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            fitted = false
            refresh()
        }

    /** Dipertahankan agar kode lama tetap jalan (tujuan sekarang diatur lewat [setDestination]). */
    @Suppress("unused")
    var reversed: Boolean = false

    /** Ikuti GPS HP ini sendiri (dipakai di sisi driver). */
    var listenLocal: Boolean = true

    var arrived: Boolean = false
        private set

    var onArrivedChanged: ((Boolean) -> Unit)? = null

    private val dn = resources.displayMetrics.density
    private val navy = 0xFF1F2A44.toInt()
    private val gold = 0xFFC6A75E.toInt()

    init {
        // Konfigurasi osmdroid harus selesai SEBELUM MapView dibuat
        Configuration.getInstance().apply {
            load(context, context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            userAgentValue = context.packageName
            osmdroidBasePath = File(context.cacheDir, "osmdroid")
            osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles")
        }
    }

    private val map = MapView(context).apply {
        setTileSource(TileSourceFactory.MAPNIK)
        setMultiTouchControls(true)
        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        isTilesScaledToDpi = true
        minZoomLevel = 4.0
        maxZoomLevel = 19.0
        controller.setZoom(15.0)
        controller.setCenter(GeoPoint(WORKSHOP_LAT, WORKSHOP_LNG))
    }

    private val line = Polyline().apply {
        outlinePaint.color = navy
        outlinePaint.strokeWidth = 5 * dn
        isEnabled = false
    }

    private val destMarker = Marker(map).apply {
        setIcon(BitmapDrawable(resources, pinBitmap()))
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        setInfoWindow(null)
        isEnabled = false
    }

    private val driverMarker = Marker(map).apply {
        setIcon(BitmapDrawable(resources, vehicleBitmap(-1f)))
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        setInfoWindow(null)
        isEnabled = false
    }

    private var hasDriver = false
    private var hasDest = false
    private var driverPos = GeoPoint(WORKSHOP_LAT, WORKSHOP_LNG)
    private var destPos = GeoPoint(WORKSHOP_LAT, WORKSHOP_LNG)
    private var moveAnim: ValueAnimator? = null
    private var fitted = false

    /** true = pengguna sedang menggeser/zoom peta, kamera berhenti mengikuti driver sementara. */
    private var touched = false
    private val resumeFollow = Runnable { touched = false }

    private var lastUpdateAt = 0L
    private var shownBearing = -1f

    private val localListener: (Location) -> Unit = {
        val b = if (it.hasBearing() && it.hasSpeed() && it.speed > 1f) it.bearing else -1f
        setDriver(it.latitude, it.longitude, b)
    }

    init {
        map.overlays.add(line)
        map.overlays.add(destMarker)
        map.overlays.add(driverMarker)
        map.overlays.add(CopyrightOverlay(context)) // atribusi OpenStreetMap (wajib)
        addView(map, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        refresh()
    }

    // ------------------------------------------------------------------
    // API
    // ------------------------------------------------------------------

    /**
     * Posisi terbaru driver. Marker berpindah dengan animasi halus dan kamera ikut.
     * [bearing] = arah hadap dalam derajat (0-360). Isi nilai negatif bila tidak diketahui.
     */
    fun setDriver(lat: Double, lng: Double, bearing: Float = -1f) {
        val to = GeoPoint(lat, lng)
        updateArrow(bearing)

        val now = SystemClock.elapsedRealtime()
        val gap = if (lastUpdateAt == 0L) 1000L else now - lastUpdateAt
        lastUpdateAt = now

        if (!hasDriver) {
            hasDriver = true
            driverPos = to
            driverMarker.setPosition(to)
            fitted = false
            checkArrival()
            refresh()
            return
        }

        moveAnim?.cancel()
        val from = driverPos
        val jump = Geo.distance(from.latitude, from.longitude, lat, lng)

        // Lompatan jauh (misalnya baru tersambung lagi): langsung pindah, jangan dianimasikan
        if (jump > 300f) {
            driverPos = to
            driverMarker.setPosition(to)
            updateLine()
            checkArrival(to)
            if (!touched && fitted && showRoute) map.controller.setCenter(to)
            map.invalidate()
            return
        }

        moveAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            // Durasi mengikuti jeda antar update supaya marker selalu bergerak dan tidak tertinggal
            duration = gap.coerceIn(300L, 1500L)
            interpolator = LinearInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                driverPos = GeoPoint(
                    from.latitude + (lat - from.latitude) * f,
                    from.longitude + (lng - from.longitude) * f
                )
                driverMarker.setPosition(driverPos)
                updateLine()
                if (!touched && fitted && showRoute) map.controller.setCenter(driverPos)
                map.invalidate()
            }
            start()
        }
        checkArrival(to)
    }

    fun setDestination(lat: Double, lng: Double) {
        if (hasDest && destPos.latitude == lat && destPos.longitude == lng) return
        destPos = GeoPoint(lat, lng)
        hasDest = true
        fitted = false
        checkArrival()
        refresh()
    }

    fun clearDestination() {
        if (!hasDest) return
        hasDest = false
        checkArrival()
        refresh()
    }

    // ------------------------------------------------------------------
    // Internal
    // ------------------------------------------------------------------

    /** Ganti ikon hanya bila arah berubah cukup besar. Bila driver berhenti, arah terakhir dipertahankan. */
    private fun updateArrow(bearing: Float) {
        if (bearing < 0f) return
        if (shownBearing >= 0f) {
            var d = abs(bearing - shownBearing)
            if (d > 180f) d = 360f - d
            if (d < 4f) return
        }
        shownBearing = bearing
        driverMarker.setIcon(BitmapDrawable(resources, vehicleBitmap(bearing)))
    }

    private fun setArrived(v: Boolean) {
        if (arrived == v) return
        arrived = v
        onArrivedChanged?.invoke(v)
    }

    private fun checkArrival(target: GeoPoint = driverPos) {
        if (!hasDriver || !hasDest) {
            setArrived(false)
            return
        }
        val d = Geo.distance(target.latitude, target.longitude, destPos.latitude, destPos.longitude)
        setArrived(d <= Geo.ARRIVE_RADIUS_M)
    }

    private fun updateLine() {
        if (hasDriver && hasDest) line.setPoints(listOf(driverPos, destPos))
    }

    private fun refresh() {
        if (!showRoute) {
            driverMarker.isEnabled = false
            line.isEnabled = false
            destMarker.isEnabled = true
            destMarker.setPosition(GeoPoint(WORKSHOP_LAT, WORKSHOP_LNG))
            map.controller.setZoom(16.0)
            map.controller.setCenter(GeoPoint(WORKSHOP_LAT, WORKSHOP_LNG))
            map.invalidate()
            return
        }
        driverMarker.isEnabled = hasDriver
        destMarker.isEnabled = hasDest
        destMarker.setPosition(destPos)
        line.isEnabled = hasDriver && hasDest
        updateLine()
        if (!fitted && (hasDriver || hasDest)) fit()
        map.invalidate()
    }

    private fun fit() {
        if (map.isLayoutOccurred()) doFit()
        else map.addOnFirstLayoutListener { _, _, _, _, _ -> doFit() }
    }

    private fun doFit() {
        val pts = mutableListOf<GeoPoint>()
        if (hasDriver) pts.add(driverPos)
        if (hasDest) pts.add(destPos)
        when {
            pts.isEmpty() -> return
            pts.size == 1 -> {
                map.controller.setZoom(16.0)
                map.controller.setCenter(pts[0])
            }
            else -> {
                val box = BoundingBox.fromGeoPoints(pts)
                if (box.latitudeSpan < 0.00005 && box.longitudeSpan < 0.00005) {
                    map.controller.setZoom(17.0)
                    map.controller.setCenter(pts[0])
                } else {
                    map.zoomToBoundingBox(box, false, (56 * dn).toInt())
                }
            }
        }
        fitted = true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true) // supaya ScrollView tidak merebut gesture geser peta
                removeCallbacks(resumeFollow)
            }
            MotionEvent.ACTION_MOVE -> touched = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                // 10 detik setelah pengguna selesai menyentuh peta, kamera ikut driver lagi
                removeCallbacks(resumeFollow)
                postDelayed(resumeFollow, 10_000L)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        map.onResume()
        if (listenLocal) LocationBus.add(localListener)
    }

    override fun onDetachedFromWindow() {
        LocationBus.remove(localListener)
        removeCallbacks(resumeFollow)
        moveAnim?.cancel()
        map.onPause()
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------------
    // Ikon marker (digambar kode, tanpa file drawable)
    // ------------------------------------------------------------------

    /** Bulatan navy. [bearing] >= 0 -> panah emas menunjuk arah hadap; negatif -> titik emas biasa. */
    private fun vehicleBitmap(bearing: Float): Bitmap {
        val s = (38 * dn).toInt()
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = s / 2f
        p.style = Paint.Style.FILL; p.color = navy
        c.drawCircle(cx, cx, cx - 3 * dn, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3 * dn; p.color = 0xFFFFFFFF.toInt()
        c.drawCircle(cx, cx, cx - 3 * dn, p)
        p.style = Paint.Style.FILL; p.color = gold
        if (bearing >= 0f) {
            c.save()
            c.rotate(bearing, cx, cx)
            val arrow = Path().apply {
                moveTo(cx, cx - 10 * dn)
                lineTo(cx + 6.5f * dn, cx + 7 * dn)
                lineTo(cx, cx + 3 * dn)
                lineTo(cx - 6.5f * dn, cx + 7 * dn)
                close()
            }
            c.drawPath(arrow, p)
            c.restore()
        } else {
            c.drawCircle(cx, cx, 6 * dn, p)
        }
        return b
    }

    private fun pinBitmap(): Bitmap {
        val w = (32 * dn).toInt()
        val h = (44 * dn).toInt()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = w / 2f
        val cy = 16 * dn
        p.color = navy
        c.drawCircle(cx, cy, 13 * dn, p)
        val tri = Path().apply {
            moveTo(cx - 9 * dn, cy + 8 * dn)
            lineTo(cx + 9 * dn, cy + 8 * dn)
            lineTo(cx, h.toFloat())
            close()
        }
        c.drawPath(tri, p)
        p.color = gold
        c.drawCircle(cx, cy, 5.5f * dn, p)
        return b
    }
}
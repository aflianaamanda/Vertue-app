package id.ac.stmi.vertue

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

class LiveTrackingActivity : BaseActivity() {

    private var order: Order? = null
    private var localPhase = 0

    // Tampilan sedang mode live (ada driver) atau mode menunggu (belum ada driver)
    private var liveShown = false
    private var livePhase = 0
    private var baseStatus = ""

    private var stopObserve: (() -> Unit)? = null
    private var lastPoint: DriverPoint? = null

    // Cek ulang tiap 10 detik supaya "sinyal putus" tetap terdeteksi walau tidak ada data baru
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            val p = lastPoint
            if (p != null && liveShown) renderLive(p)
            handler.postDelayed(this, 10_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_live_tracking)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        applyTopInset(findViewById(R.id.layoutLiveHeader))

        // Isi lembar bawah tidak tertutup tombol navigasi sistem
        val content = findViewById<View>(R.id.sheetContent)
        val basePad = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, basePad + bottom)
            insets
        }
        ViewCompat.requestApplyInsets(content)

        val o = Repo.find(intent.getStringExtra("id")) ?: Repo.active() ?: Repo.orders.firstOrNull()
        if (o == null) { finish(); return }
        order = o
        localPhase = trackPhase(o)

        findViewById<TextView>(R.id.tvOrdTitle).text = o.title
        findViewById<TextView>(R.id.tvOrdNote).text = o.note.ifBlank { "Pesanan #${o.id}" }
        findViewById<RouteMapView>(R.id.mapView).listenLocal = false // peta pelanggan hanya ikut data server

        // Tampilan awal: kalau data lokal sudah tahu ada driver, langsung mode live; kalau tidak, menunggu.
        val d = o.driver
        if (d != null && localPhase != 0) showLive(o, d.name, d.phone, d.plate, localPhase)
        else showWaiting()
    }

    override fun onStart() {
        super.onStart()
        val o = order ?: return
        stopObserve = TrackingRepo.observe(o.id) { p -> onPoint(p) }
        handler.postDelayed(ticker, 10_000L)
    }

    override fun onStop() {
        stopObserve?.invoke()
        stopObserve = null
        handler.removeCallbacks(ticker)
        super.onStop()
    }

    /** Data dari Firebase: menentukan tampilan live atau menunggu. */
    private fun onPoint(p: DriverPoint?) {
        val o = order ?: return
        lastPoint = p

        if (p == null) {
            // Tidak ada data driver di server. Kalau data lokal juga tidak tahu ada driver -> mode menunggu.
            val d = o.driver
            if (!(d != null && localPhase != 0)) showWaiting()
            return
        }

        val ph = when (p.phase) {
            "TO_LOCATION" -> 1
            "TO_WORKSHOP" -> 2
            "TO_CUSTOMER" -> 3
            else -> localPhase.coerceAtLeast(1)
        }
        if (!liveShown || livePhase != ph) {
            val local = o.driver
            showLive(
                o,
                p.driverName.ifBlank { local?.name ?: "Driver" },
                p.driverPhone.ifBlank { local?.phone ?: "" },
                p.driverPlate.ifBlank { local?.plate ?: "" },
                ph
            )
        }
        renderLive(p)
    }

    /** Belum ada driver yang bertugas. */
    private fun showWaiting() {
        liveShown = false
        livePhase = 0
        findViewById<RouteMapView>(R.id.mapView).showRoute = false

        findViewById<TextView>(R.id.tvEtaLabel).text = "Tracking Driver"
        findViewById<TextView>(R.id.tvEtaValue).text = "Belum dimulai"
        findViewById<TextView>(R.id.tvLiveStatus).text = "Belum ada driver yang bertugas"

        findViewById<View>(R.id.rowDriver).visibility = View.GONE
        findViewById<View>(R.id.rowFrom).visibility = View.GONE
        findViewById<View>(R.id.divRoute).visibility = View.GONE
        findViewById<TextView>(R.id.tvTo).text = WORKSHOP_NAME
        findViewById<TextView>(R.id.tvToSub).text = "Posisi driver akan tampil di peta setelah ia berangkat"
        findViewById<View>(R.id.btnOpenMaps).visibility = View.GONE
    }

    /** Ada driver bertugas: tampilkan info driver, rute, dan peta live. */
    private fun showLive(o: Order, name: String, phone: String, plate: String, ph: Int) {
        liveShown = true
        livePhase = ph
        findViewById<RouteMapView>(R.id.mapView).showRoute = true

        baseStatus = when (ph) {
            1 -> "Driver sedang menuju lokasi Anda"
            2 -> "Mobil dalam perjalanan ke workshop"
            else -> "Driver sedang mengantar mobil Anda"
        }
        findViewById<TextView>(R.id.tvEtaLabel).text = "Estimasi Tiba"
        findViewById<TextView>(R.id.tvEtaValue).text = "Menghitung…"
        findViewById<TextView>(R.id.tvLiveStatus).text = "Menunggu lokasi driver…"

        findViewById<View>(R.id.rowDriver).visibility = View.VISIBLE
        findViewById<TextView>(R.id.tvDriverInitial).text = name.take(1).uppercase()
        findViewById<TextView>(R.id.tvDriverName).text = name
        findViewById<TextView>(R.id.tvDriverRole).text =
            if (plate.isBlank()) "Driver Vertue" else "Driver Vertue · $plate"

        findViewById<View>(R.id.rowFrom).visibility = View.VISIBLE
        findViewById<View>(R.id.divRoute).visibility = View.VISIBLE
        val customer = o.pickupAddress.ifBlank { "Lokasi Anda" }
        val from: String; val fromSub: String; val to: String; val toSub: String
        if (ph == 2) {
            from = customer; fromSub = "Lokasi jemput"
            to = WORKSHOP_NAME; toSub = "Workshop Vertue"
        } else {
            from = WORKSHOP_NAME; fromSub = "Workshop Vertue"
            to = customer; toSub = if (ph == 1) "Lokasi jemput" else "Alamat antar"
        }
        findViewById<TextView>(R.id.tvFrom).text = from
        findViewById<TextView>(R.id.tvFromSub).text = fromSub
        findViewById<TextView>(R.id.tvTo).text = to
        findViewById<TextView>(R.id.tvToSub).text = toSub

        findViewById<View>(R.id.btnChat).setOnClickListener {
            if (phone.isBlank()) toast("Nomor driver belum tersedia")
            else openSafe(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$phone?text=Halo%20${Uri.encode(name)}")))
        }
        findViewById<View>(R.id.btnCall).setOnClickListener {
            if (phone.isBlank()) toast("Nomor driver belum tersedia")
            else openSafe(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
        }
        findViewById<View>(R.id.btnOpenMaps).visibility = View.GONE
    }

    /** Dipanggil setiap ada posisi baru dari driver. */
    private fun renderLive(p: DriverPoint) {
        val map = findViewById<RouteMapView>(R.id.mapView)
        val tvStatus = findViewById<TextView>(R.id.tvLiveStatus)

        map.setDriver(p.lat, p.lng, if (p.speedMs > 1f) p.bearing else -1f)
        val dLat = p.destLat
        val dLng = p.destLng
        if (dLat != null && dLng != null) {
            map.setDestination(dLat, dLng)

            val meters = Geo.distance(p.lat, p.lng, dLat, dLng)
            val kmh = max(p.speedMs * 3.6f, 20f) // asumsi kecepatan minimum 20 km/jam
            val minutes = ceil(meters / 1000f / kmh * 60f).toInt().coerceAtLeast(1)
            findViewById<TextView>(R.id.tvEtaLabel).text = "Estimasi Tiba · ${Geo.formatDistance(meters)} lagi"
            findViewById<TextView>(R.id.tvEtaValue).text =
                if (meters < 100f) "Sudah dekat" else "${at(minutes)} WIB"
        } else {
            // AUDIT BUG-15: alamat gagal di-geocode / offline -> koordinat tujuan null.
            // Jangan menggantung di "Menghitung…": tampilkan posisi driver + status perjalanan aktif.
            map.clearDestination()
            findViewById<TextView>(R.id.tvEtaLabel).text = "Perjalanan Berlangsung"
            findViewById<TextView>(R.id.tvEtaValue).text =
                if (p.active) "Driver dalam perjalanan" else "Driver telah tiba"
        }

        val stale = TrackingRepo.serverNow() - p.ts > 45_000L
        tvStatus.text = when {
            !p.active && livePhase == 1 -> "Driver sudah tiba di lokasi Anda"
            !p.active -> "Menunggu sinyal driver…"
            stale -> "Sinyal driver terputus, menunggu…"
            else -> baseStatus
        }
    }

    private fun at(min: Int): String {
        val fmt = SimpleDateFormat("HH.mm", Locale("id", "ID"))
        return fmt.format(Calendar.getInstance().apply { add(Calendar.MINUTE, min) }.time)
    }

    private fun openSafe(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { toast("Aplikasi tidak tersedia") }
    }

    companion object {
        const val WORKSHOP_NAME = "Vertue Interior Workshop"
    }
}
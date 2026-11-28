package id.ac.stmi.vertue

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class LiveTrackingActivity : BaseActivity() {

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

        bind()
    }

    private fun bind() {
        val o = Repo.find(intent.getStringExtra("id")) ?: Repo.active() ?: Repo.orders.firstOrNull()
        if (o == null) { finish(); return }

        val d = o.driver
        val phase = trackPhase(o)
        val live = d != null && phase != 0

        findViewById<TextView>(R.id.tvOrdTitle).text = o.title
        findViewById<TextView>(R.id.tvOrdNote).text = o.note.ifBlank { "Pesanan #${o.id}" }

        val map = findViewById<RouteMapView>(R.id.mapView)
        map.showRoute = live

        if (live && d != null) {
            val eta = when (phase) { 1 -> 15; 2 -> 20; else -> 30 }
            val fmt = SimpleDateFormat("HH.mm", Locale("id", "ID"))
            fun at(min: Int) = fmt.format(Calendar.getInstance().apply { add(Calendar.MINUTE, min) }.time)
            findViewById<TextView>(R.id.tvEtaLabel).text = "Estimasi Tiba"
            findViewById<TextView>(R.id.tvEtaValue).text = "${at(eta - 5)} – ${at(eta + 5)} WIB"
            findViewById<TextView>(R.id.tvLiveStatus).text = when (phase) {
                1 -> "Driver sedang menuju lokasi Anda"
                2 -> "Mobil dalam perjalanan ke workshop"
                else -> "Driver sedang mengantar mobil Anda"
            }

            findViewById<View>(R.id.rowDriver).visibility = View.VISIBLE
            findViewById<TextView>(R.id.tvDriverInitial).text = d.name.take(1).uppercase()
            findViewById<TextView>(R.id.tvDriverName).text = d.name
            findViewById<TextView>(R.id.tvDriverRole).text = "Driver Vertue · ${d.plate}"

            findViewById<View>(R.id.rowFrom).visibility = View.VISIBLE
            findViewById<View>(R.id.divRoute).visibility = View.VISIBLE
            val customer = o.pickupAddress.ifBlank { "Lokasi Anda" }
            val from: String; val fromSub: String; val to: String; val toSub: String
            if (phase == 2) {
                from = customer; fromSub = "Lokasi jemput"
                to = WORKSHOP_NAME; toSub = "Workshop Vertue"
            } else {
                from = WORKSHOP_NAME; fromSub = "Workshop Vertue"
                to = customer; toSub = if (phase == 1) "Lokasi jemput" else "Alamat antar"
            }
            findViewById<TextView>(R.id.tvFrom).text = from
            findViewById<TextView>(R.id.tvFromSub).text = fromSub
            findViewById<TextView>(R.id.tvTo).text = to
            findViewById<TextView>(R.id.tvToSub).text = toSub

            findViewById<View>(R.id.btnChat).setOnClickListener {
                openSafe(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${d.phone}?text=Halo%20${Uri.encode(d.name)}")))
            }
            findViewById<View>(R.id.btnCall).setOnClickListener {
                openSafe(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${d.phone}")))
            }
            findViewById<View>(R.id.btnOpenMaps).visibility = View.GONE
        } else {
            // Tidak ada driver: tampilkan lokasi workshop tempat mobil dikerjakan
            findViewById<TextView>(R.id.tvEtaLabel).text = "Estimasi Selesai"
            findViewById<TextView>(R.id.tvEtaValue).text = if (o.estimate == "menyusul") "Menyusul" else o.estimate
            findViewById<TextView>(R.id.tvLiveStatus).text = o.statusLabel

            findViewById<View>(R.id.rowDriver).visibility = View.GONE
            findViewById<View>(R.id.rowFrom).visibility = View.GONE
            findViewById<View>(R.id.divRoute).visibility = View.GONE
            findViewById<TextView>(R.id.tvTo).text = WORKSHOP_NAME
            findViewById<TextView>(R.id.tvToSub).text = "Lokasi pengerjaan mobil Anda"

            val btn = findViewById<View>(R.id.btnOpenMaps)
            btn.visibility = View.VISIBLE
            btn.setOnClickListener {
                val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=Vertue+Interior+Workshop"))
                    .setPackage("com.google.android.apps.maps")
                try { startActivity(geo) } catch (e: Exception) {
                    openSafe(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=Vertue+Interior+Workshop")))
                }
            }
        }
    }

    private fun openSafe(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { toast("Aplikasi tidak tersedia") }
    }

    companion object {
        const val WORKSHOP_NAME = "Vertue Interior Workshop"
    }
}
package id.ac.stmi.vertue

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File

class MainActivity : BaseActivity() {
    private var ready = false

    // Penanda foto terakhir yang dimuat, supaya foto tidak di-decode ulang kalau tidak berubah
    private var photoStamp = -1L

    /** AUDIT BUG-04: cuplikan layanan Beranda diambil dari Catalog.items (satu sumber data dengan Katalog). */
    private val homeServices: List<CatalogItem> by lazy {
        listOf("Retrim Jok Kulit Sintetis", "Retrim Jok Kulit Asli Impor", "Setir & Shift-Knob")
            .mapNotNull { n -> Catalog.items.firstOrNull { it.name == n } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Session.isLoggedIn(this)) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)

        setupBottomNav(R.id.nav_home)
        applyTopInset(findViewById(R.id.layoutTopHeader))

        // Wire Action Click Listeners
        findViewById<View>(R.id.btnCreate).setOnClickListener { go(CreateOrderActivity::class.java) }
        findViewById<View>(R.id.btnTracking)?.setOnClickListener { go(TrackingActivity::class.java) }
        findViewById<View>(R.id.btnServices)?.setOnClickListener { go(ServicesActivity::class.java) }
        findViewById<View>(R.id.btnNotif)?.setOnClickListener { go(NotificationsActivity::class.java) }
        findViewById<View>(R.id.ivAvatar)?.setOnClickListener { go(ProfileActivity::class.java) }
        findViewById<View>(R.id.tvAllServices).setOnClickListener { go(ServicesActivity::class.java) }
        // Ringkasan Perawatan -> Selengkapnya: buka Pesanan Saya di tab "Diproses"
        findViewById<View>(R.id.tvOverviewFilter).setOnClickListener {
            startActivity(Intent(this, OrdersActivity::class.java).putExtra("tab", 1))
        }
        findViewById<View>(R.id.tvSeeProgress).setOnClickListener { go(TrackingActivity::class.java, Repo.active()?.id) }
        findViewById<View>(R.id.btnInvoice).setOnClickListener {
            // AUDIT BUG-13: hanya pesanan milik akun yang sedang login
            val o = Repo.active() ?: Repo.mine().firstOrNull()
            if (o == null) toast("Belum ada tagihan") else go(InvoiceActivity::class.java, o.id)
        }
        ready = true
    }

    override fun onResume() {
        super.onResume()
        if (ready) bind()
    }

    override fun onRemoteDataChanged() {
        if (ready) bind()
    }

    /** Foto profil di ikon bulat atas Beranda (sama dengan foto di halaman Profil). */
    private fun bindAvatar() {
        val iv = findViewById<ImageView>(R.id.ivAvatar) ?: return
        val file = File(filesDir, "profile_${Session.uid(this)}.jpg")
        val stamp = if (file.exists()) file.lastModified() else 0L
        if (stamp == photoStamp) return // tidak ada perubahan, tidak perlu muat ulang
        photoStamp = stamp

        val bmp = if (stamp != 0L) BitmapFactory.decodeFile(file.absolutePath) else null
        if (bmp != null) {
            iv.setImageBitmap(bmp)
        } else {
            iv.setImageResource(R.drawable.bg_photo) // belum ada foto -> gambar bawaan
        }
    }

    /**
     * Ringkasan Perawatan (realtime): angka mengikuti pesanan aktif milik akun ini.
     * Dipanggil dari bind(), yang jalan tiap onResume dan tiap data pesanan berubah dari Firebase.
     */
    private fun bindOverview() {
        val o = Repo.active()
        val hasDone = Repo.mine().any { it.status == OrderStatus.COMPLETED }

        findViewById<TextView>(R.id.tvMetric1Val).text = if (o != null) "${o.progress}%" else "0%"
        findViewById<TextView>(R.id.tvMetric1Sub).text = if (o != null) "Pesanan aktif" else "Belum ada"

        findViewById<TextView>(R.id.tvMetric2Val).text = if (o != null) "${o.step}/8" else "-"
        findViewById<TextView>(R.id.tvMetric2Sub).text = o?.statusLabel ?: "Belum ada pesanan"

        findViewById<TextView>(R.id.tvMetric3Val).text = "2 Tahun"
        findViewById<TextView>(R.id.tvMetric3Sub).text = if (hasDone) "Aktif" else "Setelah selesai"
    }

    private fun bind() {
        findViewById<TextView>(R.id.tvName).text = Session.name(this)
        bindAvatar()

        val o = Repo.active()
        findViewById<View>(R.id.cardActive).visibility = if (o != null) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cardEmpty).visibility = if (o == null) View.VISIBLE else View.GONE
        if (o != null) {
            findViewById<TextView>(R.id.tvActiveTitle).text = o.title
            findViewById<TextView>(R.id.tvActiveSub).text = "Tahap: ${o.statusLabel} · Estimasi ${o.estimate}"
            findViewById<ProgressBar>(R.id.pbActive).progress = o.progress
        }

        bindOverview()

        // AUDIT BUG-13: titik indikator notifikasi belum dibaca, seperti Beranda Driver & Montir
        findViewById<View>(R.id.dotBell)?.visibility =
            if (NotifStore.unreadCount(this) > 0) View.VISIBLE else View.GONE

        // Daftar layanan dibuat sekali saja, tidak dibangun ulang tiap kali halaman tampil
        val list = findViewById<LinearLayout>(R.id.serviceList)
        if (list.childCount != homeServices.size) {
            list.removeAllViews()
            homeServices.forEach { s ->
                val row = LayoutInflater.from(this).inflate(R.layout.item_service_row, list, false)
                row.findViewById<TextView>(R.id.tvSvcName).text = s.name
                row.findViewById<TextView>(R.id.tvSvcPrice).text = s.price
                // AUDIT BUG-04: baris layanan bisa diketuk -> langsung ke form pesanan dengan layanan terpilih
                row.isClickable = true
                row.isFocusable = true
                row.setOnClickListener {
                    startActivity(
                        Intent(this, CreateOrderActivity::class.java).putExtra("service_name", s.name)
                    )
                }
                list.addView(row)
            }
        }
    }
}
package id.ac.stmi.vertue

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/** 0 = tidak ada driver aktif, 1 = driver menuju lokasi jemput, 2 = mobil ke workshop, 3 = diantar kembali */
fun trackPhase(o: Order): Int = when {
    o.status == OrderStatus.DELIVERING -> 3
    o.isPickup && !o.cancelled && o.step <= 2 && !DriverStore.isPickupFinished(o.id) &&
            (o.dpPaid || DriverStore.find(o.id, TaskKind.PICKUP) != null) -> o.step
    else -> 0
}

class TrackingActivity : BaseActivity() {
    private var selectedId: String? = null

    // Status driver dari Firebase (dipakai untuk label tombol "Lacak Driver" dan ETA)
    private var stopObserve: (() -> Unit)? = null
    private var observedId: String? = null
    private var driverLive = false
    private var lastPoint: DriverPoint? = null
    private var shownOrder: Order? = null

    private val stepIcons = intArrayOf(
        R.drawable.ic_step_confirm, R.drawable.ic_step_inspect, R.drawable.ic_step_dismantle, R.drawable.ic_step_pattern,
        R.drawable.ic_step_sew, R.drawable.ic_step_install, R.drawable.ic_step_finish, R.drawable.ic_step_ready
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedId = savedInstanceState?.getString("selectedId")
        setContentView(R.layout.activity_tracking)
        setupHeader("Lacak Pesanan")
        setupBottomNav(R.id.nav_tracking)
        applyTopInset(findViewById(R.id.layoutTrackHeader))
        findViewById<View>(R.id.btnContact).setOnClickListener { showHelp() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("selectedId", selectedId)
    }

    override fun onResume() {
        super.onResume()
        bind()
    }

    override fun onRemoteDataChanged() {
        bind()
    }

    override fun onStop() {
        stopObserve?.invoke()
        stopObserve = null
        observedId = null
        super.onStop()
    }

    /** Dengarkan Firebase: apakah driver sedang aktif mengirim lokasi untuk pesanan ini? */
    private fun observeDriver(orderId: String) {
        if (observedId == orderId && stopObserve != null) return
        stopObserve?.invoke()
        observedId = orderId
        driverLive = false
        lastPoint = null
        stopObserve = TrackingRepo.observe(orderId) { p ->
            driverLive = p != null && p.active
            lastPoint = p
            updateTrackButton()
            shownOrder?.let { refreshEta(it) }
        }
    }

    private fun updateTrackButton() {
        (findViewById<View>(R.id.btnTrackLive) as? TextView)?.text =
            if (driverLive) "Lacak Driver · Live" else "Lacak Driver"
    }

    private fun showOrderPicker() {
        // AUDIT BUG-13: hanya pesanan milik akun ini
        val list = Repo.mine()
        val labels = list.map { "#${it.id} · ${it.title} (${it.statusLabel})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pilih pesanan")
            .setItems(labels) { _, which ->
                selectedId = list[which].id
                bind()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun bind() {
        // AUDIT BUG-13: hanya pesanan milik akun yang sedang login
        val mine = Repo.mine()
        val wanted = selectedId ?: intent.getStringExtra("id")
        val o = mine.firstOrNull { it.id == wanted } ?: Repo.active() ?: mine.firstOrNull()
        shownOrder = o

        val btnPick = findViewById<MaterialButton>(R.id.btnPickOrder)
        btnPick.visibility = if (mine.size > 1) View.VISIBLE else View.GONE
        btnPick.text = if (o != null) "Pesanan #${o.id} · Pilih pesanan lain" else "Pilih pesanan"
        btnPick.setOnClickListener { showOrderPicker() }

        val content = findViewById<View>(R.id.content)
        val empty = findViewById<View>(R.id.tvEmpty)
        val btnTrack = findViewById<View>(R.id.btnTrackLive)

        if (o == null) {
            content.visibility = View.GONE
            btnTrack.visibility = View.GONE
            empty.visibility = View.VISIBLE
            return
        }

        content.visibility = View.VISIBLE
        empty.visibility = View.GONE

        // Lacak Driver hanya untuk order yang minta dijemput.
        if (o.isPickup) {
            btnTrack.visibility = View.VISIBLE
            btnTrack.setOnClickListener { go(LiveTrackingActivity::class.java, o.id) }
            observeDriver(o.id)
            updateTrackButton()
        } else {
            btnTrack.visibility = View.GONE
            stopObserve?.invoke()
            stopObserve = null
            observedId = null
        }

        bindDriver(o)

        // Kartu produk + detail
        findViewById<TextView>(R.id.tvOrderTitle).text = o.title
        findViewById<TextView>(R.id.tvOrderNote).text = o.note.ifBlank { "Dipesan ${o.created}" }
        // AUDIT BUG-08: selama harga belum final, tampilkan rentang berlabel "Estimasi"
        findViewById<TextView>(R.id.tvPrice).text =
            if (o.isEstimate) "Estimasi ${o.estimateRange}" else o.total.rp()
        findViewById<TextView>(R.id.tvOrderId).text = o.id
        findViewById<TextView>(R.id.tvEstimate).text = if (o.estimate == "menyusul") "Menyusul" else o.estimate

        val stage = if (!o.dpPaid) 0 else if (o.done) 8 else o.step
        findViewById<TextView>(R.id.tvStage).text = "$stage / 8"
        findViewById<ProgressBar>(R.id.pbTrack).progress = stage * 100 / 8

        findViewById<TextView>(R.id.tvHint).text = when (o.status) {
            OrderStatus.WAITING_PRICE   -> "Pesanan terkirim. Admin Vertue akan menetapkan harga pasti; Anda mendapat notifikasi sebelum bisa membayar DP."
            OrderStatus.WAITING_DP      -> "Bayar DP sebelum ${o.dpDeadline} agar pesanan diproses."
            OrderStatus.VERIFYING_DP    -> "Bukti DP sedang diverifikasi petugas."
            OrderStatus.DP_REJECTED     -> "Bukti DP ditolak${reasonSuffix(o)}. Unggah ulang sebelum ${o.dpDeadline}."
            OrderStatus.IN_PROGRESS     ->
                if (!o.isPickup && o.step == 1) "Antar mobil Anda ke workshop. Pengerjaan dimulai setelah montir menerima mobil."
                else "Tinggal ${8 - o.step} tahap lagi. Kamu akan dapat notifikasi saat mobil siap."
            OrderStatus.READY           -> "Mobil siap. Lunasi sisa tagihan sebelum pengambilan/pengantaran."
            OrderStatus.VERIFYING_FINAL -> "Bukti pelunasan sedang diverifikasi."
            OrderStatus.FINAL_REJECTED  -> "Bukti pelunasan ditolak${reasonSuffix(o)}. Unggah ulang bukti transfer."
            OrderStatus.DELIVERING      -> "Mobil sedang diantar kembali ke alamat Anda."
            OrderStatus.COMPLETED       -> "Pesanan selesai. Terima kasih!"
            OrderStatus.CANCELLED       -> "Pesanan dibatalkan."
        }

        // Pembayaran
        findViewById<TextView>(R.id.tvPayInfo).text = when {
            o.status == OrderStatus.WAITING_PRICE -> "Menunggu konfirmasi harga pasti dari admin"
            o.paidFull -> "Lunas"
            o.dpPaid -> "DP lunas · sisa ${o.remaining.rp()}" + if (o.isEstimate) " (estimasi)" else ""
            else -> "DP ${o.dp.rp()} belum dibayar"
        }
        val bill = findViewById<MaterialButton>(R.id.btnBill)
        val toPay = o.status == OrderStatus.WAITING_DP || o.status == OrderStatus.DP_REJECTED
        bill.text = if (toPay) "Bayar DP" else "Lihat tagihan"
        bill.setOnClickListener { go(if (toPay) PaymentActivity::class.java else InvoiceActivity::class.java, o.id) }

        bindTimeline(o)
    }

    private fun reasonSuffix(o: Order) = if (o.rejectReason.isNotBlank()) " (alasan: ${o.rejectReason})" else ""

    /**
     * AUDIT BUG-15: ETA dihitung dari posisi GPS driver di Firebase (jarak ke tujuan / kecepatan,
     * minimal asumsi 20 km/jam), bukan teks tetap. Tanpa data GPS, tampil "menunggu lokasi driver".
     */
    private fun etaText(phase: Int): String {
        val prefix = if (phase == 2) "Estimasi tiba di workshop" else "Estimasi tiba"
        val p = lastPoint
        val pointPhase = when (p?.phase) {
            "TO_LOCATION" -> 1
            "TO_WORKSHOP" -> 2
            "TO_CUSTOMER" -> 3
            else -> 0
        }
        val dLat = p?.destLat
        val dLng = p?.destLng
        if (p == null || !p.active || pointPhase != phase || dLat == null || dLng == null) {
            return "$prefix: menunggu lokasi driver"
        }
        if (TrackingRepo.serverNow() - p.ts > 45_000L) return "$prefix: sinyal driver terputus"

        val meters = Geo.distance(p.lat, p.lng, dLat, dLng)
        if (meters < 100f) return "$prefix: driver sudah dekat"
        val kmh = max(p.speedMs * 3.6f, 20f)
        val minutes = ceil(meters / 1000f / kmh * 60f).toInt().coerceAtLeast(1)
        return "$prefix: ± $minutes menit lagi (${Geo.formatDistance(meters)})"
    }

    private fun refreshEta(o: Order) {
        val phase = trackPhase(o)
        if (o.driver == null || phase == 0) return
        findViewById<TextView>(R.id.tvEta).text = etaText(phase)
    }

    private fun bindDriver(o: Order) {
        val cardDriver = findViewById<View>(R.id.cardDriver)
        val d = o.driver
        val phase = trackPhase(o)
        if (d == null || phase == 0) {
            cardDriver.visibility = View.GONE
            return
        }
        cardDriver.visibility = View.VISIBLE
        findViewById<TextView>(R.id.tvDriverName).text = d.name
        findViewById<TextView>(R.id.tvDriverPlate).text = "Plat: ${d.plate}"

        val addrLabel = if (phase == 3) "Alamat antar: " else "Lokasi jemput: "
        findViewById<TextView>(R.id.tvPickupAddress).text = "$addrLabel${o.pickupAddress}"

        val tvStatus = findViewById<TextView>(R.id.tvPickupStatus)
        val tvEta = findViewById<TextView>(R.id.tvEta)
        val btnConfirm = findViewById<MaterialButton>(R.id.btnConfirmPickup)
        tvEta.visibility = View.VISIBLE
        tvEta.text = etaText(phase)

        when (phase) {
            1 -> {
                // AUDIT BUG-10: konfirmasi serah terima hanya muncul setelah driver tiba dan 5 foto wajib lengkap
                val ready = DriverStore.pickupPhotosComplete(o)
                val arrived = DriverStore.find(o.id, TaskKind.PICKUP)?.phase.let {
                    it != null && it != Phase.TO_LOCATION
                }
                tvStatus.text = when {
                    ready -> "Driver sudah tiba dan foto kondisi mobil lengkap"
                    arrived -> "Driver sudah tiba, sedang memotret kondisi mobil"
                    else -> "Driver sedang menuju lokasi Anda"
                }
                btnConfirm.visibility = if (ready) View.VISIBLE else View.GONE
                btnConfirm.text = "Konfirmasi serah terima"
                btnConfirm.setOnClickListener {
                    if (!DriverStore.pickupPhotosComplete(o)) {
                        toast("Konfirmasi baru bisa dilakukan setelah driver tiba dan mengunggah 5 foto kondisi mobil")
                        return@setOnClickListener
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Konfirmasi Penjemputan")
                        .setMessage("Apakah driver sudah menjemput mobil Anda?")
                        .setPositiveButton("Ya, Sudah") { _, _ ->
                            Repo.advance(o) // naik ke tahap 2, isi tanggal mulai, simpan langsung
                            Repo.orders.remove(o)
                            Repo.orders.add(0, o)
                            Repo.save(applicationContext)
                            toast("Status diperbarui: Mobil menuju workshop")
                            bind()
                        }
                        .setNegativeButton("Belum", null)
                        .show()
                }
            }
            2 -> {
                tvStatus.text = "Mobil dalam perjalanan ke workshop"
                btnConfirm.visibility = View.GONE
            }
            else -> {
                tvStatus.text = "Driver sedang mengantar mobil Anda"
                btnConfirm.visibility = View.VISIBLE
                btnConfirm.text = "Mobil sudah diterima"
                btnConfirm.setOnClickListener {
                    AlertDialog.Builder(this)
                        .setTitle("Konfirmasi Penerimaan")
                        .setMessage("Apakah mobil sudah Anda terima?")
                        .setPositiveButton("Ya, Sudah") { _, _ ->
                            // AUDIT BUG-11: pesanan selesai + tugas antar balik driver ditutup + GPS/tracking dihentikan
                            DriverStore.confirmDeliveredByCustomer(o)
                            toast("Terima kasih! Pesanan selesai.")
                            bind()
                        }
                        .setNegativeButton("Belum", null)
                        .show()
                }
            }
        }

        findViewById<View>(R.id.btnCallDriver).setOnClickListener {
            try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${d.phone}"))) }
            catch (e: Exception) { toast("Aplikasi Telepon tidak tersedia") }
        }
    }

    private fun bindTimeline(o: Order) {
        val box = findViewById<LinearLayout>(R.id.timeline)
        box.removeAllViews()
        for (i in 1..8) {
            val row = LayoutInflater.from(this).inflate(R.layout.item_timeline, box, false)
            val done = o.dpPaid && (o.done || i < o.step)
            val active = o.dpPaid && !o.done && i == o.step

            row.findViewById<View>(R.id.dot).setBackgroundResource(
                if (done) R.drawable.step_done else if (active) R.drawable.step_active else R.drawable.step_todo
            )
            val line = row.findViewById<View>(R.id.line)
            line.setBackgroundColor(getColor(if (done) R.color.gold else R.color.card_line))
            if (i == 8) line.visibility = View.INVISIBLE

            val title = row.findViewById<TextView>(R.id.tvStepTitle)
            title.text = Repo.steps[i - 1]
            title.setTextColor(getColor(if (done || active) R.color.navy else R.color.label_gray))

            row.findViewById<TextView>(R.id.tvStepSub).text =
                o.info.getOrNull(i - 1)?.ifBlank { null } ?: (if (done) "Selesai" else "Estimasi menyusul")

            val icon = row.findViewById<ImageView>(R.id.ivStepIcon)
            icon.setImageResource(stepIcons[i - 1])
            icon.setColorFilter(if (done || active) getColor(R.color.navy) else 0xFFB4BBC8.toInt())

            row.findViewById<View>(R.id.chipNow).visibility = if (active) View.VISIBLE else View.GONE

            when (i) {
                2 -> bindDriverPhotos(row, o)                                   // foto kondisi mobil dari driver
                in FIRST_WORK_STEP..LAST_WORK_STEP -> bindMontirPhotos(row, o, i) // foto proses dari montir
            }
            box.addView(row)
        }
    }

    /** Foto kondisi mobil dari driver (tugas jemput) tampil di tahap "Mobil diterima & inspeksi awal". */
    private fun bindDriverPhotos(row: View, o: Order) {
        val task = DriverStore.find(o.id, TaskKind.PICKUP)
        val shown = PHOTO_SLOTS.mapNotNull { (key, label) ->
            val path = task?.photos?.get(key)?.takeIf { File(it).exists() }
                ?: PhotoSync.driverPhoto(o.id, key) // foto dari HP driver (via Firebase)
            path?.let { label to it }
        }
        fillPhotos(
            row.findViewById(R.id.driverPhotosWrap),
            row.findViewById(R.id.driverPhotos),
            shown,
            "Foto kondisi mobil"
        )
    }

    /** Foto proses dari montir: langsung tampil di tahapnya begitu diunggah (tahap 3-7). */
    private fun bindMontirPhotos(row: View, o: Order, step: Int) {
        val log = MontirStore.log(o.id, step)
        // foto di HP ini + foto dari HP montir (via Firebase)
        val paths = log?.photos?.filter { File(it).exists() }.orEmpty() + PhotoSync.montirPhotos(o.id, step)
        if (paths.isNotEmpty()) {
            val time = SimpleDateFormat("d MMM, HH.mm", Locale("id", "ID")).format(Date(File(paths.last()).lastModified()))
            row.findViewById<TextView>(R.id.tvPhotosLabel).text =
                "Foto proses (${paths.size}) · Teknisi: ${log?.teknisi.orEmpty()} · $time"
        }
        fillPhotos(
            row.findViewById(R.id.driverPhotosWrap),
            row.findViewById(R.id.driverPhotos),
            paths.mapIndexed { idx, p -> "Foto ${idx + 1}" to p },
            "Foto proses"
        )
    }

    private fun fillPhotos(wrap: View, box: LinearLayout, shown: List<Pair<String, String>>, desc: String) {
        box.removeAllViews()
        if (shown.isEmpty()) {
            wrap.visibility = View.GONE
            return
        }
        wrap.visibility = View.VISIBLE
        shown.forEach { (label, path) ->
            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(84), dp(64)).apply { marginEnd = dp(8) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_photo)
                clipToOutline = true
                contentDescription = "$desc: $label"
                setImageBitmap(PhotoUtil.thumb(path, 240))
                setOnClickListener { showPhoto(label, path) }
            }
            box.addView(iv)
        }
    }

    private fun showPhoto(label: String, path: String) {
        val iv = ImageView(this).apply {
            adjustViewBounds = true
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setImageBitmap(PhotoUtil.thumb(path, 1080))
        }
        AlertDialog.Builder(this)
            .setTitle(label)
            .setView(iv)
            .setPositiveButton("Tutup", null)
            .show()
    }
}
package id.ac.stmi.vertue

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

/**
 * Halaman tugas driver.
 * Alur jemput: Terima -> peta ke alamat customer -> "Driver sudah sampai" -> foto kondisi mobil
 * (otomatis tampil di Lacak Pesanan customer) -> "Driver menuju workshop" -> peta ke workshop
 * -> "Sudah sampai di workshop" (aktif hanya saat sudah di titik workshop) -> selesai.
 *
 * Live tracking: selama fase TO_LOCATION / TO_WORKSHOP / TO_CUSTOMER, GPS driver dikirim
 * ke Firebase lewat [DriverLocationService] dan dilihat pelanggan di Lacak Pesanan.
 */
class DriverTaskActivity : BaseActivity() {

    private lateinit var order: Order
    private lateinit var task: DriverTask
    private var pendingKey: String? = null
    private var pendingPath: String? = null

    /** true begitu dialog penutup tugas tampil, supaya tidak muncul dua kali. (AUDIT BUG-11) */
    private var closing = false

    // Koordinat alamat customer (hasil geocode), disimpan supaya tidak dicari berulang
    private var custDest: Pair<Double, Double>? = null
    private var destResolving = false

    private val mapView: RouteMapView get() = findViewById(R.id.mapView)

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val key = pendingKey
        val path = pendingPath
        if (ok && key != null && path != null && ::task.isInitialized) {
            PhotoUtil.compressInPlace(path) // maks 1280 px, JPEG 85% (hemat penyimpanan)
            DriverStore.setPhoto(task, key, path)
            renderPhotos()
            renderActions()
        } else if (path != null) {
            // AUDIT BUG-12: kamera dibatalkan -> hapus berkas sisa (kecuali foto lama yang sudah terdaftar)
            val registered = key != null && ::task.isInitialized && task.photos[key] == path
            if (!registered) File(path).delete()
        }
        pendingKey = null
        pendingPath = null
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (::task.isInitialized) {
            if (hasLocationPermission()) syncTracking()
            else toast("Izin lokasi diperlukan agar pelanggan bisa melacak Anda")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingKey = savedInstanceState?.getString("pk")
        pendingPath = savedInstanceState?.getString("pp")

        val staff = StaffSession.current(this)
        val oid = intent.getStringExtra("orderId")
        val kind = intent.getStringExtra("kind")?.let { runCatching { TaskKind.valueOf(it) }.getOrNull() }
        val o = Repo.find(oid)
        val t = if (oid != null && kind != null) DriverStore.find(oid, kind) else null
        if (staff == null || o == null || t == null || t.driverId != staff.id) {
            finish()
            return
        }
        order = o
        task = t

        // Data lama: fase "Tiba di lokasi" sudah digabung ke fase foto
        if (task.phase == Phase.ARRIVED) DriverStore.setPhase(task, Phase.PHOTOS)

        setContentView(R.layout.activity_driver_task)
        applyTopInset(findViewById(R.id.layoutTaskHeader))

        // Bar tombol bawah tidak tertutup tombol navigasi sistem
        val bar = findViewById<View>(R.id.bottomBar)
        val basePad = bar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(bar) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, basePad + b)
            insets
        }
        ViewCompat.requestApplyInsets(bar)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnPrimary).setOnClickListener { onPrimary() }
        findViewById<View>(R.id.btnNavigate).setOnClickListener { navigate() }

        // Tombol "Sudah sampai di workshop" ikut aktif begitu GPS driver masuk radius workshop
        mapView.onArrivedChanged = { renderActions() }

        bindStatic()
        render()
    }

    override fun onResume() {
        super.onResume()
        if (!::task.isInitialized) return
        reloadFromStore()
        checkExternalClose()
    }

    /** Data dari Firebase menggantikan objek Order/DriverTask lama, jadi referensi layar ini harus diambil ulang. */
    private fun reloadFromStore() {
        Repo.find(order.id)?.let { order = it }
        DriverStore.find(order.id, task.kind)?.let { task = it }
    }

    /**
     * Tugas berakhir karena perubahan dari pihak lain. Mengembalikan true bila layar ini sedang ditutup.
     * - Customer membatalkan order saat driver masih di jalan.
     * - AUDIT BUG-11: customer mengonfirmasi mobil sudah diterima (tugas antar balik selesai).
     */
    private fun checkExternalClose(): Boolean {
        if (closing) return true
        if (task.isActive && order.cancelled) {
            endTracking()
            DriverStore.fail(task, order)
            finishWith(
                "Order dibatalkan customer",
                "Customer membatalkan order ini. Anda bebas menerima tugas lain."
            )
            return true
        }
        if (task.kind == TaskKind.RETURN && task.phase == Phase.DELIVERED) {
            DriverLocationService.stop(this)
            finishWith(
                "Mobil sudah diterima",
                "Customer mengonfirmasi mobil sudah diterima. Tugas antar balik selesai dan Anda bebas menerima tugas lain."
            )
            return true
        }
        return false
    }

    /** AUDIT BUG-11/12: layar tugas ikut diperbarui saat data dari Firebase berubah. */
    override fun onRemoteDataChanged() {
        if (!::task.isInitialized || closing) return
        reloadFromStore()
        if (!checkExternalClose()) render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pk", pendingKey)
        outState.putString("pp", pendingPath)
    }

    private fun bindStatic() {
        val pickup = task.kind == TaskKind.PICKUP
        findViewById<TextView>(R.id.tvTaskTitle).text = if (pickup) "Tugas Jemput" else "Tugas Antar Balik"
        findViewById<TextView>(R.id.tvTaskSub).text = "#${order.id} · ${order.title}"
        findViewById<TextView>(R.id.tvInfoTitle).text = order.title
        findViewById<TextView>(R.id.tvInfoCar).text =
            "Mobil: ${order.carModel.ifBlank { "-" }} · ${order.plate.ifBlank { "-" }}"
        val note = findViewById<TextView>(R.id.tvInfoNote)
        note.visibility = if (order.note.isBlank()) View.GONE else View.VISIBLE
        note.text = order.note

        val address = order.pickupAddress.ifBlank { "-" }
        val workshop = LiveTrackingActivity.WORKSHOP_NAME
        findViewById<TextView>(R.id.tvFromLabel).text = if (pickup) "LOKASI JEMPUT" else "ASAL"
        findViewById<TextView>(R.id.tvFromValue).text = if (pickup) address else workshop
        findViewById<TextView>(R.id.tvToLabel).text = if (pickup) "TUJUAN" else "ALAMAT ANTAR"
        findViewById<TextView>(R.id.tvToValue).text = if (pickup) workshop else address
    }

    private fun render() {
        val p = task.phase
        findViewById<TextView>(R.id.tvPhase).text = p.label.uppercase()
        findViewById<TextView>(R.id.tvHint).text = when (p) {
            Phase.TO_LOCATION -> "Ikuti rute ke alamat customer. GPS aktif, jadi customer bisa melihat posisi Anda. Tekan \"Driver sudah sampai\" setelah tiba."
            Phase.ARRIVED, Phase.PHOTOS -> "Foto kondisi mobil dari sisi-sisi penting (termasuk bagian penyok/rusak bila ada). Foto otomatis tampil di halaman Lacak Pesanan customer."
            Phase.TO_WORKSHOP -> "Antar mobil ke ${LiveTrackingActivity.WORKSHOP_NAME}. Tombol \"Sudah sampai di workshop\" aktif setelah Anda berada di titik workshop."
            Phase.HANDED_OVER -> "Mobil sudah sampai di workshop. Tugas jemput selesai."
            Phase.FAILED -> "Order dibatalkan customer."
            Phase.TO_CUSTOMER -> "Antar mobil ke alamat customer. Live tracking aktif."
            Phase.DELIVERED -> "Mobil sudah diterima customer. Order selesai."
        }

        val tvStep = findViewById<TextView>(R.id.tvStep)
        val steps = listOf(Phase.TO_LOCATION, Phase.PHOTOS, Phase.TO_WORKSHOP)
        val idx = steps.indexOf(p)
        if (task.kind == TaskKind.PICKUP && idx >= 0) {
            tvStep.visibility = View.VISIBLE
            tvStep.text = "Langkah ${idx + 1} dari ${steps.size}"
        } else {
            tvStep.visibility = View.GONE
        }

        mapView.showRoute = p == Phase.TO_LOCATION || p == Phase.TO_WORKSHOP || p == Phase.TO_CUSTOMER
        findViewById<TextView>(R.id.tvMapPhase).text = p.label
        findViewById<TextView>(R.id.tvMapEta).text = DriverFeed.etaLabel(task) ?: "-"

        findViewById<View>(R.id.cardPhotos).visibility = if (p == Phase.PHOTOS) View.VISIBLE else View.GONE

        renderPhotos()
        renderActions()
        syncTracking()
    }

    // ------------------------------------------------------------------
    // LIVE TRACKING
    // ------------------------------------------------------------------

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestLocationPermission() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        permLauncher.launch(perms.toTypedArray())
    }

    /** Sesuaikan service GPS dengan fase tugas saat ini. */
    private fun syncTracking() {
        if (!::task.isInitialized || !task.isActive) return
        val p = task.phase

        // Fase foto: driver sudah tiba, berhenti kirim lokasi (pelanggan melihat posisi terakhir)
        if (p != Phase.TO_LOCATION && p != Phase.TO_WORKSHOP && p != Phase.TO_CUSTOMER) {
            if (DriverLocationService.runningOrder == order.id) {
                DriverLocationService.stop(this)
                TrackingRepo.setActive(order.id, false)
            }
            return
        }

        if (!hasLocationPermission()) {
            requestLocationPermission()
            return
        }

        if (p == Phase.TO_WORKSHOP) {
            startTracking(WORKSHOP_LAT, WORKSHOP_LNG, LiveTrackingActivity.WORKSHOP_NAME)
            return
        }

        // TO_LOCATION / TO_CUSTOMER: tujuan = alamat customer
        val address = order.pickupAddress
        val known = custDest
        if (known != null) {
            startTracking(known.first, known.second, address)
            return
        }
        if (destResolving) return
        destResolving = true
        Geo.geocode(this, address) { result ->
            destResolving = false
            if (isFinishing || isDestroyed) return@geocode
            custDest = result
            startTracking(result?.first, result?.second, address)
        }
    }

    private fun startTracking(lat: Double?, lng: Double?, label: String) {
        if (lat != null && lng != null) mapView.setDestination(lat, lng) else mapView.clearDestination()
        if (DriverLocationService.runningOrder == order.id &&
            DriverLocationService.runningPhase == task.phase.name
        ) return
        DriverLocationService.start(this, order.id, task.kind.name, task.phase.name, lat, lng, label)
    }

    /** Tugas selesai / dibatalkan: matikan GPS dan hapus data live dari server. */
    private fun endTracking() {
        DriverLocationService.stop(this)
        TrackingRepo.clear(order.id)
    }

    // ------------------------------------------------------------------

    private fun requiredDone() = PHOTO_SLOTS.take(REQUIRED_PHOTOS).count { (key, _) ->
        task.photos[key]?.let { File(it).exists() } == true
    }

    private fun renderPhotos() {
        val grid = findViewById<LinearLayout>(R.id.photoGrid)
        grid.removeAllViews()
        PHOTO_SLOTS.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { (key, label) ->
                val cell = layoutInflater.inflate(R.layout.item_photo_slot, row, false)
                val iv = cell.findViewById<ImageView>(R.id.ivSlot)
                val icon = cell.findViewById<View>(R.id.ivSlotIcon)
                val bmp = task.photos[key]?.takeIf { File(it).exists() }?.let { PhotoUtil.thumb(it) }
                if (bmp != null) {
                    iv.setImageBitmap(bmp)
                    icon.visibility = View.GONE
                } else {
                    iv.setImageDrawable(null)
                    icon.visibility = View.VISIBLE
                }
                cell.findViewById<TextView>(R.id.tvSlotLabel).text = label
                cell.setOnClickListener { capture(key) }
                row.addView(cell)
            }
            grid.addView(row)
        }
        findViewById<TextView>(R.id.tvPhotoCount).text = "Foto wajib: ${requiredDone()} dari $REQUIRED_PHOTOS"
    }

    private fun renderActions() {
        val p = task.phase
        findViewById<View>(R.id.bottomBar).visibility = if (task.isActive) View.VISIBLE else View.GONE

        val primary = findViewById<Button>(R.id.btnPrimary)
        primary.text = when (p) {
            Phase.TO_LOCATION -> "Driver sudah sampai"
            Phase.PHOTOS -> "Driver menuju workshop"
            Phase.TO_WORKSHOP -> "Sudah sampai di workshop"
            Phase.TO_CUSTOMER -> "Mobil sudah diserahkan ke customer"
            else -> ""
        }
        // Tombol utama selalu aktif (tidak abu-abu). Syarat tiap tahap dicek saat ditekan,
        // lalu driver diberi tahu apa yang kurang.
        primary.isEnabled = true
        primary.alpha = 1f

        // Fitur "gagal jemput" dihapus (customer membatalkan -> tugas berakhir otomatis, lihat onResume).
        // Tombol sekunder dipakai untuk menghubungi customer (AUDIT BUG-14: nomor HP asli dari pesanan).
        val call = findViewById<Button>(R.id.btnSecondary)
        call.visibility = if (task.isActive) View.VISIBLE else View.GONE
        call.text = "Hubungi customer"
        call.setOnClickListener { callCustomer() }
    }

    /** Telepon customer memakai nomor HP yang diisi saat memesan. */
    private fun callCustomer() {
        val phone = DriverStore.customerPhone(order)
        DriverStore.addCall(task)
        openSafe(Intent(Intent.ACTION_DIAL, Uri.parse("tel:+$phone")))
    }

    private fun onPrimary() {
        when (task.phase) {
            Phase.TO_LOCATION -> {
                DriverStore.setPhase(task, Phase.PHOTOS)
                toast("Status: Tiba di lokasi customer")
                render()
            }
            Phase.PHOTOS -> {
                val done = requiredDone()
                if (done < REQUIRED_PHOTOS) {
                    toast("Foto wajib baru $done dari $REQUIRED_PHOTOS. Lengkapi dulu ya")
                } else {
                    DriverStore.startToWorkshop(task, order)
                    toast("Status: Dalam perjalanan ke workshop")
                    render()
                }
            }
            Phase.TO_WORKSHOP -> {
                // Tidak perlu menunggu GPS masuk radius workshop. Kalau GPS belum di titik workshop,
                // driver cukup mengonfirmasi sekali.
                if (mapView.arrived) {
                    completeHandOver()
                } else {
                    confirm(
                        "Sudah sampai di workshop?",
                        "GPS belum mendeteksi Anda di titik ${LiveTrackingActivity.WORKSHOP_NAME}. Lanjutkan hanya jika mobil sudah benar-benar sampai.",
                        "Ya, sudah sampai"
                    ) { completeHandOver() }
                }
            }
            Phase.TO_CUSTOMER -> confirm(
                "Mobil sudah diserahkan?",
                "Pastikan mobil sudah diterima customer. Status order akan menjadi Selesai.",
                "Ya, selesai"
            ) {
                endTracking()
                DriverStore.deliver(task, order)
                finishWith("Antar balik selesai", "Mobil sudah diterima customer. Order berstatus Selesai.")
            }
            else -> {}
        }
    }

    private fun completeHandOver() {
        endTracking()
        DriverStore.handOver(task, order)
        finishWith("Tugas jemput selesai", "Mobil sudah sampai di workshop. Anda bebas menerima tugas lain.")
    }

    /** Buka aplikasi peta: ke workshop saat fase menuju workshop, selain itu ke alamat customer. */
    private fun navigate() {
        val dest = if (task.phase == Phase.TO_WORKSHOP) LiveTrackingActivity.WORKSHOP_NAME
        else order.pickupAddress.ifBlank { LiveTrackingActivity.WORKSHOP_NAME }
        val q = Uri.encode(dest)
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q")).setPackage("com.google.android.apps.maps")
        try {
            startActivity(geo)
        } catch (e: Exception) {
            openSafe(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$q")))
        }
    }

    private fun capture(key: String) {
        val dir = File(filesDir, "driver_photos").apply { mkdirs() }
        val file = File(dir, "${order.id}_$key.jpg")
        pendingKey = key
        pendingPath = file.absolutePath
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        try {
            takePhoto.launch(uri)
        } catch (e: Exception) {
            // AUDIT BUG-12: reset state supaya tidak ada pendingKey/pendingPath yang menggantung
            pendingKey = null
            pendingPath = null
            toast("Kamera tidak tersedia")
        }
    }

    private fun confirm(title: String, msg: String, ok: String, action: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton(ok) { _, _ -> action() }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun finishWith(title: String, msg: String) {
        closing = true
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setCancelable(false)
            .setPositiveButton("OK") { _, _ -> finish() }
            .show()
    }

    private fun openSafe(i: Intent) {
        try {
            startActivity(i)
        } catch (e: Exception) {
            toast("Aplikasi tidak tersedia")
        }
    }
}
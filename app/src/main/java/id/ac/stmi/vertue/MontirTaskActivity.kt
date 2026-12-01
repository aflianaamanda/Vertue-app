package id.ac.stmi.vertue

import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Halaman pengerjaan montir (BPMN Diagram 2).
 * Terima mobil -> mulai tahap -> kerjakan -> unggah foto proses (min. 1) -> selesaikan tahap
 * -> tahap berikutnya dimulai -> ... -> Finishing & QC selesai = Siap Diambil.
 * Montir tidak memotret kondisi mobil: foto kondisi awal dari driver hanya ditampilkan.
 * Foto proses langsung tampil di Lacak Pesanan pelanggan.
 */
class MontirTaskActivity : MontirBaseActivity() {

    private lateinit var order: Order
    private var pendingPath: String? = null
    private var ready = false

    private val fmt = SimpleDateFormat("d MMM, HH.mm", Locale("id", "ID"))

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val path = pendingPath
        val s = staff
        if (path != null) {
            if (ok && s != null && ::order.isInitialized) {
                // AUDIT BUG-18: kompres & resize segera setelah foto diambil (maks 1280 px, JPEG 85%)
                PhotoUtil.compressInPlace(path, 1280, 85)
                MontirStore.addPhoto(order, s, path)
                toast("Foto terkirim ke pelanggan")
                renderWork()
                renderActions()
            } else {
                File(path).delete()
            }
        }
        pendingPath = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingPath = savedInstanceState?.getString("pp")

        if (!requireMontir()) return
        val o = Repo.find(intent.getStringExtra("orderId"))
        if (o == null) {
            finish()
            return
        }
        order = o

        // AUDIT BUG-17: order yang sudah diklaim montir lain tidak bisa dibuka/dimajukan
        val me = staff
        if (me != null && !MontirStore.canHandle(o, me)) {
            toast("Order ini sedang ditangani ${MontirStore.ownerName(o)}")
            finish()
            return
        }

        setContentView(R.layout.activity_montir_task)
        applyTopInset(findViewById(R.id.layoutTaskHeader))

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

        bindStatic()
        render()
        ready = true
    }

    override fun onResume() {
        super.onResume()
        if (!::order.isInitialized) return
        if (order.cancelled) {
            toast("Order dibatalkan")
            finish()
            return
        }
        if (ready) render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pp", pendingPath)
    }

    private fun bindStatic() {
        findViewById<TextView>(R.id.tvTaskTitle).text = "Pengerjaan Mobil"
        findViewById<TextView>(R.id.tvTaskSub).text = "#${order.id} · ${order.title}"
        findViewById<TextView>(R.id.tvInfoTitle).text = order.title
        findViewById<TextView>(R.id.tvInfoCar).text =
            "Mobil: ${order.carModel.ifBlank { "-" }} · ${order.plate.ifBlank { "-" }}"
        val note = findViewById<TextView>(R.id.tvInfoNote)
        note.visibility = if (order.note.isBlank()) View.GONE else View.VISIBLE
        note.text = order.note
    }

    private fun render() {
        val st = MontirStore.state(order)

        val pickup = DriverStore.find(order.id, TaskKind.PICKUP)
        findViewById<TextView>(R.id.tvInfoSource).text = when {
            !order.isPickup -> "Customer mengantar mobil sendiri"
            pickup != null && pickup.phase == Phase.HANDED_OVER ->
                "Diantar driver ${order.driver?.name ?: ""}".trim() + " · ${fmt.format(Date(pickup.endedAt))}"
            pickup != null -> "Dijemput driver, sedang menuju bengkel"
            else -> "Menunggu driver"
        }

        findViewById<TextView>(R.id.tvHint).text = hintFor(st)
        renderInitialPhotos()
        renderStages(st)
        renderWork()
        renderActions()
    }

    private fun hintFor(st: JobState?): String = when (st) {
        JobState.INCOMING ->
            "Mobil masih diantar driver ke bengkel. Tombol terima aktif setelah driver menyerahkan mobil."
        JobState.RECEIVE ->
            if (order.isPickup) "Driver sudah menyerahkan mobil. Konfirmasi terima mobil. Foto kondisi awal dari driver tampil otomatis di bawah, Anda tidak perlu memotret kondisi mobil."
            else "Customer mengantar mobil sendiri. Konfirmasi setelah mobil diterima di bengkel."
        JobState.START ->
            "Mobil sudah diterima. Mulai tahap berikutnya: ${Repo.steps[FIRST_WORK_STEP - 1]}. Customer mendapat notifikasi."
        JobState.WORKING ->
            if (order.step < LAST_WORK_STEP)
                "Kerjakan tahap ini lalu unggah minimal 1 foto proses (langsung tampil di aplikasi customer). Setelah diselesaikan, tahap berikutnya (${Repo.steps[order.step]}) langsung dimulai."
            else
                "Unggah foto hasil akhir lalu selesaikan. Status order menjadi Siap Diambil dan antar balik masuk daftar driver."
        null -> when {
            order.cancelled -> "Order ini dibatalkan."
            order.step >= 8 -> "Pengerjaan selesai. Order berstatus Siap Diambil."
            else -> "Order belum bisa dikerjakan (menunggu konfirmasi DP)."
        }
    }

    // ------------------------------------------------------------------
    // FOTO KONDISI AWAL (dari driver, hanya dilihat)
    // ------------------------------------------------------------------

    private fun renderInitialPhotos() {
        val photos = DriverStore.find(order.id, TaskKind.PICKUP)?.photos
        val row = findViewById<LinearLayout>(R.id.initialPhotos)
        row.removeAllViews()
        var n = 0
        PHOTO_SLOTS.forEach { (key, label) ->
            val path = photos?.get(key)?.takeIf { File(it).exists() }
                ?: PhotoSync.driverPhoto(order.id, key) // foto dari HP driver (via Firebase)
                ?: return@forEach
            val bmp = PhotoUtil.thumb(path) ?: return@forEach
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = dp(10) }
            }
            cell.addView(ImageView(this).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_photo_slot)
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(96))
            })
            cell.addView(TextView(this).apply {
                text = label
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(getColor(R.color.label_gray))
                setPadding(0, dp(4), 0, 0)
            })
            row.addView(cell)
            n++
        }
        findViewById<View>(R.id.cardInitial).visibility = if (n > 0) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.tvInitialCount).text = "$n foto dari driver · hanya untuk dilihat"
    }

    // ------------------------------------------------------------------
    // DAFTAR TAHAP
    // ------------------------------------------------------------------

    private fun renderStages(st: JobState?) {
        val box = findViewById<LinearLayout>(R.id.stageList)
        box.removeAllViews()

        val doneUpTo = when {
            order.step >= 8 -> 8
            st == JobState.RECEIVE || st == JobState.INCOMING -> 1
            st == JobState.WORKING -> order.step - 1
            else -> order.step
        }
        val activeStep = when (st) {
            JobState.WORKING -> order.step
            JobState.RECEIVE, JobState.INCOMING -> 2
            JobState.START -> FIRST_WORK_STEP
            null -> -1
        }

        Repo.steps.forEachIndexed { i, name ->
            val step = i + 1
            val row = layoutInflater.inflate(R.layout.item_montir_stage, box, false)
            val log = MontirStore.log(order.id, step)
            val info = order.info.getOrNull(i).orEmpty()

            val dot: Int
            val meta: String
            when {
                step <= doneUpTo -> {
                    dot = R.drawable.step_done
                    meta = when {
                        log != null && log.isDone ->
                            "Selesai ${fmt.format(Date(log.endedAt))} · ${log.teknisi} · ${MontirStore.photoCount(order.id, step)} foto"
                        step == 2 -> "Diterima di bengkel (tercatat otomatis)"
                        info.isNotBlank() -> info
                        else -> "Selesai"
                    }
                }
                step == activeStep -> {
                    dot = R.drawable.step_active
                    meta = when (st) {
                        JobState.WORKING ->
                            "Sedang dikerjakan" + (log?.let { " · mulai ${fmt.format(Date(it.startedAt))} · ${it.teknisi}" } ?: "")
                        JobState.START -> "Siap dimulai"
                        JobState.RECEIVE -> "Menunggu mobil diterima"
                        JobState.INCOMING -> "Mobil dalam perjalanan ke bengkel"
                        null -> ""
                    }
                }
                else -> {
                    dot = R.drawable.step_todo
                    meta = if (info.isNotBlank()) info else "Belum dimulai"
                }
            }
            row.findViewById<ImageView>(R.id.ivStageDot).setImageResource(dot)
            row.findViewById<TextView>(R.id.tvStageName).apply {
                text = name
                setTextColor(getColor(if (step == activeStep || step <= doneUpTo) R.color.navy else R.color.muted))
            }
            row.findViewById<TextView>(R.id.tvStageMeta).text = meta
            box.addView(row)
        }
    }

    // ------------------------------------------------------------------
    // FOTO PROSES TAHAP BERJALAN
    // ------------------------------------------------------------------

    private fun renderWork() {
        val working = MontirStore.state(order) == JobState.WORKING
        findViewById<View>(R.id.cardWork).visibility = if (working) View.VISIBLE else View.GONE
        if (!working) return

        findViewById<TextView>(R.id.tvWorkTitle).text = "Foto proses · ${Repo.steps[order.step - 1]}"
        val photos = MontirStore.log(order.id, order.step)?.photos?.filter { File(it).exists() }.orEmpty()
        findViewById<TextView>(R.id.tvWorkCount).text = "Foto proses: ${photos.size} (minimal 1)"

        val grid = findViewById<LinearLayout>(R.id.photoGrid)
        grid.removeAllViews()

        // Tiap foto + satu kotak "Tambah foto" di akhir
        val cells = photos.map<String, String?> { it } + listOf<String?>(null)
        cells.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { path ->
                val cell = layoutInflater.inflate(R.layout.item_photo_slot, row, false)
                val iv = cell.findViewById<ImageView>(R.id.ivSlot)
                val icon = cell.findViewById<View>(R.id.ivSlotIcon)
                val label = cell.findViewById<TextView>(R.id.tvSlotLabel)
                if (path == null) {
                    iv.setImageDrawable(null)
                    icon.visibility = View.VISIBLE
                    label.text = "Tambah foto"
                    cell.setOnClickListener { capture() }
                } else {
                    iv.setImageBitmap(PhotoUtil.thumb(path))
                    icon.visibility = View.GONE
                    label.text = "Foto ${photos.indexOf(path) + 1} · ketuk untuk hapus"
                    cell.setOnClickListener { confirmDeletePhoto(path) }
                }
                row.addView(cell)
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            grid.addView(row)
        }
    }

    private fun confirmDeletePhoto(path: String) {
        AlertDialog.Builder(this)
            .setTitle("Hapus foto?")
            .setMessage("Foto proses ini akan dihapus dan tidak lagi tampil di aplikasi customer.")
            .setPositiveButton("Hapus") { _, _ ->
                MontirStore.removePhoto(order, path)
                renderWork()
                renderActions()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun capture() {
        val dir = File(filesDir, "driver_photos").apply { mkdirs() } // folder yang sudah terdaftar di file_paths.xml
        val file = File(dir, "MTR_${order.id}_${order.step}_${System.currentTimeMillis()}.jpg")
        pendingPath = file.absolutePath
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        try {
            takePhoto.launch(uri)
        } catch (e: Exception) {
            pendingPath = null
            toast("Kamera tidak tersedia")
        }
    }

    // ------------------------------------------------------------------
    // TOMBOL AKSI
    // ------------------------------------------------------------------

    private fun renderActions() {
        val st = MontirStore.state(order)
        val showBar = st == JobState.RECEIVE || st == JobState.START || st == JobState.WORKING
        findViewById<View>(R.id.bottomBar).visibility = if (showBar) View.VISIBLE else View.GONE
        if (!showBar) return

        val primary = findViewById<Button>(R.id.btnPrimary)
        primary.text = when (st) {
            JobState.RECEIVE -> "Terima mobil di bengkel"
            JobState.START -> "Mulai ${Repo.steps[FIRST_WORK_STEP - 1]}"
            else -> "Selesaikan ${Repo.steps[order.step - 1]}"
        }
        val enabled = st != JobState.WORKING || MontirStore.photoCount(order.id, order.step) >= 1
        primary.isEnabled = enabled
        primary.alpha = if (enabled) 1f else 0.45f
    }

    private fun onPrimary() {
        val s = staff ?: return
        when (MontirStore.state(order)) {
            JobState.RECEIVE -> confirm(
                "Terima mobil?",
                "Pastikan mobil sudah ada di bengkel. Tahap 2 tercatat dan customer mendapat notifikasi.",
                "Ya, terima"
            ) {
                if (MontirStore.advance(order, s)) toast("Mobil diterima") else toast("Gagal menerima mobil")
                render()
            }
            JobState.START -> confirm(
                "Mulai pengerjaan?",
                "Tahap ${Repo.steps[FIRST_WORK_STEP - 1]} dimulai atas nama ${s.name}. Customer mendapat notifikasi.",
                "Ya, mulai"
            ) {
                if (MontirStore.advance(order, s)) toast("Tahap dimulai") else toast("Gagal memulai tahap")
                render()
            }
            JobState.WORKING -> {
                if (MontirStore.photoCount(order.id, order.step) < 1) {
                    toast("Unggah minimal 1 foto proses dulu")
                    return
                }
                val last = order.step >= LAST_WORK_STEP
                confirm(
                    "Selesaikan ${Repo.steps[order.step - 1]}?",
                    if (last) "Status order menjadi Siap Diambil." else "Tahap berikutnya langsung dimulai dan customer dinotifikasi.",
                    "Ya, selesaikan"
                ) {
                    if (MontirStore.advance(order, s)) {
                        if (order.step >= 8) {
                            render()
                            finishWith("Pengerjaan selesai", "Order #${order.id} berstatus Siap Diambil.")
                        } else {
                            toast("Tahap selesai")
                            render()
                        }
                    } else {
                        toast("Gagal menyelesaikan tahap")
                    }
                }
            }
            else -> {}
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
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setCancelable(false)
            .setPositiveButton("OK") { _, _ -> finish() }
            .show()
    }
}
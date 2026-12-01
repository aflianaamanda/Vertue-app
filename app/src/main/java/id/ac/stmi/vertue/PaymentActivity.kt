package id.ac.stmi.vertue

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream

class PaymentActivity : BaseActivity() {
    /** File bukti yang sudah disalin ke penyimpanan aplikasi (null = belum upload). */
    private var proofFile: File? = null
    private lateinit var order: Order

    /** true begitu "Kirim Bukti" ditekan pertama kali (BUG-09). */
    private var submitting = false

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) handlePicked(uri)
    }

    // ------------------------------------------------------------------
    // AUDIT TC-09 / TC-10 / TC-13: izin galeri (runtime permission) sebelum memilih bukti transfer
    // ------------------------------------------------------------------

    private val galleryPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasGalleryAccess()) openGallery() else showPermissionDenied()
        }

    /** Izin yang diminta: READ_MEDIA_IMAGES (Android 13+) atau READ_EXTERNAL_STORAGE (Android 12 ke bawah). */
    private fun galleryPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun isGranted(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    /** Akses penuh, atau (Android 14+) akses sebagian foto yang dipilih pengguna. */
    private fun hasGalleryAccess(): Boolean = when {
        Build.VERSION.SDK_INT >= 34 ->
            isGranted(Manifest.permission.READ_MEDIA_IMAGES) ||
                    isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> isGranted(Manifest.permission.READ_MEDIA_IMAGES)
        else -> isGranted(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** Dipanggil saat tombol upload ditekan: cek izin dulu, baru buka galeri. */
    private fun requestGalleryThenOpen() {
        if (hasGalleryAccess()) openGallery() else galleryPermLauncher.launch(galleryPermissions())
    }

    private fun openGallery() {
        try {
            picker.launch("image/*")
        } catch (e: Exception) {
            toast("Galeri tidak tersedia di perangkat ini")
        }
    }

    /** Izin ditolak: aplikasi tidak crash, tampilkan penjelasan + opsi meminta ulang / buka Pengaturan. */
    private fun showPermissionDenied() {
        val canAskAgain = galleryPermissions().any { shouldShowRequestPermissionRationale(it) }
        AlertDialog.Builder(this)
            .setTitle("Izin galeri diperlukan")
            .setMessage(
                "Aplikasi membutuhkan akses galeri/foto untuk memilih bukti transfer " +
                        (if (order.dpPaid) "pelunasan" else "DP") + " Anda. " +
                        "Tanpa izin ini bukti pembayaran tidak dapat diunggah."
            )
            .setPositiveButton(if (canAskAgain) "Minta izin lagi" else "Buka Pengaturan") { _, _ ->
                if (canAskAgain) galleryPermLauncher.launch(galleryPermissions()) else openAppSettings()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun openAppSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
        } catch (e: Exception) {
            toast("Buka Pengaturan > Aplikasi > Vertue untuk memberi izin")
        }
    }

    /** AUDIT BUG-11: tenggat 24 jam terlewati -> pesanan dibatalkan otomatis, bukti tidak dikirim. */
    private fun handleExpired() {
        proofFile?.takeIf { it.absolutePath != order.dpProof && it.absolutePath != order.finalProof }?.delete()
        proofFile = null
        toast("Tenggat pembayaran 24 jam sudah lewat. Pesanan dibatalkan otomatis.")
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val o = Repo.find(intent.getStringExtra("id"))
        if (o == null) { finish(); return }
        order = o

        if (!o.canPay) {
            toast("Pembayaran sedang diverifikasi atau tidak diperlukan")
            finish()
            return
        }

        setContentView(R.layout.activity_payment)
        setupHeader("Pembayaran")
        setupInsets()

        val settle = o.dpPaid

        // Ringkasan pembayaran
        val estimatedRange = o.estimateRange
        val hasRangeEstimate = estimatedRange.isNotBlank()
        findViewById<TextView>(R.id.tvSumOrder).text = "#${o.id}"
        findViewById<TextView>(R.id.tvSumType).text = if (settle) "Pelunasan" else "DP (50%)"
        findViewById<TextView>(R.id.tvSumTotal).text =
            if (hasRangeEstimate) estimatedRange else o.total.rp()
        findViewById<TextView>(R.id.tvAmountLbl).text =
            if (settle) "Sisa pelunasan" else if (hasRangeEstimate) "DP awal (50% batas bawah)" else "Total bayar"
        findViewById<TextView>(R.id.tvAmount).text = o.payAmount.rp()
        findViewById<TextView>(R.id.tvPayNote).text = when {
            hasRangeEstimate && !o.priceConfirmed ->
                "Rentang harga masih estimasi. DP dihitung dari batas bawah rentang; harga final dan sisa tagihan dikonfirmasi setelah inspeksi."
            o.priceConfirmed -> "Harga final telah dikonfirmasi Vertue."
            else -> "Harga bersifat estimasi dan dapat disesuaikan oleh Vertue setelah inspeksi."
        }

        findViewById<TextView>(R.id.tvAmountSub).text =
            if (settle) "Lunasi sisa tagihan lewat transfer ke rekening BCA di atas."
            else "Transfer ke rekening BCA di atas sebelum ${o.dpDeadline}."

        // Rekening tujuan
        findViewById<TextView>(R.id.tvAccount).text = ACCOUNT_NO
        findViewById<TextView>(R.id.tvHolder).text = "a.n. $ACCOUNT_HOLDER"

        val copy = View.OnClickListener {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("rek", ACCOUNT_NO.replace(" ", "")))
            toast("Nomor rekening disalin")
        }
        findViewById<View>(R.id.btnCopy).setOnClickListener(copy)
        findViewById<View>(R.id.tvAccount).setOnClickListener(copy)

        // Upload bukti
        findViewById<View>(R.id.boxUpload).setOnClickListener { requestGalleryThenOpen() }

        // Kirim bukti
        findViewById<Button>(R.id.btnSend).setOnClickListener { btn ->
            // BUG-09: abaikan ketukan berikutnya selama pengiriman pertama diproses
            if (submitting) return@setOnClickListener

            // AUDIT BUG-11: periksa tenggat TEPAT saat tombol ditekan (onResume tidak terpanggil bila layar
            // dibiarkan terbuka melewati 24 jam)
            Repo.expireOverdue()
            if (order.cancelled) {
                handleExpired()
                return@setOnClickListener
            }

            val f = proofFile
            if (f == null || !f.exists()) {
                toast("Upload bukti transfer terlebih dahulu")
                return@setOnClickListener
            }
            submitting = true
            btn.isEnabled = false
            if (!Repo.submitProof(order, order.dpPaid, f.absolutePath)) {
                handleExpired()
                return@setOnClickListener
            }
            Repo.save(applicationContext)
            showSuccessDialog()
        }
    }

    /**
     * Baca gambar yang dipilih, perkecil (maks 1280 px), perbaiki rotasi,
     * lalu simpan sebagai JPEG di penyimpanan internal aplikasi.
     * Tidak ada batas ukuran file asli: foto besar dari kamera tetap bisa diunggah.
     */
    private fun handlePicked(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null || bytes.isEmpty()) {
                toast("Gagal membuka gambar")
                return
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                toast("File yang dipilih bukan gambar yang valid")
                return
            }
            var sample = 1
            while (bounds.outWidth / sample > 2000 || bounds.outHeight / sample > 2000) sample *= 2
            var bmp = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
            )
            if (bmp == null) {
                toast("Gambar tidak dapat dibaca")
                return
            }

            val degrees = readRotation(bytes)
            if (degrees != 0f) {
                val m = Matrix().apply { postRotate(degrees) }
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            }
            val longest = maxOf(bmp.width, bmp.height)
            if (longest > 1280) {
                val r = 1280f / longest
                bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * r).toInt(), (bmp.height * r).toInt(), true)
            }

            // BUG-10: nama berkas unik (pakai timestamp) supaya bukti sebelumnya tidak tertimpa
            val dir = File(filesDir, "proofs").apply { mkdirs() }
            // Bukti DP dan pelunasan disimpan di berkas & kolom terpisah (Order.dpProof vs Order.finalProof) -> TC-13
            val kind = if (order.dpPaid) "PELUNASAN" else "DP"
            val file = File(dir, "BUKTI_${kind}_${order.id}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            // Draf yang diganti sebelum dikirim tidak perlu disimpan; bukti yang sudah terkirim tidak disentuh
            proofFile?.takeIf { it.absolutePath != order.dpProof && it.absolutePath != order.finalProof }?.delete()
            proofFile = file

            findViewById<ImageView>(R.id.ivPreview).apply {
                setImageBitmap(bmp)
                visibility = View.VISIBLE
            }
            findViewById<View>(R.id.ivUploadIcon).visibility = View.GONE
            findViewById<TextView>(R.id.tvUploadHint).apply {
                text = "Ketuk untuk mengganti foto"
                visibility = View.VISIBLE
            }
            toast("Bukti transfer siap dikirim")
        } catch (e: Exception) {
            toast("Gagal memproses gambar")
        }
    }

    private fun readRotation(bytes: ByteArray): Float = try {
        val exif = ExifInterface(ByteArrayInputStream(bytes))
        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } catch (e: Exception) {
        0f
    }

    /** Header terang -> ikon status bar gelap; jarak atas = status bar, jarak bawah = tombol navigasi. */
    private fun setupInsets() {
        val root = findViewById<View>(R.id.rootPay)
        val header = findViewById<View>(R.id.headerPay)
        val sheet = findViewById<View>(R.id.sheetPay)
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true
        val headerTop = header.paddingTop
        val sheetBottom = sheet.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            header.setPadding(header.paddingLeft, headerTop + bars.top, header.paddingRight, header.paddingBottom)
            sheet.setPadding(sheet.paddingLeft, sheet.paddingTop, sheet.paddingRight, sheetBottom + bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun showSuccessDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_success, null)
        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setCancelable(false)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        view.findViewById<TextView>(R.id.tvSuccessTitle).text = "Pembayaran Telah Terkirim"
        view.findViewById<TextView>(R.id.tvSuccessDesc).text = if (order.dpPaid)
            "Bukti pelunasan Anda sedang diverifikasi oleh petugas Vertue. Status pesanan akan diperbarui setelah verifikasi selesai."
        else
            "Bukti DP Anda sedang diverifikasi oleh petugas Vertue. Pesanan mulai diproses setelah DP terkonfirmasi."

        view.findViewById<Button>(R.id.btnSuccessOk).setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, OrdersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            finish()
        }
        dialog.show()
    }
}
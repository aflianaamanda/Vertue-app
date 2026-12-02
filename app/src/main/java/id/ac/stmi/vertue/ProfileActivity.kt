package id.ac.stmi.vertue

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream

class ProfileActivity : BaseActivity() {

    private lateinit var ivAvatar: ImageView
    private lateinit var tvAvatar: TextView

    // Memilih gambar dari galeri lewat picker sistem (tidak butuh izin storage)
    private val pickPhoto = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) savePhoto(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile)

        // Menu bawah melayang, sama seperti halaman lain
        setupBottomNav(R.id.nav_profile)

        val header = findViewById<View>(R.id.headerProfile)
        applyTopInset(header)
        // Header terang -> ikon status bar gelap
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true

        ivAvatar = findViewById(R.id.ivAvatar)
        tvAvatar = findViewById(R.id.tvAvatar)

        val openPhotoMenu = View.OnClickListener { showPhotoMenu(it) }
        findViewById<View>(R.id.btnAvatar).setOnClickListener(openPhotoMenu)
        findViewById<View>(R.id.btnEditPhoto).setOnClickListener(openPhotoMenu)
        findViewById<View>(R.id.btnEditProfile).setOnClickListener { go(ActivitySetting::class.java) }

        // Tombol back menutup layar profil (finish) supaya tidak menumpuk di back-stack.
        findViewById<View>(R.id.btnBack).setOnClickListener {
            if (isTaskRoot) {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            }
            finish()
        }
    }

    // Dipanggil tiap kali layar tampil lagi, jadi perubahan dari Pengaturan / Notifikasi langsung terlihat.
    override fun onResume() {
        super.onResume()
        bindUser()
        buildMenu()
    }

    private fun bindUser() {
        val name = Session.name(this).ifBlank { "Pengguna" }
        tvAvatar.text = name.take(1).uppercase()
        findViewById<TextView>(R.id.tvName).text = name
        // Di bawah nama: email, kalau kosong pakai nomor HP, kalau kosong juga pakai "Member Vertue"
        findViewById<TextView>(R.id.tvEmail).text =
            Session.email(this).ifBlank { Session.phone(this).ifBlank { "Member Vertue" } }
        loadPhoto()
    }

    // ---------------------------------------------------------------
    // MENU (baris-baris pengaturan)
    // ---------------------------------------------------------------

    private fun buildMenu() {
        val account = findViewById<LinearLayout>(R.id.cardAccount).also { it.removeAllViews() }
        val orders = findViewById<LinearLayout>(R.id.cardOrders).also { it.removeAllViews() }
        val general = findViewById<LinearLayout>(R.id.cardGeneral).also { it.removeAllViews() }
        val more = findViewById<LinearLayout>(R.id.cardMore).also { it.removeAllViews() }

        addRow(account, R.drawable.ic_person, "Akun") { go(ActivitySetting::class.java) }
        // AUDIT BUG-19: jalan pintas ke form ubah kata sandi
        addRow(account, R.drawable.ic_lock, "Ubah Kata Sandi") {
            startActivity(Intent(this, ActivitySetting::class.java).putExtra("focusPassword", true))
        }
        addRow(account, R.drawable.ic_receipt, "Tagihan") { openBilling() }

        addRow(orders, R.drawable.ic_receipt, "Pesanan Saya") { go(OrdersActivity::class.java) }
        addRow(orders, R.drawable.ic_location, "Lacak Pesanan") { go(TrackingActivity::class.java) }

        val unread = NotifStore.unreadCount(this)
        addRow(general, R.drawable.ic_bell, "Notifikasi", value = if (unread > 0) "$unread baru" else null) {
            go(NotificationsActivity::class.java)
        }

        addRow(more, R.drawable.ic_help, "Bantuan") { showHelp() }
        // Panel Workshop/Admin dihapus dari aplikasi mobile: admin hanya ada di web.
        addRow(more, R.drawable.ic_logout, "Keluar Akun", chevron = false, danger = true) { confirmLogout() }
    }

    private fun addRow(
        card: LinearLayout,
        icon: Int,
        label: String,
        value: String? = null,
        chevron: Boolean = true,
        danger: Boolean = false,
        onClick: () -> Unit
    ) {
        if (card.childCount > 0) {
            val divider = View(this).apply { setBackgroundColor(getColor(R.color.card_line)) }
            card.addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                marginStart = dp(52)
            })
        }
        val row = LayoutInflater.from(this).inflate(R.layout.item_setting_row, card, false)
        val tint = getColor(if (danger) R.color.red else R.color.navy)
        row.findViewById<ImageView>(R.id.ivRowIcon).apply {
            setImageResource(icon)
            setColorFilter(tint)
        }
        row.findViewById<TextView>(R.id.tvRowLabel).apply {
            text = label
            setTextColor(tint)
        }
        row.findViewById<TextView>(R.id.tvRowValue).apply {
            if (value != null) { text = value; visibility = View.VISIBLE }
        }
        row.findViewById<View>(R.id.ivRowChevron).visibility = if (chevron) View.VISIBLE else View.GONE
        row.setOnClickListener { onClick() }
        card.addView(row)
    }

    /** Tagihan: buka pembayaran bila ada yang harus dibayar, jika tidak buka tagihan pesanan aktif. */
    private fun openBilling() {
        // AUDIT BUG-13: hanya pesanan milik akun yang sedang login
        val mine = Repo.mine()
        val o = mine.firstOrNull { it.canPay }
            ?: Repo.active()
            ?: mine.firstOrNull { !it.cancelled }
        if (o == null) {
            toast("Belum ada tagihan")
            return
        }
        val toPay = o.status == OrderStatus.WAITING_DP || o.status == OrderStatus.DP_REJECTED
        go(if (toPay) PaymentActivity::class.java else InvoiceActivity::class.java, o.id)
    }

    // ---------------------------------------------------------------
    // FOTO PROFIL
    // ---------------------------------------------------------------

    /** Satu file foto per pengguna, disimpan di penyimpanan internal aplikasi. */
    private fun photoFile(): File = File(filesDir, "profile_${Session.uid(this)}.jpg")

    private fun showPhotoMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "Pilih dari galeri")
        if (photoFile().exists()) popup.menu.add(0, 2, 1, "Hapus foto")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> pickPhoto.launch("image/*")
                2 -> {
                    photoFile().delete()
                    loadPhoto()
                    toast("Foto profil dihapus")
                }
            }
            true
        }
        popup.show()
    }

    private fun savePhoto(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null) {
                toast("Gagal membuka gambar")
                return
            }

            // Perkecil dulu agar hemat memori
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (bmp == null) {
                toast("File bukan gambar yang valid")
                return
            }

            // Perbaiki rotasi foto dari kamera
            val degrees = readRotation(bytes)
            if (degrees != 0f) {
                val m = Matrix().apply { postRotate(degrees) }
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            }

            // Skala akhir ke maksimal 800 px sisi terpanjang
            val longest = maxOf(bmp.width, bmp.height)
            if (longest > 800) {
                val ratio = 800f / longest
                bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
            }

            FileOutputStream(photoFile()).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 90, out) }
            loadPhoto()
            toast("Foto profil diperbarui")
        } catch (e: Exception) {
            toast("Gagal menyimpan foto")
        }
    }

    private fun readRotation(bytes: ByteArray): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0f
        return try {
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
    }

    private fun loadPhoto() {
        val file = photoFile()
        val bmp = if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        if (bmp != null) {
            ivAvatar.setImageBitmap(bmp)
            ivAvatar.visibility = View.VISIBLE
            tvAvatar.visibility = View.GONE
        } else {
            ivAvatar.setImageDrawable(null)
            ivAvatar.visibility = View.GONE
            tvAvatar.visibility = View.VISIBLE
        }
    }
}
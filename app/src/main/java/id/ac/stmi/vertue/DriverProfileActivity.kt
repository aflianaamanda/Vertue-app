package id.ac.stmi.vertue

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import java.io.File

/** Profil driver: tampilan & cara kerja sama dengan Profil pelanggan, isinya disesuaikan untuk driver. */
class DriverProfileActivity : DriverBaseActivity() {

    private lateinit var ivAvatar: ImageView
    private lateinit var tvAvatar: TextView
    private var ready = false

    // Memilih gambar dari galeri lewat picker sistem (tidak butuh izin storage)
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) savePhoto(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireDriver()) return

        setContentView(R.layout.activity_driver_profile)
        val header = findViewById<View>(R.id.headerProfile)
        applyTopInset(header)
        // Header terang -> ikon status bar gelap
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true
        setupDriverNav(R.id.dnav_profile)

        ivAvatar = findViewById(R.id.ivAvatar)
        tvAvatar = findViewById(R.id.tvAvatar)

        val openPhotoMenu = View.OnClickListener { showPhotoMenu(it) }
        findViewById<View>(R.id.btnAvatar).setOnClickListener(openPhotoMenu)
        findViewById<View>(R.id.btnEditPhoto).setOnClickListener(openPhotoMenu)
        findViewById<View>(R.id.btnEditProfile).setOnClickListener { go(DriverSettingActivity::class.java) }

        findViewById<View>(R.id.btnBack).setOnClickListener {
            if (isTaskRoot) {
                startActivity(
                    Intent(this, DriverHomeActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            }
            finish()
        }
        ready = true
    }

    // Dipanggil tiap kali layar tampil lagi, jadi perubahan dari Pengaturan langsung terlihat.
    override fun onResume() {
        super.onResume()
        if (!ready) return
        // Baca ulang dari penyimpanan supaya hasil edit langsung tampil
        staff = StaffSession.current(this) ?: run { backToWelcome(); return }
        bindUser()
        buildMenu()
    }

    private fun bindUser() {
        val s = staff ?: return
        tvAvatar.text = s.name.take(1).uppercase()
        findViewById<TextView>(R.id.tvName).text = s.name
        findViewById<TextView>(R.id.tvSub).text = "${s.id} · ${s.role.label}"
        loadPhoto()
    }

    // ---------------------------------------------------------------
    // MENU (baris-baris pengaturan)
    // ---------------------------------------------------------------

    private fun buildMenu() {
        val s = staff ?: return
        val account = findViewById<LinearLayout>(R.id.cardAccount).also { it.removeAllViews() }
        val tasks = findViewById<LinearLayout>(R.id.cardTasks).also { it.removeAllViews() }
        val general = findViewById<LinearLayout>(R.id.cardGeneral).also { it.removeAllViews() }
        val more = findViewById<LinearLayout>(R.id.cardMore).also { it.removeAllViews() }

        val phone = if (s.phone.isBlank()) "-" else "0" + s.phone.removePrefix("62")
        addRow(account, R.drawable.ic_person, "ID Petugas", value = s.id, chevron = false) { }
        addRow(account, R.drawable.ic_call, "Nomor HP", value = phone) { go(DriverSettingActivity::class.java) }
        addRow(account, R.drawable.ic_notif_truck, "Plat Kendaraan", value = s.plate.ifBlank { "-" }) {
            go(DriverSettingActivity::class.java)
        }

        // AUDIT BUG-12: skor kinerja dari rating pelanggan
        val rate = DriverStore.ratingSummary(s.id)
        addRow(
            account, R.drawable.ic_info, "Rating Pelanggan",
            value = if (rate == null) "Belum ada"
            else String.format(java.util.Locale("id", "ID"), "★ %.1f (%d ulasan)", rate.first, rate.second),
            chevron = false
        ) { }

        addRow(tasks, R.drawable.ic_receipt, "Tugas Tersedia") { openTab(DriverTripsActivity::class.java, "available") }
        addRow(tasks, R.drawable.ic_receipt, "Riwayat Tugas") { openTab(DriverTripsActivity::class.java, "history") }

        val unread = DriverFeed.unreadCount(this, s.id)
        addRow(general, R.drawable.ic_bell, "Notifikasi", value = if (unread > 0) "$unread baru" else null) {
            openTab(DriverAlertsActivity::class.java)
        }

        addRow(more, R.drawable.ic_help, "Bantuan") { showHelp() }
        addRow(more, R.drawable.ic_logout, "Keluar Akun", chevron = false, danger = true) { confirmLogoutStaff() }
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

    // ---------------------------------------------------------------
    // FOTO PROFIL
    // ---------------------------------------------------------------

    /** Satu file foto per petugas, disimpan di penyimpanan internal aplikasi. */
    private fun photoFile(): File = File(filesDir, "profile_staff_${staff?.id ?: "x"}.jpg")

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
        if (PhotoUtil.saveAvatar(this, uri, photoFile())) {
            loadPhoto()
            toast("Foto profil diperbarui")
        } else {
            toast("Gagal menyimpan foto")
        }
    }

    private fun loadPhoto() {
        val bmp = PhotoUtil.loadAvatar(photoFile())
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
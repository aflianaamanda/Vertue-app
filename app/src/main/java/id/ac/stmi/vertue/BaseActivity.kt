package id.ac.stmi.vertue

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog

abstract class BaseActivity : AppCompatActivity() {

    /** Empat halaman yang dipindah lewat menu bawah (tanpa animasi geser). */
    private val tabClassNames = setOf(
        MainActivity::class.java.name,
        OrdersActivity::class.java.name,
        TrackingActivity::class.java.name,
        ProfileActivity::class.java.name
    )

    private val isTabScreen: Boolean get() = this::class.java.name in tabClassNames

    /**
     * AUDIT BUG-03: layar pelanggan wajib punya sesi. Layar publik (Welcome, Login, Register, Login Petugas)
     * serta layar Driver/Montir (sesi petugas sendiri) dikecualikan.
     */
    private val needsCustomerSession: Boolean
        get() = !(this is WelcomeActivity || this is LoginActivity || this is RegisterActivity ||
                this is StaffLoginActivity || this is DriverBaseActivity || this is MontirBaseActivity ||
                this is DriverTaskActivity)

    /** Kembali ke Welcome bila sesi pelanggan tidak aktif. Mengembalikan true bila dialihkan. */
    private fun redirectIfNoSession(): Boolean {
        if (!needsCustomerSession || Session.isLoggedIn(this)) return false
        startActivity(
            Intent(this, WelcomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
        return true
    }

    /** Dipanggil otomatis saat ada perubahan data yang masuk dari Firebase Realtime Database. */
    protected open fun onRemoteDataChanged() {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Repo.load(applicationContext)
        DriverStore.load(applicationContext)
        MontirStore.load(applicationContext)
        CloudSync.start(applicationContext)
        if (isTabScreen) disableTransitions()
        redirectIfNoSession() // AUDIT BUG-03
    }

    override fun onPause() {
        super.onPause()
        CloudSync.onRemoteChange = null
        Repo.save(applicationContext)
    }

    override fun onResume() {
        super.onResume()
        if (redirectIfNoSession()) return // AUDIT BUG-03: sesi habis saat layar terbuka
        Repo.expireOverdue()
        CloudSync.onRemoteChange = {
            runOnUiThread { onRemoteDataChanged() }
        }
    }

    // ---------------------------------------------------------------
    // PERPINDAHAN MENU BAWAH: langsung ganti, tanpa geser
    // ---------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun disableTransitions() {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }

    /** Setiap pindah ke salah satu halaman menu bawah, matikan animasi geser. */
    override fun startActivity(intent: Intent?) {
        super.startActivity(intent)
        if (intent?.component?.className in tabClassNames) disableTransitions()
    }

    override fun finish() {
        super.finish()
        if (isTabScreen) disableTransitions()
    }

    protected fun setupHeader(title: String) {
        findViewById<TextView>(R.id.headerTitle).text = title
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
    }

    /**
     * Menu bawah buatan sendiri (bukan BottomNavigationView) supaya langsung tampil
     * dalam kondisi final tanpa animasi ikon, jadi tidak ada efek getar saat pindah halaman.
     */
    protected fun setupBottomNav(selected: Int) {
        val nav = findViewById<LinearLayout>(R.id.bottomNav)

        val tabs = listOf(
            R.id.nav_home to MainActivity::class.java,
            R.id.nav_orders to OrdersActivity::class.java,
            R.id.nav_tracking to TrackingActivity::class.java,
            R.id.nav_profile to ProfileActivity::class.java
        )

        for ((id, target) in tabs) {
            val item = nav.findViewById<LinearLayout>(id)
            val isSelected = id == selected
            val color = getColor(if (isSelected) R.color.gold else R.color.muted)

            (item.getChildAt(0) as ImageView).setColorFilter(color)
            (item.getChildAt(1) as TextView).setTextColor(color)

            item.setOnClickListener {
                if (!isSelected) {
                    startActivity(
                        Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    )
                    if (this !is MainActivity) finish()
                }
            }
        }
    }

    /**
     * Beri jarak sebesar status bar di header (supaya tidak tertimpa) dan sebesar
     * navigation bar / keyboard di bagian bawah area scroll.
     */
    protected fun applyEdgeInsets(root: View, header: View, scroll: View) {
        val headerTop = header.paddingTop
        val scrollBottom = scroll.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            header.setPadding(header.paddingLeft, headerTop + bars.top, header.paddingRight, header.paddingBottom)
            scroll.setPadding(scroll.paddingLeft, scroll.paddingTop, scroll.paddingRight, scrollBottom + maxOf(bars.bottom, ime.bottom))
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    /**
     * Turunkan header sebesar tinggi status bar / poni kamera, supaya ikon & tombol
     * di bagian atas tidak mepet dan tidak tertimpa jam/baterai.
     */
    protected fun applyTopInset(header: View) {
        val base = header.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(header) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()).top
            v.setPadding(v.paddingLeft, base + top, v.paddingRight, v.paddingBottom)
            insets
        }
        ViewCompat.requestApplyInsets(header)
    }

    protected fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    protected fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** Pop up "Hubungi workshop" (bottom sheet): pilih Telepon atau WhatsApp. */
    protected fun showHelp() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_contact, null)
        dialog.setContentView(view)
        // Latar bawaan sheet dibuat transparan supaya sudut membulat dari layout terlihat
        (view.parent as? View)?.setBackgroundColor(Color.TRANSPARENT)

        fun open(intent: Intent) {
            dialog.dismiss()
            try {
                startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                toast("Aplikasi tidak tersedia")
            }
        }

        view.findViewById<View>(R.id.rowCall).setOnClickListener {
            open(Intent(Intent.ACTION_DIAL, Uri.parse("tel:+$WORKSHOP_PHONE")))
        }
        view.findViewById<View>(R.id.rowWhatsapp).setOnClickListener {
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$WORKSHOP_PHONE?text=Halo%20Vertue")))
        }
        view.findViewById<View>(R.id.btnCloseContact).setOnClickListener { dialog.dismiss() }

        dialog.show()
    }

    protected fun confirmLogout() {
        AlertDialog.Builder(this)
            .setTitle("Keluar")
            .setMessage("Yakin ingin keluar dari akun?")
            .setPositiveButton("Keluar") { _, _ ->
                Session.logout(this)
                // Setelah keluar akun, langsung ke halaman Welcome
                startActivity(Intent(this, WelcomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    protected fun confirmCancel(o: Order, onDone: () -> Unit = {}) {
        if (!o.canCancel) {
            // AUDIT BUG-08: DP sudah dibayar ATAU driver sudah ditugaskan -> pembatalan lewat workshop
            toast("Pesanan ini hanya bisa dibatalkan lewat workshop (DP sudah dibayar atau driver sudah bertugas)")
            showHelp()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Batalkan pesanan?")
            .setMessage("Pesanan #${o.id} akan dibatalkan.")
            .setPositiveButton("Batalkan") { _, _ ->
                Repo.cancel(o) // langsung disimpan + tercatat di riwayat notifikasi
                toast("Pesanan dibatalkan")
                onDone()
            }
            .setNegativeButton("Tidak", null)
            .show()
    }

    protected fun go(cls: Class<*>, id: String? = null) {
        val i = Intent(this, cls)
        if (id != null) i.putExtra("id", id)
        startActivity(i)
    }
}
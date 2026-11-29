package id.ac.stmi.vertue

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Dasar semua halaman montir: cek login, menu bawah, keluar akun, baris linimasa. */
abstract class MontirBaseActivity : BaseActivity() {

    protected var staff: Staff? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MontirStore.load(applicationContext)
    }

    /** false bila bukan montir yang login -> otomatis kembali ke Welcome. */
    protected fun requireMontir(): Boolean {
        val s = StaffSession.current(this)
        if (s == null || s.role != StaffRole.MONTIR) {
            backToWelcome()
            return false
        }
        staff = s
        return true
    }

    protected fun backToWelcome() {
        startActivity(
            Intent(this, WelcomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }

    protected fun confirmLogoutStaff() {
        AlertDialog.Builder(this)
            .setTitle("Keluar")
            .setMessage("Yakin ingin keluar dari akun petugas?")
            .setPositiveButton("Keluar") { _, _ ->
                StaffSession.logout(this)
                backToWelcome()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    protected fun openTab(cls: Class<*>, tab: String? = null) {
        val i = Intent(this, cls).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (tab != null) i.putExtra("tab", tab)
        startActivity(i)
    }

    protected fun openJob(o: Order) {
        startActivity(Intent(this, MontirTaskActivity::class.java).putExtra("orderId", o.id))
    }

    /** Menu bawah: Beranda, Pekerjaan, Notifikasi, Profil. */
    protected fun setupMontirNav(selected: Int) {
        val root = findViewById<View>(R.id.driverNavRoot)
        val base = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, base + b)
            insets
        }
        ViewCompat.requestApplyInsets(root)

        val nav = findViewById<LinearLayout>(R.id.driverNav)
        val tabs = listOf(
            R.id.dnav_home to MontirHomeActivity::class.java,
            R.id.dnav_trips to MontirJobsActivity::class.java,
            R.id.dnav_alerts to MontirAlertsActivity::class.java,
            R.id.dnav_profile to MontirProfileActivity::class.java
        )
        for ((id, target) in tabs) {
            val item = nav.findViewById<LinearLayout>(id)
            val isSelected = id == selected
            val color = getColor(if (isSelected) R.color.gold else R.color.muted)
            (item.getChildAt(0) as ImageView).setColorFilter(color)
            (item.getChildAt(1) as TextView).apply {
                setTextColor(color)
                if (id == R.id.dnav_trips) text = "Pekerjaan"
            }

            item.setOnClickListener {
                if (isSelected) return@setOnClickListener
                val i = Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                if (target == MontirHomeActivity::class.java) {
                    i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(i)
                if (this !is MontirHomeActivity) finish()
            }
        }
    }

    /** Isi satu baris linimasa / notifikasi (item_driver_timeline.xml). */
    protected fun bindFeedRow(row: View, f: FeedItem, last: Boolean) {
        val icon: Int
        val bg: Int
        val tint: Int
        when (f.kind) {
            FeedKind.DONE -> { icon = R.drawable.ic_notif_check; bg = R.color.navy; tint = R.color.white }
            FeedKind.TAKEN -> { icon = R.drawable.ic_notif_build; bg = R.color.gold_soft; tint = R.color.navy }
            FeedKind.NEXT -> { icon = R.drawable.ic_notif_clock; bg = R.color.gold_soft; tint = R.color.gold_dark }
            FeedKind.NEW -> { icon = R.drawable.ic_bell; bg = R.color.soft_gold; tint = R.color.white }
        }
        val box = row.findViewById<View>(R.id.feedIconBox)
        box.setBackgroundResource(R.drawable.bg_circle_white)
        box.backgroundTintList = ColorStateList.valueOf(getColor(bg))
        row.findViewById<ImageView>(R.id.feedIcon).apply {
            setImageResource(icon)
            setColorFilter(getColor(tint))
        }
        row.findViewById<View>(R.id.tvFeedNext).visibility = if (f.kind == FeedKind.NEXT) View.VISIBLE else View.GONE
        row.findViewById<TextView>(R.id.tvFeedTime).text = f.timeLabel
        row.findViewById<TextView>(R.id.tvFeedTitle).text = f.title
        row.findViewById<View>(R.id.feedDivider).visibility = if (last) View.GONE else View.VISIBLE
    }
}
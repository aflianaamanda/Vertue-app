package id.ac.stmi.vertue

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class DriverHomeActivity : DriverBaseActivity() {

    private var ready = false
    private lateinit var ivHomeAvatar: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireDriver()) return

        setContentView(R.layout.activity_driver_home)
        applyTopInset(findViewById(R.id.layoutDriverHeader))
        setupDriverNav(R.id.dnav_home)
        setupHomeAvatar()

        findViewById<View>(R.id.btnBell).setOnClickListener { openTab(DriverAlertsActivity::class.java) }
        findViewById<View>(R.id.avatarBox).setOnClickListener { openTab(DriverProfileActivity::class.java) }
        findViewById<View>(R.id.btnSeeTrips).setOnClickListener { openTab(DriverTripsActivity::class.java) }

        bindQa(R.id.qaHelp, R.drawable.ic_help, R.color.gold_dark, "Bantuan") { showHelp() }
        bindQa(R.id.qaHistory, R.drawable.ic_receipt, R.color.navy, "Riwayat Tugas") {
            openTab(DriverTripsActivity::class.java, "history")
        }
        bindQa(R.id.qaTrips, R.drawable.ic_notif_truck, R.color.navy, "Tugas Tersedia") {
            openTab(DriverTripsActivity::class.java, "available")
        }
        bindQa(R.id.qaVehicle, R.drawable.ic_info, R.color.gold_dark, "Status Kendaraan") { showVehicle() }
        ready = true
    }

    override fun onResume() {
        super.onResume()
        if (ready) render()
    }

    override fun onRemoteDataChanged() {
        if (ready) render()
    }

    /** AUDIT BUG-16: lingkaran avatar di header memuat foto profil (sama seperti Beranda Montir). */
    private fun setupHomeAvatar() {
        val avatarBox = findViewById<FrameLayout>(R.id.avatarBox)
        ivHomeAvatar = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER)
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundResource(R.drawable.bg_avatar_navy)
            clipToOutline = true
            visibility = View.GONE
        }
        avatarBox.addView(ivHomeAvatar)
    }

    private fun bindHomeAvatar(s: Staff) {
        val tvAvatar = findViewById<TextView>(R.id.tvAvatar)
        val bitmap = PhotoUtil.loadAvatar(File(filesDir, "profile_staff_${s.id}.jpg"))
        if (bitmap != null) {
            ivHomeAvatar.setImageBitmap(bitmap)
            ivHomeAvatar.visibility = View.VISIBLE
            tvAvatar.visibility = View.GONE
        } else {
            ivHomeAvatar.setImageDrawable(null)
            ivHomeAvatar.visibility = View.GONE
            tvAvatar.text = s.name.take(1).uppercase()
            tvAvatar.visibility = View.VISIBLE
        }
    }

    private fun bindQa(id: Int, icon: Int, tint: Int, label: String, onClick: () -> Unit) {
        val v = findViewById<View>(id)
        val box = v.findViewById<View>(R.id.qaIconBox)
        box.setBackgroundResource(R.drawable.bg_square_white)
        box.backgroundTintList = ColorStateList.valueOf(getColor(R.color.gold_soft))
        v.findViewById<ImageView>(R.id.qaIcon).apply {
            setImageResource(icon)
            setColorFilter(getColor(tint))
        }
        v.findViewById<TextView>(R.id.qaLabel).text = label
        v.setOnClickListener { onClick() }
    }

    private fun showVehicle() {
        val s = staff ?: return
        val busy = DriverStore.activeFor(s.id) != null
        AlertDialog.Builder(this)
            .setTitle("Status Kendaraan")
            .setMessage(
                "Plat nomor: ${s.plate.ifBlank { "-" }}\n" +
                        "Pengemudi: ${s.name}\n" +
                        "Status: ${if (busy) "Sedang bertugas" else "Siap digunakan"}"
            )
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun render() {
        val s = staff ?: return

        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val part = when {
            h in 4..10 -> "Pagi"
            h in 11..14 -> "Siang"
            h in 15..17 -> "Sore"
            else -> "Malam"
        }
        findViewById<TextView>(R.id.tvGreeting).text = "Selamat $part, ${s.name.substringBefore(' ')}"
        findViewById<TextView>(R.id.tvDate).text =
            SimpleDateFormat("EEEE, d MMMM yyyy", Locale("id", "ID")).format(Date())
        bindHomeAvatar(s)

        val avail = DriverStore.available().size
        findViewById<TextView>(R.id.statAvail).text = avail.toString().padStart(2, '0')
        findViewById<TextView>(R.id.statDone).text =
            DriverStore.count(s.id, Phase.HANDED_OVER, Phase.DELIVERED).toString().padStart(2, '0')
        findViewById<View>(R.id.dotBell).visibility =
            if (DriverFeed.unreadCount(this, s.id) > 0) View.VISIBLE else View.GONE

        bindActive(s)
        bindTimeline(s)
    }

    private fun bindActive(s: Staff) {
        val active = DriverStore.activeFor(s.id)
        val o = active?.let { Repo.find(it.orderId) }
        val card = findViewById<View>(R.id.cardActive)
        val empty = findViewById<View>(R.id.cardEmpty)
        if (active == null || o == null) {
            card.visibility = View.GONE
            empty.visibility = View.VISIBLE
            return
        }
        card.visibility = View.VISIBLE
        empty.visibility = View.GONE

        val phase = active.phase
        val map = findViewById<RouteMapView>(R.id.mapView)
        map.showRoute = phase == Phase.TO_LOCATION || phase == Phase.TO_WORKSHOP || phase == Phase.TO_CUSTOMER
        map.reversed = phase == Phase.TO_WORKSHOP

        findViewById<TextView>(R.id.tvActiveSub).text = "#${o.id} · ${o.title}"
        findViewById<TextView>(R.id.tvMapPhase).text = phase.label
        findViewById<TextView>(R.id.tvMapEta).text = DriverFeed.etaLabel(active) ?: "-"

        val pickup = active.kind == TaskKind.PICKUP
        val address = o.pickupAddress.ifBlank { "-" }
        val workshop = LiveTrackingActivity.WORKSHOP_NAME
        findViewById<TextView>(R.id.tvFromLabel).text = if (pickup) "LOKASI JEMPUT" else "ASAL"
        findViewById<TextView>(R.id.tvFromValue).text = if (pickup) address else workshop
        findViewById<TextView>(R.id.tvToLabel).text = if (pickup) "TUJUAN" else "ALAMAT ANTAR"
        findViewById<TextView>(R.id.tvToValue).text = if (pickup) workshop else address

        findViewById<View>(R.id.btnContinue).setOnClickListener { openTask(active) }
    }

    private fun bindTimeline(s: Staff) {
        val list = findViewById<LinearLayout>(R.id.listTimeline)
        list.removeAllViews()
        val items = DriverFeed.today(s.id)
        findViewById<View>(R.id.tvNoTimeline).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        items.forEachIndexed { idx, f ->
            val row = layoutInflater.inflate(R.layout.item_driver_timeline, list, false)
            bindFeedRow(row, f, idx == items.lastIndex)
            list.addView(row)
        }
    }
}
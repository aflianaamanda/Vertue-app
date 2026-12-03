package id.ac.stmi.vertue

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import java.util.Calendar

/** Notifikasi driver: tampilan sama dengan Notifikasi pelanggan (dikelompokkan Hari ini / Kemarin / Sebelumnya). */
class DriverAlertsActivity : DriverBaseActivity() {

    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireDriver()) return

        setContentView(R.layout.activity_driver_alerts)
        val header = findViewById<View>(R.id.headerNotif)
        applyTopInset(header)
        // Header putih -> ikon status bar gelap
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true
        setupDriverNav(R.id.dnav_alerts)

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

    override fun onResume() {
        super.onResume()
        if (ready) render()
    }

    /** AUDIT BUG-12: notifikasi baru dari Firebase langsung tampil. */
    override fun onRemoteDataChanged() {
        if (ready) render()
    }

    private fun iconFor(kind: FeedKind): Int = when (kind) {
        FeedKind.NEW -> R.drawable.ic_notif_clock
        FeedKind.TAKEN -> R.drawable.ic_notif_truck
        FeedKind.DONE, FeedKind.NEXT -> R.drawable.ic_notif_check
    }

    private fun render() {
        val s = staff ?: return
        val items = DriverFeed.alerts(s.id)
        val box = findViewById<LinearLayout>(R.id.notifList)
        box.removeAllViews()
        findViewById<View>(R.id.tvNoNotif).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE

        val newCount = items.count { DriverFeed.isUnread(this, s.id, it) }
        findViewById<TextView>(R.id.tvNewBadge).apply {
            text = "$newCount BARU"
            visibility = if (newCount > 0) View.VISIBLE else View.INVISIBLE
        }

        val todayStart = dayStart(0)
        val yesterdayStart = dayStart(-1)
        val groups = linkedMapOf<String, MutableList<FeedItem>>()
        items.forEach { f ->
            val label = when {
                f.time >= todayStart -> "Hari ini"
                f.time >= yesterdayStart -> "Kemarin"
                else -> "Sebelumnya"
            }
            groups.getOrPut(label) { mutableListOf() }.add(f)
        }

        val inflater = LayoutInflater.from(this)
        groups.forEach { (label, list) ->
            val sec = inflater.inflate(R.layout.item_notif_section, box, false)
            sec.findViewById<TextView>(R.id.tvSection).text = label.uppercase()
            val mark = sec.findViewById<TextView>(R.id.tvMarkRead)
            val hasUnread = list.any { DriverFeed.isUnread(this, s.id, it) }
            mark.visibility = if (hasUnread) View.VISIBLE else View.INVISIBLE
            mark.setOnClickListener {
                DriverFeed.markRead(this, s.id, list.map { it.key })
                render()
            }
            box.addView(sec)
            list.forEach { f -> box.addView(itemView(inflater, box, s, f)) }
        }
    }

    private fun itemView(inflater: LayoutInflater, parent: LinearLayout, s: Staff, f: FeedItem): View {
        val unread = DriverFeed.isUnread(this, s.id, f)
        val v = inflater.inflate(R.layout.item_notif, parent, false)
        v.findViewById<ImageView>(R.id.ivNIcon).setImageResource(iconFor(f.kind))
        v.findViewById<TextView>(R.id.tvNTitle).text = f.title
        v.findViewById<TextView>(R.id.tvNBody).text = f.body
        v.findViewById<TextView>(R.id.tvNTime).text = ago(f.time)
        if (unread) v.setBackgroundResource(R.drawable.bg_notif_unread) else v.setBackgroundColor(0)

        v.setOnClickListener {
            DriverFeed.markRead(this, s.id, listOf(f.key))
            // Order baru -> buka daftar tugas tersedia
            if (f.kind == FeedKind.NEW) openTab(DriverTripsActivity::class.java, "available") else render()
        }
        return v
    }

    private fun dayStart(offsetDays: Int): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, offsetDays)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun ago(t: Long): String {
        val min = (System.currentTimeMillis() - t) / 60_000
        return when {
            min < 1 -> "Baru saja"
            min < 60 -> "$min mnt"
            min < 24 * 60 -> "${min / 60} jam"
            else -> "${min / (24 * 60)} hari"
        }
    }
}
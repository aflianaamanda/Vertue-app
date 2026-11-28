package id.ac.stmi.vertue

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import java.util.Calendar

class NotificationsActivity : BaseActivity() {

    private class Notif(
        val key: String,
        val title: String,
        val body: String,
        val time: Long,
        val orderId: String,
        val status: OrderStatus,
        val icon: Int,
        val unread: Boolean
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_notifications)

        val header = findViewById<View>(R.id.headerNotif)
        applyEdgeInsets(findViewById(R.id.rootNotif), header, findViewById(R.id.notifScroll))
        // Header putih -> ikon status bar gelap
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun build(): List<Notif> = Repo.orders.map { o ->
        val st = o.status
        val key = NotifStore.keyOf(o)
        val (title, body, icon) = when (st) {
            OrderStatus.WAITING_DP -> Triple("Menunggu pembayaran DP", "Bayar DP ${o.dp.rp()} sebelum ${o.dpDeadline} agar #${o.id} diproses.", R.drawable.ic_notif_wallet)
            OrderStatus.VERIFYING_DP -> Triple("DP sedang diverifikasi", "Bukti transfer #${o.id} sedang dicek petugas.", R.drawable.ic_notif_clock)
            OrderStatus.DP_REJECTED -> Triple("Bukti DP ditolak", "Unggah ulang bukti transfer untuk #${o.id}.", R.drawable.ic_notif_alert)
            OrderStatus.IN_PROGRESS -> Triple("Tahap: ${Repo.steps[o.step - 1]}", "Pesanan #${o.id} tahap ${o.step} dari 8.", R.drawable.ic_notif_build)
            OrderStatus.READY -> Triple("Mobil kamu siap diambil", "Pesanan #${o.id} lolos QC. Lunasi ${o.remaining.rp()}.", R.drawable.ic_notif_check)
            OrderStatus.VERIFYING_FINAL -> Triple("Pelunasan diverifikasi", "Bukti pelunasan #${o.id} sedang dicek.", R.drawable.ic_notif_clock)
            OrderStatus.FINAL_REJECTED -> Triple("Bukti pelunasan ditolak", "Unggah ulang bukti untuk #${o.id}.", R.drawable.ic_notif_alert)
            OrderStatus.DELIVERING -> Triple("Mobil sedang diantar", "Driver mengantar mobil #${o.id} ke alamat Anda.", R.drawable.ic_notif_truck)
            OrderStatus.COMPLETED -> Triple("Pesanan selesai", "Pesanan #${o.id} selesai. Terima kasih!", R.drawable.ic_notif_check)
            OrderStatus.CANCELLED -> Triple("Pesanan dibatalkan", "Pesanan #${o.id} dibatalkan.", R.drawable.ic_notif_cancel)
        }
        Notif(key, title, body, NotifStore.firstSeen(this, key), o.id, st, icon, NotifStore.isUnread(this, o))
    }.sortedByDescending { it.time }

    private fun render() {
        val items = build()
        val box = findViewById<LinearLayout>(R.id.notifList)
        box.removeAllViews()
        findViewById<View>(R.id.tvNoNotif).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE

        val newCount = items.count { it.unread }
        findViewById<TextView>(R.id.tvNewBadge).apply {
            text = "$newCount BARU"
            visibility = if (newCount > 0) View.VISIBLE else View.INVISIBLE
        }

        // Kelompokkan: Hari ini / Kemarin / Sebelumnya
        val todayStart = dayStart(0)
        val yesterdayStart = dayStart(-1)
        val groups = linkedMapOf<String, MutableList<Notif>>()
        items.forEach { n ->
            val label = when {
                n.time >= todayStart -> "Hari ini"
                n.time >= yesterdayStart -> "Kemarin"
                else -> "Sebelumnya"
            }
            groups.getOrPut(label) { mutableListOf() }.add(n)
        }

        val inflater = LayoutInflater.from(this)
        groups.forEach { (label, list) ->
            val sec = inflater.inflate(R.layout.item_notif_section, box, false)
            sec.findViewById<TextView>(R.id.tvSection).text = label.uppercase()
            val mark = sec.findViewById<TextView>(R.id.tvMarkRead)
            val hasUnread = list.any { it.unread }
            mark.visibility = if (hasUnread) View.VISIBLE else View.INVISIBLE
            mark.setOnClickListener {
                NotifStore.markRead(this, list.map { it.key })
                render()
            }
            box.addView(sec)

            list.forEach { n -> box.addView(itemView(inflater, box, n)) }
        }
    }

    private fun itemView(inflater: LayoutInflater, parent: LinearLayout, n: Notif): View {
        val v = inflater.inflate(R.layout.item_notif, parent, false)
        v.findViewById<ImageView>(R.id.ivNIcon).setImageResource(n.icon)
        v.findViewById<TextView>(R.id.tvNTitle).text = n.title
        v.findViewById<TextView>(R.id.tvNBody).text = n.body
        v.findViewById<TextView>(R.id.tvNTime).text = ago(n.time)
        if (n.unread) v.setBackgroundResource(R.drawable.bg_notif_unread) else v.setBackgroundColor(0)

        v.setOnClickListener {
            NotifStore.markRead(this, listOf(n.key))
            when (n.status) {
                OrderStatus.READY -> go(InvoiceActivity::class.java, n.orderId)
                OrderStatus.WAITING_DP, OrderStatus.DP_REJECTED, OrderStatus.FINAL_REJECTED ->
                    go(PaymentActivity::class.java, n.orderId)
                else -> go(TrackingActivity::class.java, n.orderId)
            }
        }
        return v
    }

    /** Awal hari (00.00) untuk hari ini + [offsetDays]. */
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
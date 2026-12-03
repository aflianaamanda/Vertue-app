package id.ac.stmi.vertue

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DriverTripsActivity : DriverBaseActivity() {

    private var tab = 0 // 0 = tersedia, 1 = riwayat
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireDriver()) return

        tab = if (intent.getStringExtra("tab") == "history") 1 else 0

        setContentView(R.layout.activity_driver_trips)
        applyTopInset(findViewById(R.id.layoutTripsHeader))
        setupDriverNav(R.id.dnav_trips)

        findViewById<View>(R.id.tabAvail).setOnClickListener { tab = 0; render() }
        findViewById<View>(R.id.tabHistory).setOnClickListener { tab = 1; render() }
        ready = true
    }

    override fun onResume() {
        super.onResume()
        if (ready) render()
    }

    /** AUDIT BUG-12: tugas baru dari admin web / driver lain langsung muncul tanpa membuka ulang layar. */
    override fun onRemoteDataChanged() {
        if (ready) render()
    }

    private fun styleTab(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.setBackgroundResource(R.drawable.bg_pill_navy)
            tv.setTextColor(getColor(R.color.white))
        } else {
            tv.background = null
            tv.setTextColor(getColor(R.color.label_gray))
        }
    }

    /** Tombol "Terima": tidak ada tombol tolak. Begitu diterima langsung membuka peta rute. */
    private fun accept(o: Order, kind: TaskKind) {
        val s = staff ?: return
        if (DriverStore.activeFor(s.id) != null) {
            toast("Selesaikan tugas aktif Anda dulu")
            return
        }
        val t = DriverStore.take(o, kind, s)
        if (t == null) {
            toast("Order sudah diterima driver lain")
            render()
        } else {
            openTask(t)
        }
    }

    private fun render() {
        val s = staff ?: return
        styleTab(findViewById(R.id.tabAvail), tab == 0)
        styleTab(findViewById(R.id.tabHistory), tab == 1)

        val list = findViewById<LinearLayout>(R.id.listTrips)
        val empty = findViewById<TextView>(R.id.tvTripsEmpty)
        list.removeAllViews()

        if (tab == 0) {
            val avail = DriverStore.available()
            empty.text = "Belum ada order yang menunggu driver."
            empty.visibility = if (avail.isEmpty()) View.VISIBLE else View.GONE
            avail.forEach { (o, kind) ->
                val row = layoutInflater.inflate(R.layout.item_driver_order, list, false)
                row.findViewById<TextView>(R.id.tvKind).text = kind.label
                row.findViewById<TextView>(R.id.tvOrderId).text = "#${o.id}"
                row.findViewById<TextView>(R.id.tvOrderTitle).text = o.title
                row.findViewById<TextView>(R.id.tvOrderCar).text =
                    "Mobil: ${o.carModel.ifBlank { "-" }} · ${o.plate.ifBlank { "-" }}"
                row.findViewById<TextView>(R.id.tvOrderAddr).text =
                    (if (kind == TaskKind.PICKUP) "Jemput di: " else "Antar ke: ") + o.pickupAddress.ifBlank { "-" }
                (row.findViewById<View>(R.id.btnTake) as TextView).apply {
                    text = "Terima"
                    setOnClickListener { accept(o, kind) }
                }
                list.addView(row)
            }
        } else {
            val done = DriverStore.historyAll(s.id)
            empty.text = "Belum ada tugas selesai."
            empty.visibility = if (done.isEmpty()) View.VISIBLE else View.GONE
            val fmt = SimpleDateFormat("d MMM yyyy, HH.mm", Locale("id", "ID"))
            done.forEach { t ->
                list.addView(TextView(this).apply {
                    text = "#${t.orderId} · ${t.kind.label}\n${t.phase.label} · ${fmt.format(Date(t.endedAt))}"
                    textSize = 13f
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setTextColor(getColor(R.color.navy))
                    setBackgroundResource(R.drawable.bg_card)
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(12) }
                })
            }
        }
    }
}
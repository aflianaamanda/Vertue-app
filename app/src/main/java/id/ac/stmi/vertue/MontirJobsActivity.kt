package id.ac.stmi.vertue

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MontirJobsActivity : MontirBaseActivity() {

    private var tab = 0 // 0 = pekerjaan berjalan, 1 = riwayat
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireMontir()) return

        tab = if (intent.getStringExtra("tab") == "history") 1 else 0

        setContentView(R.layout.activity_montir_jobs)
        applyTopInset(findViewById(R.id.layoutJobsHeader))
        setupMontirNav(R.id.dnav_trips)

        findViewById<View>(R.id.tabAvail).setOnClickListener { tab = 0; render() }
        findViewById<View>(R.id.tabHistory).setOnClickListener { tab = 1; render() }
        ready = true
    }

    override fun onResume() {
        super.onResume()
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

    private fun confirmReceive(o: Order) {
        val s = staff ?: return
        AlertDialog.Builder(this)
            .setTitle("Terima mobil?")
            .setMessage("Pastikan mobil #${o.id} sudah ada di bengkel. Tahap 2 akan tercatat dan customer mendapat notifikasi.")
            .setPositiveButton("Ya, terima") { _, _ ->
                if (MontirStore.advance(o, s)) {
                    toast("Mobil diterima")
                    openJob(o)
                } else {
                    toast("Gagal menerima mobil")
                }
                render()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun render() {
        val s = staff ?: return
        styleTab(findViewById(R.id.tabAvail), tab == 0)
        styleTab(findViewById(R.id.tabHistory), tab == 1)

        val list = findViewById<LinearLayout>(R.id.listJobs)
        val empty = findViewById<TextView>(R.id.tvJobsEmpty)
        list.removeAllViews()

        if (tab == 0) {
            val jobs = MontirStore.jobs(s.id) // AUDIT BUG-17: sembunyikan order yang diklaim montir lain
            empty.text = "Belum ada mobil di bengkel yang perlu dikerjakan."
            empty.visibility = if (jobs.isEmpty()) View.VISIBLE else View.GONE
            jobs.forEach { (o, st) ->
                val row = layoutInflater.inflate(R.layout.item_driver_order, list, false)
                row.findViewById<TextView>(R.id.tvKind).text = st.label
                row.findViewById<TextView>(R.id.tvOrderId).text = "#${o.id}"
                row.findViewById<TextView>(R.id.tvOrderTitle).text = o.title
                row.findViewById<TextView>(R.id.tvOrderCar).text =
                    "Mobil: ${o.carModel.ifBlank { "-" }} · ${o.plate.ifBlank { "-" }}"
                row.findViewById<TextView>(R.id.tvOrderAddr).text = when (st) {
                    JobState.WORKING -> "Tahap ${o.step} dari 8: ${Repo.steps[o.step - 1]}"
                    JobState.START -> "Berikutnya: ${Repo.steps[FIRST_WORK_STEP - 1]}"
                    JobState.RECEIVE ->
                        if (o.isPickup) "Sudah diserahkan driver, menunggu konfirmasi terima"
                        else "Customer mengantar mobil sendiri"
                    JobState.INCOMING -> "Driver sedang mengantar mobil ke bengkel"
                }
                val btn = row.findViewById<TextView>(R.id.btnTake)
                when (st) {
                    JobState.INCOMING -> btn.visibility = View.GONE
                    JobState.RECEIVE -> {
                        btn.text = "Terima mobil"
                        btn.setOnClickListener { confirmReceive(o) }
                    }
                    JobState.START -> {
                        btn.text = "Mulai pengerjaan"
                        btn.setOnClickListener { openJob(o) }
                    }
                    JobState.WORKING -> {
                        btn.text = "Lanjutkan pekerjaan"
                        btn.setOnClickListener { openJob(o) }
                    }
                }
                list.addView(row)
            }
        } else {
            val done = MontirStore.historyAll(s.id)
            empty.text = "Belum ada tahap yang selesai."
            empty.visibility = if (done.isEmpty()) View.VISIBLE else View.GONE
            val fmt = SimpleDateFormat("d MMM yyyy, HH.mm", Locale("id", "ID"))
            done.forEach { l ->
                val stage = Repo.steps.getOrElse(l.step - 1) { "Tahap ${l.step}" }
                list.addView(TextView(this).apply {
                    text = "#${l.orderId} · $stage\nSelesai ${fmt.format(Date(l.endedAt))} · ${MontirStore.photoCount(l.orderId, l.step)} foto proses"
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
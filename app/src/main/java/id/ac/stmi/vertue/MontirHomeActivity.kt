package id.ac.stmi.vertue

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MontirHomeActivity : MontirBaseActivity() {

    private var ready = false
    private lateinit var ivHomeAvatar: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireMontir()) return

        setContentView(R.layout.activity_montir_home)

        applyTopInset(findViewById(R.id.layoutMontirHeader))
        setupMontirNav(R.id.dnav_home)

        setupHomeAvatar()

        findViewById<View>(R.id.btnBell).setOnClickListener {
            openTab(MontirAlertsActivity::class.java)
        }

        findViewById<View>(R.id.avatarBox).setOnClickListener {
            openTab(MontirProfileActivity::class.java)
        }

        findViewById<View>(R.id.btnSeeJobs).setOnClickListener {
            openTab(MontirJobsActivity::class.java)
        }

        bindQa(
            R.id.qaHelp,
            R.drawable.ic_help,
            R.color.gold_dark,
            "Bantuan"
        ) {
            showHelp()
        }

        bindQa(
            R.id.qaHistory,
            R.drawable.ic_receipt,
            R.color.navy,
            "Riwayat Pekerjaan"
        ) {
            openTab(MontirJobsActivity::class.java, "history")
        }

        bindQa(
            R.id.qaJobs,
            R.drawable.ic_notif_build,
            R.color.navy,
            "Daftar Pekerjaan"
        ) {
            openTab(MontirJobsActivity::class.java, "jobs")
        }

        bindQa(
            R.id.qaAlerts,
            R.drawable.ic_bell,
            R.color.gold_dark,
            "Notifikasi"
        ) {
            openTab(MontirAlertsActivity::class.java)
        }

        ready = true
    }

    override fun onResume() {
        super.onResume()

        if (ready) {
            render()
        }
    }

    override fun onRemoteDataChanged() {
        if (ready) {
            render()
        }
    }

    private fun setupHomeAvatar() {
        val avatarBox = findViewById<FrameLayout>(R.id.avatarBox)

        ivHomeAvatar = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dp(48),
                dp(48),
                Gravity.CENTER
            )

            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundResource(R.drawable.bg_avatar_navy)
            clipToOutline = true
            visibility = View.GONE
        }

        avatarBox.addView(ivHomeAvatar)
    }

    private fun bindHomeAvatar(s: Staff) {
        val tvAvatar = findViewById<TextView>(R.id.tvAvatar)

        val photoFile = File(
            filesDir,
            "profile_staff_${s.id}.jpg"
        )

        val bitmap = PhotoUtil.loadAvatar(photoFile)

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

    private fun bindQa(
        id: Int,
        icon: Int,
        tint: Int,
        label: String,
        onClick: () -> Unit
    ) {
        val v = findViewById<View>(id)

        val box = v.findViewById<View>(R.id.qaIconBox)
        box.setBackgroundResource(R.drawable.bg_square_white)
        box.backgroundTintList =
            ColorStateList.valueOf(getColor(R.color.gold_soft))

        v.findViewById<ImageView>(R.id.qaIcon).apply {
            setImageResource(icon)
            setColorFilter(getColor(tint))
        }

        v.findViewById<TextView>(R.id.qaLabel).text = label

        v.setOnClickListener {
            onClick()
        }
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

        findViewById<TextView>(R.id.tvGreeting).text =
            "Selamat $part, ${s.name.substringBefore(' ')}"

        findViewById<TextView>(R.id.tvDate).text =
            SimpleDateFormat(
                "EEEE, d MMMM yyyy",
                Locale("id", "ID")
            ).format(Date())

        bindHomeAvatar(s)

        val jobs = MontirStore.jobs(s.id) // AUDIT BUG-17

        findViewById<TextView>(R.id.statWait).text =
            jobs.count {
                it.second == JobState.RECEIVE ||
                        it.second == JobState.START
            }.toString().padStart(2, '0')

        findViewById<TextView>(R.id.statWork).text =
            jobs.count {
                it.second == JobState.WORKING
            }.toString().padStart(2, '0')

        // Menghitung order selesai berdasarkan ID order unik.
        // Satu order tetap dihitung satu kali meskipun memiliki
        // beberapa catatan tahap pekerjaan.
        findViewById<TextView>(R.id.statDone).text =
            MontirStore.doneCount(s.id).toString().padStart(2, '0')

        findViewById<View>(R.id.dotBell).visibility =
            if (MontirFeed.unreadCount(this, s.id) > 0) {
                View.VISIBLE
            } else {
                View.GONE
            }

        bindActive(jobs)
        bindTimeline(s)
    }

    private fun bindActive(jobs: List<Pair<Order, JobState>>) {
        val first = jobs.firstOrNull {
            it.second == JobState.WORKING
        } ?: jobs.firstOrNull {
            it.second == JobState.START ||
                    it.second == JobState.RECEIVE
        }

        val card = findViewById<View>(R.id.cardActive)
        val empty = findViewById<View>(R.id.cardEmpty)

        if (first == null) {
            card.visibility = View.GONE
            empty.visibility = View.VISIBLE
            return
        }

        card.visibility = View.VISIBLE
        empty.visibility = View.GONE

        val (o, st) = first

        findViewById<TextView>(R.id.tvActiveSub).text =
            "#${o.id} · ${o.title}"

        findViewById<TextView>(R.id.tvActiveBadge).text =
            if (st == JobState.WORKING) "BERJALAN" else "MENUNGGU"

        findViewById<TextView>(R.id.tvStageName).text =
            when (st) {
                JobState.WORKING ->
                    "Tahap ${o.step}: ${Repo.steps[o.step - 1]}"

                JobState.START ->
                    "Berikutnya: ${Repo.steps[FIRST_WORK_STEP - 1]}"

                else ->
                    "Mobil siap diterima di bengkel"
            }

        val photos =
            if (st == JobState.WORKING) {
                " · Foto proses: ${MontirStore.photoCount(o.id, o.step)}"
            } else {
                ""
            }

        findViewById<TextView>(R.id.tvStageInfo).text =
            "Mobil: ${o.carModel.ifBlank { "-" }} · " +
                    "${o.plate.ifBlank { "-" }}$photos"

        findViewById<ProgressBar>(R.id.progressStage).progress =
            o.progress

        findViewById<TextView>(R.id.tvProgressLabel).text =
            "${o.progress}% selesai"

        findViewById<TextView>(R.id.btnContinue).text =
            when (st) {
                JobState.WORKING -> "Lanjutkan Pekerjaan"
                JobState.START -> "Mulai Pengerjaan"
                else -> "Terima Mobil"
            }

        findViewById<View>(R.id.btnContinue).setOnClickListener {
            openJob(o)
        }
    }

    private fun bindTimeline(s: Staff) {
        val list = findViewById<LinearLayout>(R.id.listTimeline)
        list.removeAllViews()

        val items = MontirFeed.today(s.id)

        findViewById<View>(R.id.tvNoTimeline).visibility =
            if (items.isEmpty()) {
                View.VISIBLE
            } else {
                View.GONE
            }

        items.forEachIndexed { idx, f ->
            val row = layoutInflater.inflate(
                R.layout.item_driver_timeline,
                list,
                false
            )

            bindFeedRow(row, f, idx == items.lastIndex)
            list.addView(row)
        }
    }
}
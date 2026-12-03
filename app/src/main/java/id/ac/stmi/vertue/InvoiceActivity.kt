package id.ac.stmi.vertue

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.core.view.WindowCompat

class InvoiceActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_invoice)
        setupHeader("Tagihan")

        val header = findViewById<View>(R.id.headerInvoice)
        applyTopInset(header)
        // Header putih -> ikon status bar gelap
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true

        findViewById<View>(R.id.btnContact).setOnClickListener { showHelp() }
    }

    override fun onResume() {
        super.onResume()
        bind()
    }

    private fun chipFor(v: TextView, s: PaymentStatus) {
        val (t, bg, col) = when (s) {
            PaymentStatus.CONFIRMED -> Triple("Lunas", R.drawable.bg_pill_green, R.color.green)
            PaymentStatus.VERIFYING -> Triple("Diverifikasi", R.drawable.bg_pill_gold, R.color.ink)
            PaymentStatus.REJECTED  -> Triple("Ditolak", R.drawable.bg_pill_red, R.color.red)
            PaymentStatus.UNPAID    -> Triple("Belum", R.drawable.bg_pill_red, R.color.red)
        }
        v.text = t
        v.setBackgroundResource(bg)
        v.setTextColor(getColor(col))
    }

    /** Tombol rating: hanya tampil setelah pesanan berstatus "Selesai" (mobil sudah diterima). */
    private fun bindRating(o: Order) {
        val btn = findViewById<Button>(R.id.btnRating)
        btn.visibility = if (o.status == OrderStatus.COMPLETED) View.VISIBLE else View.GONE

        // AUDIT BUG-12: status rating dibaca dari Order (RatingPrefs hanya untuk data lama)
        val sudahRating = o.rating > 0 ||
                getSharedPreferences("RatingPrefs", MODE_PRIVATE).contains("rating_${o.id}")
        btn.text = if (sudahRating) "Lihat Rating & Ulasan" else "Beri Rating & Ulasan"
        btn.setOnClickListener { go(ActivityDetailSelesai::class.java, o.id) }
    }

    private fun bind() {
        val o = Repo.find(intent.getStringExtra("id")) ?: run { finish(); return }

        // BUG-12: tampilkan nomor invoice resmi (INV-DP-xxxx / INV-LN-xxxx), bukan ID pesanan
        findViewById<TextView>(R.id.tvInvId).text = o.currentInvoiceNo
        findViewById<TextView>(R.id.tvInvChip).text = o.title

        val infoText = when (o.status) {
            OrderStatus.WAITING_PRICE ->
                "•  Harga masih estimasi. Pembayaran DP dibuka setelah admin Vertue menetapkan harga pasti."
            OrderStatus.WAITING_DP, OrderStatus.DP_REJECTED ->
                "•  Bayar DP 50% sebelum ${o.dpDeadline} agar pesanan langsung diproses."
            OrderStatus.COMPLETED, OrderStatus.DELIVERING ->
                "•  Pembayaran pesanan ini sudah selesai. Terima kasih!"
            else ->
                "•  Pelunasan dibuka setelah pengerjaan selesai dan mobil siap."
        }
        findViewById<TextView>(R.id.tvInfo1).text =
            if (o.isEstimate) infoText + "\n•  Nominal di bawah masih estimasi awal (${o.estimateRange}). Harga final dikonfirmasi workshop setelah inspeksi."
            else infoText

        // BUG-11: selama harga final belum dikonfirmasi, beri label estimasi pada semua nominal
        val est = if (o.isEstimate) " (Estimasi Awal)" else ""

        findViewById<TextView>(R.id.tvDue).text = if (o.estimate == "menyusul") "-" else o.estimate
        findViewById<TextView>(R.id.tvItem).text = "${o.title} x1"
        findViewById<TextView>(R.id.tvItemPrice).text = o.total.rp() + est
        findViewById<TextView>(R.id.tvTotal).text = o.total.rp() + est
        findViewById<TextView>(R.id.tvDpSub).text = "${o.created} · ${o.dp.rp()}$est"
        chipFor(findViewById(R.id.chipDp), o.dpStatus)

        findViewById<TextView>(R.id.tvPaySub).text = "Saat pengerjaan selesai · ${(o.total - o.dp).rp()}$est"
        chipFor(findViewById(R.id.chipPay), o.finalStatus)

        findViewById<TextView>(R.id.tvRemain).text = o.remaining.rp() + est
        findViewById<TextView>(R.id.tvSpelled).text =
            "Terbilang (total${if (o.isEstimate) ", estimasi awal" else ""}): ${terbilangRupiah(o.total)}."

        val pay = findViewById<Button>(R.id.btnPay)
        val (label, enabled) = when (o.status) {
            OrderStatus.CANCELLED       -> "Pesanan dibatalkan" to false
            OrderStatus.WAITING_PRICE   -> "Menunggu konfirmasi harga" to false
            OrderStatus.VERIFYING_DP    -> "Menunggu verifikasi DP" to false
            OrderStatus.WAITING_DP      -> "Bayar DP" to true
            OrderStatus.DP_REJECTED     -> "Bayar ulang DP" to true
            OrderStatus.IN_PROGRESS     -> "Pelunasan dibuka setelah selesai" to false
            OrderStatus.READY, OrderStatus.FINAL_REJECTED -> "Bayar pelunasan" to true
            OrderStatus.VERIFYING_FINAL -> "Menunggu verifikasi pelunasan" to false
            else                        -> "Sudah lunas" to false
        }
        pay.text = label
        pay.isEnabled = enabled
        pay.setOnClickListener { go(PaymentActivity::class.java, o.id) }

        bindRating(o)

        findViewById<Button>(R.id.btnDownload).setOnClickListener {
            val est = if (o.isEstimate) " (Estimasi Awal)" else ""
            val text = "INVOICE ${o.currentInvoiceNo} — Vertue Interior Mobil\nPesanan #${o.id}\n${o.title} x1\nTotal: ${o.total.rp()}$est\n" +
                    "DP 50%: ${if (o.dpPaid) "Lunas" else "Belum"}\nSisa tagihan: ${o.remaining.rp()}$est"
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                    "Bagikan tagihan"
                )
            )
        }
    }
}
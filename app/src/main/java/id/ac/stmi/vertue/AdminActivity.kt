package id.ac.stmi.vertue

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class AdminActivity : AppCompatActivity() {
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Repo.load(applicationContext)

        // BUG-17: hanya akun ber-role admin yang boleh membuka panel ini
        if (!Session.isLoggedIn(this) || !Session.isAdmin(this)) {
            Toast.makeText(this, "Akses ditolak: hanya untuk admin workshop", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        title = "Panel Workshop (Demo)"
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        setContentView(ScrollView(this).apply { addView(box) })
    }

    override fun onPause() {
        super.onPause()
        Repo.save(applicationContext)
    }

    override fun onResume() {
        super.onResume()
        if (::box.isInitialized) render()
    }

    private fun actionButton(label: String, navy: Boolean, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        setBackgroundResource(if (navy) R.drawable.bg_navy_card else R.drawable.bg_gold_strip)
        setTextColor(getColor(if (navy) R.color.gold else R.color.ink))
        setOnClickListener { onClick() }
    }

    /** BUG-18: admin wajib mengisi alasan sebelum bukti transfer ditolak. */
    private fun askRejectReason(o: Order, isFinal: Boolean) {
        val input = EditText(this).apply {
            hint = "Contoh: nominal tidak sesuai / gambar buram"
            setSingleLine(false)
            minLines = 2
            maxLines = 4
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Alasan penolakan bukti")
            .setMessage("Pelanggan akan melihat alasan ini saat mengunggah ulang bukti.")
            .setView(input)
            .setPositiveButton("Tolak Bukti", null)
            .setNegativeButton("Batal", null)
            .create()
        dialog.setOnShowListener {
            // Tombol di-override supaya dialog tidak tertutup saat alasan masih kosong
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val reason = input.text.toString().trim()
                if (reason.length < 5) {
                    input.error = "Alasan wajib diisi (minimal 5 karakter)"
                    return@setOnClickListener
                }
                Repo.confirmPayment(o, isFinal, false, reason) // tersimpan langsung
                dialog.dismiss()
                render()
            }
        }
        dialog.show()
    }

    private fun render() {
        box.removeAllViews()

        val header = TextView(this).apply {
            text = "Daftar Pesanan Aktif"
            textSize = 18f
            setTextColor(getColor(R.color.ink))
            setPadding(0, 0, 0, 16)
        }
        box.addView(header)

        if (Repo.orders.isEmpty()) {
            box.addView(TextView(this).apply { text = "Belum ada pesanan" })
            return
        }

        Repo.orders.forEach { o ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding(32, 32, 32, 32)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = 24
                layoutParams = lp
            }

            val info = TextView(this).apply {
                text = "#${o.id} · ${o.title}\n" +
                        "Mobil: ${o.carModel.ifBlank { "-" }} (${o.plate.ifBlank { "-" }})\n" +
                        "Status: ${o.status.label}\n" +
                        "Tahap: ${o.step} / 8"
                textSize = 14f
                setTextColor(getColor(R.color.ink))
            }
            card.addView(info)

            var hasAction = false

            if (o.status == OrderStatus.IN_PROGRESS || o.status == OrderStatus.READY) {
                hasAction = true
                val btn = Button(this).apply {
                    text = if (o.step < 8) "Majukan Tahap → ${Repo.steps[o.step]}" else "Selesai Pengerjaan"
                    setBackgroundResource(R.drawable.bg_navy_card)
                    setTextColor(getColor(R.color.gold))
                    isEnabled = o.step < 8
                    setOnClickListener {
                        if (o.step < 8) {
                            Repo.advance(o) // tersimpan langsung, tidak menunggu onPause (BUG-18)
                            render()
                        }
                    }
                }
                card.addView(btn)
            } else if (o.status == OrderStatus.DELIVERING) {
                hasAction = true
                card.addView(actionButton("Konfirmasi Mobil Sudah Diantar", false) {
                    Repo.markDelivered(o) // tersimpan langsung (BUG-18)
                    render()
                })
            } else if (o.status == OrderStatus.VERIFYING_DP || o.status == OrderStatus.VERIFYING_FINAL) {
                hasAction = true
                val isFinal = o.status == OrderStatus.VERIFYING_FINAL
                card.addView(actionButton(if (isFinal) "Terima Bukti Pelunasan" else "Terima Bukti DP", true) {
                    Repo.confirmPayment(o, isFinal, true)
                    render()
                })
                card.addView(actionButton("Tolak Bukti", false) {
                    askRejectReason(o, isFinal)
                })
            }

            // Harga estimasi katalog: admin bisa mengonfirmasi harga final kapan saja sebelum pesanan selesai
            if (o.isEstimate && o.status != OrderStatus.CANCELLED && o.status != OrderStatus.COMPLETED) {
                hasAction = true
                card.addView(actionButton("Konfirmasi Harga Final", true) {
                    Repo.confirmPrice(o) // tersimpan langsung
                    render()
                })
            }

            if (!hasAction) {
                val infoStatus = TextView(this).apply {
                    text = "Tidak ada aksi untuk status ini."
                    textSize = 12f
                    setTextColor(getColor(R.color.muted))
                    setPadding(0, 16, 0, 0)
                }
                card.addView(infoStatus)
            }

            box.addView(card)
        }
    }
}
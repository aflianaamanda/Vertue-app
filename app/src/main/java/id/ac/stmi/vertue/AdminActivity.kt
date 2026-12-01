package id.ac.stmi.vertue

import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class AdminActivity : BaseActivity() {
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

    override fun onRemoteDataChanged() {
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
                // AUDIT BUG-20: Admin hanya boleh memajukan tahap ADMINISTRATIF (hasil akhirnya tahap 1-2).
                // Tahap pengerjaan (3-7) wajib lewat MontirStore.advance() supaya StageLog teknisi,
                // durasi tahap, dan syarat minimal 1 foto proses tidak terlewati.
                val adminCanAdvance = o.step + 1 < FIRST_WORK_STEP
                if (adminCanAdvance) {
                    val btn = Button(this).apply {
                        text = "Majukan Tahap → ${Repo.steps[o.step]}"
                        setBackgroundResource(R.drawable.bg_navy_card)
                        setTextColor(getColor(R.color.gold))
                        setOnClickListener {
                            if (o.step + 1 < FIRST_WORK_STEP) {
                                Repo.advance(o) // tersimpan langsung, tidak menunggu onPause (BUG-18)
                                render()
                            }
                        }
                    }
                    card.addView(btn)
                } else {
                    card.addView(TextView(this).apply {
                        text = if (o.step >= 8)
                            "Pengerjaan selesai. Menunggu pelunasan pelanggan."
                        else
                            "Tahap pengerjaan (3-7) hanya dapat dimajukan oleh Montir " +
                                    "(wajib foto proses & tercatat di log teknisi)."
                        textSize = 12f
                        setTextColor(getColor(R.color.muted))
                        setPadding(0, 16, 0, 0)
                    })
                }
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

        renderStaffReset()
    }

    /**
     * AUDIT BUG-02: pemulihan sandi petugas lewat Admin Workshop (bukan reset mandiri tanpa OTP).
     * Panel ini hanya terbuka bagi akun admin (lihat pengecekan di onCreate).
     */
    private fun renderStaffReset() {
        box.addView(TextView(this).apply {
            text = "Reset Sandi Petugas"
            textSize = 18f
            setTextColor(getColor(R.color.ink))
            setPadding(0, 24, 0, 8)
        })
        box.addView(TextView(this).apply {
            text = "Verifikasi identitas petugas terlebih dahulu sebelum mengatur ulang sandinya."
            textSize = 12f
            setTextColor(getColor(R.color.muted))
            setPadding(0, 0, 0, 16)
        })
        StaffStore.all(this).forEach { s ->
            box.addView(actionButton("Reset sandi ${s.id} · ${s.name}", true) { askNewStaffPassword(s) })
        }
    }

    private fun askNewStaffPassword(s: Staff) {
        val input = EditText(this).apply {
            hint = "Sandi baru (minimal 6 karakter)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Reset sandi ${s.id}")
            .setMessage("Sandi baru diberikan ke ${s.name} setelah identitasnya terverifikasi. Penguncian login akun ini juga dibuka.")
            .setView(input)
            .setPositiveButton("Simpan", null)
            .setNegativeButton("Batal", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pw = input.text.toString()
                if (pw.length < 6) {
                    input.error = "Minimal 6 karakter"
                    return@setOnClickListener
                }
                if (StaffStore.adminResetPassword(this, s.id, pw)) {
                    Toast.makeText(this, "Sandi ${s.id} diperbarui", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                } else {
                    input.error = "Gagal menyimpan sandi"
                }
            }
        }
        dialog.show()
    }
}
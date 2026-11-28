package id.ac.stmi.vertue

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog

private const val MAX_PROOF_BYTES = 2L * 1024 * 1024

class PaymentActivity : BaseActivity() {
    private var proof: Uri? = null
    private lateinit var order: Order

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        } catch (e: Exception) {
        }
        val realMime = bounds.outMimeType ?: ""
        val validImage = bounds.outWidth > 0 && bounds.outHeight > 0 && (realMime == "image/jpeg" || realMime == "image/png")
        when {
            !validImage -> toast("Format harus JPG atau PNG dan berkas harus gambar yang valid")
            measureSize(uri) > MAX_PROOF_BYTES -> toast("Ukuran foto maksimal 2 MB")
            else -> {
                proof = uri
                findViewById<ImageView>(R.id.ivPreview).apply { setImageURI(uri); visibility = View.VISIBLE }
                findViewById<View>(R.id.tvUploadHint).visibility = View.GONE
                findViewById<View>(R.id.ivUploadIcon).visibility = View.GONE
            }
        }
    }

    private fun measureSize(uri: Uri): Long {
        var total = 0L
        val buffer = ByteArray(8192)
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                while (total <= MAX_PROOF_BYTES) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    total += n
                }
            }
        } catch (e: Exception) {
        }
        return total
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val o = Repo.find(intent.getStringExtra("id"))
        if (o == null) { finish(); return }
        order = o

        if (!o.canPay) {
            toast("Pembayaran sedang diverifikasi atau tidak diperlukan")
            finish()
            return
        }

        setContentView(R.layout.activity_payment)

        val settle = o.dpPaid
        setupHeader(if (settle) "Pelunasan" else "Pembayaran DP")
        findViewById<TextView>(R.id.tvAmountLbl).text = if (settle) "SISA PELUNASAN" else "TOTAL DP (50%)"
        findViewById<TextView>(R.id.tvAmount).text = o.payAmount.rp()

        val priceNote = if (o.priceConfirmed) "Harga final telah dikonfirmasi Vertue." else "Harga bersifat estimasi. Menunggu konfirmasi harga final dari Vertue."
        val subText = "Pesanan #${o.id} · ${o.title}" + if (!settle) "\nBayar sebelum ${o.dpDeadline}\n$priceNote" else ""
        findViewById<TextView>(R.id.tvAmountSub).text = subText

        val tvAcc = findViewById<TextView>(R.id.tvAccount)
        tvAcc.text = "$ACCOUNT_NO\na.n. $ACCOUNT_HOLDER"

        findViewById<Button>(R.id.btnCopy).setOnClickListener {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("rek", ACCOUNT_NO.replace(" ", "")))
            toast("Nomor rekening disalin")
        }

        tvAcc.setOnClickListener {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("rek", ACCOUNT_NO.replace(" ", "")))
            toast("Nomor rekening disalin")
        }

        val btn = findViewById<Button>(R.id.btnSend)
        findViewById<View>(R.id.boxUpload).setOnClickListener { picker.launch("image/*") }

        btn.setOnClickListener {
            if (proof == null) {
                toast("Upload bukti transfer terlebih dahulu")
                return@setOnClickListener
            }
            if (!order.dpPaid && !order.priceConfirmed) {
                toast("Pembayaran belum dapat diproses. Menunggu konfirmasi harga final dari Vertue")
                return@setOnClickListener
            }
            submitProof()
        }
    }

    private fun submitProof() {
        Repo.submitProof(order, order.dpPaid, proof?.toString() ?: "")
        showSuccessDialog()
    }

    private fun showSuccessDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_success, null)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val title = dialogView.findViewById<TextView>(R.id.tvSuccessTitle)
        val desc = dialogView.findViewById<TextView>(R.id.tvSuccessDesc)

        if (order.dpPaid) {
            title.text = "Bukti Pelunasan Terkirim"
            desc.text = "Bukti pelunasan Anda sedang diverifikasi oleh petugas Vertue. Status pesanan akan diperbarui setelah verifikasi selesai."
        } else {
            title.text = "Bukti DP Terkirim"
            desc.text = "Bukti DP Anda sedang diverifikasi oleh petugas Vertue. Pesanan mulai diproses setelah DP terkonfirmasi."
        }

        dialogView.findViewById<Button>(R.id.btnSuccessOk).setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, OrdersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            finish()
        }

        dialog.show()
    }
}
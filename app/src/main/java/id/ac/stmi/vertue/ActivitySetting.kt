package id.ac.stmi.vertue

import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Patterns
import android.view.View
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.WindowCompat
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textfield.TextInputEditText
import java.io.File

class ActivitySetting : BaseActivity() {

    private lateinit var etName: TextInputEditText
    private lateinit var etEmail: TextInputEditText
    private lateinit var etPhone: TextInputEditText
    private lateinit var etAddress: TextInputEditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setting)
        setupHeader("Pengaturan Akun")

        val header = findViewById<View>(R.id.headerRoot)
        applyEdgeInsets(
            findViewById(R.id.settingRoot),
            header,
            findViewById(R.id.settingScroll)
        )
        // Header terang -> ikon status bar gelap
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true

        etName = findViewById(R.id.etName)
        etEmail = findViewById(R.id.etEmail)
        etPhone = findViewById(R.id.etPhone)
        etAddress = findViewById(R.id.etAddress)

        bindSummary()

        // Isi form hanya saat pertama dibuka (bukan saat layar diputar) agar ketikan tidak hilang
        if (savedInstanceState == null) {
            etName.setText(Session.name(this))
            etEmail.setText(Session.email(this))
            etPhone.setText(Session.phone(this))
            etAddress.setText(Session.address(this))
        }

        etPhone.imeOptions = EditorInfo.IME_ACTION_NEXT
        listOf(etName, etEmail, etPhone, etAddress).forEach { f ->
            f.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { layoutOf(f)?.error = null }
            })
        }
        findViewById<View>(R.id.btnSave).setOnClickListener { save() }
    }

    /** Kartu ringkas di atas form: foto/inisial, nama, dan email. */
    private fun bindSummary() {
        val name = Session.name(this).ifBlank { "Pengguna" }
        findViewById<TextView>(R.id.tvSetName).text = name
        findViewById<TextView>(R.id.tvSetEmail).text = Session.email(this).ifBlank { "-" }

        val tvAvatar = findViewById<TextView>(R.id.tvSetAvatar)
        val ivAvatar = findViewById<ImageView>(R.id.ivSetAvatar)
        tvAvatar.text = name.take(1).uppercase()

        val file = File(filesDir, "profile_${Session.uid(this)}.jpg")
        val bmp = if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        if (bmp != null) {
            ivAvatar.setImageBitmap(bmp)
            ivAvatar.visibility = View.VISIBLE
            tvAvatar.visibility = View.GONE
        } else {
            ivAvatar.visibility = View.GONE
            tvAvatar.visibility = View.VISIBLE
        }
    }

    private fun save() {
        val name = etName.text.toString().trim()
        val email = etEmail.text.toString().trim()
        val phone = etPhone.text.toString().replace(" ", "").replace("-", "")
        val address = etAddress.text.toString().trim()

        when {
            !isValidName(name) -> fail(etName, NAME_RULE_MSG) // BUG-04: aturan sama dengan Registrasi & Buat Pesanan
            !Patterns.EMAIL_ADDRESS.matcher(email).matches() -> fail(etEmail, "Format email tidak valid, contoh: user@gmail.com")
            !isValidPhone(phone) -> fail(etPhone, "Nomor HP tidak valid, contoh: 081234567890")
            address.isEmpty() -> fail(etAddress, "Alamat wajib diisi")
            else -> {
                // Disimpan ke Session; Beranda, Profil, dan form Pesanan membaca ulang
                // data ini saat tampil, jadi perubahan langsung terlihat di seluruh aplikasi.
                if (!Session.saveProfile(this, name, email, phone, address)) {
                    fail(etEmail, "Email sudah dipakai akun lain")
                } else {
                    toast("Perubahan disimpan")
                    setResult(RESULT_OK)
                    finish()
                }
            }
        }
    }

    private fun layoutOf(field: TextInputEditText): TextInputLayout? =
        generateSequence(field.parent) { it.parent }.filterIsInstance<TextInputLayout>().firstOrNull()

    private fun fail(field: TextInputEditText, msg: String) {
        layoutOf(field)?.error = msg
        field.requestFocus()
    }
}
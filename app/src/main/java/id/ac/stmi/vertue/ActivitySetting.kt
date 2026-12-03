package id.ac.stmi.vertue

import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Patterns
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.File

class ActivitySetting : BaseActivity() {

    private lateinit var etName: TextInputEditText
    private lateinit var etEmail: TextInputEditText
    private lateinit var etPhone: TextInputEditText
    private lateinit var etAddress: TextInputEditText
    private lateinit var etOldPass: TextInputEditText
    private lateinit var etNewPass: TextInputEditText
    private lateinit var etConfirmPass: TextInputEditText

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
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true

        etName = findViewById(R.id.etName)
        etEmail = findViewById(R.id.etEmail)
        etPhone = findViewById(R.id.etPhone)
        etAddress = findViewById(R.id.etAddress)
        etOldPass = findViewById(R.id.etOldPass)
        etNewPass = findViewById(R.id.etNewPass)
        etConfirmPass = findViewById(R.id.etConfirmPass)

        bindSummary()

        if (savedInstanceState == null) {
            etName.setText(Session.name(this))
            etEmail.setText(Session.email(this))
            etPhone.setText(Session.phone(this))
            etAddress.setText(Session.address(this))
        }

        etPhone.imeOptions = EditorInfo.IME_ACTION_NEXT
        listOf(etName, etEmail, etPhone, etAddress, etOldPass, etNewPass, etConfirmPass).forEach { f ->
            f.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { layoutOf(f)?.error = null }
            })
        }
        findViewById<View>(R.id.btnSave).setOnClickListener { save() }
        findViewById<View>(R.id.btnChangePass).setOnClickListener { changePassword() }

        if (savedInstanceState == null && intent.getBooleanExtra("focusPassword", false)) {
            val scroll = findViewById<ScrollView>(R.id.settingScroll)
            val card = findViewById<View>(R.id.cardPassword)
            scroll.post { scroll.smoothScrollTo(0, card.top) }
        }
    }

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
            !isValidName(name) -> fail(etName, NAME_RULE_MSG)
            !Patterns.EMAIL_ADDRESS.matcher(email).matches() -> fail(etEmail, "Format email tidak valid, contoh: user@gmail.com")
            // AUDIT BUG-14: nomor HP opsional (akun baru dari registrasi belum punya nomor); divalidasi hanya bila diisi
            phone.isNotEmpty() && !isValidPhone(phone) ->
                fail(etPhone, "Nomor HP tidak valid, contoh: 081234567890 (boleh dikosongkan)")
            // AUDIT BUG-17: alamat opsional di profil
            address.length > 200 || address.contains('<') || address.contains('>') ->
                fail(etAddress, "Alamat maksimal 200 karakter dan tidak boleh memuat < atau >")
            else -> {
                // AUDIT BUG-18: ganti email wajib kata sandi + verifikasi lewat email baru
                if (Session.normalizedEmail(email) != Session.email(this)) {
                    // AUDIT BUG-14: profil baru disimpan SETELAH konfirmasi kata sandi berhasil
                    askPasswordThenChangeEmail(email, name, phone, address)
                } else {
                    Session.saveProfile(this, name, phone, address)
                    toast("Perubahan disimpan")
                    setResult(RESULT_OK)
                    finish()
                }
            }
        }
    }

    private fun askPasswordThenChangeEmail(newEmail: String, name: String, phone: String, address: String) {
        val input = EditText(this).apply {
            hint = "Kata sandi saat ini"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            val pad = dp(16)
            setPadding(pad, pad, pad, pad)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Konfirmasi kata sandi")
            .setMessage("Untuk mengganti email, masukkan kata sandi Anda saat ini. Tautan verifikasi akan dikirim ke email baru.")
            .setView(input)
            .setPositiveButton("Lanjutkan", null)
            .setNegativeButton("Batal") { _, _ ->
                // AUDIT BUG-14: dibatalkan -> tidak ada data profil yang ditimpa
                toast("Perubahan dibatalkan, data profil tidak diubah")
            }
            .create()
        dialog.setOnShowListener {
            val ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ok.setOnClickListener {
                val pw = input.text.toString()
                if (pw.isEmpty()) {
                    input.error = "Masukkan kata sandi"
                    return@setOnClickListener
                }
                ok.isEnabled = false
                Session.changeEmail(pw, newEmail) { err ->
                    // AUDIT BUG-14: simpan profil hanya bila konfirmasi sandi + permintaan ganti email berhasil
                    if (err == null) Session.saveProfile(applicationContext, name, phone, address)
                    if (isFinishing || isDestroyed) return@changeEmail
                    ok.isEnabled = true
                    if (err != null) {
                        input.error = err
                    } else {
                        dialog.dismiss()
                        Toast.makeText(
                            this,
                            "Data disimpan. Tautan verifikasi dikirim ke $newEmail; email akun berganti setelah tautan itu diklik, lalu masuk ulang dengan email baru.",
                            Toast.LENGTH_LONG
                        ).show()
                        setResult(RESULT_OK)
                        finish()
                    }
                }
            }
        }
        dialog.show()
    }

    /** AUDIT BUG-19: ubah kata sandi lewat Firebase (sandi lama dicek ulang oleh Firebase). */
    private fun changePassword() {
        val old = etOldPass.text.toString()
        val new = etNewPass.text.toString()
        val confirm = etConfirmPass.text.toString()

        when {
            old.isEmpty() -> fail(etOldPass, "Masukkan kata sandi saat ini")
            new.isBlank() -> fail(etNewPass, "Kata sandi baru tidak boleh hanya berisi spasi") // AUDIT BUG-03
            new.length < MIN_PASSWORD -> fail(etNewPass, "Kata sandi baru minimal $MIN_PASSWORD karakter")
            new != confirm -> fail(etConfirmPass, "Konfirmasi kata sandi tidak sama")
            else -> {
                val btn = findViewById<View>(R.id.btnChangePass)
                btn.isEnabled = false
                Session.changePassword(old, new) { err ->
                    if (isFinishing || isDestroyed) return@changePassword
                    btn.isEnabled = true
                    when {
                        err == null -> {
                            etOldPass.setText("")
                            etNewPass.setText("")
                            etConfirmPass.setText("")
                            toast("Kata sandi berhasil diubah")
                        }
                        err == Session.ERR_WRONG_PASSWORD -> fail(etOldPass, err)
                        err.startsWith("Kata sandi baru") || err.startsWith("Kata sandi terlalu") -> fail(etNewPass, err)
                        else -> toast(err)
                    }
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
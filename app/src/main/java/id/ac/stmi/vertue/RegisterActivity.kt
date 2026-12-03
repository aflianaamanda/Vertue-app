package id.ac.stmi.vertue

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.util.Patterns
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Toast
import androidx.core.view.WindowCompat

class RegisterActivity : BaseActivity() {

    private var isPasswordVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        setContentView(R.layout.activity_register)

        val etFullName = findViewById<EditText>(R.id.etFullName)
        val etEmail = findViewById<EditText>(R.id.etEmail)
        val etPassword = findViewById<EditText>(R.id.etPassword)
        val btnTogglePassword = findViewById<ImageButton>(R.id.btnTogglePassword)
        val cbAgreeTerms = findViewById<CheckBox>(R.id.cbAgreeTerms)
        val btnBack = findViewById<View>(R.id.btnBack)
        val btnRegister = findViewById<View>(R.id.btnRegister)
        val tvSignIn = findViewById<View>(R.id.tvSignIn)
        val tvForgot = findViewById<View>(R.id.tvForgot)

        btnBack.setOnClickListener { finish() }

        tvSignIn.setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }

        // Reset sandi sungguhan lewat email Firebase
        tvForgot.setOnClickListener {
            val email = etEmail.text.toString().trim()
            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                toast("Isi email Anda di kolom email dulu, lalu ketuk Lupa kata sandi")
                etEmail.requestFocus()
            } else {
                Session.sendReset(email) { err ->
                    if (isFinishing || isDestroyed) return@sendReset
                    val msg = err ?: "Jika email terdaftar, tautan reset kata sandi sudah dikirim. Cek juga folder spam."
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        }

        // AUDIT BUG-03: login sosial belum didukung -> bagian "Atau lanjutkan dengan" disembunyikan
        listOf(R.id.lineLeft, R.id.lineRight, R.id.tvOrContinue, R.id.layoutSocialButtons)
            .forEach { findViewById<View>(it).visibility = View.GONE }

        btnTogglePassword.setOnClickListener {
            isPasswordVisible = !isPasswordVisible
            if (isPasswordVisible) {
                etPassword.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                btnTogglePassword.setImageResource(R.drawable.ic_eye_off)
            } else {
                etPassword.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                btnTogglePassword.setImageResource(R.drawable.ic_eye)
            }
            etPassword.setSelection(etPassword.text.length)
        }

        btnRegister.setOnClickListener { btn ->
            val fullName = etFullName.text.toString().trim()
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString() // tidak dipangkas (AUDIT BUG-01)

            when {
                fullName.isEmpty() -> {
                    toast("Harap masukkan nama lengkap")
                    etFullName.requestFocus()
                }
                !isValidName(fullName) -> {
                    toast(NAME_RULE_MSG)
                    etFullName.requestFocus()
                }
                email.isEmpty() -> {
                    toast("Harap masukkan email")
                    etEmail.requestFocus()
                }
                !Patterns.EMAIL_ADDRESS.matcher(email).matches() -> {
                    toast("Format email tidak valid")
                    etEmail.requestFocus()
                }
                password.isEmpty() -> {
                    toast("Harap masukkan kata sandi")
                    etPassword.requestFocus()
                }
                password.isBlank() -> { // AUDIT BUG-03: sandi hanya spasi ditolak
                    toast("Kata sandi tidak boleh hanya berisi spasi")
                    etPassword.requestFocus()
                }
                password.length < MIN_PASSWORD -> {
                    toast("Kata sandi minimal $MIN_PASSWORD karakter")
                    etPassword.requestFocus()
                }
                !cbAgreeTerms.isChecked -> toast("Setujui syarat & ketentuan dulu")
                else -> {
                    btn.isEnabled = false
                    Session.register(this, fullName, email, password) { err, verificationSent ->
                        if (isFinishing || isDestroyed) return@register
                        btn.isEnabled = true
                        if (err != null) {
                            toast(err)
                        } else {
                            // AUDIT BUG-02: pesan sesuai hasil pengiriman email verifikasi yang sebenarnya
                            val msg = if (verificationSent)
                                "Pendaftaran berhasil! Kami mengirim email verifikasi ke $email."
                            else
                                "Pendaftaran berhasil, tetapi email verifikasi belum terkirim. Periksa koneksi internet Anda."
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                            startActivity(
                                Intent(this, MainActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            )
                            finish()
                        }
                    }
                }
            }
        }
    }
}
package id.ac.stmi.vertue

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.util.Patterns
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Toast
import androidx.core.view.WindowCompat

/** Login pelanggan (email + kata sandi, Firebase Auth). Login petugas ada di StaffLoginActivity. */
class LoginActivity : BaseActivity() {

    private var isPasswordVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        setContentView(R.layout.activity_login)

        val etEmail = findViewById<EditText>(R.id.etEmail)
        val etPassword = findViewById<EditText>(R.id.etPassword)
        val btnToggle = findViewById<ImageButton>(R.id.btnTogglePassword)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        findViewById<View>(R.id.tvRegister).setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
            finish()
        }

        // Reset sandi sungguhan: Firebase mengirim email berisi tautan reset
        findViewById<View>(R.id.tvForgot).setOnClickListener {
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

        btnToggle.setOnClickListener {
            isPasswordVisible = !isPasswordVisible
            if (isPasswordVisible) {
                etPassword.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                btnToggle.setImageResource(R.drawable.ic_eye_off)
            } else {
                etPassword.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                btnToggle.setImageResource(R.drawable.ic_eye)
            }
            etPassword.setSelection(etPassword.text.length)
        }

        findViewById<View>(R.id.btnLogin).setOnClickListener { btn ->
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString() // tidak dipangkas (AUDIT BUG-01)

            when {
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
                password.isBlank() -> { // AUDIT BUG-03
                    toast("Kata sandi tidak boleh hanya berisi spasi")
                    etPassword.requestFocus()
                }
                else -> {
                    btn.isEnabled = false
                    Session.login(email, password) { err ->
                        if (isFinishing || isDestroyed) return@login
                        btn.isEnabled = true
                        if (err != null) {
                            toast(err)
                        } else {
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
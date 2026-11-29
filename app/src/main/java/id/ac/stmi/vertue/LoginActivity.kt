package id.ac.stmi.vertue

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.util.Patterns
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import androidx.core.view.WindowCompat

class LoginActivity : BaseActivity() {

    private var isPasswordVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Session.isLoggedIn(this)) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }

        // Make status bar transparent & edge-to-edge
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        setContentView(R.layout.activity_login)

        val etEmail = findViewById<EditText>(R.id.etEmail)
        val etPassword = findViewById<EditText>(R.id.etPassword)
        val btnTogglePassword = findViewById<ImageButton>(R.id.btnTogglePassword)
        val btnBack = findViewById<View>(R.id.btnBack)
        val btnLogin = findViewById<View>(R.id.btnLogin)
        val tvForgot = findViewById<View>(R.id.tvForgot)
        val tvRegister = findViewById<View>(R.id.tvRegister)

        // Navigation back to WelcomeActivity
        btnBack.setOnClickListener {
            finish()
        }

        tvRegister.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }

        tvForgot.setOnClickListener {
            toast("Petunjuk reset kata sandi telah dikirim ke email Anda")
        }

        // Password visibility toggle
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

        // Login Action & Validation
        btnLogin.setOnClickListener {
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()

            if (email.isEmpty()) {
                toast("Harap masukkan email Anda")
                etEmail.requestFocus()
                return@setOnClickListener
            }

            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                toast("Format email tidak valid")
                etEmail.requestFocus()
                return@setOnClickListener
            }

            if (password.isEmpty()) {
                toast("Harap masukkan kata sandi Anda")
                etPassword.requestFocus()
                return@setOnClickListener
            }

            if (password.length < 6) {
                toast("Kata sandi minimal 6 karakter")
                etPassword.requestFocus()
                return@setOnClickListener
            }

            // BUG-01: kredensial wajib cocok dengan akun yang terdaftar
            if (!Session.authenticate(this, email, password)) {
                toast("Email atau kata sandi salah, atau akun belum terdaftar")
                etPassword.requestFocus()
                return@setOnClickListener
            }

            toast("Selamat datang kembali!")
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }
}
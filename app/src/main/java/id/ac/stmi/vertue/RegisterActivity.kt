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
import androidx.core.view.WindowCompat

class RegisterActivity : BaseActivity() {

    private var isPasswordVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Make status bar transparent & edge-to-edge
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

        val btnSocialFb = findViewById<View>(R.id.btnSocialFb)
        val btnSocialGoogle = findViewById<View>(R.id.btnSocialGoogle)
        val btnSocialApple = findViewById<View>(R.id.btnSocialApple)

        // Navigation
        btnBack.setOnClickListener {
            finish()
        }

        tvSignIn.setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }

        tvForgot.setOnClickListener {
            toast("Password reset instructions sent to your email")
        }

        // Social Logins
        btnSocialFb.setOnClickListener { toast("Facebook Sign In selected") }
        btnSocialGoogle.setOnClickListener { toast("Google Sign In selected") }
        btnSocialApple.setOnClickListener { toast("Apple Sign In selected") }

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

        // Register Action & Validation
        btnRegister.setOnClickListener {
            val fullName = etFullName.text.toString().trim()
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()

            if (fullName.isEmpty()) {
                toast("Please enter your full name")
                etFullName.requestFocus()
                return@setOnClickListener
            }

            // BUG-04: aturan nama sama dengan Buat Pesanan & Pengaturan Akun
            if (!isValidName(fullName)) {
                toast(NAME_RULE_MSG)
                etFullName.requestFocus()
                return@setOnClickListener
            }

            if (email.isEmpty()) {
                toast("Please enter your email")
                etEmail.requestFocus()
                return@setOnClickListener
            }

            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                toast("Please enter a valid email address")
                etEmail.requestFocus()
                return@setOnClickListener
            }

            if (password.isEmpty()) {
                toast("Please enter a password")
                etPassword.requestFocus()
                return@setOnClickListener
            }

            if (password.length < 6) {
                toast("Password must be at least 6 characters")
                etPassword.requestFocus()
                return@setOnClickListener
            }

            if (!cbAgreeTerms.isChecked) {
                toast("Please agree to the Terms & Conditions")
                return@setOnClickListener
            }

            // BUG-02: nama + email + kata sandi disimpan sebagai akun terdaftar
            if (!Session.register(this, fullName, email, password)) {
                toast("This email is already registered. Please sign in.")
                etEmail.requestFocus()
                return@setOnClickListener
            }

            toast("Registration successful! Welcome to Vertue.")
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }
}
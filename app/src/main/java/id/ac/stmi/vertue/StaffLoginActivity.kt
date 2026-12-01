package id.ac.stmi.vertue

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat

class StaffLoginActivity : BaseActivity() {

    private var isPasswordVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        StaffSession.current(this)?.let { goHome(it); return }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        setContentView(R.layout.activity_staff_login)

        val etId = findViewById<EditText>(R.id.etStaffId)
        val etPassword = findViewById<EditText>(R.id.etPassword)
        val btnToggle = findViewById<ImageButton>(R.id.btnTogglePassword)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.tvForgot).setOnClickListener { showForgot() }

        btnToggle.setOnClickListener {
            isPasswordVisible = !isPasswordVisible
            etPassword.inputType = if (isPasswordVisible)
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            else
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            btnToggle.setImageResource(if (isPasswordVisible) R.drawable.ic_eye_off else R.drawable.ic_eye)
            etPassword.setSelection(etPassword.text.length)
        }

        findViewById<View>(R.id.btnLogin).setOnClickListener {
            val id = etId.text.toString().trim()
            val password = etPassword.text.toString()

            if (id.isEmpty()) {
                toast("Harap masukkan ID petugas")
                etId.requestFocus()
                return@setOnClickListener
            }
            if (password.isEmpty()) {
                toast("Harap masukkan kata sandi")
                etPassword.requestFocus()
                return@setOnClickListener
            }

            val staff = StaffStore.authenticate(this, id, password)
            if (staff == null) {
                toast("ID petugas atau kata sandi salah")
                etPassword.requestFocus()
                return@setOnClickListener
            }

            StaffSession.login(this, staff)
            toast("Selamat datang, ${staff.name.substringBefore(' ')}!")
            goHome(staff)
        }
    }

    /** Role dari database menentukan halaman: driver -> halaman driver, montir -> halaman montir. */
    private fun goHome(staff: Staff) {
        startActivity(
            Intent(this, StaffSession.homeFor(staff))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }

    /** Reset sandi mandiri dihapus (audit BUG-02). Pemulihan lewat Admin Workshop. */
    private fun showForgot() {
        AlertDialog.Builder(this)
            .setTitle("Lupa kata sandi?")
            .setMessage(
                "Demi keamanan, kata sandi petugas tidak bisa diubah sendiri dari aplikasi.\n\n" +
                        "Hubungi Admin Workshop. Admin akan memverifikasi identitas Anda lalu mengatur ulang kata sandi."
            )
            .setPositiveButton("Hubungi Admin Workshop") { _, _ -> showHelp() }
            .setNegativeButton("Tutup", null)
            .show()
    }
}
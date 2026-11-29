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

    private fun showForgot() {
        val v = layoutInflater.inflate(R.layout.dialog_staff_forgot, null)
        val dialog = AlertDialog.Builder(this).setView(v).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val etId = v.findViewById<EditText>(R.id.etForgotId)
        val etPhone = v.findViewById<EditText>(R.id.etForgotPhone)
        val etNew = v.findViewById<EditText>(R.id.etForgotNew)
        val etConfirm = v.findViewById<EditText>(R.id.etForgotConfirm)

        v.findViewById<View>(R.id.btnForgotCancel).setOnClickListener { dialog.dismiss() }
        v.findViewById<View>(R.id.btnForgotSave).setOnClickListener {
            val id = etId.text.toString().trim()
            val phone = etPhone.text.toString().trim()
            val pw = etNew.text.toString()
            val pw2 = etConfirm.text.toString()

            when {
                id.isEmpty() -> toast("Harap masukkan ID petugas")
                phone.isEmpty() -> toast("Harap masukkan nomor HP terdaftar")
                pw.length < 6 -> toast("Kata sandi baru minimal 6 karakter")
                pw != pw2 -> toast("Ulangi kata sandi tidak sama")
                !StaffStore.resetPassword(this, id, phone, pw) ->
                    toast("ID petugas dan nomor HP tidak cocok dengan data terdaftar")
                else -> {
                    toast("Kata sandi diubah. Silakan masuk.")
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }
}
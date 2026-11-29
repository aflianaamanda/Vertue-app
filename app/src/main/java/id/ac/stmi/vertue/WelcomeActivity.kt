package id.ac.stmi.vertue

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import androidx.core.view.WindowCompat

class WelcomeActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Pelanggan sudah login -> langsung ke Beranda
        if (Session.isLoggedIn(this)) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            finish()
            return
        }

        // Petugas sudah login -> langsung ke halaman sesuai role (driver / montir)
        StaffSession.current(this)?.let { staff ->
            startActivity(
                Intent(this, StaffSession.homeFor(staff))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            finish()
            return
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        setContentView(R.layout.activity_welcome)

        findViewById<View>(R.id.btnCustomer).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }

        // Masuk sebagai Petugas -> login pakai ID petugas
        findViewById<View>(R.id.btnStaff).setOnClickListener {
            startActivity(Intent(this, StaffLoginActivity::class.java))
        }
    }
}
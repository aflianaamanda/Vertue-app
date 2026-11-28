package id.ac.stmi.vertue

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import androidx.core.view.WindowCompat

class WelcomeActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Sudah login -> langsung ke Beranda (tanpa menampilkan Welcome)
        if (Session.isLoggedIn(this)) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            finish()
            return
        }

        // Belum login -> tampilkan Welcome (status bar transparan & edge-to-edge)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        setContentView(R.layout.activity_welcome)

        // Masuk sebagai Pelanggan -> langsung ke halaman Login
        // (di Login sudah ada tombol untuk daftar akun baru)
        findViewById<View>(R.id.btnCustomer).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }

        // Masuk sebagai Driver -> halaman driver belum dibuat, nanti diarahkan ke sini
        findViewById<View>(R.id.btnDriver).setOnClickListener {
            toast("Halaman Driver segera hadir")
        }
    }
}
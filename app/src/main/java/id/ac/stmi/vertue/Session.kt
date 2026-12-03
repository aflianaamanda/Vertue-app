package id.ac.stmi.vertue

import android.content.Context
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.UserProfileChangeRequest
import org.json.JSONObject
import java.util.Locale

/**
 * Sesi pelanggan memakai Firebase Authentication (email + kata sandi).
 * Kata sandi disimpan & diverifikasi oleh Firebase, bukan di HP.
 * Profil (nama, HP, alamat) disimpan lokal per UID dan dikirim ke customers/{uid}.
 */
object Session {
    const val ERR_WRONG_PASSWORD = "Kata sandi saat ini salah"

    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    private fun p(c: Context) = c.getSharedPreferences("vertue", Context.MODE_PRIVATE)
    private fun profiles(c: Context) = c.getSharedPreferences("vertue_profiles", Context.MODE_PRIVATE)

    // ---------------- profil lokal per UID ----------------

    private fun readProfile(c: Context): JSONObject {
        val uid = auth.currentUser?.uid ?: return JSONObject()
        return try {
            JSONObject(profiles(c).getString(uid, "{}") ?: "{}")
        } catch (e: Exception) {
            JSONObject()
        }
    }

    private fun writeProfile(c: Context, uid: String, name: String, phone: String, address: String) {
        val j = JSONObject().put("name", name).put("phone", phone).put("address", address)
        profiles(c).edit().putString(uid, j.toString()).apply()
    }

    // ---------------- status sesi ----------------

    fun normalizedEmail(email: String) = email.trim().lowercase(Locale.ROOT)

    fun isLoggedIn(c: Context): Boolean = auth.currentUser != null

    /** ID tetap per akun (UID Firebase). Dipakai untuk customerUid pesanan & nama file foto profil. */
    fun uid(c: Context): String = auth.currentUser?.uid ?: "default"

    fun email(c: Context): String = auth.currentUser?.email.orEmpty()

    fun name(c: Context): String =
        readProfile(c).optString("name", "")
            .ifBlank { auth.currentUser?.displayName.orEmpty() }
            .ifBlank { "Pengguna" }

    fun phone(c: Context): String = readProfile(c).optString("phone", "")

    fun address(c: Context): String = readProfile(c).optString("address", "")

    /** Simpan nama, HP, alamat. Email diganti lewat [changeEmail] (butuh kata sandi + verifikasi). */
    fun saveProfile(c: Context, name: String, phone: String, address: String): Boolean {
        val u = auth.currentUser ?: return false
        writeProfile(c, u.uid, name.trim(), phone, address.trim())
        CloudSync.pushCustomer(c)
        return true
    }

    // ---------------- aksi (asinkron; [onDone] null = sukses, selain itu pesan kesalahan) ----------------

    /**
     * AUDIT BUG-02: [onDone] baru dipanggil setelah updateProfile() selesai DAN hasil sendEmailVerification() diketahui.
     * Parameter kedua = true bila email verifikasi benar-benar terkirim.
     */
    fun register(c: Context, name: String, email: String, password: String, onDone: (String?, Boolean) -> Unit) {
        val app = c.applicationContext
        auth.createUserWithEmailAndPassword(normalizedEmail(email), password)
            .addOnCompleteListener { t ->
                if (!t.isSuccessful) {
                    onDone(errorText(t.exception, "Format email tidak valid"), false)
                    return@addOnCompleteListener
                }
                val u = auth.currentUser
                if (u == null) {
                    onDone("Gagal mendaftar, coba lagi", false)
                    return@addOnCompleteListener
                }
                writeProfile(app, u.uid, name.trim(), "", "")
                u.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(name.trim()).build())
                    .addOnCompleteListener {
                        // Nama lokal sudah tersimpan; kegagalan updateProfile tidak membatalkan pendaftaran.
                        u.sendEmailVerification().addOnCompleteListener { v ->
                            CloudSync.pushCustomer(app)
                            onDone(null, v.isSuccessful)
                        }
                    }
            }
    }

    fun login(email: String, password: String, onDone: (String?) -> Unit) {
        auth.signInWithEmailAndPassword(normalizedEmail(email), password)
            .addOnCompleteListener { t ->
                onDone(if (t.isSuccessful) null else errorText(t.exception, "Email atau kata sandi salah"))
            }
    }

    /** Kirim email reset kata sandi (dikirim sungguhan oleh Firebase). */
    fun sendReset(email: String, onDone: (String?) -> Unit) {
        auth.sendPasswordResetEmail(normalizedEmail(email))
            .addOnCompleteListener { t ->
                onDone(if (t.isSuccessful) null else errorText(t.exception, "Format email tidak valid"))
            }
    }

    fun logout(c: Context) {
        auth.signOut()
    }

    /** Ganti kata sandi: wajib sandi lama (re-autentikasi), sandi baru min. [MIN_PASSWORD], tidak dipangkas. */
    fun changePassword(oldPassword: String, newPassword: String, onDone: (String?) -> Unit) {
        val u = auth.currentUser
        val mail = u?.email
        if (u == null || mail == null) {
            onDone("Sesi tidak valid. Silakan masuk ulang.")
            return
        }
        if (newPassword.isBlank()) { // AUDIT BUG-03
            onDone("Kata sandi baru tidak boleh hanya berisi spasi")
            return
        }
        if (newPassword.length < MIN_PASSWORD) {
            onDone("Kata sandi baru minimal $MIN_PASSWORD karakter")
            return
        }
        if (newPassword == oldPassword) {
            onDone("Kata sandi baru harus berbeda dari yang lama")
            return
        }
        u.reauthenticate(EmailAuthProvider.getCredential(mail, oldPassword))
            .addOnCompleteListener { r ->
                if (!r.isSuccessful) {
                    onDone(errorText(r.exception, ERR_WRONG_PASSWORD))
                    return@addOnCompleteListener
                }
                u.updatePassword(newPassword).addOnCompleteListener { t ->
                    onDone(if (t.isSuccessful) null else errorText(t.exception, "Gagal mengubah kata sandi"))
                }
            }
    }

    /**
     * Ganti email: wajib kata sandi saat ini, lalu Firebase mengirim tautan verifikasi ke email BARU.
     * Email akun baru berganti setelah tautan itu diklik.
     */
    fun changeEmail(password: String, newEmail: String, onDone: (String?) -> Unit) {
        val u = auth.currentUser
        val mail = u?.email
        if (u == null || mail == null) {
            onDone("Sesi tidak valid. Silakan masuk ulang.")
            return
        }
        u.reauthenticate(EmailAuthProvider.getCredential(mail, password))
            .addOnCompleteListener { r ->
                if (!r.isSuccessful) {
                    onDone(errorText(r.exception, ERR_WRONG_PASSWORD))
                    return@addOnCompleteListener
                }
                u.verifyBeforeUpdateEmail(normalizedEmail(newEmail)).addOnCompleteListener { t ->
                    onDone(if (t.isSuccessful) null else errorText(t.exception, "Format email tidak valid"))
                }
            }
    }

    // ---------------- util ----------------

    /** [badCredentials] = pesan untuk email/sandi salah atau format tidak valid, sesuai konteks pemanggil. */
    private fun errorText(e: Exception?, badCredentials: String): String = when (e) {
        // WeakPassword turunan InvalidCredentials, jadi harus dicek lebih dulu
        is FirebaseAuthWeakPasswordException -> "Kata sandi terlalu lemah, minimal $MIN_PASSWORD karakter"
        is FirebaseAuthUserCollisionException -> "Email ini sudah terdaftar. Silakan masuk."
        is FirebaseAuthInvalidUserException,
        is FirebaseAuthInvalidCredentialsException -> badCredentials
        is FirebaseNetworkException -> "Tidak ada koneksi internet"
        is FirebaseTooManyRequestsException -> "Terlalu banyak percobaan. Coba lagi beberapa saat lagi"
        else -> "Terjadi kesalahan, coba lagi" + (e?.localizedMessage?.let { " ($it)" } ?: "")
    }

    fun notifOn(c: Context) = p(c).getBoolean("notif", true)
    fun setNotif(c: Context, v: Boolean) = p(c).edit().putBoolean("notif", v).apply()
}
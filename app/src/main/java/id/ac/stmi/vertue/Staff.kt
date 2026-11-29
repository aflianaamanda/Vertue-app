package id.ac.stmi.vertue

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import org.json.JSONObject

enum class StaffRole(val label: String) { DRIVER("Driver"), MONTIR("Montir") }

data class Staff(
    val id: String,
    val name: String,
    val role: StaffRole,
    val phone: String,
    val plate: String = ""
)

/**
 * Akun petugas (lokal). Nanti diganti API ke database sistem administrasi.
 * Petugas TIDAK register: akun dibuat admin, petugas hanya login.
 */
object StaffStore {
    private fun prefs(c: Context) = c.getSharedPreferences("vertue_staff", Context.MODE_PRIVATE)

    private fun read(c: Context): JSONObject =
        try { JSONObject(prefs(c).getString("accounts", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    private fun write(c: Context, all: JSONObject) {
        prefs(c).edit().putString("accounts", all.toString()).apply()
    }

    fun normId(id: String) = id.trim().uppercase(Locale.ROOT)

    fun normPhone(p: String): String {
        val d = p.filter { it.isDigit() }
        return when {
            d.startsWith("62") -> d
            d.startsWith("0") -> "62" + d.substring(1)
            else -> d
        }
    }

    private fun hash(password: String, salt: ByteArray): String {
        val spec = PBEKeySpec(password.toCharArray(), salt, 10_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun account(name: String, role: StaffRole, phone: String, plate: String, password: String): JSONObject {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return JSONObject()
            .put("name", name)
            .put("role", role.name)
            .put("phone", phone)
            .put("plate", plate)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("hash", hash(password, salt))
    }

    /** Akun demo. Dibuat sekali saat pertama kali dibutuhkan. */
    private fun ensureSeed(c: Context) {
        val all = read(c)
        if (all.length() > 0) return
        all.put("DRV-001", account("Budi Santoso", StaffRole.DRIVER, "6281234567891", "B 9988 XYZ", "driver123"))
        all.put("DRV-002", account("Agus Pratama", StaffRole.DRIVER, "6281234567892", "B 1122 ABC", "driver123"))
        all.put("MTR-001", account("Eric", StaffRole.MONTIR, "6281234567896", "", "montir123"))
        write(c, all)
    }

    private fun toStaff(id: String, j: JSONObject) = Staff(
        id, j.getString("name"), StaffRole.valueOf(j.getString("role")),
        j.optString("phone"), j.optString("plate")
    )

    fun get(c: Context, id: String): Staff? {
        ensureSeed(c)
        val key = normId(id)
        val j = read(c).optJSONObject(key) ?: return null
        return toStaff(key, j)
    }

    /** Cocokkan ID + kata sandi. Mengembalikan data petugas bila cocok. */
    fun authenticate(c: Context, id: String, password: String): Staff? {
        ensureSeed(c)
        val key = normId(id)
        val j = read(c).optJSONObject(key) ?: return null
        val salt = Base64.decode(j.getString("salt"), Base64.NO_WRAP)
        val ok = MessageDigest.isEqual(j.getString("hash").toByteArray(), hash(password, salt).toByteArray())
        return if (ok) toStaff(key, j) else null
    }

    /** Lupa kata sandi: ID petugas + nomor HP terdaftar harus cocok. */
    fun resetPassword(c: Context, id: String, phone: String, newPassword: String): Boolean {
        ensureSeed(c)
        val all = read(c)
        val key = normId(id)
        val j = all.optJSONObject(key) ?: return false
        val given = normPhone(phone)
        if (given.isEmpty() || normPhone(j.optString("phone")) != given) return false
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        j.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
        j.put("hash", hash(newPassword, salt))
        all.put(key, j)
        write(c, all)
        return true
    }
    /** Ubah data profil petugas. ID & peran tidak bisa diubah. */
    fun saveProfile(c: Context, id: String, name: String, phone: String, plate: String): Boolean {
        ensureSeed(c)
        val all = read(c)
        val key = normId(id)
        val j = all.optJSONObject(key) ?: return false
        j.put("name", name.trim())
            .put("phone", normPhone(phone))
            .put("plate", plate.trim().uppercase(Locale.ROOT))
        all.put(key, j)
        write(c, all)
        return true
    }
}

/** Sesi login petugas (terpisah dari sesi pelanggan). */
object StaffSession {
    private fun p(c: Context) = c.getSharedPreferences("vertue_staff_session", Context.MODE_PRIVATE)

    fun login(c: Context, staff: Staff) {
        p(c).edit().putString("id", staff.id).apply()
    }

    fun current(c: Context): Staff? {
        val id = p(c).getString("id", "") ?: ""
        return if (id.isEmpty()) null else StaffStore.get(c, id)
    }

    fun isLoggedIn(c: Context) = current(c) != null

    fun logout(c: Context) {
        p(c).edit().remove("id").apply()
    }

    /** Halaman tujuan sesuai role di database. */
    fun homeFor(s: Staff): Class<*> =
        if (s.role == StaffRole.DRIVER) DriverHomeActivity::class.java else MontirHomeActivity::class.java
}
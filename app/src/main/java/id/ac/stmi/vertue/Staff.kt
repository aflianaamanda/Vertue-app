package id.ac.stmi.vertue

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import at.favre.lib.crypto.bcrypt.BCrypt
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

    // ------------------------------------------------------------------
    // AUDIT BUG-01: pembatasan percobaan login (failedAttempts + lockoutUntil)
    // Disimpan di SharedPreferences "vertue_staff" per ID petugas.
    // ------------------------------------------------------------------

    /** Batas gagal berturut-turut sebelum akun dikunci sementara. */
    const val MAX_FAILED_ATTEMPTS = 5

    /** Lama penguncian sementara (cooldown): 5 menit. */
    const val LOCKOUT_MS = 5 * 60 * 1000L

    private fun failKey(key: String) = "failedAttempts_$key"
    private fun lockKey(key: String) = "lockoutUntil_$key"

    /** Sisa waktu penguncian dalam milidetik (0 = tidak terkunci). */
    fun lockRemainingMs(c: Context, id: String): Long {
        val until = prefs(c).getLong(lockKey(normId(id)), 0L)
        return (until - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    /** Jumlah gagal login yang sedang tercatat untuk ID ini. */
    fun failedAttempts(c: Context, id: String): Int = prefs(c).getInt(failKey(normId(id)), 0)

    private fun recordFailure(c: Context, key: String) {
        val n = prefs(c).getInt(failKey(key), 0) + 1
        val ed = prefs(c).edit()
        if (n >= MAX_FAILED_ATTEMPTS) {
            ed.putInt(failKey(key), 0)
            ed.putLong(lockKey(key), System.currentTimeMillis() + LOCKOUT_MS)
        } else {
            ed.putInt(failKey(key), n)
        }
        ed.apply()
    }

    private fun clearFailures(c: Context, key: String) {
        prefs(c).edit().remove(failKey(key)).remove(lockKey(key)).apply()
    }

    /**
     * Cocokkan ID + kata sandi. Mengembalikan data petugas bila cocok.
     * Selama akun terkunci (lockoutUntil) selalu null, walaupun kata sandi benar.
     * Gagal berturut-turut dihitung per ID (termasuk ID yang tidak terdaftar, supaya tidak bisa
     * dipakai menebak ID mana yang ada).
     */
    fun authenticate(c: Context, id: String, password: String): Staff? {
        ensureSeed(c)
        val key = normId(id)
        if (lockRemainingMs(c, key) > 0L) return null

        val j = read(c).optJSONObject(key)
        if (j == null) {
            recordFailure(c, key)
            return null
        }
        val bc = j.optString("bcrypt", "")
        val ok = if (bc.isNotEmpty()) {
            // akun dari database web: hash bcrypt Laravel ($2y$), dicek dengan library bcrypt
            try {
                BCrypt.verifyer().verify(password.toCharArray(), bc.replace("\$2y\$", "\$2a\$")).verified
            } catch (e: Exception) { false }
        } else {
            // akun demo lokal: PBKDF2
            val salt = Base64.decode(j.getString("salt"), Base64.NO_WRAP)
            MessageDigest.isEqual(j.getString("hash").toByteArray(), hash(password, salt).toByteArray())
        }
        return if (ok) {
            clearFailures(c, key)
            toStaff(key, j)
        } else {
            recordFailure(c, key)
            null
        }
    }

    // ------------------------------------------------------------------
    // AUDIT BUG-02: reset sandi mandiri (hanya ID + nomor HP) DIHAPUS.
    // Pemulihan sandi petugas hanya lewat Admin Workshop (AdminActivity), yang
    // mengharuskan sesi admin aktif. Pemanggil WAJIB sudah memeriksa Session.isAdmin().
    // ------------------------------------------------------------------

    /**
     * Terima daftar petugas dari Firebase (node staff/, ditulis web admin). Hanya DRIVER dan MONTIR.
     * Data dari web menang atas data lokal; sandi memakai bcrypt dari database web.
     */
    fun mergeRemote(c: Context, remote: Map<*, *>) {
        val all = read(c)
        var changed = false
        for ((k, v) in remote) {
            val m = v as? Map<*, *> ?: continue
            val role = (m["role"] as? String)?.uppercase(Locale.ROOT) ?: continue
            if (role != "DRIVER" && role != "MONTIR") continue
            val bcrypt = m["bcrypt"] as? String ?: continue
            val key = normId(k.toString())
            val j = JSONObject()
                .put("name", m["name"] as? String ?: key)
                .put("role", role)
                .put("phone", normPhone(m["phone"] as? String ?: ""))
                .put("plate", m["plate"] as? String ?: "")
                .put("bcrypt", bcrypt)
            if (all.optJSONObject(key)?.toString() != j.toString()) {
                all.put(key, j)
                changed = true
            }
        }
        if (changed) write(c, all)
    }

    /** Semua petugas terdaftar (untuk daftar reset sandi di Panel Admin). */
    fun all(c: Context): List<Staff> {
        ensureSeed(c)
        val all = read(c)
        val out = mutableListOf<Staff>()
        val keys = all.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out.add(toStaff(k, all.getJSONObject(k)))
        }
        return out.sortedBy { it.id }
    }

    /** Admin mengatur sandi baru petugas (min. 6 karakter) dan membuka kunci akun. */
    fun adminResetPassword(c: Context, id: String, newPassword: String): Boolean {
        ensureSeed(c)
        if (newPassword.length < 6) return false
        val all = read(c)
        val key = normId(id)
        val j = all.optJSONObject(key) ?: return false
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        j.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
        j.put("hash", hash(newPassword, salt))
        all.put(key, j)
        write(c, all)
        clearFailures(c, key)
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
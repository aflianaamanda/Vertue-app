package id.ac.stmi.vertue

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import org.json.JSONArray
import org.json.JSONObject

const val WORKSHOP_PHONE = "6281234567890"
const val BANK_NAME = "BCA"
const val ACCOUNT_NO = "8820 1234 5678"
const val ACCOUNT_HOLDER = "EDI"
const val PAY_DEADLINE_HOURS = 24L

/**
 * AKUN DEMO ADMIN (BUG-17).
 * Hanya akun ini yang berperan "admin" dan boleh membuka Panel Workshop.
 * Untuk produksi, ganti dengan autentikasi server-side.
 */
const val DEMO_ADMIN_EMAIL = "admin@vertue.id"
const val DEMO_ADMIN_PASSWORD = "admin123"

private val ID_LOCALE = Locale("id", "ID")

data class Service(val name: String, val price: Long)
data class Driver(val name: String, val phone: String, val plate: String)

enum class PaymentStatus { UNPAID, VERIFYING, CONFIRMED, REJECTED }

enum class OrderStatus(val label: String) {
    WAITING_DP("Menunggu pembayaran DP"),
    VERIFYING_DP("Menunggu verifikasi DP"),
    DP_REJECTED("Bukti DP ditolak"),
    IN_PROGRESS("Dalam pengerjaan"),
    READY("Siap diambil"),
    VERIFYING_FINAL("Menunggu verifikasi pelunasan"),
    FINAL_REJECTED("Bukti pelunasan ditolak"),
    DELIVERING("Diantar kembali"),
    COMPLETED("Selesai"),
    CANCELLED("Dibatalkan")
}

data class Order(
    val id: String,
    val title: String,
    val total: Long,
    val created: String,
    var dpStatus: PaymentStatus = PaymentStatus.UNPAID,
    var finalStatus: PaymentStatus = PaymentStatus.UNPAID,
    var step: Int = 1,
    var cancelled: Boolean = false,
    var delivered: Boolean = false,
    var estimate: String = "menyusul",
    val createdAt: Long = System.currentTimeMillis(),
    val note: String = "",
    var info: List<String> = emptyList(),
    val carModel: String = "",
    val plate: String = "",
    val isPickup: Boolean = false,
    val pickupAddress: String = "",
    var driver: Driver? = null,
    var dpProof: String? = null,
    var finalProof: String? = null,
    var priceConfirmed: Boolean = false,
    /** Rentang harga katalog (estimasi). Kosong = harga pasti. (BUG-11) */
    val estimateRange: String = "",
    /** Alasan penolakan bukti transfer dari admin. (BUG-18) */
    var rejectReason: String = "",
    /** Nomor HP pelanggan (format 62xxx) yang diisi di formulir pesanan. (AUDIT BUG-14) */
    val customerPhone: String = "",
    /** ID montir penanggung jawab (klaim eksklusif). Kosong = belum diklaim. (AUDIT BUG-17) */
    var assignedMontirId: String = "",
    /** Rating bintang 1-5 (0 = belum dinilai), tag, dan teks ulasan pelanggan. (AUDIT BUG-12) */
    var rating: Int = 0,
    var reviewTags: List<String> = emptyList(),
    var reviewText: String = "",
    /** Waktu DP terkonfirmasi & waktu tiket antar balik muncul, untuk urutan notifikasi driver. (AUDIT BUG-19) */
    var dpConfirmedAt: Long = 0L,
    var deliveringAt: Long = 0L,
    /** UID akun pelanggan pemilik pesanan; kosong = data demo lokal (tidak disinkronkan). */
    var customerUid: String = "",
    /** Waktu perubahan terakhir (ms), dipakai CloudSync untuk menentukan data terbaru. */
    var updatedAt: Long = 0L
) {
    val dp: Long get() = total / 2
    val dpPaid: Boolean get() = dpStatus == PaymentStatus.CONFIRMED
    val paidFull: Boolean get() = finalStatus == PaymentStatus.CONFIRMED
    val done: Boolean get() = dpPaid && step >= 8
    val remaining: Long get() = when { paidFull -> 0L; dpPaid -> total - dp; else -> total }
    val payAmount: Long get() = if (!dpPaid) dp else remaining

    /** true selama nominal masih estimasi awal dan harga final belum dikonfirmasi workshop. */
    val isEstimate: Boolean get() = estimateRange.isNotBlank() && !priceConfirmed

    val status: OrderStatus
        get() = when {
            cancelled -> OrderStatus.CANCELLED
            dpStatus == PaymentStatus.UNPAID -> OrderStatus.WAITING_DP
            dpStatus == PaymentStatus.VERIFYING -> OrderStatus.VERIFYING_DP
            dpStatus == PaymentStatus.REJECTED -> OrderStatus.DP_REJECTED
            paidFull -> if (isPickup && !delivered) OrderStatus.DELIVERING else OrderStatus.COMPLETED
            !done -> OrderStatus.IN_PROGRESS
            finalStatus == PaymentStatus.VERIFYING -> OrderStatus.VERIFYING_FINAL
            finalStatus == PaymentStatus.REJECTED -> OrderStatus.FINAL_REJECTED
            else -> OrderStatus.READY
        }

    val inProgress: Boolean get() = status == OrderStatus.IN_PROGRESS
    val canPay: Boolean get() = status in listOf(OrderStatus.WAITING_DP, OrderStatus.DP_REJECTED, OrderStatus.READY, OrderStatus.FINAL_REJECTED)
    /**
     * AUDIT BUG-08: tidak bisa dibatalkan sepihak begitu driver sudah ditugaskan menjemput.
     * Selain status pembayaran, cek juga o.driver dan tugas PICKUP di DriverStore.
     */
    val canCancel: Boolean
        get() = (status == OrderStatus.WAITING_DP || status == OrderStatus.DP_REJECTED) &&
                driver == null &&
                DriverStore.find(id, TaskKind.PICKUP) == null
    val progress: Int get() = when { !dpPaid -> 0; done -> 100; else -> step * 100 / 8 }
    val statusLabel: String get() = if (status == OrderStatus.IN_PROGRESS) Repo.shortSteps[step - 1] else status.label

    val dpDeadline: String
        get() = SimpleDateFormat("d MMM yyyy, HH.mm", ID_LOCALE).format(Date(createdAt + PAY_DEADLINE_HOURS * 3_600_000L))

    fun invoiceNo(final: Boolean): String = (if (final) "INV-LN-" else "INV-DP-") + id.removePrefix("ORD-")

    /** Nomor invoice resmi yang sedang berlaku: INV-DP sebelum siap pelunasan, INV-LN setelahnya. (BUG-12) */
    val currentInvoiceNo: String get() = invoiceNo(done || paidFull)
}

object Repo {
    val steps = listOf(
        "Pesanan dikonfirmasi", "Mobil diterima & inspeksi awal", "Pembongkaran jok", "Pembuatan pola",
        "Penjahitan", "Pemasangan", "Finishing & QC", "Siap diambil"
    )
    val shortSteps = listOf(
        "Dikonfirmasi", "Inspeksi", "Pembongkaran", "Pola", "Penjahitan", "Pemasangan", "Finishing", "Siap diambil"
    )
    val services = listOf(
        Service("Lapis Jok Kulit Full (Sedan)", 7_700_000),
        Service("Lapis Jok Kulit Full (SUV)", 9_450_000),
        Service("Setir Lapis Kulit", 950_000)
    )

    val drivers = listOf(
        Driver("Budi Santoso", "6281234567891", "B 9988 XYZ"),
        Driver("Agus Pratama", "6281234567892", "B 1122 ABC"),
        Driver("Dedi Kurniawan", "6281234567893", "B 3344 DEF"),
        Driver("Rizky Ramadhan", "6281234567894", "B 5566 GHI"),
        Driver("Slamet Riyadi", "6281234567895", "B 7788 JKL")
    )

    private fun seedOrders(): MutableList<Order> = mutableListOf(
        Order(
            id = "ORD-4021", title = "Lapis Jok Kulit Full (Mobil Sedan)", total = 7_700_000, created = "10 Okt 2026",
            dpStatus = PaymentStatus.CONFIRMED, step = 5, estimate = "20 Okt 2026",
            note = "Kulit Wollsdorf · warna hitam · Plat B 1234 XYZ",
            info = listOf(
                "10 Okt 2026, 09.15", "12 Okt 2026, 10.40", "13 Okt 2026, 14.00", "14 Okt 2026, 11.30",
                "Dimulai 15 Okt 2026 · Teknisi: Eric", "Estimasi 18 Okt 2026", "Estimasi 19 Okt 2026", "Estimasi 20 Okt 2026"
            ),
            carModel = "Sedan", plate = "B 1234 XYZ", isPickup = true, pickupAddress = "Pondok Indah, Jakarta Selatan", driver = drivers[0],
            assignedMontirId = "MTR-001" // Teknisi: Eric (AUDIT BUG-17)
        ),
        Order(id = "ORD-4024", title = "Setir Lapis Kulit", total = 950_000, created = "14 Okt 2026"),
        Order(
            id = "ORD-3998", title = "Karpet Mobil Custom (set)", total = 1_850_000, created = "20 Sep 2026",
            dpStatus = PaymentStatus.CONFIRMED, finalStatus = PaymentStatus.CONFIRMED, step = 8, estimate = "02 Okt 2026"
        )
    )

    val orders: MutableList<Order> = seedOrders()

    /** Kembalikan data pesanan ke kondisi awal (dipakai menu Demo). */
    fun resetDemo() {
        orders.clear()
        orders.addAll(seedOrders())
        counter = 4025
        persist()
    }

    private var counter = 4025
    /** ID unik antar-HP (berbasis waktu) supaya dua HP tidak membuat ID yang sama di Firebase. */
    fun nextId(): String = "ORD-${System.currentTimeMillis() / 1000 - 1_700_000_000L}"
    fun find(id: String?) = orders.firstOrNull { it.id == id }

    private var loaded = false

    /** Context aplikasi, disimpan supaya setiap perubahan bisa langsung ditulis ke penyimpanan lokal. */
    private var appCtx: Context? = null

    fun load(c: Context) {
        appCtx = c.applicationContext
        if (loaded) return
        loaded = true
        val raw = c.getSharedPreferences("vertue_orders", Context.MODE_PRIVATE).getString("data", null) ?: return
        try {
            val root = JSONObject(raw)
            val arr = root.getJSONArray("orders")
            val list = mutableListOf<Order>()
            for (i in 0 until arr.length()) list.add(orderFromJson(arr.getJSONObject(i)))
            orders.clear()
            orders.addAll(list)
            counter = root.getInt("counter")
            list.forEach { CloudSync.markSynced(it) } // data lama dianggap sudah sinkron; hanya perubahan baru yang dikirim
        } catch (e: Exception) {
        }
    }

    fun save(c: Context) {
        val changed = CloudSync.stamp(orders) // beri updatedAt pada pesanan yang berubah
        saveLocal(c)
        CloudSync.push(changed)
    }

    private fun saveLocal(c: Context) {
        val arr = JSONArray()
        orders.forEach { arr.put(orderToJson(it)) }
        val root = JSONObject().put("counter", counter).put("orders", arr)
        c.getSharedPreferences("vertue_orders", Context.MODE_PRIVATE).edit().putString("data", root.toString()).apply()
    }

    /** Simpan langsung (BUG-13, BUG-14, BUG-18). */
    private fun persist() {
        appCtx?.let { save(it) }
    }

    /** Simpan + catat riwayat notifikasi untuk perubahan status pesanan (BUG-19). */
    private fun changed(o: Order) {
        appCtx?.let { NotifStore.record(it, o) }
        persist()
    }

    internal fun orderToJson(o: Order): JSONObject = JSONObject()
        .put("id", o.id)
        .put("title", o.title)
        .put("total", o.total)
        .put("created", o.created)
        .put("dpStatus", o.dpStatus.name)
        .put("finalStatus", o.finalStatus.name)
        .put("step", o.step)
        .put("cancelled", o.cancelled)
        .put("delivered", o.delivered)
        .put("estimate", o.estimate)
        .put("createdAt", o.createdAt)
        .put("note", o.note)
        .put("info", JSONArray(o.info))
        .put("carModel", o.carModel)
        .put("plate", o.plate)
        .put("isPickup", o.isPickup)
        .put("pickupAddress", o.pickupAddress)
        .put("driver", o.driver?.let { JSONObject().put("name", it.name).put("phone", it.phone).put("plate", it.plate) })
        .put("dpProof", o.dpProof)
        .put("finalProof", o.finalProof)
        .put("priceConfirmed", o.priceConfirmed)
        .put("estimateRange", o.estimateRange)
        .put("rejectReason", o.rejectReason)
        .put("customerPhone", o.customerPhone)
        .put("assignedMontirId", o.assignedMontirId)
        .put("rating", o.rating)
        .put("reviewTags", JSONArray(o.reviewTags))
        .put("reviewText", o.reviewText)
        .put("dpConfirmedAt", o.dpConfirmedAt)
        .put("deliveringAt", o.deliveringAt)
        .put("customerUid", o.customerUid)
        .put("updatedAt", o.updatedAt)

    internal fun orderFromJson(j: JSONObject): Order {
        val infoArr = j.optJSONArray("info")
        val info = mutableListOf<String>()
        if (infoArr != null) for (i in 0 until infoArr.length()) info.add(infoArr.getString(i))
        val d = j.optJSONObject("driver")
        val tagArr = j.optJSONArray("reviewTags")
        val tags = mutableListOf<String>()
        if (tagArr != null) for (i in 0 until tagArr.length()) tags.add(tagArr.getString(i))
        val note = j.optString("note", "")
        // Data lama: rentang harga disimpan di dalam catatan.
        val range = j.optString("estimateRange", "").ifBlank {
            note.substringAfter("Estimasi katalog: ", "").substringBefore(". DP")
        }
        return Order(
            id = j.getString("id"),
            title = j.getString("title"),
            total = j.getLong("total"),
            created = j.getString("created"),
            dpStatus = PaymentStatus.valueOf(j.getString("dpStatus")),
            finalStatus = PaymentStatus.valueOf(j.getString("finalStatus")),
            step = j.getInt("step"),
            cancelled = j.getBoolean("cancelled"),
            delivered = j.getBoolean("delivered"),
            estimate = j.getString("estimate"),
            createdAt = j.getLong("createdAt"),
            note = note,
            info = info,
            carModel = j.optString("carModel", ""),
            plate = j.optString("plate", ""),
            isPickup = j.optBoolean("isPickup", false),
            pickupAddress = j.optString("pickupAddress", ""),
            driver = if (d != null) Driver(d.getString("name"), d.getString("phone"), d.getString("plate")) else null,
            dpProof = if (j.has("dpProof") && !j.isNull("dpProof")) j.getString("dpProof") else null,
            finalProof = if (j.has("finalProof") && !j.isNull("finalProof")) j.getString("finalProof") else null,
            priceConfirmed = j.optBoolean("priceConfirmed", false),
            estimateRange = range,
            rejectReason = j.optString("rejectReason", ""),
            customerPhone = j.optString("customerPhone", ""),
            assignedMontirId = j.optString("assignedMontirId", ""),
            rating = j.optInt("rating", 0),
            reviewTags = tags,
            reviewText = j.optString("reviewText", ""),
            dpConfirmedAt = j.optLong("dpConfirmedAt", 0L),
            deliveringAt = j.optLong("deliveringAt", 0L),
            customerUid = j.optString("customerUid", ""),
            updatedAt = j.optLong("updatedAt", 0L)
        )
    }

    /**
     * Gabungkan satu pesanan dari Firebase. Remote menang hanya bila updatedAt-nya lebih baru.
     * Mengembalikan true bila data lokal berubah.
     */
    fun mergeRemote(c: Context, j: JSONObject): Boolean {
        val remote = try { orderFromJson(j) } catch (e: Exception) { return false }
        val idx = orders.indexOfFirst { it.id == remote.id }
        if (idx >= 0 && orders[idx].updatedAt >= remote.updatedAt) return false
        if (idx >= 0) orders[idx] = remote else orders.add(0, remote)
        CloudSync.markSynced(remote)
        saveLocal(c) // simpan lokal saja, JANGAN dikirim balik
        return true
    }

    fun active() = orders.firstOrNull {
        it.status in listOf(OrderStatus.IN_PROGRESS, OrderStatus.READY, OrderStatus.VERIFYING_FINAL, OrderStatus.FINAL_REJECTED, OrderStatus.DELIVERING)
    }

    fun today(): String = SimpleDateFormat("d MMM yyyy", ID_LOCALE).format(Date())

    /** Tambah pesanan baru, langsung disimpan dan dicatat di riwayat notifikasi. */
    fun addOrder(o: Order) {
        orders.add(0, o)
        changed(o)
    }

    fun expireOverdue() {
        val now = System.currentTimeMillis()
        val expired = orders.filter { it.dpStatus == PaymentStatus.UNPAID && !it.cancelled && now > it.createdAt + PAY_DEADLINE_HOURS * 3_600_000L }
        expired.forEach {
            it.cancelled = true
            changed(it)
        }
    }

    fun cancel(o: Order) {
        o.cancelled = true
        changed(o)
    }

    /** [reason] wajib diisi admin saat menolak bukti (BUG-18). */
    fun confirmPayment(o: Order, final: Boolean, ok: Boolean, reason: String = "") {
        if (final) {
            o.finalStatus = if (ok) PaymentStatus.CONFIRMED else PaymentStatus.REJECTED
            // AUDIT BUG-19: catat kapan tiket antar balik muncul supaya tampil paling atas di alert Driver
            if (ok && o.isPickup) o.deliveringAt = System.currentTimeMillis()
        } else {
            o.dpStatus = if (ok) PaymentStatus.CONFIRMED else PaymentStatus.REJECTED
            if (ok) {
                o.step = 1
                o.estimate = daysFromNow(14)
                o.dpConfirmedAt = System.currentTimeMillis()
            }
        }
        o.rejectReason = if (ok) "" else reason.trim()
        changed(o)
    }

    fun confirmPrice(o: Order) {
        o.priceConfirmed = true
        persist()
    }

    /**
     * AUDIT BUG-11: tenggat 24 jam dicek ulang tepat saat bukti dikirim.
     * Mengembalikan false (dan membatalkan order) bila tenggat sudah lewat; bukti TIDAK disimpan.
     */
    fun submitProof(o: Order, isFinal: Boolean, proof: String): Boolean {
        expireOverdue()
        if (o.cancelled) return false
        if (isFinal) {
            o.finalProof = proof
            o.finalStatus = PaymentStatus.VERIFYING
        } else {
            o.dpProof = proof
            o.dpStatus = PaymentStatus.VERIFYING
        }
        o.rejectReason = ""
        changed(o)
        // Bukti transfer ikut dikirim ke Firebase supaya admin web bisa melihatnya saat verifikasi
        PhotoSync.upload(o.id, if (isFinal) "final" else "dp", 0, "", proof)
        return true
    }

    /** AUDIT BUG-12: rating & ulasan disimpan pada Order (ikut tersimpan di JSON Repo.orders). */
    fun saveReview(o: Order, rating: Int, tags: List<String>, text: String) {
        o.rating = rating.coerceIn(1, 5)
        o.reviewTags = tags
        o.reviewText = text.trim()
        persist()
    }

    /** Pindah ke tahap berikutnya, isi tanggal mulai tahap, dan langsung simpan (BUG-13, BUG-18). */
    fun advance(o: Order) {
        if (o.cancelled || !o.dpPaid || o.step >= 8) return
        o.step++
        o.info = o.info.toMutableList().also { l ->
            while (l.size < 8) l.add("")
            l[o.step - 1] = "Mulai " + today()
        }
        changed(o)
    }

    /** Mobil sudah diterima pelanggan -> pesanan selesai, langsung disimpan (BUG-14, BUG-18). */
    fun markDelivered(o: Order) {
        o.delivered = true
        changed(o)
    }

    private fun daysFromNow(n: Int): String =
        SimpleDateFormat("d MMM yyyy", ID_LOCALE).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, n) }.time)
}

/**
 * Manajemen sesi + akun terdaftar.
 *
 * - Akun disimpan per-UID (email, nama, HP, alamat, role, salt + hash PBKDF2 kata sandi).
 * - Profil dibaca dari akun yang sedang masuk, jadi tidak bocor ke akun lain (BUG-03).
 * - Login wajib cocok dengan akun terdaftar (BUG-01).
 */
object Session {
    private const val ROLE_ADMIN = "admin"
    private const val ROLE_CUSTOMER = "customer"

    private fun p(c: Context) = c.getSharedPreferences("vertue", Context.MODE_PRIVATE)
    private fun accPrefs(c: Context) = c.getSharedPreferences("vertue_accounts", Context.MODE_PRIVATE)

    // ---------------- penyimpanan akun ----------------

    private fun readAccounts(c: Context): JSONObject =
        try { JSONObject(accPrefs(c).getString("accounts", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    private fun writeAccounts(c: Context, all: JSONObject) {
        accPrefs(c).edit().putString("accounts", all.toString()).apply()
    }

    private fun normEmail(email: String) = email.trim().lowercase(Locale.ROOT)

    private fun findUidByEmail(all: JSONObject, email: String): String? {
        val e = normEmail(email)
        val keys = all.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (all.getJSONObject(k).optString("email") == e) return k
        }
        return null
    }

    private fun hashPassword(password: String, salt: ByteArray): String {
        val spec = PBEKeySpec(password.toCharArray(), salt, 10_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun newAccount(email: String, name: String, password: String, role: String): JSONObject {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return JSONObject()
            .put("email", normEmail(email))
            .put("name", name.trim())
            .put("phone", "")
            .put("address", "") // BUG-20: tidak ada alamat default
            .put("role", role)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("hash", hashPassword(password, salt))
    }

    private fun newUid() = "u" + UUID.randomUUID().toString().replace("-", "").take(10)

    /** Pastikan akun demo admin ada. */
    private fun ensureAdmin(c: Context) {
        val all = readAccounts(c)
        if (findUidByEmail(all, DEMO_ADMIN_EMAIL) != null) return
        all.put(newUid(), newAccount(DEMO_ADMIN_EMAIL, "Admin Workshop", DEMO_ADMIN_PASSWORD, ROLE_ADMIN))
        writeAccounts(c, all)
    }

    // ---------------- sesi ----------------

    private fun currentUid(c: Context): String = p(c).getString("uid", "") ?: ""

    private fun currentAccount(c: Context): JSONObject? {
        val uid = currentUid(c)
        if (uid.isEmpty()) return null
        return readAccounts(c).optJSONObject(uid)
    }

    private fun startSession(c: Context, uid: String) {
        p(c).edit().putBoolean("in", true).putString("uid", uid).apply()
    }

    /** Sudah masuk DAN akunnya memang terdaftar. */
    fun isLoggedIn(c: Context) = p(c).getBoolean("in", false) && currentAccount(c) != null

    /** Daftar akun baru lalu langsung masuk. Mengembalikan false bila email sudah terdaftar. (BUG-01, BUG-02) */
    fun register(c: Context, name: String, email: String, password: String): Boolean {
        ensureAdmin(c)
        val all = readAccounts(c)
        if (findUidByEmail(all, email) != null) return false
        val uid = newUid()
        all.put(uid, newAccount(email, name, password, ROLE_CUSTOMER))
        writeAccounts(c, all)
        startSession(c, uid)
        CloudSync.pushCustomer(c)
        return true
    }

    /** Verifikasi email + kata sandi terhadap akun terdaftar; sesi baru dibuka hanya bila cocok. (BUG-01) */
    fun authenticate(c: Context, email: String, password: String): Boolean {
        ensureAdmin(c)
        val all = readAccounts(c)
        val uid = findUidByEmail(all, email) ?: return false
        val acc = all.getJSONObject(uid)
        val salt = Base64.decode(acc.getString("salt"), Base64.NO_WRAP)
        val expected = acc.getString("hash").toByteArray()
        val actual = hashPassword(password, salt).toByteArray()
        if (!MessageDigest.isEqual(expected, actual)) return false
        startSession(c, uid)
        return true
    }

    /** Keluar: hapus identitas sesi. Data profil tetap milik akunnya, tidak ikut akun berikutnya. (BUG-03) */
    fun logout(c: Context) {
        p(c).edit().putBoolean("in", false).remove("uid").apply()
    }

    fun email(c: Context): String = currentAccount(c)?.optString("email", "") ?: ""
    fun phone(c: Context): String = currentAccount(c)?.optString("phone", "") ?: ""
    fun name(c: Context): String = currentAccount(c)?.optString("name", "")?.ifBlank { "Pengguna" } ?: "Pengguna"
    fun address(c: Context): String = currentAccount(c)?.optString("address", "") ?: ""

    /** Role akun yang sedang masuk. (BUG-17) */
    fun isAdmin(c: Context): Boolean = currentAccount(c)?.optString("role") == ROLE_ADMIN

    /** ID tetap per akun, dipakai untuk nama file foto profil. */
    fun uid(c: Context): String = currentUid(c).ifEmpty { "default" }

    /** Mengembalikan false bila email baru sudah dipakai akun lain. */
    fun saveProfile(c: Context, name: String, email: String, phone: String, address: String): Boolean {
        val uid = currentUid(c)
        val all = readAccounts(c)
        val acc = all.optJSONObject(uid) ?: return false
        val owner = findUidByEmail(all, email)
        if (owner != null && owner != uid) return false
        acc.put("name", name.trim())
            .put("email", normEmail(email))
            .put("phone", phone)
            .put("address", address.trim())
        all.put(uid, acc)
        writeAccounts(c, all)
        CloudSync.pushCustomer(c)
        return true
    }

    fun notifOn(c: Context) = p(c).getBoolean("notif", true)
    fun setNotif(c: Context, v: Boolean) = p(c).edit().putBoolean("notif", v).apply()
}

private val PHONE_REGEX = Regex("^(\\+62|62|0)8[0-9]{8,12}$")
fun isValidPhone(s: String) = PHONE_REGEX.matches(s)

/** Satu aturan nama untuk Registrasi, Pengaturan Akun, dan Buat Pesanan (BUG-04). */
private val NAME_REGEX = Regex("^\\p{L}[\\p{L} .'-]{2,49}$")
const val NAME_RULE_MSG = "Nama 3-50 karakter, hanya huruf, spasi, titik, apostrof, atau strip"
fun isValidName(s: String) = NAME_REGEX.matches(s.trim())

fun Long.rp(): String = "Rp" + "%,d".format(Locale("id", "ID"), this)

private fun spell(n: Long): String {
    val s = arrayOf("", "satu", "dua", "tiga", "empat", "lima", "enam", "tujuh", "delapan", "sembilan", "sepuluh", "sebelas")
    return when {
        n < 12 -> s[n.toInt()]
        n < 20 -> spell(n - 10) + " belas"
        n < 100 -> spell(n / 10) + " puluh " + spell(n % 10)
        n < 200 -> "seratus " + spell(n - 100)
        n < 1000 -> spell(n / 100) + " ratus " + spell(n % 100)
        n < 2000 -> "seribu " + spell(n - 1000)
        n < 1_000_000 -> spell(n / 1000) + " ribu " + spell(n % 1000)
        n < 1_000_000_000 -> spell(n / 1_000_000) + " juta " + spell(n % 1_000_000)
        else -> n.toString()
    }.trim().replace(Regex("\\s+"), " ")
}

fun terbilangRupiah(n: Long): String {
    if (n == 0L) return "Nol Rupiah"
    return spell(n).split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } + " Rupiah"
}
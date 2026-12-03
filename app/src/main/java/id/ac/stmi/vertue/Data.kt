package id.ac.stmi.vertue

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

const val WORKSHOP_PHONE = "6281234567890"
const val BANK_NAME = "BCA"
const val ACCOUNT_NO = "8820 1234 5678"
const val ACCOUNT_HOLDER = "EDI"
const val PAY_DEADLINE_HOURS = 24L

private val ID_LOCALE = Locale("id", "ID")

data class Driver(val name: String, val phone: String, val plate: String)

enum class PaymentStatus { UNPAID, VERIFYING, CONFIRMED, REJECTED }

enum class OrderStatus(val label: String) {
    /** AUDIT BUG-07: harga masih estimasi, menunggu admin menetapkan harga pasti. Pembayaran DP belum dibuka. */
    WAITING_PRICE("Menunggu konfirmasi harga"),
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
    var updatedAt: Long = 0L,
    /**
     * Nominal DP yang ditagihkan saat pesanan dibuat (50% batas bawah estimasi). Dikunci supaya
     * kalau admin web mengubah total (harga final), DP yang sudah dibayar tidak ikut berubah
     * dan sisa pelunasan = total baru - DP ini. 0 = data lama, pakai total / 2. (AUDIT BUG-09)
     */
    var dpAmount: Long = 0L,
    /** Waktu (ms) bukti DP terakhir ditolak. Dipakai untuk tenggat baru 24 jam. 0 = belum pernah. (AUDIT BUG-12) */
    var rejectedAt: Long = 0L,
    /** Waktu (ms) harga pasti dikonfirmasi admin; tenggat DP 24 jam dihitung dari sini. 0 = belum/tidak berlaku. (AUDIT BUG-07) */
    var priceConfirmedAt: Long = 0L
) {
    val dp: Long get() = if (dpAmount > 0L) dpAmount else total / 2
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
            dpStatus == PaymentStatus.UNPAID && isEstimate -> OrderStatus.WAITING_PRICE // AUDIT BUG-07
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
        get() = (status == OrderStatus.WAITING_PRICE || status == OrderStatus.WAITING_DP || status == OrderStatus.DP_REJECTED) &&
                driver == null &&
                DriverStore.find(id, TaskKind.PICKUP) == null
    val progress: Int get() = when { !dpPaid -> 0; done -> 100; else -> step * 100 / 8 }
    val statusLabel: String get() = if (status == OrderStatus.IN_PROGRESS) Repo.shortSteps[step - 1] else status.label

    /** Titik awal hitung tenggat: waktu pesanan dibuat, atau waktu bukti DP ditolak bila lebih baru. (AUDIT BUG-12) */
    val dpDeadlineBase: Long
        get() = when {
            dpStatus == PaymentStatus.REJECTED && rejectedAt > createdAt -> rejectedAt
            // AUDIT BUG-07: pesanan harga estimasi -> tenggat DP mulai dari saat admin menetapkan harga pasti
            dpStatus == PaymentStatus.UNPAID && priceConfirmedAt > createdAt -> priceConfirmedAt
            else -> createdAt
        }

    /** Tenggat DP sudah punya titik awal yang jelas (pesanan estimasi wajib sudah punya priceConfirmedAt). (AUDIT BUG-07) */
    val deadlineReady: Boolean get() = estimateRange.isBlank() || priceConfirmedAt > 0L

    val dpDeadlineMillis: Long get() = dpDeadlineBase + PAY_DEADLINE_HOURS * 3_600_000L

    val dpDeadline: String
        get() = SimpleDateFormat("d MMM yyyy, HH.mm", ID_LOCALE).format(Date(dpDeadlineMillis))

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
        .put("dpAmount", o.dpAmount)
        .put("rejectedAt", o.rejectedAt)
        .put("priceConfirmedAt", o.priceConfirmedAt)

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
            updatedAt = j.optLong("updatedAt", 0L),
            dpAmount = j.optLong("dpAmount", 0L),
            rejectedAt = j.optLong("rejectedAt", 0L),
            priceConfirmedAt = j.optLong("priceConfirmedAt", 0L)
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
        val old = if (idx >= 0) orders[idx] else null

        // AUDIT BUG-09: admin web mengubah total (harga final) tanpa mengirim dpAmount.
        // Kunci DP lama supaya DP yang sudah dibayar tidak ikut berubah dan sisa pelunasan benar.
        if (old != null && remote.dpAmount == 0L && remote.dpStatus != PaymentStatus.UNPAID) {
            remote.dpAmount = if (old.dpAmount > 0L) old.dpAmount else old.dp
        }

        // AUDIT BUG-07: admin web baru menetapkan harga pasti -> DP = 50% harga pasti dan tenggat 24 jam
        // dimulai dari sekarang (dicatat hanya di HP pemilik pesanan, sama seperti rejectedAt).
        if (old != null && remote.priceConfirmed && !old.priceConfirmed && remote.dpStatus == PaymentStatus.UNPAID) {
            if (remote.dpAmount == 0L || remote.dpAmount == old.dpAmount) remote.dpAmount = remote.total / 2
            if (remote.priceConfirmedAt == 0L && remote.customerUid.isNotEmpty() && remote.customerUid == Session.uid(c)) {
                remote.priceConfirmedAt = System.currentTimeMillis()
            }
        }

        // AUDIT BUG-12: bukti DP baru saja ditolak admin web -> tenggat 24 jam dimulai dari sekarang.
        // Hanya dicatat di HP pemilik pesanan supaya satu-satunya sumber tenggat adalah HP pelanggan.
        if (remote.dpStatus == PaymentStatus.REJECTED && remote.rejectedAt == 0L &&
            remote.customerUid.isNotEmpty() && remote.customerUid == Session.uid(c)
        ) {
            remote.rejectedAt =
                if (old != null && old.dpStatus == PaymentStatus.REJECTED && old.rejectedAt > 0L) old.rejectedAt
                else System.currentTimeMillis()
        }

        if (idx >= 0) orders[idx] = remote else orders.add(0, remote)
        CloudSync.markSynced(remote)
        saveLocal(c) // simpan lokal saja, JANGAN dikirim balik

        // AUDIT BUG-09: beri tahu pelanggan bila harga final dikonfirmasi / total berubah.
        if (old != null && (remote.total != old.total || (remote.priceConfirmed && !old.priceConfirmed))) {
            NotifStore.recordPrice(c, remote)
        }
        return true
    }

    /**
     * AUDIT BUG-13: pesanan milik akun pelanggan yang sedang login saja.
     * Pesanan akun lain di HP yang sama dan data demo bawaan (tanpa customerUid) tidak ikut.
     * Layar petugas (driver/montir) tetap memakai [orders] karena memang melihat semua pesanan.
     */
    fun mine(): List<Order> {
        val c = appCtx ?: return emptyList()
        if (!Session.isLoggedIn(c)) return emptyList()
        val uid = Session.uid(c)
        return orders.filter { it.customerUid == uid }
    }

    /** Pesanan aktif milik akun yang sedang login. */
    fun active() = mine().firstOrNull {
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

        // AUDIT BUG-07: harga pasti sudah dikonfirmasi tetapi belum ada titik awal tenggat
        // (data lama / HP lain) -> mulai hitung 24 jam dari sekarang, hanya di HP pemilik pesanan.
        for (o in mine()) {
            if (o.cancelled || o.dpStatus != PaymentStatus.UNPAID) continue
            if (o.estimateRange.isNotBlank() && o.priceConfirmed && o.priceConfirmedAt == 0L) {
                o.priceConfirmedAt = now
                changed(o)
            }
        }

        // Pesanan yang masih menunggu konfirmasi harga (WAITING_PRICE) tidak ikut kedaluwarsa
        val expired = orders.filter {
            it.dpStatus == PaymentStatus.UNPAID && !it.cancelled && !it.isEstimate &&
                    it.deadlineReady && now > it.dpDeadlineMillis
        }
        expired.forEach {
            it.cancelled = true
            changed(it)
        }

        // AUDIT BUG-12: DP ditolak juga punya tenggat 24 jam sejak penolakan; lewat -> pesanan kedaluwarsa.
        // Hanya diputuskan di HP pemilik pesanan supaya tidak ada dua HP yang berbeda pendapat.
        for (o in mine()) {
            if (o.cancelled || o.dpStatus != PaymentStatus.REJECTED) continue
            if (o.rejectedAt == 0L) { // data lama / belum tercatat: mulai hitung dari sekarang
                o.rejectedAt = now
                changed(o)
                continue
            }
            if (now > o.dpDeadlineMillis) {
                o.cancelled = true
                changed(o)
            }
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
            if (!ok) o.rejectedAt = System.currentTimeMillis() // AUDIT BUG-12: tenggat baru 24 jam
            if (ok) {
                o.step = 1
                o.estimate = daysFromNow(14)
                o.dpConfirmedAt = System.currentTimeMillis()
            }
        }
        o.rejectReason = if (ok) "" else reason.trim()
        changed(o)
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
            o.rejectedAt = 0L // AUDIT BUG-12: tenggat penolakan sebelumnya sudah tidak berlaku
        }
        o.rejectReason = ""
        changed(o)
        // Bukti transfer ikut dikirim ke Firebase supaya admin web bisa melihatnya saat verifikasi
        PhotoSync.upload(o.id, if (isFinal) "final" else "dp", 0, "", proof)
        return true
    }

    const val MAX_REVIEW_LENGTH = 300

    /**
     * AUDIT BUG-12: rating & ulasan disimpan pada Order (ikut tersimpan di JSON Repo.orders).
     * AUDIT BUG-09: hanya pesanan berstatus COMPLETED yang boleh dinilai; teks ulasan dibatasi
     * [MAX_REVIEW_LENGTH] karakter dan karakter '<' '>' dibuang. Mengembalikan false bila ditolak.
     */
    fun saveReview(o: Order, rating: Int, tags: List<String>, text: String): Boolean {
        if (o.status != OrderStatus.COMPLETED) return false
        o.rating = rating.coerceIn(1, 5)
        o.reviewTags = tags
        o.reviewText = text.filterNot { it == '<' || it == '>' }.trim().take(MAX_REVIEW_LENGTH)
        persist()
        return true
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

// Sesi & akun pelanggan sekarang ada di Session.kt (Firebase Authentication).

/** Panjang minimal kata sandi pelanggan (Registrasi dan Ubah Kata Sandi). */
const val MIN_PASSWORD = 6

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
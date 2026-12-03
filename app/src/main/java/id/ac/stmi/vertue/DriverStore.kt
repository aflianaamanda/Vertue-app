package id.ac.stmi.vertue

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

enum class TaskKind(val label: String) { PICKUP("Jemput"), RETURN("Antar balik") }

enum class Phase(val label: String) {
    TO_LOCATION("Menuju lokasi"),
    ARRIVED("Tiba di lokasi"),
    PHOTOS("Foto kondisi mobil"),
    TO_WORKSHOP("Dalam perjalanan ke bengkel"),
    HANDED_OVER("Diserahkan ke montir"),
    FAILED("Dibatalkan customer"),
    TO_CUSTOMER("Menuju antar balik"),
    DELIVERED("Selesai")
}

/** Sisi foto kondisi mobil. 5 pertama wajib, "rusak" opsional. */
val PHOTO_SLOTS = listOf(
    "depan" to "Depan",
    "belakang" to "Belakang",
    "kiri" to "Kiri",
    "kanan" to "Kanan",
    "interior" to "Jok / interior",
    "rusak" to "Bagian rusak (opsional)"
)
const val REQUIRED_PHOTOS = 5

class DriverTask(
    val orderId: String,
    val kind: TaskKind,
    val driverId: String,
    var phase: Phase,
    val takenAt: Long,
    var endedAt: Long = 0L,
    var calls: Int = 0,
    val photos: MutableMap<String, String> = mutableMapOf(),
    var updatedAt: Long = 0L
) {
    val isActive: Boolean
        get() = phase == Phase.TO_LOCATION || phase == Phase.ARRIVED || phase == Phase.PHOTOS ||
                phase == Phase.TO_WORKSHOP || phase == Phase.TO_CUSTOMER
}

/**
 * Tugas driver (lokal). Tidak mengubah alur pelanggan, hanya memakai Repo
 * (advance, markDelivered) supaya status & notifikasi pelanggan ikut berubah.
 */
object DriverStore {
    private val tasks = mutableListOf<DriverTask>()
    private var loaded = false
    private var appCtx: Context? = null

    fun load(c: Context) {
        appCtx = c.applicationContext
        if (loaded) return
        loaded = true
        val raw = c.getSharedPreferences("vertue_driver", Context.MODE_PRIVATE).getString("tasks", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) tasks.add(fromJson(arr.getJSONObject(i)))
            tasks.forEach { CloudSync.markSynced("tasks", it, this::taskKey, this::remoteJson) } // data lama dianggap sudah sinkron
        } catch (e: Exception) {
        }
    }

    private fun taskKey(t: DriverTask) = "${t.orderId}_${t.kind.name}"

    /** Foto berupa path lokal HP, tidak ikut ke Firebase. */
    private fun remoteJson(t: DriverTask): JSONObject = toJson(t).apply { remove("photos") }

    /** Gabungkan satu tugas dari Firebase (updatedAt lebih baru menang). Foto lokal dipertahankan. */
    fun mergeRemote(c: Context, j: JSONObject): Boolean {
        val remote = try {
            val old = tasks.firstOrNull { it.orderId == j.getString("orderId") && it.kind.name == j.getString("kind") }
            DriverTask(
                orderId = j.getString("orderId"),
                kind = TaskKind.valueOf(j.getString("kind")),
                driverId = j.getString("driverId"),
                phase = Phase.valueOf(j.getString("phase")),
                takenAt = j.getLong("takenAt"),
                endedAt = j.optLong("endedAt", 0L),
                calls = j.optInt("calls", 0),
                photos = old?.photos ?: mutableMapOf(),
                updatedAt = j.optLong("updatedAt", 0L)
            )
        } catch (e: Exception) { return false }
        val idx = tasks.indexOfFirst { it.orderId == remote.orderId && it.kind == remote.kind }
        if (idx >= 0 && tasks[idx].updatedAt >= remote.updatedAt) return false
        if (idx >= 0) tasks[idx] = remote else tasks.add(remote)
        // AUDIT BUG-11: tugas ditutup dari HP lain (mis. pelanggan konfirmasi mobil diterima) -> matikan GPS di HP ini
        if (!remote.isActive && DriverLocationService.runningOrder == remote.orderId) {
            DriverLocationService.stop(c)
        }
        CloudSync.markSynced("tasks", remote, this::taskKey, this::remoteJson)
        appCtx?.let { saveLocal(it) } // lokal saja, jangan dikirim balik
        return true
    }

    private fun persist() {
        val c = appCtx ?: return
        val changed = CloudSync.stamp("tasks", tasks, this::taskKey, this::remoteJson) { t, ts -> t.updatedAt = ts }
        saveLocal(c)
        Repo.save(c) // order.driver ikut tersimpan (dan terkirim ke Firebase)
        CloudSync.push("tasks", changed, this::taskKey, this::remoteJson)
    }

    private fun saveLocal(c: Context) {
        val arr = JSONArray()
        tasks.forEach { arr.put(toJson(it)) }
        c.getSharedPreferences("vertue_driver", Context.MODE_PRIVATE).edit().putString("tasks", arr.toString()).apply()
    }

    private fun toJson(t: DriverTask) = JSONObject()
        .put("orderId", t.orderId)
        .put("kind", t.kind.name)
        .put("driverId", t.driverId)
        .put("phase", t.phase.name)
        .put("takenAt", t.takenAt)
        .put("endedAt", t.endedAt)
        .put("calls", t.calls)
        .put("photos", JSONObject(t.photos as Map<*, *>))
        .put("updatedAt", t.updatedAt)

    private fun fromJson(j: JSONObject): DriverTask {
        val photos = mutableMapOf<String, String>()
        j.optJSONObject("photos")?.let { p ->
            val keys = p.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                photos[k] = p.getString(k)
            }
        }
        return DriverTask(
            orderId = j.getString("orderId"),
            kind = TaskKind.valueOf(j.getString("kind")),
            driverId = j.getString("driverId"),
            phase = Phase.valueOf(j.getString("phase")),
            takenAt = j.getLong("takenAt"),
            endedAt = j.optLong("endedAt", 0L),
            calls = j.optInt("calls", 0),
            photos = photos,
            updatedAt = j.optLong("updatedAt", 0L)
        )
    }

    fun find(orderId: String, kind: TaskKind) = tasks.firstOrNull { it.orderId == orderId && it.kind == kind }

    /** BR-01: satu driver hanya punya satu tugas aktif. */
    fun activeFor(driverId: String) = tasks.firstOrNull { it.driverId == driverId && it.isActive }

    fun history(driverId: String) =
        tasks.filter { it.driverId == driverId && !it.isActive }.sortedByDescending { it.endedAt }.take(5)
    fun tasksOf(driverId: String): List<DriverTask> = tasks.filter { it.driverId == driverId }

    fun count(driverId: String, vararg phases: Phase): Int =
        tasks.count { it.driverId == driverId && it.phase in phases }

    fun historyAll(driverId: String): List<DriverTask> =
        tasks.filter { it.driverId == driverId && !it.isActive }.sortedByDescending { it.endedAt }

    /**
     * Daftar order yang belum diambil siapa pun (tanpa tombol tolak).
     * AUDIT BUG-05: order baru ditawarkan ke Driver HANYA setelah DP 50% terkonfirmasi (o.dpPaid == true),
     * supaya pesanan yang belum dibayar tidak memicu penjemputan kendaraan.
     */
    fun available(): List<Pair<Order, TaskKind>> {
        val out = mutableListOf<Pair<Order, TaskKind>>()
        for (o in Repo.orders) {
            if (!o.isPickup || o.cancelled || o.delivered || !o.dpPaid) continue
            if (o.step == 1 && find(o.id, TaskKind.PICKUP) == null) out.add(o to TaskKind.PICKUP)
            if (o.status == OrderStatus.DELIVERING && find(o.id, TaskKind.RETURN) == null) out.add(o to TaskKind.RETURN)
        }
        return out
    }

    /**
     * AUDIT BUG-10: true bila driver sudah tiba di lokasi pelanggan DAN 5 foto wajib kondisi mobil sudah ada
     * (di HP driver atau sudah tersinkron lewat Firebase). Dipakai pelanggan sebelum boleh konfirmasi serah terima.
     */
    fun pickupPhotosComplete(o: Order): Boolean {
        val t = find(o.id, TaskKind.PICKUP) ?: return false
        if (t.phase == Phase.TO_LOCATION || t.phase == Phase.FAILED) return false
        val done = PHOTO_SLOTS.take(REQUIRED_PHOTOS).count { (key, _) ->
            t.photos[key]?.let { File(it).exists() } == true || PhotoSync.driverPhoto(o.id, key) != null
        }
        return done >= REQUIRED_PHOTOS
    }

    /**
     * AUDIT BUG-11: pelanggan menekan "Mobil sudah diterima". Pesanan ditandai diterima, tugas antar balik driver
     * yang masih aktif ikut ditutup (Phase.DELIVERED) supaya driver bebas, dan data live tracking di Firebase dihapus.
     */
    fun confirmDeliveredByCustomer(o: Order) {
        val t = find(o.id, TaskKind.RETURN)
        if (t != null && t.isActive) deliver(t, o) else Repo.markDelivered(o)
        TrackingRepo.clear(o.id)
    }

    /** Jemput sudah selesai (diserahkan / gagal): tracking driver di sisi pelanggan berhenti. */
    fun isPickupFinished(orderId: String): Boolean {
        val p = find(orderId, TaskKind.PICKUP)?.phase
        return p == Phase.HANDED_OVER || p == Phase.FAILED
    }

    /**
     * AUDIT BUG-14: nomor HP pelanggan yang diisi pada formulir pesanan (format 62xxx).
     * Nomor workshop hanya dipakai sebagai cadangan untuk pesanan lama yang belum menyimpan nomor.
     */
    fun customerPhone(o: Order): String = o.customerPhone.ifBlank { WORKSHOP_PHONE }

    /**
     * AUDIT BUG-12: rata-rata rating pelanggan untuk order yang pernah ditangani driver ini.
     * Mengembalikan (rata-rata, jumlah ulasan) atau null bila belum ada.
     */
    fun ratingSummary(driverId: String): Pair<Double, Int>? {
        val rated = tasks.filter { it.driverId == driverId }
            .map { it.orderId }.distinct()
            .mapNotNull { Repo.find(it) }
            .filter { it.rating > 0 }
        if (rated.isEmpty()) return null
        return rated.map { it.rating }.average() to rated.size
    }

    fun take(o: Order, kind: TaskKind, staff: Staff): DriverTask? {
        if (activeFor(staff.id) != null || find(o.id, kind) != null) return null
        val start = if (kind == TaskKind.PICKUP) Phase.TO_LOCATION else Phase.TO_CUSTOMER
        val t = DriverTask(o.id, kind, staff.id, start, System.currentTimeMillis())
        tasks.add(t)
        o.driver = Driver(staff.name, staff.phone, staff.plate) // tampil di Lacak Pesanan pelanggan
        persist()
        return t
    }

    fun setPhase(t: DriverTask, p: Phase) {
        t.phase = p
        if (!t.isActive) t.endedAt = System.currentTimeMillis()
        persist()
    }

    fun addCall(t: DriverTask) {
        t.calls++
        persist()
    }

    fun setPhoto(t: DriverTask, key: String, path: String) {
        t.photos[key] = path
        persist()
        PhotoSync.upload(t.orderId, "driver", 0, key, path)
    }

    /** Foto lengkap -> antar ke bengkel. Tahap pesanan naik ke 2 (Mobil diterima & inspeksi awal). */
    fun startToWorkshop(t: DriverTask, o: Order) {
        if (o.step == 1) Repo.advance(o)
        t.phase = Phase.TO_WORKSHOP
        persist()
    }

    /** Diserahkan ke montir: tugas selesai, driver bebas. */
    fun handOver(t: DriverTask, o: Order) {
        o.driver = null
        setPhase(t, Phase.HANDED_OVER)
    }

    fun fail(t: DriverTask, o: Order) {
        o.driver = null
        setPhase(t, Phase.FAILED)
    }

    /** Antar balik selesai -> status order Selesai. */
    fun deliver(t: DriverTask, o: Order) {
        Repo.markDelivered(o)
        setPhase(t, Phase.DELIVERED)
    }
}
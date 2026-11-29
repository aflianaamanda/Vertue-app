package id.ac.stmi.vertue

import android.content.Context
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
    val photos: MutableMap<String, String> = mutableMapOf()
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
        } catch (e: Exception) {
        }
    }

    private fun persist() {
        val c = appCtx ?: return
        val arr = JSONArray()
        tasks.forEach { arr.put(toJson(it)) }
        c.getSharedPreferences("vertue_driver", Context.MODE_PRIVATE).edit().putString("tasks", arr.toString()).apply()
        Repo.save(c) // order.driver ikut tersimpan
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
            photos = photos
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
     * Order jemput langsung muncul begitu pelanggan membuat pesanan (tanpa menunggu DP dikonfirmasi admin).
     */
    fun available(): List<Pair<Order, TaskKind>> {
        val out = mutableListOf<Pair<Order, TaskKind>>()
        for (o in Repo.orders) {
            if (!o.isPickup || o.cancelled || o.delivered) continue
            if (o.step == 1 && find(o.id, TaskKind.PICKUP) == null) out.add(o to TaskKind.PICKUP)
            if (o.status == OrderStatus.DELIVERING && find(o.id, TaskKind.RETURN) == null) out.add(o to TaskKind.RETURN)
        }
        return out
    }

    /** Jemput sudah selesai (diserahkan / gagal): tracking driver di sisi pelanggan berhenti. */
    fun isPickupFinished(orderId: String): Boolean {
        val p = find(orderId, TaskKind.PICKUP)?.phase
        return p == Phase.HANDED_OVER || p == Phase.FAILED
    }

    /** TODO: ganti dengan nomor HP customer dari database. Sementara pakai nomor workshop. */
    fun customerPhone(o: Order): String = WORKSHOP_PHONE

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
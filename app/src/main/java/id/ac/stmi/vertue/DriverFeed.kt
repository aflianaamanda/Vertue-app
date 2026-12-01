package id.ac.stmi.vertue

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class FeedKind { DONE, TAKEN, NEXT, NEW }

/** [body] dan [key] dipakai halaman Notifikasi; Linimasa Beranda cukup memakai 4 isian pertama. */
data class FeedItem(
    val time: Long,
    val kind: FeedKind,
    val title: String,
    val timeLabel: String,
    val body: String = "",
    val key: String = ""
)

/** Sumber data Linimasa Hari Ini (Beranda) dan halaman Notifikasi driver. */
object DriverFeed {
    private val loc = Locale("id", "ID")
    private val hm: SimpleDateFormat get() = SimpleDateFormat("HH.mm", loc)
    private val dm: SimpleDateFormat get() = SimpleDateFormat("d MMM, HH.mm", loc)

    private fun sameDay(a: Long, b: Long): Boolean {
        val x = Calendar.getInstance().apply { timeInMillis = a }
        val y = Calendar.getInstance().apply { timeInMillis = b }
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) &&
                x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
    }

    private fun stamp(t: Long): String =
        if (sameDay(t, System.currentTimeMillis())) hm.format(Date(t)) else dm.format(Date(t))

    /** Estimasi tiba untuk tugas yang sedang berjalan (null bila tidak sedang di perjalanan). */
    fun etaLabel(t: DriverTask): String? {
        val minutes = when (t.phase) {
            Phase.TO_LOCATION -> 15
            Phase.TO_WORKSHOP -> 20
            Phase.TO_CUSTOMER -> 30
            else -> return null
        }
        return hm.format(Date(System.currentTimeMillis() + minutes * 60_000L)) + " WIB"
    }

    private fun nextTitle(t: DriverTask) = when (t.phase) {
        Phase.TO_LOCATION -> "Tiba di lokasi jemput"
        Phase.ARRIVED, Phase.PHOTOS -> "Foto kondisi mobil & antar ke workshop"
        Phase.TO_WORKSHOP -> "Tiba di workshop"
        Phase.TO_CUSTOMER -> "Serahkan mobil ke customer"
        else -> ""
    }

    private fun nextItem(t: DriverTask) = FeedItem(
        Long.MAX_VALUE, FeedKind.NEXT, nextTitle(t),
        etaLabel(t)?.let { "Estimasi $it" } ?: "Setelah ini"
    )

    private fun orderTitle(orderId: String) = Repo.find(orderId)?.title ?: ""

    private fun history(driverId: String, todayOnly: Boolean): MutableList<FeedItem> {
        val now = System.currentTimeMillis()
        val out = mutableListOf<FeedItem>()
        DriverStore.tasksOf(driverId).forEach { t ->
            val body = "Order #${t.orderId} · ${orderTitle(t.orderId)}"
            if (!todayOnly || sameDay(t.takenAt, now)) {
                out.add(
                    FeedItem(
                        t.takenAt, FeedKind.TAKEN, "${t.kind.label} #${t.orderId} diterima", stamp(t.takenAt),
                        body = body, key = "taken_${t.orderId}_${t.kind.name}"
                    )
                )
            }
            if (!t.isActive && t.endedAt > 0 && (!todayOnly || sameDay(t.endedAt, now))) {
                out.add(
                    FeedItem(
                        t.endedAt, FeedKind.DONE, "${t.kind.label} #${t.orderId}: ${t.phase.label}", stamp(t.endedAt),
                        body = body, key = "done_${t.orderId}_${t.kind.name}"
                    )
                )
            }
        }
        return out
    }

    /** Linimasa hari ini: urut dari awal, langkah berikutnya di paling bawah. */
    fun today(driverId: String): List<FeedItem> {
        val out = history(driverId, true)
        out.sortBy { it.time }
        DriverStore.activeFor(driverId)?.let { out.add(nextItem(it)) }
        return out
    }

    /** Notifikasi: terbaru di atas, termasuk order baru yang menunggu driver. */
    fun alerts(driverId: String): List<FeedItem> {
        val out = history(driverId, false)
        DriverStore.available().forEach { (o, k) ->
            val isReturn = k == TaskKind.RETURN
            val where = if (isReturn) "Antar ke" else "Jemput di"
            // AUDIT BUG-19: waktu item = saat tiket benar-benar muncul (DP terkonfirmasi / pelunasan lunas),
            // bukan createdAt order yang sudah lampau, sehingga tiket antar balik tampil paling atas.
            val at = if (isReturn) o.deliveringAt.takeIf { it > 0L } ?: o.createdAt
            else o.dpConfirmedAt.takeIf { it > 0L } ?: o.createdAt
            val title = if (isReturn) "Tiket antar balik baru: mobil siap diantar" else "Order jemput baru menunggu driver"
            out.add(
                FeedItem(
                    at, FeedKind.NEW, title, stamp(at),
                    body = "#${o.id} · ${o.title}. $where: ${o.pickupAddress.ifBlank { "-" }}",
                    key = "new_${o.id}_${k.name}"
                )
            )
        }
        return out.sortedByDescending { it.time }
    }

    // ---------------- status dibaca (hanya order baru yang bisa "belum dibaca") ----------------

    private fun prefs(c: Context) = c.getSharedPreferences("vertue_driver_notif", Context.MODE_PRIVATE)
    private fun readKey(driverId: String, key: String) = "r_${driverId}_$key"

    fun isUnread(c: Context, driverId: String, f: FeedItem): Boolean =
        f.kind == FeedKind.NEW && !prefs(c).getBoolean(readKey(driverId, f.key), false)

    fun markRead(c: Context, driverId: String, keys: Collection<String>) {
        val ed = prefs(c).edit()
        keys.forEach { ed.putBoolean(readKey(driverId, it), true) }
        ed.apply()
    }

    fun unreadCount(c: Context, driverId: String): Int =
        alerts(driverId).count { isUnread(c, driverId, it) }
}
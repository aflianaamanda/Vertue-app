package id.ac.stmi.vertue

import android.content.Context

/**
 * Penyimpan status baca & waktu notifikasi (lokal di SharedPreferences).
 */
object NotifStore {
private fun p(c: Context) = c.getSharedPreferences("vertue_notif", Context.MODE_PRIVATE)

// Status yang sifatnya informasi saja: dianggap sudah dibaca sejak awal.
private val informational = setOf(
        OrderStatus.VERIFYING_DP, OrderStatus.VERIFYING_FINAL,
        OrderStatus.COMPLETED, OrderStatus.CANCELLED
)

/** Kunci unik satu notifikasi: berubah saat status (atau tahap pengerjaan) pesanan berubah. */
fun keyOf(o: Order): String =
        "${o.id}:${o.status.name}:${if (o.status == OrderStatus.IN_PROGRESS) o.step else 0}"

fun firstSeen(c: Context, key: String): Long {
    val k = "t_$key"
    val saved = p(c).getLong(k, 0L)
    if (saved != 0L) return saved
    val now = System.currentTimeMillis()
    p(c).edit().putLong(k, now).apply()
    return now
}

fun isUnread(c: Context, o: Order): Boolean =
o.status !in informational && !p(c).getBoolean("r_${keyOf(o)}", false)

fun markRead(c: Context, keys: Collection<String>) {
    val e = p(c).edit()
    keys.forEach { e.putBoolean("r_$it", true) }
    e.apply()
}

fun unreadCount(c: Context): Int = Repo.orders.count { isUnread(c, it) }
}
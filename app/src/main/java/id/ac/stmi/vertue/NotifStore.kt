package id.ac.stmi.vertue

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Satu peristiwa perubahan status pesanan yang tercatat di riwayat notifikasi. */
data class NotifEvent(
    val id: String,
    val orderId: String,
    val status: OrderStatus,
    val step: Int,
    val title: String,
    val body: String,
    val time: Long,
    val seq: Int
)

/**
 * Riwayat notifikasi (lokal di SharedPreferences).
 */
object NotifStore {
    private const val MAX_EVENTS = 300

    private fun p(c: Context) =
        c.getSharedPreferences("vertue_notif", Context.MODE_PRIVATE)

    // Status informasi dianggap sudah dibaca sejak awal.
    private val informational = setOf(
        OrderStatus.WAITING_PRICE,
        OrderStatus.VERIFYING_DP,
        OrderStatus.VERIFYING_FINAL,
        OrderStatus.COMPLETED,
        OrderStatus.CANCELLED
    )

    private fun stepOf(o: Order) =
        if (o.status == OrderStatus.IN_PROGRESS) o.step else 0

    /** Judul dan isi notifikasi untuk keadaan pesanan saat ini. */
    private fun describe(o: Order): Pair<String, String> =
        when (o.status) {
            OrderStatus.WAITING_PRICE ->
                "Menunggu konfirmasi harga" to
                        "Admin Vertue sedang menetapkan harga pasti untuk #${o.id}. Anda akan diberi tahu sebelum bisa membayar DP."

            OrderStatus.WAITING_DP ->
                "Menunggu pembayaran DP" to
                        "Bayar DP ${o.dp.rp()} sebelum ${o.dpDeadline} agar #${o.id} diproses."

            OrderStatus.VERIFYING_DP ->
                "DP sedang diverifikasi" to
                        "Bukti transfer #${o.id} sedang dicek petugas."

            OrderStatus.DP_REJECTED ->
                "Bukti DP ditolak" to
                        "Unggah ulang bukti transfer untuk #${o.id}." + reason(o)

            OrderStatus.IN_PROGRESS ->
                "Tahap: ${Repo.steps[o.step - 1]}" to
                        "Pesanan #${o.id} tahap ${o.step} dari 8."

            OrderStatus.READY ->
                "Mobil kamu siap diambil" to
                        "Pesanan #${o.id} lolos QC. Lunasi ${o.remaining.rp()}."

            OrderStatus.VERIFYING_FINAL ->
                "Pelunasan diverifikasi" to
                        "Bukti pelunasan #${o.id} sedang dicek."

            OrderStatus.FINAL_REJECTED ->
                "Bukti pelunasan ditolak" to
                        "Unggah ulang bukti untuk #${o.id}." + reason(o)

            OrderStatus.DELIVERING ->
                "Mobil sedang diantar" to
                        "Driver mengantar mobil #${o.id} ke alamat Anda."

            OrderStatus.COMPLETED ->
                "Pesanan selesai" to
                        "Pesanan #${o.id} selesai. Terima kasih!"

            OrderStatus.CANCELLED ->
                "Pesanan dibatalkan" to
                        "Pesanan #${o.id} dibatalkan."
        }

    private fun reason(o: Order) =
        if (o.rejectReason.isNotBlank())
            " Alasan: ${o.rejectReason}"
        else ""

    private fun readLog(c: Context): JSONArray =
        try {
            JSONArray(p(c).getString("log", "[]") ?: "[]")
        } catch (e: Exception) {
            JSONArray()
        }

    private fun fromJson(j: JSONObject): NotifEvent? =
        try {
            NotifEvent(
                id = j.getString("id"),
                orderId = j.getString("orderId"),
                status = OrderStatus.valueOf(j.getString("status")),
                step = j.optInt("step", 0),
                title = j.getString("title"),
                body = j.getString("body"),
                time = j.getLong("time"),
                seq = j.getInt("seq")
            )
        } catch (e: Exception) {
            null
        }

    /** Batasi ukuran log lalu simpan. */
    private fun saveLog(c: Context, log: JSONArray, seq: Int) {
        val trimmed = JSONArray()
        val start = maxOf(0, log.length() - MAX_EVENTS)

        for (i in start until log.length()) {
            trimmed.put(log.get(i))
        }

        p(c).edit()
            .putString("log", trimmed.toString())
            .putInt("seq", seq)
            .apply()
    }

    /**
     * Catat keadaan pesanan sebagai peristiwa baru.
     */
    @Synchronized
    fun record(c: Context, o: Order) {
        val log = readLog(c)
        val step = stepOf(o)

        // Peristiwa terakhir untuk pesanan ini.
        for (i in log.length() - 1 downTo 0) {
            val e = log.getJSONObject(i)

            if (e.optString("orderId") == o.id) {
                if (
                    e.optString("status") == o.status.name &&
                    e.optInt("step", 0) == step &&
                    // AUDIT BUG-13: penolakan ulang dengan alasan berbeda tetap dicatat sebagai peristiwa baru
                    e.optString("reason", "") == o.rejectReason.trim()
                ) {
                    return
                }
                break
            }
        }

        val seq = p(c).getInt("seq", 0) + 1
        val (title, body) = describe(o)

        log.put(
            JSONObject()
                .put("id", "e$seq")
                .put("orderId", o.id)
                .put("status", o.status.name)
                .put("step", step)
                .put("title", title)
                .put("body", body)
                .put("reason", o.rejectReason.trim())
                .put("time", System.currentTimeMillis())
                .put("seq", seq)
        )

        saveLog(c, log, seq)
    }

    /**
     * AUDIT BUG-09: harga final dikonfirmasi / total berubah (dari admin web).
     * Dipanggil Repo.mergeRemote() supaya pelanggan tahu nominal pelunasan berubah.
     */
    @Synchronized
    fun recordPrice(c: Context, o: Order) {
        val log = readLog(c)
        val seq = p(c).getInt("seq", 0) + 1

        val title = if (o.priceConfirmed) "Harga final dikonfirmasi" else "Total tagihan diperbarui"
        // AUDIT BUG-07: sebelum DP dibayar, notifikasi harga pasti berisi nominal DP yang harus dibayar
        val body = if (!o.dpPaid)
            "Total #${o.id} kini ${o.total.rp()}. Silakan bayar DP ${o.dp.rp()} sebelum ${o.dpDeadline}."
        else
            "Total #${o.id} kini ${o.total.rp()}. DP ${o.dp.rp()} tidak berubah, " +
                    "sisa pelunasan ${o.remaining.rp()}."

        log.put(
            JSONObject()
                .put("id", "e$seq")
                .put("orderId", o.id)
                .put("status", o.status.name)
                .put("step", stepOf(o))
                .put("title", title)
                .put("body", body)
                .put("time", System.currentTimeMillis())
                .put("seq", seq)
        )

        saveLog(c, log, seq)
    }

    /**
     * Foto progres baru dari montir.
     * Dipanggil saat foto pertama setiap tahap diunggah.
     */
    @Synchronized
    fun recordPhoto(
        c: Context,
        o: Order,
        step: Int,
        stage: String
    ) {
        val log = readLog(c)
        val seq = p(c).getInt("seq", 0) + 1

        log.put(
            JSONObject()
                .put("id", "e$seq")
                .put("orderId", o.id)
                .put("status", OrderStatus.IN_PROGRESS.name)
                .put("step", step)
                .put("title", "Foto progres baru: $stage")
                .put(
                    "body",
                    "Montir mengunggah foto pengerjaan #${o.id}. Lihat di Lacak Pesanan."
                )
                .put("time", System.currentTimeMillis())
                .put("seq", seq)
        )

        saveLog(c, log, seq)
    }

    /** Pastikan keadaan terkini pesanan MILIK AKUN INI sudah tercatat. (AUDIT BUG-13) */
    fun sync(c: Context) {
        Repo.mine().toList().asReversed().forEach { order ->
            record(c, order)
        }
    }

    /** Riwayat milik akun yang sedang login, terbaru di atas. (AUDIT BUG-13) */
    fun events(c: Context): List<NotifEvent> {
        sync(c)

        val mineIds = Repo.mine().map { it.id }.toSet()
        val log = readLog(c)
        val list = mutableListOf<NotifEvent>()

        for (i in 0 until log.length()) {
            fromJson(log.getJSONObject(i))?.let { event ->
                if (event.orderId in mineIds) list.add(event)
            }
        }

        return list.sortedWith(
            compareByDescending<NotifEvent> { it.time }
                .thenByDescending { it.seq }
        )
    }

    fun isUnread(c: Context, e: NotifEvent): Boolean =
        e.status !in informational &&
                !p(c).getBoolean("r_${e.id}", false)

    fun markRead(c: Context, ids: Collection<String>) {
        val ed = p(c).edit()

        ids.forEach { id ->
            ed.putBoolean("r_$id", true)
        }

        ed.apply()
    }

    fun unreadCount(c: Context): Int =
        events(c).count { event ->
            isUnread(c, event)
        }
}
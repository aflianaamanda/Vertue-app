package id.ac.stmi.vertue

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

const val FIRST_WORK_STEP = 3
const val LAST_WORK_STEP = 7

enum class JobState(val label: String) {
    INCOMING("Menuju bengkel"),
    RECEIVE("Siap diterima"),
    START("Siap dikerjakan"),
    WORKING("Dikerjakan")
}

class StageLog(
    val orderId: String,
    val step: Int,
    val montirId: String,
    val teknisi: String,
    val startedAt: Long,
    var endedAt: Long = 0L,
    val photos: MutableList<String> = mutableListOf()
) {
    val isDone: Boolean
        get() = endedAt > 0L
}

object MontirStore {

    private val logs = mutableListOf<StageLog>()
    private var loaded = false
    private var appCtx: Context? = null

    @Synchronized
    fun load(c: Context) {
        appCtx = c.applicationContext

        if (loaded) return
        loaded = true

        val raw = c.getSharedPreferences(
            "vertue_montir",
            Context.MODE_PRIVATE
        ).getString("logs", null) ?: return

        try {
            val arr = JSONArray(raw)

            for (i in 0 until arr.length()) {
                logs.add(fromJson(arr.getJSONObject(i)))
            }
        } catch (e: Exception) {
            logs.clear()
        }
    }

    @Synchronized
    private fun persist() {
        val c = appCtx ?: return
        val arr = JSONArray()

        logs.forEach { item ->
            arr.put(toJson(item))
        }

        c.getSharedPreferences(
            "vertue_montir",
            Context.MODE_PRIVATE
        ).edit()
            .putString("logs", arr.toString())
            .apply()

        Repo.save(c)
    }

    private fun toJson(l: StageLog): JSONObject {
        return JSONObject()
            .put("orderId", l.orderId)
            .put("step", l.step)
            .put("montirId", l.montirId)
            .put("teknisi", l.teknisi)
            .put("startedAt", l.startedAt)
            .put("endedAt", l.endedAt)
            .put("photos", JSONArray(l.photos))
    }

    private fun fromJson(j: JSONObject): StageLog {
        val photos = mutableListOf<String>()
        val photoArray = j.optJSONArray("photos")

        if (photoArray != null) {
            for (i in 0 until photoArray.length()) {
                photos.add(photoArray.getString(i))
            }
        }

        return StageLog(
            orderId = j.getString("orderId"),
            step = j.getInt("step"),
            montirId = j.getString("montirId"),
            teknisi = j.optString("teknisi", ""),
            startedAt = j.getLong("startedAt"),
            endedAt = j.optLong("endedAt", 0L),
            photos = photos
        )
    }

    // ---------------- QUERY ----------------

    fun log(orderId: String, step: Int): StageLog? {
        return logs.firstOrNull { item ->
            item.orderId == orderId && item.step == step
        }
    }

    fun logsOf(montirId: String): List<StageLog> {
        return logs.filter { item ->
            item.montirId == montirId
        }
    }

    fun historyAll(montirId: String): List<StageLog> {
        return logs
            .filter { item ->
                item.montirId == montirId && item.isDone
            }
            .sortedByDescending { item ->
                item.endedAt
            }
    }

    /**
     * Menghitung jumlah order yang benar-benar selesai.
     *
     * Syarat:
     * 1. Catatan pekerjaan berasal dari montir tersebut.
     * 2. Tahap terakhir (tahap 7) sudah selesai.
     * 3. Setiap ID order hanya dihitung satu kali.
     */
    fun doneCount(montirId: String): Int {
        return logs
            .filter { item ->
                item.montirId == montirId &&
                        item.step == LAST_WORK_STEP &&
                        item.isDone
            }
            .distinctBy { item ->
                item.orderId
            }
            .size
    }

    fun photoCount(orderId: String, step: Int): Int {
        return log(orderId, step)?.photos?.count { path ->
            File(path).exists()
        } ?: 0
    }

    /**
     * null = order tidak relevan untuk montir.
     */
    fun state(o: Order): JobState? {
        if (o.cancelled || !o.dpPaid) return null

        val pickup = DriverStore.find(
            o.id,
            TaskKind.PICKUP
        )

        val onTheWay =
            o.isPickup && pickup?.phase == Phase.TO_WORKSHOP

        return when {
            o.step >= 8 -> null

            o.step in FIRST_WORK_STEP..LAST_WORK_STEP ->
                JobState.WORKING

            onTheWay ->
                JobState.INCOMING

            o.step == 1 -> {
                if (
                    !o.isPickup ||
                    pickup?.phase == Phase.HANDED_OVER
                ) {
                    JobState.RECEIVE
                } else {
                    null
                }
            }

            o.step == 2 ->
                JobState.START

            else -> null
        }
    }

    fun jobs(): List<Pair<Order, JobState>> {
        return Repo.orders
            .mapNotNull { order ->
                val jobState = state(order)

                if (jobState != null) {
                    Pair(order, jobState)
                } else {
                    null
                }
            }
            .sortedBy { pair ->
                when (pair.second) {
                    JobState.WORKING -> 0
                    JobState.START -> 1
                    JobState.RECEIVE -> 2
                    JobState.INCOMING -> 3
                }
            }
    }

    // ---------------- AKSI ----------------

    private fun ensureLog(
        o: Order,
        staff: Staff
    ): StageLog {
        val existing = log(o.id, o.step)

        if (existing != null) {
            return existing
        }

        val newLog = StageLog(
            orderId = o.id,
            step = o.step,
            montirId = staff.id,
            teknisi = staff.name,
            startedAt = System.currentTimeMillis()
        )

        logs.add(newLog)
        return newLog
    }

    /**
     * Menambahkan foto progres pekerjaan.
     */
    @Synchronized
    fun addPhoto(
        o: Order,
        staff: Staff,
        path: String
    ) {
        if (o.step !in FIRST_WORK_STEP..LAST_WORK_STEP) return

        val stageLog = ensureLog(o, staff)

        val firstPhoto = stageLog.photos.none { photoPath ->
            File(photoPath).exists()
        }

        if (path !in stageLog.photos) {
            stageLog.photos.add(path)
        }

        persist()

        // Notifikasi pelanggan ketika foto pertama diunggah.
        if (firstPhoto) {
            val context = appCtx

            if (context != null) {
                NotifStore.recordPhoto(
                    context,
                    o,
                    o.step,
                    Repo.steps[o.step - 1]
                )
            }
        }
    }

    @Synchronized
    fun removePhoto(
        o: Order,
        path: String
    ) {
        log(o.id, o.step)?.photos?.remove(path)

        File(path).delete()

        persist()
    }

    /**
     * Maju satu tahap pekerjaan.
     */
    @Synchronized
    fun advance(
        o: Order,
        staff: Staff
    ): Boolean {

        val currentStep = o.step

        val working =
            currentStep in FIRST_WORK_STEP..LAST_WORK_STEP

        val previousLog: StageLog? =
            if (working) {
                ensureLog(o, staff)
            } else {
                null
            }

        // Tahap pengerjaan wajib memiliki minimal satu foto.
        if (working && photoCount(o.id, currentStep) < 1) {
            return false
        }

        // Perbarui tahap order dan notifikasi pelanggan.
        Repo.advance(o)

        if (o.step == currentStep) {
            return false
        }

        val now = System.currentTimeMillis()

        // Tandai tahap sebelumnya selesai.
        previousLog?.endedAt = now

        if (o.step in FIRST_WORK_STEP..LAST_WORK_STEP) {

            logs.add(
                StageLog(
                    orderId = o.id,
                    step = o.step,
                    montirId = staff.id,
                    teknisi = staff.name,
                    startedAt = now
                )
            )

            val infoList = o.info.toMutableList()

            while (infoList.size < 8) {
                infoList.add("")
            }

            infoList[o.step - 1] =
                "Dimulai ${Repo.today()} · Teknisi: ${staff.name}"

            o.info = infoList
        }

        persist()

        return true
    }
}

/**
 * Linimasa beranda dan halaman notifikasi montir.
 */
object MontirFeed {

    private val loc = Locale("id", "ID")

    private val hm: SimpleDateFormat
        get() = SimpleDateFormat("HH.mm", loc)

    private val dm: SimpleDateFormat
        get() = SimpleDateFormat("d MMM, HH.mm", loc)

    private fun sameDay(a: Long, b: Long): Boolean {
        val x = Calendar.getInstance().apply {
            timeInMillis = a
        }

        val y = Calendar.getInstance().apply {
            timeInMillis = b
        }

        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) &&
                x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
    }

    private fun stamp(t: Long): String {
        return if (sameDay(t, System.currentTimeMillis())) {
            hm.format(Date(t))
        } else {
            dm.format(Date(t))
        }
    }

    private fun orderTitle(orderId: String): String {
        return Repo.find(orderId)?.title ?: ""
    }

    private fun history(
        montirId: String,
        todayOnly: Boolean
    ): MutableList<FeedItem> {

        val now = System.currentTimeMillis()
        val out = mutableListOf<FeedItem>()

        MontirStore.logsOf(montirId).forEach { stageLog ->

            val stage = Repo.steps.getOrElse(stageLog.step - 1) {
                "Tahap ${stageLog.step}"
            }

            val body =
                "Order #${stageLog.orderId} · ${orderTitle(stageLog.orderId)}"

            if (
                !todayOnly ||
                sameDay(stageLog.startedAt, now)
            ) {
                out.add(
                    FeedItem(
                        stageLog.startedAt,
                        FeedKind.TAKEN,
                        "Mulai $stage #${stageLog.orderId}",
                        stamp(stageLog.startedAt),
                        body = body,
                        key = "start_${stageLog.orderId}_${stageLog.step}"
                    )
                )
            }

            if (
                stageLog.isDone &&
                (!todayOnly || sameDay(stageLog.endedAt, now))
            ) {
                out.add(
                    FeedItem(
                        stageLog.endedAt,
                        FeedKind.DONE,
                        "$stage selesai #${stageLog.orderId}",
                        stamp(stageLog.endedAt),
                        body = body,
                        key = "done_${stageLog.orderId}_${stageLog.step}"
                    )
                )
            }
        }

        return out
    }

    /**
     * Linimasa hari ini.
     */
    fun today(montirId: String): List<FeedItem> {

        val out = history(montirId, true)

        out.sortBy { item ->
            item.time
        }

        val currentJob = MontirStore.jobs().firstOrNull { pair ->
            pair.second == JobState.WORKING
        }

        if (currentJob != null) {
            val order = currentJob.first

            out.add(
                FeedItem(
                    Long.MAX_VALUE,
                    FeedKind.NEXT,
                    "Selesaikan ${Repo.steps[order.step - 1]} #${order.id}",
                    "Sedang berjalan"
                )
            )
        }

        return out
    }

    /**
     * Notifikasi montir.
     */
    fun alerts(montirId: String): List<FeedItem> {

        val out = history(montirId, false)

        MontirStore.jobs().forEach { pair ->

            val order = pair.first
            val jobState = pair.second

            val handedAt =
                DriverStore.find(
                    order.id,
                    TaskKind.PICKUP
                )?.endedAt?.takeIf { time ->
                    time > 0L
                } ?: order.createdAt

            val title: String? = when (jobState) {
                JobState.INCOMING ->
                    "Mobil sedang diantar ke bengkel"

                JobState.RECEIVE ->
                    "Mobil siap diterima di bengkel"

                JobState.START ->
                    "Mobil siap dikerjakan"

                JobState.WORKING ->
                    null
            }

            if (title != null) {
                out.add(
                    FeedItem(
                        handedAt,
                        FeedKind.NEW,
                        title,
                        stamp(handedAt),
                        body = "#${order.id} · ${order.title}. " +
                                "Mobil: ${order.carModel.ifBlank { "-" }} · " +
                                "${order.plate.ifBlank { "-" }}",
                        key = "new_${order.id}_${jobState.name}"
                    )
                )
            }
        }

        return out.sortedByDescending { item ->
            item.time
        }
    }

    // ---------------- STATUS DIBACA ----------------

    private fun prefs(c: Context) =
        c.getSharedPreferences(
            "vertue_montir_notif",
            Context.MODE_PRIVATE
        )

    private fun readKey(
        montirId: String,
        key: String
    ): String {
        return "r_${montirId}_$key"
    }

    fun isUnread(
        c: Context,
        montirId: String,
        f: FeedItem
    ): Boolean {
        return f.kind == FeedKind.NEW &&
                !prefs(c).getBoolean(
                    readKey(montirId, f.key),
                    false
                )
    }

    fun markRead(
        c: Context,
        montirId: String,
        keys: Collection<String>
    ) {
        val editor = prefs(c).edit()

        keys.forEach { key ->
            editor.putBoolean(
                readKey(montirId, key),
                true
            )
        }

        editor.apply()
    }

    fun unreadCount(
        c: Context,
        montirId: String
    ): Int {
        return alerts(montirId).count { item ->
            isUnread(c, montirId, item)
        }
    }
}
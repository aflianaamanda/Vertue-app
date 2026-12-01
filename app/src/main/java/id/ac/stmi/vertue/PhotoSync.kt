package id.ac.stmi.vertue

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors

/**
 * Foto lewat Firebase Realtime Database sebagai teks base64 di node photos/ (gratis, tanpa Firebase Storage).
 *
 * Kirim  : bukti transfer ("dp"/"final"), foto kondisi mobil ("driver", slot depan/belakang/...),
 *          foto proses montir ("montir", per tahap). Web admin mengunduh dan men-decode-nya.
 * Terima : foto "driver" dan "montir" untuk pesanan yang boleh dilihat HP ini diunduh ke filesDir/synced,
 *          lalu dibaca lewat [driverPhoto] / [montirPhotos]. Foto yang diambil di HP ini sendiri tidak diunduh ulang.
 *
 * Pesanan demo bawaan aplikasi (tanpa customerUid) tidak pernah dikirim.
 */
object PhotoSync {
    private const val DB_URL = "https://vertue-tracking-default-rtdb.asia-southeast1.firebasedatabase.app"
    private const val MAX_PX = 800
    private const val QUALITY = 60

    private val worker = Executors.newSingleThreadExecutor()
    private var appCtx: Context? = null
    private val watched = mutableSetOf<String>()

    private val db get() = FirebaseDatabase.getInstance(DB_URL)

    /** Dipanggil dari CloudSync.start(). */
    fun attach(c: Context) {
        appCtx = c.applicationContext
    }

    // ---------------------------------------------------------------- kirim

    fun upload(orderId: String, kind: String, step: Int, slot: String, path: String) {
        val ctx = appCtx ?: return
        val order = Repo.find(orderId) ?: return
        if (order.customerUid.isEmpty()) return
        worker.execute {
            try {
                val data = encode(path) ?: return@execute
                val now = System.currentTimeMillis()
                val key = "${safe(orderId)}_${kind}_${step}_${safe(slot.ifEmpty { "x" })}_$now"
                // penanda: foto ini milik HP ini, jangan diunduh ulang saat Firebase mengirim kembali
                File(dir(ctx, "synced_own"), key).createNewFile()
                db.getReference("photos").child(key).setValue(
                    mapOf(
                        "orderId" to orderId,
                        "kind" to kind,
                        "step" to step,
                        "slot" to slot,
                        "data" to data,
                        "createdAt" to now
                    )
                )
            } catch (e: Exception) {
                // gagal kirim: foto tetap ada di HP, tidak mengganggu alur aplikasi
            }
        }
    }

    // ---------------------------------------------------------------- terima

    /** Pantau foto driver dan montir milik satu pesanan (sekali per pesanan). */
    @Synchronized
    fun watch(c: Context, orderId: String) {
        if (orderId.isEmpty() || !watched.add(orderId)) return
        val app = c.applicationContext
        for (kind in listOf("driver", "montir")) {
            val prefix = "${safe(orderId)}_${kind}_"
            db.getReference("photos").orderByKey().startAt(prefix).endAt(prefix + "\uf8ff")
                .addChildEventListener(object : ChildEventListener {
                    override fun onChildAdded(s: DataSnapshot, prev: String?) = receive(app, s)
                    override fun onChildChanged(s: DataSnapshot, prev: String?) {}
                    override fun onChildRemoved(s: DataSnapshot) {}
                    override fun onChildMoved(s: DataSnapshot, prev: String?) {}
                    override fun onCancelled(e: DatabaseError) {}
                })
        }
    }

    private fun receive(app: Context, s: DataSnapshot) {
        val key = s.key ?: return
        val m = s.value as? Map<*, *> ?: return
        val kind = m["kind"] as? String ?: return
        if (kind != "driver" && kind != "montir") return
        val data = m["data"] as? String ?: return
        val created = (m["createdAt"] as? Number)?.toLong() ?: 0L
        worker.execute {
            try {
                if (File(dir(app, "synced_own"), key).exists()) return@execute
                val target = File(dir(app, "synced"), "$key.jpg")
                if (target.exists()) return@execute
                val bytes = Base64.decode(data, Base64.NO_WRAP)
                // isi harus JPEG
                if (bytes.size < 100 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return@execute
                val tmp = File(target.parentFile, "$key.tmp")
                tmp.writeBytes(bytes)
                if (created > 0L) tmp.setLastModified(created)
                tmp.renameTo(target)
                CloudSync.onRemoteChange?.invoke()
            } catch (e: Exception) {
                // foto rusak / penyimpanan penuh: dilewati
            }
        }
    }

    private class Synced(val orderId: String, val kind: String, val step: Int, val slot: String, val ts: Long, val file: File)

    /** Nama berkas: {orderId}_{kind}_{step}_{slot}_{ts}.jpg */
    private fun synced(orderId: String, kind: String): List<Synced> {
        val ctx = appCtx ?: return emptyList()
        val files = File(ctx.filesDir, "synced").listFiles { f -> f.name.endsWith(".jpg") } ?: return emptyList()
        val wanted = safe(orderId)
        val out = mutableListOf<Synced>()
        for (f in files) {
            val parts = f.name.removeSuffix(".jpg").split("_")
            if (parts.size < 5) continue
            val ts = parts[parts.size - 1].toLongOrNull() ?: continue
            val step = parts[parts.size - 3].toIntOrNull() ?: continue
            if (parts[parts.size - 4] != kind) continue
            if (parts.subList(0, parts.size - 4).joinToString("_") != wanted) continue
            out.add(Synced(orderId, kind, step, parts[parts.size - 2], ts, f))
        }
        return out
    }

    /** Foto kondisi mobil dari HP driver untuk satu sisi (yang terbaru). Null bila belum ada. */
    fun driverPhoto(orderId: String, slot: String): String? =
        synced(orderId, "driver").filter { it.slot == slot }.maxByOrNull { it.ts }?.file?.absolutePath

    /** Foto proses dari HP montir untuk satu tahap, urut dari yang terlama. */
    fun montirPhotos(orderId: String, step: Int): List<String> =
        synced(orderId, "montir").filter { it.step == step }.sortedBy { it.ts }.map { it.file.absolutePath }

    // ---------------------------------------------------------------- util

    private fun dir(c: Context, name: String): File = File(c.filesDir, name).apply { mkdirs() }

    /** JPEG maks 800 px, kualitas 60% -> sekitar 50-100 KB, lalu base64 tanpa baris baru. */
    private fun encode(path: String): String? {
        if (!File(path).exists()) return null
        val bmp = PhotoUtil.thumb(path, MAX_PX) ?: return null
        val longest = maxOf(bmp.width, bmp.height)
        val scaled = if (longest > MAX_PX) {
            val r = MAX_PX.toFloat() / longest
            Bitmap.createScaledBitmap(bmp, (bmp.width * r).toInt(), (bmp.height * r).toInt(), true)
        } else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** Key Firebase tidak boleh memuat . # $ [ ] / */
    private fun safe(s: String) = s.replace(Regex("[.#\\$\\[\\]/]"), "_")
}

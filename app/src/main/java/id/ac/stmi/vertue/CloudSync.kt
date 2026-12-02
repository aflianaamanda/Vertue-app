package id.ac.stmi.vertue

import android.content.Context
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.google.firebase.database.FirebaseDatabase
import org.json.JSONArray
import org.json.JSONObject

/**
 * Sinkronisasi pesanan antara HP (pelanggan / driver / montir) dan Firebase Realtime Database.
 * Node: orders/{orderId}. Web admin membaca dan menulis node yang sama lewat REST.
 *
 * Aturan:
 *  - Last-write-wins per pesanan, pembandingnya field `updatedAt` (ms).
 *  - Pesanan tanpa customerUid (data demo bawaan aplikasi) TIDAK pernah dikirim.
 *  - Pelanggan hanya menerima pesanan miliknya; petugas (driver/montir) menerima semua. Admin hanya di web.
 */
object CloudSync {
    private const val DB_URL = "https://vertue-tracking-default-rtdb.asia-southeast1.firebasedatabase.app"

    private val db get() = FirebaseDatabase.getInstance(DB_URL)

    /** Tanda tangan JSON (tanpa updatedAt) terakhir yang sudah sama dengan di Firebase. */
    private val lastSig = mutableMapOf<String, String>()

    /** Salinan terakhir semua pesanan di Firebase, dipakai ulang saat sesi login berubah. */
    private val remoteCache = mutableMapOf<String, JSONObject>()

    private var started = false
    private var listener: ChildEventListener? = null

    /** Dipanggil UI bila data pesanan berubah dari Firebase (opsional dipakai Activity). */
    @Volatile var onRemoteChange: (() -> Unit)? = null

    /** Aman dipanggil berkali-kali (mis. dari BaseActivity.onCreate). */
    fun start(c: Context) {
        val app = c.applicationContext
        PhotoSync.attach(app)
        if (started) {
            // sesi mungkin baru berganti: terapkan ulang cache dengan filter yang baru
            remoteCache.values.toList().forEach { applyRemote(app, it) }
            return
        }
        started = true
        val l = object : ChildEventListener {
            override fun onChildAdded(s: DataSnapshot, prev: String?) = handle(app, s)
            override fun onChildChanged(s: DataSnapshot, prev: String?) = handle(app, s)
            override fun onChildRemoved(s: DataSnapshot) {
                s.key?.let { remoteCache.remove(it) }
            }
            override fun onChildMoved(s: DataSnapshot, prev: String?) {}
            override fun onCancelled(e: DatabaseError) {}
        }
        listener = l
        db.getReference("orders").addChildEventListener(l)

        // Tugas driver dan log tahap montir: dibagi ke semua perangkat
        listenNode(app, "tasks") { ctx, j -> DriverStore.mergeRemote(ctx, j) }
        listenNode(app, "stages") { ctx, j -> MontirStore.mergeRemote(ctx, j) }

        // Daftar petugas dari web admin (login driver/montir memakai data ini)
        db.getReference("staff").addValueEventListener(object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                StaffStore.mergeRemote(app, (s.value as? Map<*, *>) ?: emptyMap<Any, Any>())
            }
            override fun onCancelled(e: DatabaseError) {}
        })
    }

    /** Kirim profil akun pelanggan yang sedang login ke customers/{uid} (tanpa kata sandi). */
    fun pushCustomer(c: Context) {
        val uid = Session.uid(c)
        if (uid == "default") return
        try {
            db.getReference("customers").child(uid).setValue(
                mapOf(
                    "uid" to uid,
                    "name" to Session.name(c),
                    "email" to Session.email(c),
                    "phone" to Session.phone(c),
                    "address" to Session.address(c),
                    "updatedAt" to System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
        }
    }

    private fun handle(app: Context, s: DataSnapshot) {
        val key = s.key ?: return
        val map = s.value as? Map<*, *> ?: return
        val json = try { JSONObject(map) } catch (e: Exception) { return }
        if (!json.has("id")) json.put("id", key)
        remoteCache[key] = json
        applyRemote(app, json)
    }

    private fun applyRemote(app: Context, json: JSONObject) {
        val owner = json.optString("customerUid", "")
        val allowed = StaffSession.isLoggedIn(app) ||
                (owner.isNotEmpty() && owner == Session.uid(app))
        if (!allowed) return
        PhotoSync.watch(app, json.optString("id", "")) // unduh foto driver/montir untuk pesanan ini
        if (Repo.mergeRemote(app, json)) onRemoteChange?.invoke()
    }

    // ------------------------- dari Repo.save() -------------------------

    /** Pesanan yang berubah sejak push terakhir: beri updatedAt baru. Dipanggil SEBELUM menulis prefs lokal. */
    fun stamp(orders: List<Order>): List<Order> {
        val now = System.currentTimeMillis()
        val changed = mutableListOf<Order>()
        for (o in orders) {
            if (o.customerUid.isEmpty()) continue
            if (signature(o) == lastSig[o.id]) continue
            o.updatedAt = now
            changed.add(o)
        }
        return changed
    }

    /** Kirim pesanan hasil stamp() ke Firebase. */
    fun push(changed: List<Order>) {
        for (o in changed) {
            val sig = signature(o)
            lastSig[o.id] = sig
            try {
                db.getReference("orders").child(safeKey(o.id)).setValue(toMap(Repo.orderToJson(o)))
            } catch (e: Exception) {
                lastSig.remove(o.id) // coba lagi pada save berikutnya
            }
        }
    }

    // ------------------------- generik: tasks/ dan stages/ -------------------------

    private val sigs = mutableMapOf<String, String>()

    private fun <T> sig(json: (T) -> JSONObject, item: T): String =
        json(item).apply { remove("updatedAt") }.toString()

    /** Item yang berubah sejak push terakhir: beri updatedAt baru. Panggil SEBELUM menulis prefs lokal. */
    fun <T> stamp(node: String, items: List<T>, key: (T) -> String, json: (T) -> JSONObject, setTs: (T, Long) -> Unit): List<T> {
        val now = System.currentTimeMillis()
        val out = mutableListOf<T>()
        for (item in items) {
            if (sig(json, item) == sigs["$node/${key(item)}"]) continue
            setTs(item, now)
            out.add(item)
        }
        return out
    }

    fun <T> push(node: String, changed: List<T>, key: (T) -> String, json: (T) -> JSONObject) {
        for (item in changed) {
            val k = key(item)
            sigs["$node/$k"] = sig(json, item)
            try {
                db.getReference(node).child(safeKey(k)).setValue(toMap(json(item)))
            } catch (e: Exception) {
                sigs.remove("$node/$k")
            }
        }
    }

    fun <T> markSynced(node: String, item: T, key: (T) -> String, json: (T) -> JSONObject) {
        sigs["$node/${key(item)}"] = sig(json, item)
    }

    private fun listenNode(app: Context, node: String, onItem: (Context, JSONObject) -> Boolean) {
        val l = object : ChildEventListener {
            private fun h(s: DataSnapshot) {
                val map = s.value as? Map<*, *> ?: return
                val json = try { JSONObject(map) } catch (e: Exception) { return }
                if (onItem(app, json)) onRemoteChange?.invoke()
            }
            override fun onChildAdded(s: DataSnapshot, prev: String?) = h(s)
            override fun onChildChanged(s: DataSnapshot, prev: String?) = h(s)
            override fun onChildRemoved(s: DataSnapshot) {}
            override fun onChildMoved(s: DataSnapshot, prev: String?) {}
            override fun onCancelled(e: DatabaseError) {}
        }
        db.getReference(node).addChildEventListener(l)
    }

    /** Dipanggil Repo setelah menggabungkan data remote, supaya tidak dikirim balik. */
    fun markSynced(o: Order) {
        lastSig[o.id] = signature(o)
    }

    private fun signature(o: Order): String =
        Repo.orderToJson(o).apply { remove("updatedAt") }.toString()

    private fun safeKey(id: String) = id.replace(Regex("[.#\\$\\[\\]/]"), "_")

    // ------------------------- util JSON -> Map -------------------------

    private fun toMap(j: JSONObject): Map<String, Any?> {
        val out = HashMap<String, Any?>()
        val it = j.keys()
        while (it.hasNext()) {
            val k = it.next()
            val v = j.get(k)
            if (v == JSONObject.NULL) continue // dihapus di Firebase
            out[k] = conv(v)
        }
        return out
    }

    private fun conv(v: Any?): Any? = when (v) {
        is JSONObject -> toMap(v)
        is JSONArray -> (0 until v.length()).map { conv(v.get(it)) }
        else -> v
    }
}
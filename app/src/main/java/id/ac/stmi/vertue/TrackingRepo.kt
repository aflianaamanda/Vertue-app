package id.ac.stmi.vertue

import android.location.Location
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener

/** Satu titik posisi driver yang dibaca pelanggan. */
data class DriverPoint(
    val lat: Double,
    val lng: Double,
    val speedMs: Float,
    val ts: Long,
    val phase: String,
    val active: Boolean,
    val destLat: Double?,
    val destLng: Double?,
    val destLabel: String,
    val driverName: String,
    val driverPhone: String,
    val driverPlate: String,
    val bearing: Float = 0f,   // arah hadap (derajat 0-360), untuk panah di marker
    val accuracy: Float = 0f   // akurasi GPS dalam meter
)

/**
 * Jembatan real-time driver <-> pelanggan lewat Firebase Realtime Database.
 * Data disimpan di: tracking/{orderId}
 */
object TrackingRepo {

    /** URL Realtime Database project vertue-tracking (region Singapore). */
    private const val DB_URL = "https://vertue-tracking-default-rtdb.asia-southeast1.firebasedatabase.app"

    private val db: FirebaseDatabase
        get() = if (DB_URL.isBlank()) FirebaseDatabase.getInstance() else FirebaseDatabase.getInstance(DB_URL)

    private var offsetMs = 0L
    private var offsetListening = false

    /** Firebase tidak mengizinkan . # $ [ ] / di dalam key. */
    private fun key(orderId: String) = orderId.replace(Regex("[.#\\$\\[\\]/]"), "_")

    private fun ref(orderId: String): DatabaseReference = db.getReference("tracking").child(key(orderId))

    /** Waktu server (dikoreksi selisih jam HP), dipakai untuk mendeteksi sinyal driver putus. */
    fun serverNow() = System.currentTimeMillis() + offsetMs

    private fun ensureOffset() {
        if (offsetListening) return
        offsetListening = true
        db.getReference(".info/serverTimeOffset").addValueEventListener(object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                offsetMs = (s.value as? Number)?.toLong() ?: 0L
            }
            override fun onCancelled(e: DatabaseError) {}
        })
    }

    // ------------------------- SISI DRIVER -------------------------

    fun start(
        orderId: String,
        phase: String,
        destLat: Double?,
        destLng: Double?,
        destLabel: String,
        driverName: String = "",
        driverPhone: String = "",
        driverPlate: String = ""
    ) {
        val r = ref(orderId)
        // Kalau aplikasi driver mati / koneksi putus, pelanggan otomatis tahu
        r.child("active").onDisconnect().setValue(false)
        r.updateChildren(
            mapOf(
                "phase" to phase,
                "active" to true,
                "destLabel" to destLabel,
                "destLat" to destLat, // null = dihapus
                "destLng" to destLng,
                "driverName" to driverName,
                "driverPhone" to driverPhone,
                "driverPlate" to driverPlate
            )
        )
    }

    fun push(orderId: String, loc: Location) {
        ref(orderId).updateChildren(
            mapOf(
                "lat" to loc.latitude,
                "lng" to loc.longitude,
                "speed" to (if (loc.hasSpeed()) loc.speed else 0f).toDouble(),
                "bearing" to (if (loc.hasBearing()) loc.bearing else 0f).toDouble(),
                "accuracy" to (if (loc.hasAccuracy()) loc.accuracy else 0f).toDouble(),
                "ts" to ServerValue.TIMESTAMP
            )
        )
    }

    fun setActive(orderId: String, active: Boolean) {
        ref(orderId).child("active").setValue(active)
    }

    fun clear(orderId: String) {
        ref(orderId).removeValue()
    }

    // ------------------------- SISI PELANGGAN -------------------------

    /** Dengarkan posisi driver. Mengembalikan fungsi untuk berhenti mendengarkan. */
    fun observe(orderId: String, onData: (DriverPoint?) -> Unit): () -> Unit {
        ensureOffset()
        val r = ref(orderId)
        val l = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val lat = (s.child("lat").value as? Number)?.toDouble()
                val lng = (s.child("lng").value as? Number)?.toDouble()
                if (lat == null || lng == null) {
                    onData(null)
                    return
                }
                onData(
                    DriverPoint(
                        lat = lat,
                        lng = lng,
                        speedMs = (s.child("speed").value as? Number)?.toFloat() ?: 0f,
                        ts = (s.child("ts").value as? Number)?.toLong() ?: 0L,
                        phase = s.child("phase").value as? String ?: "",
                        active = s.child("active").value as? Boolean ?: false,
                        destLat = (s.child("destLat").value as? Number)?.toDouble(),
                        destLng = (s.child("destLng").value as? Number)?.toDouble(),
                        destLabel = s.child("destLabel").value as? String ?: "",
                        driverName = s.child("driverName").value as? String ?: "",
                        driverPhone = s.child("driverPhone").value as? String ?: "",
                        driverPlate = s.child("driverPlate").value as? String ?: "",
                        bearing = (s.child("bearing").value as? Number)?.toFloat() ?: 0f,
                        accuracy = (s.child("accuracy").value as? Number)?.toFloat() ?: 0f
                    )
                )
            }

            override fun onCancelled(e: DatabaseError) {
                onData(null)
            }
        }
        r.addValueEventListener(l)
        return { r.removeEventListener(l) }
    }
}
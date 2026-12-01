package id.ac.stmi.vertue

import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.os.Handler
import android.os.Looper
import java.util.Locale

/**
 * Titik Vertue Concept - Jl. Danau Sunter Utara No.6 (Blok J12 No.6), Sunter Agung, Jakarta Utara.
 * Kalau titik di peta terasa geser, buka Google Maps -> tekan lama tepat di depan workshop
 * -> salin angka koordinatnya ke sini.
 */
const val WORKSHOP_LAT = -6.1376239
const val WORKSHOP_LNG = 106.8726673

object Geo {
    /**
     * true  = tombol "Sudah sampai di workshop" selalu aktif (hanya untuk testing sementara).
     * false = tombol hanya aktif kalau GPS driver sudah dalam radius [ARRIVE_RADIUS_M] dari workshop.
     * AUDIT BUG-13: default false. Untuk uji di rumah, pakai lokasi palsu (mock location) di emulator,
     * jangan mengubah flag ini menjadi true pada build yang diserahkan.
     */
    const val DEMO_MODE = false

    const val ARRIVE_RADIUS_M = 150f

    fun distance(aLat: Double, aLng: Double, bLat: Double, bLng: Double): Float {
        val r = FloatArray(1)
        Location.distanceBetween(aLat, aLng, bLat, bLng, r)
        return r[0]
    }

    /** Ubah alamat teks jadi koordinat. Hasil null kalau alamat tidak ditemukan / tidak ada internet. */
    @Suppress("DEPRECATION")
    fun geocode(c: Context, address: String, onResult: (Pair<Double, Double>?) -> Unit) {
        val app = c.applicationContext
        Thread {
            val res: Pair<Double, Double>? = try {
                if (address.isBlank() || !Geocoder.isPresent()) null
                else Geocoder(app, Locale("id", "ID"))
                    .getFromLocationName(address, 1)
                    ?.firstOrNull()
                    ?.let { it.latitude to it.longitude }
            } catch (e: Exception) {
                null
            }
            Handler(Looper.getMainLooper()).post { onResult(res) }
        }.start()
    }

    fun formatDistance(meters: Float): String =
        if (meters < 1000f) "${meters.toInt()} m" else String.format(Locale("id", "ID"), "%.1f km", meters / 1000f)
}
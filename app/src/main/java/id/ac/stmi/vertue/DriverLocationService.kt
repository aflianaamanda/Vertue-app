package id.ac.stmi.vertue

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/** Penyiar posisi GPS ke layar-layar di HP driver (peta di Beranda & Tugas). Semua di main thread. */
object LocationBus {
    var last: Location? = null
    private val listeners = mutableListOf<(Location) -> Unit>()

    fun add(l: (Location) -> Unit) {
        listeners.add(l)
        last?.let(l)
    }

    fun remove(l: (Location) -> Unit) {
        listeners.remove(l)
    }

    fun emit(loc: Location) {
        last = loc
        listeners.toList().forEach { it(loc) }
    }
}

/**
 * Foreground service: tetap mengirim lokasi driver ke Firebase walau layar mati / aplikasi di background.
 * Memunculkan notifikasi "Live tracking aktif" (aturan wajib Android).
 */
class DriverLocationService : Service() {

    private lateinit var client: FusedLocationProviderClient
    private var orderId: String? = null

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            // Proses semua titik yang masuk (bukan hanya yang terakhir) supaya tidak ada gerakan yang terlewat
            for (loc in result.locations) {
                LocationBus.emit(loc)
                orderId?.let { TrackingRepo.push(it, loc) }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        client = LocationServices.getFusedLocationProviderClient(this)
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val oid = intent?.getStringExtra(EXTRA_ORDER)
        val kind = intent?.getStringExtra(EXTRA_KIND).orEmpty()
        val phase = intent?.getStringExtra(EXTRA_PHASE).orEmpty()

        // Wajib memanggil startForeground secepatnya setelah startForegroundService()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(oid ?: "-", kind), type)

        if (oid == null || !hasPermission()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val destLat = intent.getDoubleExtra(EXTRA_DEST_LAT, Double.NaN).takeUnless { it.isNaN() }
        val destLng = intent.getDoubleExtra(EXTRA_DEST_LNG, Double.NaN).takeUnless { it.isNaN() }
        val destLabel = intent.getStringExtra(EXTRA_DEST_LABEL).orEmpty()

        client.removeLocationUpdates(callback)
        orderId = oid
        runningOrder = oid
        runningPhase = phase

        // Data driver ikut dikirim supaya HP pelanggan bisa menampilkan nama, plat, dan tombol telepon
        val st = StaffSession.current(this)
        TrackingRepo.start(
            oid, phase, destLat, destLng, destLabel,
            st?.name.orEmpty(), st?.phone.orEmpty(), st?.plate.orEmpty()
        )

        // Real-time: update tiap ~1 detik, tanpa batas jarak minimum (gerakan sekecil apa pun ikut terkirim)
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .setMinUpdateDistanceMeters(0f)
            .setWaitForAccurateLocation(false)
            .build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        client.removeLocationUpdates(callback)
        runningOrder = null
        runningPhase = null
        LocationBus.last = null
        super.onDestroy()
    }

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun buildNotification(orderId: String, kind: String): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Live tracking driver", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, DriverTaskActivity::class.java)
                .putExtra("orderId", orderId)
                .putExtra("kind", kind)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_truck)
            .setContentTitle("Live tracking aktif")
            .setContentText("Lokasi Anda dibagikan ke pelanggan · Order #$orderId")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "vertue_tracking"
        private const val NOTIF_ID = 4101
        private const val EXTRA_ORDER = "orderId"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_PHASE = "phase"
        private const val EXTRA_DEST_LAT = "destLat"
        private const val EXTRA_DEST_LNG = "destLng"
        private const val EXTRA_DEST_LABEL = "destLabel"

        @Volatile var runningOrder: String? = null
        @Volatile var runningPhase: String? = null

        fun start(
            c: Context, orderId: String, kind: String, phase: String,
            destLat: Double?, destLng: Double?, destLabel: String
        ) {
            val i = Intent(c, DriverLocationService::class.java)
                .putExtra(EXTRA_ORDER, orderId)
                .putExtra(EXTRA_KIND, kind)
                .putExtra(EXTRA_PHASE, phase)
                .putExtra(EXTRA_DEST_LAT, destLat ?: Double.NaN)
                .putExtra(EXTRA_DEST_LNG, destLng ?: Double.NaN)
                .putExtra(EXTRA_DEST_LABEL, destLabel)
            ContextCompat.startForegroundService(c, i)
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, DriverLocationService::class.java))
        }
    }
}
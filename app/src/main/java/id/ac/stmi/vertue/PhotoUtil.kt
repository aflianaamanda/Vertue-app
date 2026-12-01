package id.ac.stmi.vertue

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream

/** Fungsi foto yang dipakai bersama: foto kondisi mobil (driver), foto profil, dan tampilan di sisi pelanggan. */
object PhotoUtil {

    /** Baca foto dari file, diperkecil + rotasinya diperbaiki. */
    fun thumb(path: String, target: Int = 320): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= target && bounds.outHeight / (sample * 2) >= target) sample *= 2
        val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val deg = try {
            rotationOf(ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
        } catch (e: Exception) {
            0f
        }
        if (deg == 0f) return bmp
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg) }, true)
    }

    /** Foto profil dari galeri -> disimpan ke [dest] (maks 800 px). Mengembalikan false bila gagal. */
    fun saveAvatar(c: Context, uri: Uri, dest: File): Boolean {
        return try {
            val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
            var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return false

            val degrees = rotationOfBytes(bytes)
            if (degrees != 0f) {
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
            }

            val longest = maxOf(bmp.width, bmp.height)
            if (longest > 800) {
                val ratio = 800f / longest
                bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
            }
            FileOutputStream(dest).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 90, out) }
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * AUDIT BUG-18: kompres foto hasil kamera SEGERA setelah diambil.
     * Foto di [path] diperkecil (sisi terpanjang maks [maxPx]), rotasi EXIF diterapkan, lalu ditimpa
     * sebagai JPEG berkualitas [quality]. Mengembalikan false bila berkas tidak bisa dibaca.
     */
    fun compressInPlace(path: String, maxPx: Int = 1280, quality: Int = 85): Boolean {
        return try {
            val file = File(path)
            if (!file.exists()) return false

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
            var bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return false

            val deg = try {
                rotationOf(ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
            } catch (e: Exception) {
                0f
            }
            if (deg != 0f) {
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg) }, true)
            }

            val longest = maxOf(bmp.width, bmp.height)
            if (longest > maxPx) {
                val ratio = maxPx.toFloat() / longest
                bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
            }
            FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, quality, out) }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun loadAvatar(file: File): Bitmap? =
        if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null

    private fun rotationOfBytes(bytes: ByteArray): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0f
        return try {
            rotationOf(ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
        } catch (e: Exception) {
            0f
        }
    }

    private fun rotationOf(orientation: Int): Float = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
}
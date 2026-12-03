package id.ac.stmi.vertue

import androidx.annotation.DrawableRes

const val VERTUE_WA = "6288999999977"

/**
 * label = nama pendek yang tampil di bawah ikon pada kotak layanan.
 * icon  = ikon khusus untuk layanan tersebut.
 */
data class CatalogItem(
    val category: String,
    val name: String,
    val label: String,
    @DrawableRes val icon: Int,
    val desc: String,
    val price: String
) {
    /** Layanan yang harganya dikonsultasikan dulu dengan workshop. */
    val isConsult: Boolean get() = price.contains("Konsultasi", ignoreCase = true)

    /** Angka terendah dari rentang harga katalog, dipakai sebagai dasar DP estimasi. 0 = konsultasi. */
    val basePrice: Long
        get() {
            if (isConsult) return 0L
            // AUDIT BUG-05: angka pertama boleh berisi pemisah ribuan (1.500.000) atau desimal (2,5 / 2.5)
            val token = Regex("""\d+(?:[.,]\d+)*""").find(price)?.value ?: return 0L
            val cleaned = if (Regex("""\d{1,3}(\.\d{3})+""").matches(token)) {
                token.replace(".", "")          // titik = pemisah ribuan
            } else {
                token.replace(',', '.')          // koma/titik = desimal
            }
            val amount = cleaned.toDoubleOrNull() ?: return 0L
            val multiplier = when {
                price.contains("jt", ignoreCase = true) -> 1_000_000.0
                price.contains("rb", ignoreCase = true) -> 1_000.0
                else -> 1.0
            }
            return Math.round(amount * multiplier)
        }
}

object Catalog {
    val categories = listOf("Semua", "Jok", "Panel & Setir", "Plafon & Karpet", "Fitur & Custom", "Restorasi")

    val items = listOf(
        CatalogItem("Jok", "Retrim Jok Kulit Sintetis", "Jok Sintetis", R.drawable.svc_seat_synth,
            "Pelapisan ulang jok dengan kulit sintetis buatan lokal.", "±Rp5 – 7 jt"),
        CatalogItem("Jok", "Retrim Jok Kulit Asli Impor", "Jok Kulit Asli", R.drawable.svc_seat_real,
            "Mobil 2 baris sekitar Rp10 jt, mobil 3 baris sekitar Rp13 jt.", "±Rp10 – 13 jt"),
        CatalogItem("Jok", "Pilihan Bahan Pelapis", "Pilihan Bahan", R.drawable.svc_material,
            "Semi, microfiber, autoleder, Wollsdorf, dan half leather.", "Rp4 – 10 jt"),
        CatalogItem("Jok", "Kulit Aircraft", "Kulit Aircraft", R.drawable.svc_aircraft,
            "Tahan api hingga 900°C dan sekitar 30% lebih ringan dari kulit biasa.", "Konsultasi"),
        CatalogItem("Jok", "Busa Latex", "Busa Latex", R.drawable.svc_latex,
            "Jok lebih empuk, termasuk penyesuaian sudut sandaran belakang.", "Konsultasi"),

        CatalogItem("Panel & Setir", "Setir & Shift-Knob", "Setir & Knob", R.drawable.svc_steering,
            "Perbaikan dan pelapisan ulang setir, shift-knob, dan covernya.", "Mulai ±Rp2 jt"),
        CatalogItem("Panel & Setir", "Dasbor & Panel Trimming", "Dasbor & Panel", R.drawable.svc_dashboard,
            "Pelapisan dasbor dan panel trimming dengan kulit atau fabric.", "Mulai ±Rp2 jt"),
        CatalogItem("Panel & Setir", "Pilar A-B-C", "Pilar A-B-C", R.drawable.svc_pillar,
            "Pelapisan ulang pilar depan, tengah, dan belakang.", "Mulai ±Rp2 jt"),
        CatalogItem("Panel & Setir", "Door Trim", "Door Trim", R.drawable.svc_door,
            "Pelapisan dan perbaikan panel pintu, termasuk model vakum.", "Konsultasi"),

        CatalogItem("Plafon & Karpet", "Plafon", "Plafon", R.drawable.svc_roof,
            "Penggantian dan pelapisan ulang plafon.", "Konsultasi"),
        CatalogItem("Plafon & Karpet", "Karpet Dasar & Floor Mat", "Karpet & Mat", R.drawable.svc_carpet,
            "Karpet dasar dan floor mat sesuai ukuran mobil.", "Konsultasi"),
        CatalogItem("Plafon & Karpet", "Gorden", "Gorden", R.drawable.svc_curtain,
            "Gorden interior untuk kenyamanan penumpang.", "Konsultasi"),

        CatalogItem("Fitur & Custom", "Jok Elektrik", "Jok Elektrik", R.drawable.svc_electric_seat,
            "Maju-mundur dan reclining elektrik. Contoh pengerjaan Innova Zenix. Bahan pelapis dipilih terpisah.", "±Rp34 jt"),
        CatalogItem("Fitur & Custom", "Pilot Seat", "Pilot Seat", R.drawable.svc_pilot_seat,
            "Dilengkapi memory seat, pijat, wireless charging, ambient light, dan meja lipat.", "Konsultasi"),
        CatalogItem("Fitur & Custom", "Custom Bagasi & Konsol", "Bagasi & Konsol", R.drawable.svc_trunk,
            "Pembuatan bagasi dan konsol tengah sesuai kebutuhan.", "Konsultasi"),
        CatalogItem("Fitur & Custom", "Interior Custom dari Nol", "Interior Custom", R.drawable.svc_custom,
            "Pengerjaan lengkap untuk mobil kosong: plafon, jok, door trim, dan karpet.", "Konsultasi"),

        CatalogItem("Restorasi", "Reparasi Jok & Door Trim", "Reparasi Jok", R.drawable.svc_repair,
            "Perbaikan kulit yang rusak. Elemen heater jok bisa terdampak, tetapi tidak memengaruhi elektrikal mobil.", "Konsultasi"),
        CatalogItem("Restorasi", "Restorasi Mobil Klasik", "Mobil Klasik", R.drawable.svc_classic,
            "Restorasi interior total dengan menjaga karakter asli mobil.", "Konsultasi")
    )
}
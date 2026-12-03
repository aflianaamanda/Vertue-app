package id.ac.stmi.vertue

import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView

/** Layar rating & ulasan setelah pesanan lunas. Semua kontrol selalu aktif dan bisa diubah ulang. */
class ActivityDetailSelesai : BaseActivity() {

    private var rating = 0
    private lateinit var orderId: String
    private lateinit var stars: List<TextView>
    private lateinit var chips: List<CheckBox>
    private lateinit var tvStarLabel: TextView
    private lateinit var etReview: EditText

    private val labels = listOf("", "Kurang puas", "Cukup", "Baik", "Sangat baik", "Luar biasa")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail_selesai)
        setupHeader("Rating & Ulasan")
        applyTopInset(findViewById<TextView>(R.id.headerTitle).parent as android.view.View)

        orderId = intent.getStringExtra("id") ?: run { finish(); return }
        val o = Repo.find(orderId)
        // AUDIT BUG-09: hanya pesanan berstatus Selesai yang boleh dinilai
        if (o == null || o.status != OrderStatus.COMPLETED) {
            toast("Rating hanya bisa diberikan setelah pesanan selesai")
            finish()
            return
        }
        findViewById<TextView>(R.id.tvRatingOrder).text = o?.let { "${it.title} · #${it.id}" } ?: "#$orderId"

        stars = listOf(R.id.star1, R.id.star2, R.id.star3, R.id.star4, R.id.star5)
            .map { findViewById<TextView>(it) }
        chips = listOf(R.id.chipRapi, R.id.chipWaktu, R.id.chipKomunikasi, R.id.chipHarga)
            .map { findViewById<CheckBox>(it) }
        tvStarLabel = findViewById(R.id.tvStarLabel)
        etReview = findViewById(R.id.etReview)

        etReview.filters = arrayOf(android.text.InputFilter.LengthFilter(Repo.MAX_REVIEW_LENGTH)) // AUDIT BUG-09
        stars.forEachIndexed { i, s -> s.setOnClickListener { setRating(i + 1) } }

        // AUDIT BUG-12: rating & ulasan dibaca dari objek Order (bukan lagi RatingPrefs terpisah).
        // Data lama di RatingPrefs (jika ada) ikut dibaca satu kali supaya tidak hilang.
        val legacy = getSharedPreferences("RatingPrefs", MODE_PRIVATE)
        val saved = o?.rating?.takeIf { it > 0 } ?: legacy.getInt("rating_$orderId", 0)
        val savedTags: Set<String> = if (o != null && o.rating > 0) o.reviewTags.toSet()
        else legacy.getStringSet("tags_$orderId", emptySet()) ?: emptySet()
        chips.forEach { it.isChecked = it.text.toString() in savedTags }
        etReview.setText(if (o != null && o.rating > 0) o.reviewText else legacy.getString("review_$orderId", ""))
        setRating(saved)

        val submit = findViewById<Button>(R.id.btnSubmitRating)
        submit.text = if (saved > 0) "Perbarui rating" else "Kirim rating"
        submit.setOnClickListener {
            if (rating == 0) {
                toast("Pilih jumlah bintang dulu")
                return@setOnClickListener
            }
            val order = Repo.find(orderId)
            if (order == null) {
                toast("Pesanan tidak ditemukan")
                return@setOnClickListener
            }
            if (order.status != OrderStatus.COMPLETED) {
                toast("Rating hanya bisa diberikan setelah pesanan selesai")
                return@setOnClickListener
            }
            // AUDIT BUG-09: batas panjang ulasan + tolak karakter HTML '<' dan '>'
            val review = etReview.text.toString()
            if (review.length > Repo.MAX_REVIEW_LENGTH || review.contains('<') || review.contains('>')) {
                etReview.error = "Ulasan maksimal ${Repo.MAX_REVIEW_LENGTH} karakter dan tidak boleh memuat < atau >"
                etReview.requestFocus()
                return@setOnClickListener
            }
            // Simpan pada Order -> terbaca modul pesanan dan teragregasi di profil Driver/Montir
            val saved = Repo.saveReview(
                order,
                rating,
                chips.filter { it.isChecked }.map { it.text.toString() },
                review
            )
            if (!saved) {
                toast("Rating tidak dapat disimpan")
                return@setOnClickListener
            }
            toast("Rating terkirim")
            finish()
        }
    }

    private fun setRating(n: Int) {
        rating = n
        stars.forEachIndexed { i, s ->
            s.text = if (i < n) "★" else "☆"
            s.setTextColor(getColor(if (i < n) R.color.gold else R.color.line))
        }
        tvStarLabel.text = labels[n]
    }
}
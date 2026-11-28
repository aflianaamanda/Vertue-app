package id.ac.stmi.vertue

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetDialog

class ServicesActivity : BaseActivity() {

    private lateinit var list: LinearLayout
    private lateinit var group: RadioGroup
    private var selected = "Semua"

    /** Maksimal kotak per kategori di tab "Semua". Lebih dari ini -> muncul "Lihat semua". */
    private val maxPerCategory = 8

    /** Jumlah kotak per baris (seperti contoh: 4 kolom). */
    private val columns = 4

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_services)
        setupHeader("Semua Layanan")

        val header = findViewById<View>(R.id.headerRoot)
        applyTopInset(header)
        // Header navy -> ikon status bar putih
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = false

        // Panel tombol bawah diberi jarak setinggi navigation bar
        val bar = findViewById<View>(R.id.barBottom)
        val barBottom = bar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(bar) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, barBottom + b)
            insets
        }
        ViewCompat.requestApplyInsets(bar)

        list = findViewById(R.id.catalogList)
        group = findViewById(R.id.catGroup)

        Catalog.categories.forEach { cat ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = cat
                tag = cat
                isClickable = true
                isFocusable = true
                setButtonDrawable(null)
                setBackgroundResource(R.drawable.bg_chip)
                setTextColor(getColorStateList(R.color.chip_text))
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(18), dp(9), dp(18), dp(9))
            }
            val lp = RadioGroup.LayoutParams(RadioGroup.LayoutParams.WRAP_CONTENT, RadioGroup.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = dp(8)
            group.addView(rb, lp)
            if (cat == selected) rb.isChecked = true
        }
        group.setOnCheckedChangeListener { g, id ->
            selected = g.findViewById<View>(id)?.tag as? String ?: "Semua"
            render()
        }

        findViewById<View>(R.id.btnOrderNow).setOnClickListener { go(CreateOrderActivity::class.java) }
        findViewById<View>(R.id.btnContact).setOnClickListener { showHelp() }

        render()
    }

    /** Pindah ke tab kategori tertentu (dipakai tulisan "Lihat semua"). */
    private fun selectCategory(cat: String) {
        for (i in 0 until group.childCount) {
            val rb = group.getChildAt(i) as? RadioButton ?: continue
            if (rb.tag == cat) {
                rb.isChecked = true // memicu render() lewat listener
                return
            }
        }
    }

    private fun isConsult(item: CatalogItem) = item.price.contains("Konsultasi", ignoreCase = true)

    private fun render() {
        list.removeAllViews()

        Catalog.categories.filter { it != "Semua" && (selected == "Semua" || it == selected) }.forEach { cat ->
            val all = Catalog.items.filter { it.category == cat }
            if (all.isEmpty()) return@forEach

            // Tab "Semua": maksimal 8 kotak. Tab kategori: tampil semuanya.
            val limited = selected == "Semua" && all.size > maxPerCategory
            val items = if (limited) all.take(maxPerCategory) else all

            // Satu card per kategori
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding(dp(12), dp(14), dp(12), dp(8))
            }

            // Judul kategori + "Lihat semua" (hanya kalau lebih dari 8)
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), 0, dp(4), 0)
            }
            titleRow.addView(TextView(this).apply {
                text = cat
                setTextColor(getColor(R.color.navy))
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (limited) {
                titleRow.addView(TextView(this).apply {
                    text = "Lihat semua  ›"
                    setTextColor(getColor(R.color.gold_dark))
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(8), dp(6), 0, dp(6))
                    setOnClickListener { selectCategory(cat) }
                })
            }
            card.addView(titleRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) })

            // Kotak-kotak: 4 per baris
            items.chunked(columns).forEach { rowItems ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

                rowItems.forEach { item ->
                    row.addView(buildTile(item), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(4); marginEnd = dp(4)
                    })
                }
                // Baris tidak penuh: sisakan ruang kosong supaya ukuran kotak tetap sama
                repeat(columns - rowItems.size) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply {
                        marginStart = dp(4); marginEnd = dp(4)
                    })
                }
                card.addView(row, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) })
            }

            list.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) })
        }
    }

    /** Satu kotak layanan: ikon di atas, keterangan di bawah. */
    private fun buildTile(item: CatalogItem): View {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundResource(R.drawable.bg_service_tile)
            isClickable = true
            isFocusable = true
            setPadding(dp(4), dp(12), dp(4), dp(10))
            contentDescription = item.name
            setOnClickListener { showDetail(item) }
        }
        tile.addView(ImageView(this).apply {
            setImageResource(item.icon)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(30), dp(30)))
        tile.addView(TextView(this).apply {
            text = item.label
            setTextColor(getColor(R.color.navy))
            textSize = 11f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            minLines = 2
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        return tile
    }

    /** Ambil angka terendah dari rentang harga sebagai dasar DP estimasi. */
    private fun extractBasePrice(price: String): Long {
        val amount = Regex("""(\d+)""").find(price)?.value?.toLongOrNull() ?: 0L
        if (amount == 0L) return 0L
        return when {
            price.contains("jt", ignoreCase = true) -> amount * 1_000_000L
            price.contains("rb", ignoreCase = true) -> amount * 1_000L
            else -> amount
        }
    }

    /** Pop up detail layanan: range harga + keterangan singkat. */
    private fun showDetail(item: CatalogItem) {
        val dialog = BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.dialog_service_detail, null)
        dialog.setContentView(v)
        (v.parent as? View)?.setBackgroundColor(Color.TRANSPARENT)

        v.findViewById<ImageView>(R.id.ivDetIcon).setImageResource(item.icon)
        v.findViewById<TextView>(R.id.tvDetCategory).text = item.category
        v.findViewById<TextView>(R.id.tvDetName).text = item.name
        v.findViewById<TextView>(R.id.tvDetDesc).text = item.desc

        val consult = isConsult(item)
        v.findViewById<TextView>(R.id.tvDetPriceLabel).text =
            if (consult) "Harga" else "Perkiraan harga"
        v.findViewById<TextView>(R.id.tvDetPrice).text =
            if (consult) "Dikonsultasikan dulu" else item.price

        val primary = v.findViewById<Button>(R.id.btnDetPrimary)
        if (consult) {
            // Harga belum pasti -> arahkan ke workshop
            primary.text = "Hubungi workshop"
            primary.setOnClickListener {
                dialog.dismiss()
                showHelp()
            }
        } else {
            primary.text = "Buat Pesanan"
            primary.setOnClickListener {
                dialog.dismiss()
                val intent = android.content.Intent(this, CreateOrderActivity::class.java).apply {
                    putExtra("service_name", item.name)
                    putExtra("service_price_range", item.price)
                    putExtra("service_price_base", extractBasePrice(item.price))
                    putExtra("service_icon", item.icon)
                }
                startActivity(intent)
            }
        }
        v.findViewById<View>(R.id.btnDetClose).setOnClickListener { dialog.dismiss() }

        dialog.show()
    }
}
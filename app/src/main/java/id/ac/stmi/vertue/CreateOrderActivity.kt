package id.ac.stmi.vertue

import android.app.DatePickerDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Calendar

class CreateOrderActivity : BaseActivity() {

    private val rows = mutableListOf<View>()
    private var selectedIndex = 0
    private var pickedDate = ""

    // Jika halaman dibuka dari pop-up katalog, layanan sudah dipilih sebelumnya.
    private var presetService: Service? = null
    private var presetPriceRange: String = ""
    private var presetIcon: Int = R.drawable.svc_seat_real

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_create_order)
        setupHeader("Buat Pesanan")
        setupInsets()

        val etName = findViewById<EditText>(R.id.etName)
        val etPhone = findViewById<EditText>(R.id.etEmail)
        val etAddr = findViewById<EditText>(R.id.etAddress)
        val etCar = findViewById<EditText>(R.id.etCar)
        val etPlate = findViewById<EditText>(R.id.etPlate)
        val etNote = findViewById<EditText>(R.id.etNote)
        val etDate = findViewById<EditText>(R.id.etDate)
        val sp = findViewById<Spinner>(R.id.spTime)

        etName.setText(Session.name(this))
        etPhone.setText(Session.phone(this))
        etAddr.setText(Session.address(this))
        sp.adapter = ArrayAdapter.createFromResource(this, R.array.jam_antar, android.R.layout.simple_spinner_dropdown_item)

        val presetName = intent.getStringExtra("service_name")
        if (!presetName.isNullOrBlank()) {
            val basePrice = intent.getLongExtra("service_price_base", 0L)
            presetPriceRange = intent.getStringExtra("service_price_range").orEmpty()
            presetIcon = intent.getIntExtra("service_icon", R.drawable.svc_seat_real)
            if (basePrice > 0L) presetService = Service(presetName, basePrice)
        }

        buildServiceCards()

        etDate.setOnClickListener {
            val c = Calendar.getInstance()
            val dlg = DatePickerDialog(this, { _, y, m, d ->
                val cal = Calendar.getInstance().apply { set(y, m, d) }
                pickedDate = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale("id", "ID")).format(cal.time)
                etDate.setText(pickedDate)
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
            dlg.datePicker.minDate = System.currentTimeMillis() - 1000
            dlg.show()
        }

        findViewById<View>(R.id.btnNext).setOnClickListener {
            val name = etName.text.toString().trim()
            val phone = etPhone.text.toString().replace(" ", "").replace("-", "")
            val addr = etAddr.text.toString().trim()
            val car = etCar.text.toString().trim()
            val plate = etPlate.text.toString().trim().uppercase()
            val s = selected()

            when {
                !Regex("^\\p{L}[\\p{L} .'-]{2,49}$").matches(name) -> { etName.error = "Nama 3-50 karakter, hanya huruf, spasi, titik, apostrof, atau strip"; etName.requestFocus() }
                !Regex("^(\\+62|62|0)8[0-9]{8,12}$").matches(phone) -> { etPhone.error = "Nomor telepon tidak valid"; etPhone.requestFocus() }
                addr.isEmpty() -> { etAddr.error = "Alamat wajib diisi"; etAddr.requestFocus() }
                addr.length > 200 || addr.contains('<') || addr.contains('>') -> { etAddr.error = "Alamat maksimal 200 karakter dan tidak boleh memuat < atau >"; etAddr.requestFocus() }
                car.length < 3 || car.length > 40 || car.contains('<') || car.contains('>') -> { etCar.error = "Merek & tipe mobil 3-40 karakter dan tidak boleh memuat < atau >"; etCar.requestFocus() }
                etNote.text.length > 200 || etNote.text.contains('<') || etNote.text.contains('>') -> { etNote.error = "Catatan maksimal 200 karakter dan tidak boleh memuat < atau >"; etNote.requestFocus() }
                !Regex("^[A-Z]{1,2}\\s?\\d{1,4}\\s?[A-Z]{0,3}$").matches(plate) -> { etPlate.error = "Plat tidak valid, contoh: B 1234 XYZ"; etPlate.requestFocus() }
                s == null -> toast("Pilih layanan terlebih dahulu")
                pickedDate.isEmpty() -> toast("Pilih tanggal antar mobil")
                !findViewById<CheckBox>(R.id.cbTerms).isChecked -> toast("Setujui syarat & ketentuan dulu")
                else -> {
                    val pickup = findViewById<CheckBox>(R.id.cbPickup).isChecked
                    val note = buildString {
                        append(if (pickup) "Jemput" else "Antar").append(" $pickedDate, ").append(sp.selectedItem)
                        if (presetService != null) {
                            append(" · Estimasi katalog: ").append(presetPriceRange)
                            append(". DP awal dihitung dari batas bawah estimasi; harga final dan sisa tagihan dikonfirmasi setelah inspeksi.")
                        }
                        val extra = etNote.text.toString().trim()
                        if (extra.isNotEmpty()) append(" · ").append(extra)
                    }
                    val o = Order(
                        id = Repo.nextId(),
                        title = s.name,
                        total = s.price,
                        created = Repo.today(),
                        note = note,
                        isPickup = pickup,
                        pickupAddress = if (pickup) addr else "",
                        carModel = car,
                        plate = plate
                    )
                    Repo.orders.add(0, o)
                    go(PaymentActivity::class.java, o.id)
                    finish()
                }
            }
        }
    }

    /** Tampilkan satu layanan jika dipilih dari katalog; selain itu tampilkan pilihan bawaan. */
    private fun buildServiceCards() {
        val container = findViewById<LinearLayout>(R.id.serviceList)
        val sectionTitle = findViewById<TextView>(R.id.tvServiceSectionTitle)
        val inflater = LayoutInflater.from(this)

        if (presetService != null) {
            sectionTitle.text = "Layanan Dipilih"
            val v = inflater.inflate(R.layout.item_service_choice, container, false)
            v.findViewById<ImageView>(R.id.ivChoiceIcon).setImageResource(presetIcon)
            v.findViewById<TextView>(R.id.tvChoiceName).text = presetService!!.name
            v.findViewById<TextView>(R.id.tvChoiceSub).text = "Dipilih dari katalog layanan"
            v.findViewById<TextView>(R.id.tvChoicePrice).text = presetPriceRange
            v.findViewById<ImageView>(R.id.ivChoiceCheck).setImageResource(R.drawable.ic_radio_on)
            v.isClickable = false
            v.isFocusable = false
            container.addView(v)
            rows.add(v)
            updateSummary()
            return
        }

        sectionTitle.text = "Pilih Layanan"
        Repo.services.forEachIndexed { i, service ->
            val v = inflater.inflate(R.layout.item_service_choice, container, false)

            // "Lapis Jok Kulit Full (Sedan)" -> judul "Lapis Jok Kulit Full", keterangan "Sedan"
            val open = service.name.indexOf('(')
            val close = service.name.lastIndexOf(')')
            val title = if (open > 0) service.name.substring(0, open).trim() else service.name
            val sub = if (open > 0 && close > open) service.name.substring(open + 1, close).trim() else "Layanan Vertue"

            v.findViewById<ImageView>(R.id.ivChoiceIcon).setImageResource(
                if (service.name.contains("Setir", ignoreCase = true)) R.drawable.svc_steering else R.drawable.svc_seat_real
            )
            v.findViewById<TextView>(R.id.tvChoiceName).text = title
            v.findViewById<TextView>(R.id.tvChoiceSub).text = sub
            v.findViewById<TextView>(R.id.tvChoicePrice).text = service.price.rp()
            v.setOnClickListener { select(i) }

            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(10)
            container.addView(v, lp)
            rows.add(v)
        }
        select(0)
    }

    private fun select(index: Int) {
        selectedIndex = index
        rows.forEachIndexed { i, v ->
            val on = i == index
            v.isSelected = on
            v.findViewById<ImageView>(R.id.ivChoiceCheck)
                .setImageResource(if (on) R.drawable.ic_radio_on else R.drawable.ic_radio_off)
        }
        updateSummary()
    }

    private fun selected(): Service? = presetService ?: Repo.services.getOrNull(selectedIndex)

    private fun updateSummary() {
        val s = selected() ?: return
        val dp = s.price / 2
        findViewById<TextView>(R.id.tvTotal).text =
            if (presetService != null) presetPriceRange else s.price.rp()
        findViewById<TextView>(R.id.tvDp).text = dp.rp()
        findViewById<TextView>(R.id.tvRemain).text =
            if (presetService != null) "Menunggu harga final" else (s.price - dp).rp()
    }

    /**
     * Header terang -> ikon status bar gelap. Jarak atas = status bar, jarak bawah = tombol navigasi.
     * Saat keyboard muncul, panel ringkasan disembunyikan supaya ruang mengetik lega.
     */
    private fun setupInsets() {
        val root = findViewById<View>(R.id.rootOrder)
        val header = findViewById<View>(R.id.headerOrder)
        val sheet = findViewById<View>(R.id.sheetOrder)
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true
        val headerTop = header.paddingTop
        val sheetBottom = sheet.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val keyboardOpen = ime.bottom > bars.bottom
            header.setPadding(header.paddingLeft, headerTop + bars.top, header.paddingRight, header.paddingBottom)
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, if (keyboardOpen) ime.bottom else 0)
            sheet.setPadding(sheet.paddingLeft, sheet.paddingTop, sheet.paddingRight, sheetBottom + (if (keyboardOpen) 0 else bars.bottom))
            sheet.visibility = if (keyboardOpen) View.GONE else View.VISIBLE
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }
}
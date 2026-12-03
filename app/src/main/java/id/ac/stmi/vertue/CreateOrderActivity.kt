package id.ac.stmi.vertue

import android.app.DatePickerDialog
import android.content.Intent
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
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Calendar

class CreateOrderActivity : BaseActivity() {

    private val rows = mutableListOf<View>()

    /** Indeks layanan terpilih di Catalog.items. Boleh lebih dari satu (BUG-06). */
    private val selected = linkedSetOf<Int>()
    private var pickedDate = ""

    /** Tanggal terpilih dalam ms (awal hari), untuk validasi ulang saat submit. (AUDIT BUG-06) */
    private var pickedMillis = 0L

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

        if (savedInstanceState == null) {
            etName.setText(Session.name(this))
            etPhone.setText(Session.phone(this))
            etAddr.setText(Session.address(this))
        }
        sp.adapter = ArrayAdapter.createFromResource(this, R.array.jam_antar, android.R.layout.simple_spinner_dropdown_item)

        // AUDIT BUG-06: pulihkan pilihan Jemput mobil & slot jam setelah rotasi layar
        if (savedInstanceState != null) {
            findViewById<CheckBox>(R.id.cbPickup).isChecked = savedInstanceState.getBoolean("pickup", false)
            val count = sp.adapter?.count ?: 0
            if (count > 0) sp.setSelection(savedInstanceState.getInt("timePos", 0).coerceIn(0, count - 1))
        }

        // Pilihan awal: dipulihkan setelah rotasi, atau layanan dari pop-up katalog
        val saved = savedInstanceState?.getIntArray("selected")
        if (saved != null) {
            saved.forEach { if (it in Catalog.items.indices) selected.add(it) }
            pickedDate = savedInstanceState?.getString("date").orEmpty()
            pickedMillis = savedInstanceState?.getLong("dateMs", 0L) ?: 0L
            if (pickedDate.isNotEmpty()) etDate.setText(pickedDate)
        } else {
            val presetName = intent.getStringExtra("service_name")
            val idx = Catalog.items.indexOfFirst { it.name == presetName }
            if (idx >= 0) selected.add(idx)
        }

        buildServiceCards()

        etDate.setOnClickListener {
            val c = Calendar.getInstance()
            val dlg = DatePickerDialog(this, { _, y, m, d ->
                val cal = Calendar.getInstance().apply { set(y, m, d, 0, 0, 0); set(Calendar.MILLISECOND, 0) }
                pickedMillis = cal.timeInMillis
                pickedDate = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale("id", "ID")).format(cal.time)
                etDate.setText(pickedDate)
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
            dlg.datePicker.minDate = System.currentTimeMillis() - 1000
            dlg.datePicker.maxDate = maxDateMillis() // AUDIT BUG-06: batas atas tanggal antar
            dlg.show()
        }

        findViewById<View>(R.id.btnNext).setOnClickListener {
            val name = etName.text.toString().trim()
            val phone = etPhone.text.toString().replace(" ", "").replace("-", "")
            val addr = etAddr.text.toString().trim()
            val car = etCar.text.toString().trim()
            val plate = etPlate.text.toString().trim().uppercase()
            val chosen = selected.sorted().map { Catalog.items[it] }
            val priced = chosen.filter { !it.isConsult }
            // AUDIT BUG-05: alamat hanya diperlukan bila mobil dijemput
            val pickup = findViewById<CheckBox>(R.id.cbPickup).isChecked

            when {
                !isValidName(name) -> { etName.error = NAME_RULE_MSG; etName.requestFocus() }
                !Regex("^(\\+62|62|0)8[0-9]{8,12}$").matches(phone) -> { etPhone.error = "Nomor telepon tidak valid"; etPhone.requestFocus() }
                pickup && addr.isEmpty() -> { etAddr.error = "Alamat jemput wajib diisi"; etAddr.requestFocus() }
                addr.length > 200 || addr.contains('<') || addr.contains('>') -> { etAddr.error = "Alamat maksimal 200 karakter dan tidak boleh memuat < atau >"; etAddr.requestFocus() }
                car.length < 3 || car.length > 40 || car.contains('<') || car.contains('>') -> { etCar.error = "Merek & tipe mobil 3-40 karakter dan tidak boleh memuat < atau >"; etCar.requestFocus() }
                etNote.text.length > 200 || etNote.text.contains('<') || etNote.text.contains('>') -> { etNote.error = "Catatan maksimal 200 karakter dan tidak boleh memuat < atau >"; etNote.requestFocus() }
                !Regex("^[A-Z]{1,2}\\s?\\d{1,4}\\s?[A-Z]{0,3}$").matches(plate) -> { etPlate.error = "Plat tidak valid, contoh: B 1234 XYZ"; etPlate.requestFocus() }
                chosen.isEmpty() -> toast("Pilih minimal satu layanan")
                priced.isEmpty() -> {
                    // Semua pilihan berharga "Konsultasi": harga dibahas langsung dengan workshop
                    toast("Layanan konsultasi dibahas dulu dengan workshop")
                    showHelp()
                }
                pickedDate.isEmpty() -> toast("Pilih tanggal antar mobil")
                // AUDIT BUG-06: validasi ulang saat submit (tanggal terlalu jauh / sudah lewat)
                pickedMillis > maxDateMillis() ->
                    toast("Tanggal antar maksimal $MAX_DAYS_AHEAD hari dari sekarang")
                pickedMillis < startOfToday() -> toast("Tanggal antar tidak boleh sudah lewat")
                // AUDIT BUG-07: tanggal hari ini + slot jam yang sudah lewat ditolak
                isSlotPassed(sp.selectedItem.toString()) ->
                    toast("Jam ${sp.selectedItem} hari ini sudah terlewat. Pilih jam berikutnya atau tanggal lain.")
                !findViewById<CheckBox>(R.id.cbTerms).isChecked -> toast("Setujui syarat & ketentuan dulu")
                else -> {
                    val total = priced.sumOf { it.basePrice }
                    val consult = chosen.filter { it.isConsult }
                    // AUDIT BUG-05: pesanan campuran diberi tanda "+ Konsultasi" pada rincian tagihan
                    val range = priced.joinToString(" + ") { it.price } +
                            if (consult.isNotEmpty()) " + Konsultasi" else ""

                    val title = when (chosen.size) {
                        1 -> chosen[0].name
                        2 -> "${chosen[0].name} + ${chosen[1].name}"
                        else -> "${chosen[0].name} + ${chosen.size - 1} layanan lainnya"
                    }
                    val note = buildString {
                        append(if (pickup) "Jemput" else "Antar").append(" $pickedDate, ").append(sp.selectedItem)
                        if (chosen.size > 1) append(" · Layanan: ").append(chosen.joinToString(", ") { it.name })
                        append(" · Estimasi katalog: ").append(range)
                        append(". DP awal dihitung dari batas bawah estimasi; harga final dan sisa tagihan dikonfirmasi setelah inspeksi.")
                        if (consult.isNotEmpty()) {
                            append(" Harga ").append(consult.joinToString(", ") { it.name }).append(" menyusul (konsultasi).")
                        }
                        val extra = etNote.text.toString().trim()
                        if (extra.isNotEmpty()) append(" · ").append(extra)
                    }
                    val o = Order(
                        id = Repo.nextId(),
                        title = title,
                        total = total,
                        created = Repo.today(),
                        note = note,
                        isPickup = pickup,
                        pickupAddress = if (pickup) addr else "",
                        carModel = car,
                        plate = plate,
                        estimateRange = range,
                        customerPhone = StaffStore.normPhone(phone), // AUDIT BUG-14: nomor HP pelanggan disimpan di Order
                        customerUid = Session.uid(this), // pemilik pesanan, dipakai sinkronisasi cloud
                        dpAmount = total / 2 // AUDIT BUG-09: DP dikunci; harga final nanti hanya mengubah sisa pelunasan
                    )
                    Repo.addOrder(o)
                    if (o.isEstimate) {
                        // AUDIT BUG-07: harga masih estimasi -> tahan di Riwayat Pesanan sampai admin menetapkan harga pasti
                        Toast.makeText(
                            this,
                            "Pesanan terkirim. Pembayaran DP dibuka setelah admin Vertue menetapkan harga pasti.",
                            Toast.LENGTH_LONG
                        ).show()
                        startActivity(
                            Intent(this, OrdersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        )
                    } else {
                        go(PaymentActivity::class.java, o.id)
                    }
                    finish()
                }
            }
        }
    }

    /**
     * AUDIT BUG-07: true bila tanggal terpilih adalah hari ini dan jam slot (mis. "09.00 WIB")
     * sudah tidak di masa depan menurut jam sistem saat ini.
     */
    private fun isSlotPassed(slot: String): Boolean {
        if (pickedDate != Repo.today()) return false
        val hour = slot.substringBefore('.').trim().toIntOrNull() ?: return false
        val now = Calendar.getInstance()
        val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        return hour * 60 <= nowMinutes
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putIntArray("selected", selected.toIntArray())
        outState.putString("date", pickedDate)
        outState.putLong("dateMs", pickedMillis)
        // AUDIT BUG-06
        outState.putBoolean("pickup", findViewById<CheckBox>(R.id.cbPickup).isChecked)
        outState.putInt("timePos", findViewById<Spinner>(R.id.spTime).selectedItemPosition)
    }

    /** AUDIT BUG-06: tanggal antar paling jauh [MAX_DAYS_AHEAD] hari dari hari ini (akhir hari). */
    private fun maxDateMillis(): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, MAX_DAYS_AHEAD)
        set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private companion object {
        const val MAX_DAYS_AHEAD = 90
    }

    /**
     * BUG-05: daftar layanan diambil dari Catalog (sumber data yang sama dengan Katalog Layanan),
     * termasuk layanan berharga "Konsultasi".
     * BUG-06: semua kartu bisa diketuk kapan saja; boleh memilih lebih dari satu layanan.
     */
    private fun buildServiceCards() {
        val container = findViewById<LinearLayout>(R.id.serviceList)
        findViewById<TextView>(R.id.tvServiceSectionTitle).text = "Pilih Layanan (boleh lebih dari satu)"
        val inflater = LayoutInflater.from(this)

        Catalog.items.forEachIndexed { i, item ->
            val v = inflater.inflate(R.layout.item_service_choice, container, false)
            v.findViewById<ImageView>(R.id.ivChoiceIcon).setImageResource(item.icon)
            v.findViewById<TextView>(R.id.tvChoiceName).text = item.name
            v.findViewById<TextView>(R.id.tvChoiceSub).text =
                if (item.isConsult) "${item.category} · harga dikonsultasikan" else item.category
            v.findViewById<TextView>(R.id.tvChoicePrice).text = item.price
            v.isClickable = true
            v.isFocusable = true
            v.setOnClickListener { toggle(i) }

            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(10)
            container.addView(v, lp)
            rows.add(v)
        }
        refreshSelection()
    }

    private fun toggle(index: Int) {
        if (!selected.add(index)) selected.remove(index)
        refreshSelection()
    }

    private fun refreshSelection() {
        rows.forEachIndexed { i, v ->
            val on = i in selected
            v.isSelected = on
            v.findViewById<ImageView>(R.id.ivChoiceCheck)
                .setImageResource(if (on) R.drawable.ic_radio_on else R.drawable.ic_radio_off)
        }
        updateSummary()
    }

    private fun updateSummary() {
        val chosen = selected.map { Catalog.items[it] }
        val priced = chosen.filter { !it.isConsult }
        val tvTotal = findViewById<TextView>(R.id.tvTotal)
        val tvDp = findViewById<TextView>(R.id.tvDp)
        val tvRemain = findViewById<TextView>(R.id.tvRemain)

        when {
            chosen.isEmpty() -> {
                tvTotal.text = "-"; tvDp.text = "-"; tvRemain.text = "-"
            }
            priced.isEmpty() -> {
                tvTotal.text = "Konsultasi"; tvDp.text = "-"; tvRemain.text = "Hubungi workshop"
            }
            else -> {
                val base = priced.sumOf { it.basePrice }
                tvTotal.text = "Estimasi " + priced.joinToString(" + ") { it.price } +
                        if (chosen.any { it.isConsult }) " + Konsultasi" else ""
                tvDp.text = (base / 2).rp()
                tvRemain.text = "Menunggu harga final"
            }
        }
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
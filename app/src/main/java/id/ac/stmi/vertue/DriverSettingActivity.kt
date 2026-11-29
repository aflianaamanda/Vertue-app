package id.ac.stmi.vertue

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.WindowCompat
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.File

/** Pengaturan akun petugas (driver & montir): ubah nama, nomor HP, dan plat kendaraan (khusus driver). */
class DriverSettingActivity : DriverBaseActivity() {

    private lateinit var etName: TextInputEditText
    private lateinit var etPhone: TextInputEditText
    private lateinit var etPlate: TextInputEditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = StaffSession.current(this)
        if (s == null) {
            backToWelcome()
            return
        }
        staff = s

        setContentView(R.layout.activity_driver_setting)
        setupHeader("Pengaturan Akun")

        val header = findViewById<View>(R.id.headerRoot)
        applyEdgeInsets(
            findViewById(R.id.settingRoot),
            header,
            findViewById(R.id.settingScroll)
        )
        WindowCompat.getInsetsController(window, header).isAppearanceLightStatusBars = true

        etName = findViewById(R.id.etName)
        etPhone = findViewById(R.id.etPhone)
        etPlate = findViewById(R.id.etPlate)

        // Montir tidak punya kendaraan: sembunyikan kolom plat
        if (s.role != StaffRole.DRIVER) layoutOf(etPlate)?.visibility = View.GONE

        bindSummary(s)

        if (savedInstanceState == null) {
            etName.setText(s.name)
            etPhone.setText(if (s.phone.isBlank()) "" else "0" + s.phone.removePrefix("62"))
            etPlate.setText(s.plate)
        }

        listOf(etName, etPhone, etPlate).forEach { f ->
            f.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(t: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(t: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(t: Editable?) { layoutOf(f)?.error = null }
            })
        }
        findViewById<View>(R.id.btnSave).setOnClickListener { save() }
    }

    private fun bindSummary(s: Staff) {
        findViewById<TextView>(R.id.tvSetName).text = s.name
        findViewById<TextView>(R.id.tvSetSub).text = "${s.id} · ${s.role.label}"

        val tvAvatar = findViewById<TextView>(R.id.tvSetAvatar)
        val ivAvatar = findViewById<ImageView>(R.id.ivSetAvatar)
        tvAvatar.text = s.name.take(1).uppercase()

        val bmp = PhotoUtil.loadAvatar(File(filesDir, "profile_staff_${s.id}.jpg"))
        if (bmp != null) {
            ivAvatar.setImageBitmap(bmp)
            ivAvatar.visibility = View.VISIBLE
            tvAvatar.visibility = View.GONE
        } else {
            ivAvatar.visibility = View.GONE
            tvAvatar.visibility = View.VISIBLE
        }
    }

    private fun save() {
        val s = staff ?: return
        val isDriver = s.role == StaffRole.DRIVER
        val name = etName.text.toString().trim()
        val phone = etPhone.text.toString().replace(" ", "").replace("-", "")
        val plate = if (isDriver) etPlate.text.toString().trim().uppercase() else s.plate

        when {
            !isValidName(name) -> fail(etName, NAME_RULE_MSG)
            !isValidPhone(phone) -> fail(etPhone, "Nomor HP tidak valid, contoh: 081234567890")
            isDriver && plate.length < 3 -> fail(etPlate, "Plat kendaraan wajib diisi, contoh: B 9988 XYZ")
            else -> {
                if (StaffStore.saveProfile(this, s.id, name, phone, plate)) {
                    toast("Perubahan disimpan")
                    setResult(RESULT_OK)
                    finish()
                } else {
                    toast("Gagal menyimpan, coba lagi")
                }
            }
        }
    }

    private fun layoutOf(field: TextInputEditText): TextInputLayout? =
        generateSequence(field.parent) { it.parent }.filterIsInstance<TextInputLayout>().firstOrNull()

    private fun fail(field: TextInputEditText, msg: String) {
        layoutOf(field)?.error = msg
        field.requestFocus()
    }
}
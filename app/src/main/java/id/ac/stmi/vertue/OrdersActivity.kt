package id.ac.stmi.vertue

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.ContextMenu
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.RadioGroup
import android.widget.TextView
import com.google.android.material.button.MaterialButton

class OrdersActivity : BaseActivity() {
    private lateinit var listView: ListView
    private val adapter = OrderAdapter()

    /** 0 = Baru, 1 = Diproses, 2 = Selesai */
    private var tab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_orders)
        setupBottomNav(R.id.nav_orders)
        applyTopInset(findViewById(R.id.layoutOrdersHeader))

        // Tab awal bisa dikirim dari Beranda (1 = Diproses); setelah rotasi layar pakai tab yang tersimpan
        tab = savedInstanceState?.getInt("tab") ?: intent.getIntExtra("tab", 0)

        listView = findViewById(R.id.listOrders)
        listView.adapter = adapter
        listView.emptyView = findViewById(R.id.tvEmpty)
        registerForContextMenu(listView)
        listView.setOnItemClickListener { _, _, pos, _ ->
            val o = adapter.getItem(pos)
            if (o.canPay) go(PaymentActivity::class.java, o.id) else go(TrackingActivity::class.java, o.id)
        }

        val group = findViewById<RadioGroup>(R.id.filterGroup)
        group.check(when (tab) { 1 -> R.id.chipProcessing; 2 -> R.id.chipDone; else -> R.id.chipNew })
        group.setOnCheckedChangeListener { _, id ->
            tab = when (id) { R.id.chipProcessing -> 1; R.id.chipDone -> 2; else -> 0 }
            refresh()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onRemoteDataChanged() {
        refresh()
    }

    private fun categoryOf(o: Order): Int = when (o.status) {
        OrderStatus.WAITING_PRICE, OrderStatus.WAITING_DP, OrderStatus.VERIFYING_DP, OrderStatus.DP_REJECTED -> 0
        OrderStatus.COMPLETED, OrderStatus.CANCELLED -> 2
        else -> 1
    }

    private fun refresh() {
        // AUDIT BUG-13: hanya pesanan milik akun yang sedang login
        adapter.items = Repo.mine().filter { categoryOf(it) == tab }
        adapter.notifyDataSetChanged()
    }

    /** AUDIT BUG-08: selama harga belum final, tampilkan rentang berlabel "Estimasi". */
    private fun totalText(o: Order): String =
        if (o.isEstimate) "Estimasi ${o.estimateRange}" else o.total.rp()

    override fun onCreateContextMenu(menu: ContextMenu, v: View, info: ContextMenu.ContextMenuInfo?) {
        super.onCreateContextMenu(menu, v, info)
        val pos = (info as AdapterView.AdapterContextMenuInfo).position
        val o = adapter.getItem(pos)
        menu.setHeaderTitle("#${o.id}")
        menuInflater.inflate(R.menu.menu_context_order, menu)
        menu.findItem(R.id.ctx_cancel).isVisible = o.canCancel
    }

    override fun onContextItemSelected(item: MenuItem): Boolean {
        val pos = (item.menuInfo as AdapterView.AdapterContextMenuInfo).position
        val o = adapter.getItem(pos)
        when (item.itemId) {
            R.id.ctx_copy -> {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("order", o.id))
                toast("Nomor pesanan disalin")
            }
            R.id.ctx_share -> startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "Pesanan Vertue #${o.id}\n${o.title}\nStatus: ${o.statusLabel}\n${if (o.isEstimate) "Estimasi" else "Total"}: ${totalText(o).removePrefix("Estimasi ")}"),
                "Bagikan ringkasan"))
            R.id.ctx_cancel -> confirmCancel(o) { refresh() }
        }
        return true
    }

    /** "Label: " abu-abu biasa, lalu nilai tebal (warna bisa diatur). */
    private fun kv(label: String, value: String, valueColor: Int = getColor(R.color.navy)): CharSequence {
        val sb = SpannableStringBuilder()
        sb.append("$label ")
        sb.setSpan(ForegroundColorSpan(getColor(R.color.label_gray)), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val start = sb.length
        sb.append(value)
        sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(ForegroundColorSpan(valueColor), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    inner class OrderAdapter : BaseAdapter() {
        var items: List<Order> = emptyList()
        override fun getCount() = items.size
        override fun getItem(position: Int): Order = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: LayoutInflater.from(this@OrdersActivity).inflate(R.layout.item_order, parent, false)
            val o = getItem(position)

            v.findViewById<TextView>(R.id.tvOrderNo).text = "Order # ${o.id.removePrefix("ORD-")}"
            v.findViewById<TextView>(R.id.tvDate).text = o.created

            // AUDIT BUG-16: merah hanya untuk gagal/batal. Menunggu & verifikasi memakai warna proses (emas).
            val statusColor = when (o.status) {
                OrderStatus.CANCELLED, OrderStatus.DP_REJECTED, OrderStatus.FINAL_REJECTED -> getColor(R.color.red)
                OrderStatus.COMPLETED -> getColor(R.color.green)
                else -> getColor(R.color.gold_dark)
            }
            val statusText = if (o.inProgress) "${o.statusLabel} (tahap ${o.step}/8)" else o.statusLabel
            v.findViewById<TextView>(R.id.tvRowStatus).text = kv("Status:", statusText, statusColor)
            v.findViewById<TextView>(R.id.tvRowTotal).text =
                kv(if (o.isEstimate) "Estimasi Tagihan:" else "Total Tagihan:", totalText(o).removePrefix("Estimasi "))
            v.findViewById<TextView>(R.id.tvRowService).text = kv("Layanan:", o.title)

            val primary = v.findViewById<MaterialButton>(R.id.btnPrimary)
            val cancel = v.findViewById<MaterialButton>(R.id.btnCancel)
            val detail = v.findViewById<MaterialButton>(R.id.btnDetail)

            when {
                o.canPay -> { primary.text = "Bayar"; primary.setOnClickListener { go(PaymentActivity::class.java, o.id) } }
                o.status == OrderStatus.COMPLETED -> { primary.text = "Invoice"; primary.setOnClickListener { go(InvoiceActivity::class.java, o.id) } }
                o.status == OrderStatus.CANCELLED -> { primary.text = "Pesan Lagi"; primary.setOnClickListener { go(CreateOrderActivity::class.java) } }
                else -> { primary.text = "Hubungi"; primary.setOnClickListener { showHelp() } }
            }

            cancel.isEnabled = o.canCancel
            cancel.alpha = if (o.canCancel) 1f else 0.35f
            cancel.setOnClickListener { if (o.canCancel) confirmCancel(o) { refresh() } }

            detail.setOnClickListener { go(TrackingActivity::class.java, o.id) }
            return v
        }
    }
}
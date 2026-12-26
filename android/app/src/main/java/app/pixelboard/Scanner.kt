package app.pixelboard

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.ListView
import android.widget.TextView

/** Dialog that lists panels nearby. The panel used last is picked without a tap. */
@SuppressLint("MissingPermission") // MainActivity asks for the permission before it opens the dialog
class Scanner(
    private val activity: Activity,
    private val adapter: BluetoothAdapter,
    private val lastAddress: String?,
    private val log: (String) -> Unit,
    private val onPicked: (BluetoothDevice, String) -> Unit,
) {
    private class Found(val device: BluetoothDevice, var name: String?, var rssi: Int) {
        val isPanel get() = name?.startsWith(Protocol.NAME_PREFIX) == true
    }

    private val found = LinkedHashMap<String, Found>()
    private var shown = listOf<Found>()
    private var active = false

    private val view = activity.layoutInflater.inflate(R.layout.scan, null)
    private val status: TextView = view.findViewById(R.id.scan_status)
    private val all: CheckBox = view.findViewById(R.id.scan_all)
    private val rows = ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1)
    private lateinit var dialog: AlertDialog

    private val callback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            if (!active) return
            val address = result.device.address
            val name = result.scanRecord?.deviceName ?: result.device.name
            val known = found[address]
            if (known != null && (name == null || known.name == name)) {
                known.rssi = result.rssi
                return
            }
            if (known == null) found[address] = Found(result.device, name, result.rssi) else known.name = name
            if (name != null) log("Gefunden: $name (${result.rssi} dBm)")
            if (address == lastAddress && found.getValue(address).isPanel) pick(found.getValue(address)) else refresh()
        }

        override fun onScanFailed(code: Int) {
            log("Suche fehlgeschlagen: $code")
            status.text = activity.getString(R.string.scan_failed, code)
            stop()
        }
    }

    fun show() {
        val list: ListView = view.findViewById(R.id.scan_list)
        list.adapter = rows
        list.setOnItemClickListener { _, _, position, _ -> pick(shown[position]) }
        all.setOnCheckedChangeListener { _, _ -> refresh() }
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.scan_title)
            .setView(view)
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { stop() }
            .show()
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            status.setText(R.string.scan_none)
            return
        }
        active = true
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        view.postDelayed({
            if (active) {
                stop()
                if (found.values.none { it.isPanel }) status.setText(R.string.scan_none) else status.visibility = View.GONE
            }
        }, 15_000)
    }

    fun dismiss() = dialog.dismiss()

    private fun pick(entry: Found) {
        stop()
        dialog.dismiss()
        onPicked(entry.device, entry.name ?: entry.device.address)
    }

    private fun refresh() {
        shown = found.values
            .filter { it.isPanel || all.isChecked }
            .sortedWith(compareByDescending<Found> { it.isPanel }.thenByDescending { it.name != null }.thenByDescending { it.rssi })
        rows.clear()
        rows.addAll(shown.map { "${it.name ?: activity.getString(R.string.unnamed)}\n${it.device.address}" })
    }

    private fun stop() {
        if (!active) return
        active = false
        // null once Bluetooth was turned off, the scan is over then
        adapter.bluetoothLeScanner?.stopScan(callback)
    }
}

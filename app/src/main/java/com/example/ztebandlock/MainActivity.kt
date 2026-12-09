package com.example.ztebandlock

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.text.InputType
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var routerManager: ZteRouterManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Mobile Data ဖွင့်ထားသော်လည်း Wi-Fi (192.168.0.1) ဆီ တိုက်ရိုက်ချိတ်ဆက်ရန် Bind လုပ်ခြင်း
        bindToWifiNetwork()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        val ipInput = EditText(this).apply {
            hint = "Router IP"
            setText("http://192.168.0.1")
        }

        val pwdInput = EditText(this).apply {
            hint = "Admin Password"
            setText("admin")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        val bands = listOf(1, 3, 5, 8, 40, 41)
        val checkBoxes = mutableMapOf<Int, CheckBox>()
        val bandContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 24, 0, 24)
        }

        bands.forEach { b ->
            val cb = CheckBox(this).apply {
                text = "LTE Band $b"
                isChecked = (b == 1 || b == 3 || b == 40)
            }
            checkBoxes[b] = cb
            bandContainer.addView(cb)
        }

        val btnLock = Button(this).apply {
            text = "Login & Lock Selected Bands"
        }

        val btnRefresh = Button(this).apply {
            text = "Refresh Signal Info"
        }

        val statusText = TextView(this).apply {
            text = "Status: အဆင်သင့်ဖြစ်ပါပြီ"
            textSize = 15f
            setPadding(0, 32, 0, 0)
        }

        layout.addView(ipInput)
        layout.addView(pwdInput)
        layout.addView(bandContainer)
        layout.addView(btnLock)
        layout.addView(btnRefresh)
        layout.addView(statusText)

        setContentView(ScrollView(this).apply { addView(layout) })

        btnLock.setOnClickListener {
            val selectedBands = checkBoxes.filter { it.value.isChecked }.keys.toList()
            if (selectedBands.isEmpty()) {
                statusText.text = "အနည်းဆုံး Band တစ်ခု ရွေးချယ်ပါ"
                return@setOnClickListener
            }

            routerManager = ZteRouterManager(ipInput.text.toString().trim())
            statusText.text = "Router ဆီ ချိတ်ဆက်နေပါသည်..."

            lifecycleScope.launch {
                val (loggedIn, loginMsg) = routerManager.login(pwdInput.text.toString())
                if (!loggedIn) {
                    statusText.text = loginMsg
                    return@launch
                }
                val (locked, lockMsg) = routerManager.lockBands(selectedBands)
                val sig = routerManager.getSignalStatus()
                statusText.text = "$lockMsg\n\n$sig"
            }
        }

        btnRefresh.setOnClickListener {
            routerManager = ZteRouterManager(ipInput.text.toString().trim())
            lifecycleScope.launch {
                routerManager.login(pwdInput.text.toString())
                statusText.text = routerManager.getSignalStatus()
            }
        }
    }

    private fun bindToWifiNetwork() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network)
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                cm.bindProcessToNetwork(network)
                break
            }
        }
    }
}

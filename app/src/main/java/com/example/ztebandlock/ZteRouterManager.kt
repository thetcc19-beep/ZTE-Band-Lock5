package com.example.ztebandlock

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ZteRouterManager(private val routerIp: String = "http://192.168.0.1") {

    private val cookieStore = HashMap<String, List<Cookie>>()
    private val cookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookieStore[url.host] = cookies
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            return cookieStore[url.host] ?: ArrayList()
        }
    }

    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    // Router ဆီမှ LD, RD, Version info များ ဆွဲထုတ်ခြင်း
    private fun getParams(cmds: String): JSONObject {
        val url = "$routerIp/goform/goform_get_cmd_process?isTest=false&cmd=$cmds&multi_data=1"
        val request = Request.Builder()
            .url(url)
            .header("Referer", "$routerIp/index.html")
            .get()
            .build()

        return try {
            client.newCall(request).execute().use { res ->
                JSONObject(res.body?.string() ?: "{}")
            }
        } catch (e: Exception) {
            JSONObject()
        }
    }

    // ZTE Firmware အသစ်များအတွက် AD (Authorization Digest) တွက်ချက်ခြင်း
    private fun computeAdToken(): String {
        val info = getParams("wa_inner_version,cr_version,RD")
        val wa = info.optString("wa_inner_version", "")
        val cr = info.optString("cr_version", "")
        val rd = info.optString("RD", "")
        if (rd.isEmpty()) return ""
        val verHash = md5(wa + cr)
        return md5(verHash + rd)
    }

    suspend fun login(password: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val info = getParams("LD,wa_inner_version,cr_version,RD")
        val ld = info.optString("LD", "")
        val wa = info.optString("wa_inner_version", "")
        val cr = info.optString("cr_version", "")
        val rd = info.optString("RD", "")

        // SHA-256 + LD (Firmware အသစ်) သို့မဟုတ် Base64 (Firmware အဟောင်း)
        val hashedPwd = if (ld.isNotEmpty()) {
            sha256(sha256(password).uppercase() + ld).uppercase()
        } else {
            android.util.Base64.encodeToString(password.toByteArray(), android.util.Base64.NO_WRAP)
        }

        val formBuilder = FormBody.Builder()
            .add("isTest", "false")
            .add("goformId", "LOGIN")
            .add("password", hashedPwd)

        if (rd.isNotEmpty()) {
            val ad = md5(md5(wa + cr) + rd)
            formBuilder.add("AD", ad)
        }

        val request = Request.Builder()
            .url("$routerIp/goform/goform_set_cmd_process")
            .header("Referer", "$routerIp/index.html")
            .header("X-Requested-With", "XMLHttpRequest")
            .post(formBuilder.build())
            .build()

        try {
            client.newCall(request).execute().use { res ->
                val text = res.body?.string() ?: ""
                val result = JSONObject(text).optString("result")
                if (result == "0") {
                    Pair(true, "Login အောင်မြင်သည်")
                } else {
                    Pair(false, "Login မအောင်မြင်ပါ (Result: $result)")
                }
            }
        } catch (e: Exception) {
            Pair(false, "Router ချိတ်ဆက်မရပါ: ${e.message}")
        }
    }

    fun calculateBandHexMask(bands: List<Int>): String {
        var mask = 0L
        for (band in bands) {
            if (band in 1..64) {
                mask = mask or (1L shl (band - 1))
            }
        }
        return mask.toString(16).uppercase()
    }

    suspend fun lockBands(bands: List<Int>): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val hexMask = calculateBandHexMask(bands)
        val adToken = computeAdToken()

        // ZTE မော်ဒယ်အလိုက် သုံးလေ့ရှိသော Band Lock Command များကို စမ်းသပ်ပို့ဆောင်ခြင်း
        val payloads = listOf(
            mapOf("goformId" to "SET_BEARER_PREFERENCE", "BearerPreference" to "Only_LTE", "BandSelection" to hexMask),
            mapOf("goformId" to "WAN_PERFORM_BAND_LOCK", "lte_band_lock" to hexMask),
            mapOf("goformId" to "SET_LTE_BAND_LOCK", "lte_band_lock" to hexMask)
        )

        var lastResponse = ""
        for (params in payloads) {
            val formBuilder = FormBody.Builder().add("isTest", "false")
            params.forEach { (k, v) -> formBuilder.add(k, v) }
            if (adToken.isNotEmpty()) {
                formBuilder.add("AD", computeAdToken())
            }

            val request = Request.Builder()
                .url("$routerIp/goform/goform_set_cmd_process")
                .header("Referer", "$routerIp/index.html")
                .header("X-Requested-With", "XMLHttpRequest")
                .post(formBuilder.build())
                .build()

            try {
                client.newCall(request).execute().use { res ->
                    lastResponse = res.body?.string() ?: ""
                    val r = JSONObject(lastResponse).optString("result")
                    if (r == "0" || r == "success") {
                        return@withContext Pair(true, "Band ${bands.joinToString(",")} (Hex: $hexMask) Lock ချပြီးပါပြီ")
                    }
                }
            } catch (e: Exception) {
                lastResponse = e.message ?: "Error"
            }
        }
        Pair(false, "Band Lock မအောင်မြင်ပါ: $lastResponse")
    }

    suspend fun getSignalStatus(): String = withContext(Dispatchers.IO) {
        val info = getParams("lte_rsrp,lte_rsrq,lte_sinr,lte_ca_pcell_band,network_type")
        val band = info.optString("lte_ca_pcell_band", "-")
        val rsrp = info.optString("lte_rsrp", "-")
        val sinr = info.optString("lte_sinr", "-")
        val net = info.optString("network_type", "-")
        "Network: $net | Band: B$band | RSRP: $rsrp dBm | SINR: $sinr dB"
    }

    private fun sha256(input: String): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun md5(input: String): String {
        return MessageDigest.getInstance("MD5")
            .digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}

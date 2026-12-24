package com.backup.source

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.util.Locale

sealed interface MikrotikState {
    data object Disconnected : MikrotikState
    data class Connected(
        val loginUrl: String,
        val networkLabel: String,
        val wifiNetwork: Network? = null,
        val needsWifiBinding: Boolean = false
    ) : MikrotikState
}

object MikrotikDetector {
    private const val CAPTIVE_PROBE_URL = "http://connectivitycheck.gstatic.com/generate_204"
    private val MIKROTIK_MARKERS = listOf(
        "mikrotik",
        "routeros",
        "chap-id",
        "chap-challenge",
        "link-login",
        "mac-esc",
        "login-by",
        "$(username)",
        "$(link-login",
        "hotspot",
        "name=\"sendin\""
    )

    @Suppress("DEPRECATION")
    private fun findWifiNetwork(cm: ConnectivityManager): Network? {
        val active = cm.activeNetwork
        if (active != null) {
            val activeCaps = cm.getNetworkCapabilities(active)
            if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                return active
            }
        }
        return cm.allNetworks.firstOrNull { net ->
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveGatewayIp(context: Context, cm: ConnectivityManager, wifiNetwork: Network): String? {
        val routeGateway = cm.getLinkProperties(wifiNetwork)
            ?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway
            ?.hostAddress
        if (!routeGateway.isNullOrBlank()) return routeGateway

        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        val gwInt = wm.dhcpInfo?.gateway ?: 0
        if (gwInt == 0) return null
        return String.format(
            Locale.US,
            "%d.%d.%d.%d",
            gwInt and 0xff,
            gwInt shr 8 and 0xff,
            gwInt shr 16 and 0xff,
            gwInt shr 24 and 0xff
        )
    }

    private fun extractRedirectUrl(html: String): String? {
        val metaRegex = Regex("""content\s*=\s*["']\d+\s*;\s*url\s*=\s*([^"'>\s]+)""", RegexOption.IGNORE_CASE)
        metaRegex.find(html)?.groupValues?.getOrNull(1)?.let { url ->
            if (url.startsWith("http://") || url.startsWith("https://")) return url
        }
        val jsRegex = Regex("""(?:window\.)?location(?:\.href)?\s*=\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
        jsRegex.find(html)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    private fun looksLikeMikrotikHotspot(body: String, serverHeader: String?): Boolean {
        val lowerServer = serverHeader.orEmpty().lowercase(Locale.US)
        if ("mikrotik" in lowerServer || "routeros" in lowerServer) return true
        val lowerBody = body.lowercase(Locale.US)
        if (MIKROTIK_MARKERS.any { it in lowerBody }) return true
        val hasLoginForm = "name=\"username\"" in lowerBody && "name=\"password\"" in lowerBody && "/login" in lowerBody
        return hasLoginForm
    }

    private fun probeUrl(network: Network, urlStr: String, timeoutMs: Int = 2500): Pair<Int, Pair<String?, String>>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (network.openConnection(URL(urlStr)) as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            val code = conn.responseCode
            val location = conn.getHeaderField("Location")
            val server = conn.getHeaderField("Server")
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                val buf = CharArray(16384)
                val read = reader.read(buf)
                if (read > 0) String(buf, 0, read) else ""
            }.orEmpty()
            code to ((location ?: server) to body)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun probeGatewayMikrotik(network: Network, gateway: String): String? {
        for (path in listOf("/login", "/status")) {
            val target = "http://$gateway$path"
            var conn: HttpURLConnection? = null
            try {
                conn = (network.openConnection(URL(target)) as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 2000
                    readTimeout = 2000
                    useCaches = false
                }
                val code = conn.responseCode
                val server = conn.getHeaderField("Server")
                val finalUrl = conn.url?.toString() ?: target
                if (code in 200..399) {
                    val body = conn.inputStream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                        val buf = CharArray(16384)
                        val read = reader.read(buf)
                        if (read > 0) String(buf, 0, read) else ""
                    }.orEmpty()
                    if (looksLikeMikrotikHotspot(body, server)) {
                        return finalUrl.ifBlank { "http://$gateway/login" }
                    }
                }
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    suspend fun detect(context: Context): MikrotikState = withContext(Dispatchers.IO) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@withContext MikrotikState.Disconnected

        val wifiNetwork = findWifiNetwork(cm) ?: return@withContext MikrotikState.Disconnected
        val caps = cm.getNetworkCapabilities(wifiNetwork) ?: return@withContext MikrotikState.Disconnected
        val gateway = resolveGatewayIp(context, cm, wifiNetwork)
        val hasCaptiveCapability = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val needsBinding = !isValidated

        val probe = probeUrl(wifiNetwork, CAPTIVE_PROBE_URL)
        if (probe != null) {
            val (code, meta) = probe
            val (headerVal, body) = meta
            if (code in 300..399 && !headerVal.isNullOrBlank() &&
                (headerVal.startsWith("http://") || headerVal.startsWith("https://"))
            ) {
                return@withContext MikrotikState.Connected(
                    loginUrl = headerVal,
                    networkLabel = gateway ?: "MikroTik Hotspot",
                    wifiNetwork = wifiNetwork,
                    needsWifiBinding = needsBinding
                )
            }
            if (code == 200 && body.isNotBlank()) {
                val redirectUrl = extractRedirectUrl(body)
                if (!redirectUrl.isNullOrBlank()) {
                    return@withContext MikrotikState.Connected(
                        loginUrl = redirectUrl,
                        networkLabel = gateway ?: "MikroTik Hotspot",
                        wifiNetwork = wifiNetwork,
                        needsWifiBinding = needsBinding
                    )
                }
                if (looksLikeMikrotikHotspot(body, headerVal)) {
                    val url = gateway?.let { "http://$it/login" } ?: CAPTIVE_PROBE_URL
                    return@withContext MikrotikState.Connected(
                        loginUrl = url,
                        networkLabel = gateway ?: "MikroTik Hotspot",
                        wifiNetwork = wifiNetwork,
                        needsWifiBinding = needsBinding
                    )
                }
            }
        }

        if (!gateway.isNullOrBlank()) {
            val mikrotikUrl = probeGatewayMikrotik(wifiNetwork, gateway)
            if (!mikrotikUrl.isNullOrBlank()) {
                return@withContext MikrotikState.Connected(
                    loginUrl = mikrotikUrl,
                    networkLabel = gateway,
                    wifiNetwork = wifiNetwork,
                    needsWifiBinding = needsBinding
                )
            }
        }

        if (hasCaptiveCapability) {
            val fallbackUrl = gateway?.let { "http://$it/login" } ?: CAPTIVE_PROBE_URL
            return@withContext MikrotikState.Connected(
                loginUrl = fallbackUrl,
                networkLabel = gateway ?: "MikroTik Hotspot",
                wifiNetwork = wifiNetwork,
                needsWifiBinding = needsBinding
            )
        }

        MikrotikState.Disconnected
    }

    fun bindProcessToWifiIfNeeded(context: Context, state: MikrotikState) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        if (state is MikrotikState.Connected && state.needsWifiBinding && state.wifiNetwork != null) {
            cm.bindProcessToNetwork(state.wifiNetwork)
        } else {
            cm.bindProcessToNetwork(null)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MikrotikPortalScreen(
    loginUrl: String,
    networkLabel: String,
    onRefreshNetwork: () -> Unit
) {
    var progress by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var lastPropUrl by remember { mutableStateOf(loginUrl) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler(enabled = webViewRef?.canGoBack() == true) {
        webViewRef?.goBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.stopLoading()
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1E4FD6))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "بوابة شبكة المايكروتك",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = networkLabel,
                    color = Color(0xFFDBEAFE),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = {
                    loadError = null
                    webViewRef?.reload()
                    onRefreshNetwork()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
            ) {
                Text("تحديث", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (progress in 1..99) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = Color(0xFF2563EB),
                trackColor = Color(0xFFE2E8F0)
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            loadWithOverviewMode = true
                            useWideViewPort = true
                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            setSupportZoom(true)
                            builtInZoomControls = true
                            displayZoomControls = false
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val scheme = request?.url?.scheme?.lowercase(Locale.US)
                                return scheme != "http" && scheme != "https"
                            }

                            override fun onPageStarted(
                                view: WebView?,
                                url: String?,
                                favicon: android.graphics.Bitmap?
                            ) {
                                loadError = null
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                progress = 100
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    loadError = error?.description?.toString() ?: "تعذر تحميل صفحة تسجيل الدخول"
                                }
                            }
                        }
                        loadUrl(loginUrl)
                        webViewRef = this
                    }
                },
                update = { view ->
                    if (lastPropUrl != loginUrl) {
                        lastPropUrl = loginUrl
                        loadError = null
                        view.loadUrl(loginUrl)
                    }
                }
            )

            if (loadError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White)
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "تعذر فتح صفحة الشبكة داخل التطبيق",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = loadError ?: "",
                        fontSize = 12.sp,
                        color = Color(0xFF64748B)
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = {
                            loadError = null
                            webViewRef?.loadUrl(loginUrl)
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("إعادة المحاولة")
                    }
                }
            }
        }
    }
}

package org.telegram.utils.proxy

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import org.telegram.messenger.*
import org.telegram.tgnet.ConnectionsManager
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

/** Catalog changes run on the UI thread alongside SharedConfig.proxyList. */
object FoxServers {
    private const val TTL = 15 * 60_000L
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs get() = ApplicationLoader.applicationContext.getSharedPreferences("fox_servers", Context.MODE_PRIVATE)
    private fun user() = UserConfig.getInstance(UserConfig.selectedAccount).clientUserId
    private fun key() = "subscription_" + user()
    private var generation = 0
    private var lastUser = -1L
    private var started = 0L
    private var loading = false
    private var failed = false
    private var timer: Runnable? = null
    private var vpnTimer: Runnable? = null
    private var vpnChecking = false
    @Volatile private var wifi: Boolean? = null

    // A catalog rename or credential change must not orphan the user's preferences.
    private val keys = java.util.WeakHashMap<ProxySettings, String>()
    private fun identity(profile: ProxySettings): String = keys.getOrPut(profile) {
        val id = FoxCatalog.id(profile)
        if (id != 0L) "server_$id" else {
            val raw = listOf(profile.type.name, profile.address, profile.port.toString(),
                profile.user, profile.password, profile.secret, profile.xrayConfig).joinToString("\u0000")
            "custom_" + Utilities.bytesToHex(Utilities.computeSHA256(raw.toByteArray()))
        }
    }

    @JvmStatic fun pinned(profile: ProxySettings) = prefs.getBoolean("pin_" + identity(profile), false)
    @JvmStatic fun pin(profile: ProxySettings, value: Boolean) {
        prefs.edit().putBoolean("pin_" + identity(profile), value).apply()
    }
    @JvmStatic fun alias(profile: ProxySettings) = prefs.getString("alias_" + identity(profile), "").orEmpty()
    @JvmStatic fun rename(profile: ProxySettings, name: String) {
        prefs.edit().putString("alias_" + identity(profile), name.trim()).apply()
    }
    private fun networkKey() = if (wifi ?: ApplicationLoader.isConnectedToWiFi()) "last_wifi" else "last_mobile"
    @JvmStatic fun remember(profile: ProxySettings) {
        if (FoxCatalog.id(profile) == 0L) prefs.edit().putString(networkKey(), identity(profile)).apply()
    }
    @JvmStatic fun edited(old: ProxySettings, profile: ProxySettings) {
        if (old == profile || FoxCatalog.id(old) != 0L || FoxCatalog.id(profile) != 0L) return
        if (pinned(old)) pin(profile, true)
        if (alias(old).isNotBlank()) rename(profile, alias(old))
        for (key in listOf("last_wifi", "last_mobile")) {
            if (prefs.getString(key, null) == identity(old)) prefs.edit().putString(key, identity(profile)).apply()
        }
    }

    @JvmStatic fun visible(profile: ProxySettings) =
        FoxCatalog.matches(profile, wifi ?: ApplicationLoader.isConnectedToWiFi())

    @JvmStatic fun networkChanged() {
        val connectedWifi = ApplicationLoader.isConnectedToWiFi()
        if (ApplicationLoader.currentNetworkInfo?.isConnected != true || wifi == connectedWifi) return
        val changed = wifi != null
        wifi = connectedWifi
        SharedConfig.loadProxyList()
        for (info in SharedConfig.proxyList) {
            info.availableCheckTime = 0
            info.available = false
            info.ping = 0
        }
        refresh(false)
        selectNetwork(changed)
        notifyList()
    }

    private fun selectNetwork(changed: Boolean = false) {
        val current = SharedConfig.currentProxy ?: return
        if (wifi == null || (!changed && visible(current.settings))) return
        val next = if (FoxCatalog.id(current.settings) != 0L) {
            // Catalog routing is independent of remembered manual profiles.
            if (visible(current.settings)) return
            SharedConfig.proxyList.firstOrNull { FoxCatalog.id(it.settings) != 0L && visible(it.settings) }
        } else {
            val last = prefs.getString(networkKey(), null)?.takeIf { it.startsWith("custom_") } ?: return
            SharedConfig.proxyList.firstOrNull { FoxCatalog.id(it.settings) == 0L && identity(it.settings) == last }
        } ?: return
        if (next === current) return
        val enabled = SharedConfig.isProxyEnabled()
        SharedConfig.currentProxy = next
        remember(next.settings)
        val editor = MessagesController.getGlobalMainSettings().edit()
        next.settings.toSharedPreferences(editor)
        editor.apply()
        if (enabled) ConnectionsManager.setProxySettings(true, next.settings)
    }

    @JvmStatic fun linked() = user() != 0L && !prefs.getString(key(), "").isNullOrEmpty()
    @JvmStatic fun status(): Int = when {
        loading -> R.string.FoxUpdating
        failed -> R.string.FoxUnavailable
        prefs.getLong("owner", 0L) == user() && linked() -> R.string.FoxSponsor
        linked() -> R.string.FoxStandard
        else -> R.string.FoxLink
    }

    @JvmStatic fun link(value: String) {
        if (user() == 0L) return
        prefs.edit().putString(key(), value).remove("owner").apply()
        refresh(true)
    }

    @JvmStatic fun refresh(force: Boolean) {
        val uid = user()
        if (loading && uid == lastUser) return
        val now = System.currentTimeMillis()
        if (!force && uid == lastUser && now - started in 0 until (if (failed) 30_000L else TTL)) return
        lastUser = uid
        started = now
        val ticket = ++generation
        SharedConfig.loadProxyList()
        val sub = if (uid == 0L) "" else prefs.getString(key(), "").orEmpty()
        if (uid == 0L || prefs.getLong("owner", 0L) != uid) {
            clearRestricted()
        }
        loading = true
        notifyList()
        timer?.let { AndroidUtilities.cancelRunOnUIThread(it) }
        timer = Runnable { refresh(true) }.also { AndroidUtilities.runOnUIThread(it, TTL) }
        scheduleVpnCheck()
        worker.execute {
            val result = runCatching {
                val token = String(Base64.decode(BuildConfig.FOX_SERVERS_KEY, Base64.DEFAULT), Charsets.UTF_8)
                require(token.isNotBlank())
                val url = URL("https://vpnghost.space/api/servers?token=" + URLEncoder.encode(token, "UTF-8"))
                val c = url.openConnection() as HttpsURLConnection
                try {
                    c.connectTimeout = 8000
                    c.readTimeout = 10000
                    c.instanceFollowRedirects = false
                    c.useCaches = false
                    if (sub.isNotEmpty()) c.setRequestProperty("X-Sub-Url", sub)
                    if (uid != 0L) c.setRequestProperty("X-Tg-Id", uid.toString())
                    require(c.responseCode == 200)
                    val body = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val json = JSONObject(body)
                    val sponsor = json.optBoolean("is_sponsor", false)
                    val profiles = FoxCatalog.parse(json, sub.isNotEmpty() || sponsor)
                    profiles to sponsor
                } finally {
                    c.disconnect()
                }
            }.getOrNull()
            AndroidUtilities.runOnUIThread {
                if (ticket != generation) return@runOnUIThread
                if (uid != user()) {
                    refresh(true)
                    return@runOnUIThread
                }
                loading = false
                failed = result == null
                if (result != null) {
                    prefs.edit().putLong("owner", if (result.second) uid else 0L)
                        .putLong("expiry", System.currentTimeMillis() + TTL).apply()
                    merge(result.first)
                    selectNetwork()
                } else if (System.currentTimeMillis() >= prefs.getLong("expiry", 0L)) {
                    clearRestricted()
                }
                notifyList()
            }
        }
    }

    private fun clearRestricted() {
        prefs.edit().remove("owner").remove("expiry").apply()
        val stale = SharedConfig.proxyList.filter { FoxCatalog.isSponsor(it.settings) }
        for (info in stale) SharedConfig.deleteProxy(info)
    }

    private fun notifyList() {
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
    }

    @JvmStatic fun vpnAutoEnabled() = prefs.getBoolean("vpn_auto", false)
    @JvmStatic fun setVpnAutoEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("vpn_auto", enabled).apply()
        vpnTimer?.let { AndroidUtilities.cancelRunOnUIThread(it) }
        if (enabled) scheduleVpnCheck()
    }

    private fun scheduleVpnCheck() {
        vpnTimer?.let { AndroidUtilities.cancelRunOnUIThread(it) }
        if (!vpnAutoEnabled()) return
        vpnTimer = Runnable { checkVpnNow(); scheduleVpnCheck() }.also { AndroidUtilities.runOnUIThread(it, 60_000L) }
    }

    private fun checkVpnNow() {
        if (!vpnAutoEnabled() || vpnChecking || !SharedConfig.isProxyEnabled()) return
        val current = SharedConfig.currentProxy ?: return
        if (FoxCatalog.id(current.settings) == 0L) return
        vpnChecking = true
        ConnectionsManager.getInstance(UserConfig.selectedAccount).checkProxy(current.settings) { ping: Long ->
            AndroidUtilities.runOnUIThread {
                if (ping >= 0) { vpnChecking = false; return@runOnUIThread }
                val candidates = SharedConfig.proxyList.filter { it !== current && FoxCatalog.id(it.settings) != 0L && visible(it.settings) }
                tryNextVpn(candidates, 0)
            }
        }
    }

    private fun tryNextVpn(candidates: List<SharedConfig.ProxyInfo>, index: Int) {
        if (index >= candidates.size) { vpnChecking = false; return }
        val candidate = candidates[index]
        ConnectionsManager.getInstance(UserConfig.selectedAccount).checkProxy(candidate.settings) { ping: Long ->
            AndroidUtilities.runOnUIThread {
                if (ping < 0) { tryNextVpn(candidates, index + 1); return@runOnUIThread }
                SharedConfig.currentProxy = candidate
                remember(candidate.settings)
                val editor = MessagesController.getGlobalMainSettings().edit()
                candidate.settings.toSharedPreferences(editor)
                editor.apply()
                ConnectionsManager.setProxySettings(true, candidate.settings)
                vpnChecking = false
                notifyList()
            }
        }
    }

    private fun merge(profiles: Map<Long, ProxySettings>) {
        val remaining = profiles.toMutableMap()
        var changed = false
        for (info in SharedConfig.proxyList.toList()) {
            val id = FoxCatalog.id(info.settings)
            if (id == 0L) continue
            val replacement = remaining.remove(id)
            if (replacement == null) {
                SharedConfig.deleteProxy(info)
            } else if (replacement != info.settings) {
                val reconnect = info.settings.xrayConfig != replacement.xrayConfig
                info.settings = replacement
                info.ping = 0
                info.availableCheckTime = 0
                info.checking = false
                info.available = false
                if (info === SharedConfig.currentProxy) {
                    val editor = MessagesController.getGlobalMainSettings().edit()
                    replacement.toSharedPreferences(editor)
                    editor.apply()
                    if (reconnect && SharedConfig.isProxyEnabled()) ConnectionsManager.setProxySettings(true, replacement)
                }
                changed = true
            }
        }
        for (profile in remaining.values) {
            SharedConfig.proxyList.add(SharedConfig.ProxyInfo(profile))
            changed = true
        }
        if (changed) SharedConfig.saveProxyList()
    }
}


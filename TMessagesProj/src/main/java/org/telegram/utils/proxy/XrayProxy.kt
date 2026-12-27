package org.telegram.utils.proxy

import android.os.SystemClock
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.RequestTimeDelegate
import org.xrayrust.mobile.XrayCore
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** One authenticated loopback listener shared by the Telegram accounts in this process. */
object XrayProxy {
    private const val HOST = "127.0.0.1"
    private const val USER = "catogram"
    private const val TIMEOUT = 20_000L
    private val worker = Executors.newSingleThreadExecutor()
    // Closing a previous core can block while its connections drain.
    private val cleanup = Executors.newSingleThreadExecutor()
    private val probes = Executors.newFixedThreadPool(2)

    private class Session(val profile: ProxySettings) {
        val ready = CountDownLatch(1)
        @Volatile var endpoint: Endpoint? = null
        @Volatile var error = 0
    }

    private class Endpoint(val core: XrayCore, val port: Int, val password: String) {
        fun close() {
            runCatching { core.stop() }
            runCatching { core.close() }
        }
    }

    @Volatile private var active: Session? = null

    private fun open(profile: ProxySettings): Endpoint {
        val port = ServerSocket(0, 1, InetAddress.getByName(HOST)).use { it.localPort }
        val password = UUID.randomUUID().toString()
        val json = XrayProfile.localConfig(profile.xrayConfig, port, USER, password)
        val core = XrayCore.create(json, runtimeWorkerThreads = 2)
        try {
            core.start()
            return Endpoint(core, port, password)
        } catch (e: Throwable) {
            core.close()
            throw e
        }
    }

    // Until the listener is ready keep Telegram in proxy mode, never fall back to direct.
    private fun install(endpoint: Endpoint?, account: Int) {
        val accounts = if (account < 0) 0 until UserConfig.MAX_ACCOUNT_COUNT else account..account
        for (index in accounts) {
            ConnectionsManager.native_setProxySettings(index, HOST, endpoint?.port ?: 9,
                USER, endpoint?.password ?: "", "")
        }
    }

    @JvmStatic @Synchronized
    fun activate(profile: ProxySettings, account: Int) {
        val existing = active
        if (existing != null && existing.profile == profile && (account >= 0 || existing.error == 0)) {
            install(existing.endpoint, account)
            return
        }
        stop()
        val session = Session(profile)
        active = session
        install(null, account)
        AndroidUtilities.runOnUIThread({
            if (active === session && session.error == 0) {
                val state = ConnectionsManager.getInstance(UserConfig.selectedAccount).connectionState
                if (state != ConnectionsManager.ConnectionStateConnected && state != ConnectionsManager.ConnectionStateUpdating) {
                    session.error = R.string.XrayVpnTimeout
                    refresh()
                }
            }
        }, TIMEOUT)
        worker.execute {
            if (active !== session) return@execute
            val endpoint = try {
                open(profile)
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            }
            AndroidUtilities.runOnUIThread {
                synchronized(this) {
                    if (active !== session) {
                        if (endpoint != null) cleanup.execute { endpoint.close() }
                    } else {
                        session.endpoint = endpoint
                        if (endpoint == null) session.error = R.string.XrayVpnStartFailed
                        else install(endpoint, -1)
                        session.ready.countDown()
                        refresh()
                    }
                }
            }
        }
    }

    private fun refresh() {
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
    }

    @JvmStatic @Synchronized
    fun stop() {
        val session = active ?: return
        active = null
        session.ready.countDown()
        session.endpoint?.let { cleanup.execute { it.close() } }
    }

    @JvmStatic
    fun error(profile: ProxySettings): Int = active?.takeIf { it.profile == profile }?.error ?: 0

    /** Test an actual Telegram DC through this profile, never just the local listening port. */
    @JvmStatic
    fun check(profile: ProxySettings, account: Int, callback: RequestTimeDelegate) {
        val completed = java.util.concurrent.atomic.AtomicBoolean()
        fun finish(time: Long) {
            if (completed.compareAndSet(false, true)) callback.run(time)
        }
        probes.execute {
            if (!FoxServers.visible(profile)) {
                finish(-1L)
                return@execute
            }
            val deadline = SystemClock.elapsedRealtime() + TIMEOUT
            AndroidUtilities.runOnUIThread({ finish(-1L) }, TIMEOUT)
            var temporary: Endpoint? = null
            val result = AtomicLong(-1L)
            try {
                val session = active?.takeIf { it.profile == profile }
                val endpoint = if (session != null) {
                    session.ready.await((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                    session.endpoint
                } else open(profile).also { temporary = it }
                if (endpoint != null && !completed.get()) {
                    val done = CountDownLatch(1)
                    ConnectionsManager.native_checkProxy(account, HOST, endpoint.port, USER, endpoint.password, "") {
                        result.set(it)
                        done.countDown()
                    }
                    done.await((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                }
            } catch (_: Exception) {
                result.set(-1L)
            } catch (_: LinkageError) {
                result.set(-1L)
            } finally {
                finish(result.get())
                temporary?.close()
            }
        }
    }
}

// SPDX-License-Identifier: Apache-2.0
// Upstream copyright 2026 Dmitry Dagunts.
// Adapted and modified for RoomCast (2026), Apache-2.0.
// https://github.com/ddagunts/ScreenCast/blob/60f2e9ab57361c98c3c14accb86db329b84ee546/app/src/main/java/io/github/ddagunts/screencast/util/NsdBrowser.kt
package cn.roomcast.mirror

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.annotation.TargetApi

class NsdBrowser<T : Any>(
    context: Context,
    private val serviceType: String,
    private val sortKey: (T) -> String,
    private val map: (NsdServiceInfo) -> T?,
) {
    private val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
    private val lock = Any()
    private val devices = HashMap<String, T>()
    private val infoCallbacks = HashMap<String, NsdManager.ServiceInfoCallback>()
    private var users = 0
    private var generation = 0
    private var listener: NsdManager.DiscoveryListener? = null

    @Volatile var list = emptyList<T>()
        private set
    @Volatile var error = ""
        private set

    private fun report(message: String) { error = message }

    fun start() {
        synchronized(lock) {
            if (users++ > 0) return
            error = ""
            val gen = ++generation
            val l = discoveryListener(gen)
            listener = l
            runCatching { nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, l) }
                .onFailure { report("$serviceType: discoverServices failed: $it") }
        }
    }

    fun stop() {
        synchronized(lock) {
            if (users == 0 || --users > 0) return
            generation++
            listener?.let { l -> runCatching { nsd.stopServiceDiscovery(l) } }
            listener = null
            if (Build.VERSION.SDK_INT >= 34) {
                infoCallbacks.values.forEach { cb -> runCatching { nsd.unregisterServiceInfoCallback(cb) } }
            }
            infoCallbacks.clear()
            // Nothing will report these as lost while we're not browsing, so
            // drop them rather than show stale entries when browsing resumes.
            devices.clear()
            publish()
        }
    }

    private fun discoveryListener(gen: Int) = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, e: Int) = report("$type: discovery start failed $e")
        override fun onStopDiscoveryFailed(type: String, e: Int) = report("$type: discovery stop failed $e")
        override fun onServiceFound(info: NsdServiceInfo) {
            resolve(gen, info)
        }
        override fun onServiceLost(info: NsdServiceInfo) {
            synchronized(lock) {
                if (gen != generation) return
                if (Build.VERSION.SDK_INT >= 34) {
                    infoCallbacks.remove(info.serviceName)
                        ?.let { cb -> runCatching { nsd.unregisterServiceInfoCallback(cb) } }
                }
                if (devices.remove(info.serviceName) != null) publish()
            }
        }
    }

    private fun resolve(gen: Int, info: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= 34) {
            registerInfoCallback(gen, info)
        } else {
            LegacyResolveQueue.enqueue(nsd, info) { resolved -> onResolved(gen, info.serviceName, resolved) }
        }
    }

    @TargetApi(34)
    private fun registerInfoCallback(gen: Int, info: NsdServiceInfo) {
        synchronized(lock) {
            if (gen != generation || info.serviceName in infoCallbacks) return
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(e: Int) =
                    report("resolve registration failed $e for ${info.serviceName}")
                override fun onServiceUpdated(updated: NsdServiceInfo) = onResolved(gen, info.serviceName, updated)
                override fun onServiceLost() {}
                override fun onServiceInfoCallbackUnregistered() {}
            }
            runCatching { nsd.registerServiceInfoCallback(info, Runnable::run, cb) }
                .onSuccess { infoCallbacks[info.serviceName] = cb }
                .onFailure { report("registerServiceInfoCallback failed for ${info.serviceName}: $it") }
        }
    }

    private fun onResolved(gen: Int, key: String, info: NsdServiceInfo) {
        val device = map(info) ?: return
        synchronized(lock) {
            if (gen != generation) return
            devices[key] = device
            publish()
        }
    }

    private fun publish() {
        list = devices.values.sortedBy(sortKey)
    }

    // Serializes legacy resolveService() calls across every browser in the
    // process. Callbacks arrive on NsdManager's thread.
    private object LegacyResolveQueue {
        private class Request(val nsd: NsdManager, val info: NsdServiceInfo, val onResolved: (NsdServiceInfo) -> Unit)

        private val pending = ArrayDeque<Request>()
        private var busy = false

        fun enqueue(nsd: NsdManager, info: NsdServiceInfo, onResolved: (NsdServiceInfo) -> Unit) {
            synchronized(this) {
                if (pending.any { it.info.serviceName == info.serviceName && it.info.serviceType == info.serviceType }) return
                pending.addLast(Request(nsd, info, onResolved))
            }
            next()
        }

        private fun next() {
            val req = synchronized(this) {
                if (busy) return
                pending.removeFirstOrNull()?.also { busy = true } ?: return
            }
            @Suppress("DEPRECATION")
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, e: Int) {

                    done()
                }
                override fun onServiceResolved(i: NsdServiceInfo) {
                    runCatching { req.onResolved(i) }
                    done()
                }
            }
            @Suppress("DEPRECATION")
            runCatching { req.nsd.resolveService(req.info, listener) }
                .onFailure { done() }
        }

        private fun done() {
            synchronized(this) { busy = false }
            next()
        }
    }
}

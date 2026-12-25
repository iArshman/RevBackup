package com.revbackup.core.privilege

import android.content.Context

/**
 * Privilege daemon transport backend used by [PrivilegeManager] and daemon engines.
 */
enum class DaemonBackend {
    ROOT,
    SHIZUKU
}

/**
 * Narrow callback contract implemented by the daemon layer (`:engine:daemon` / `RevDaemonClient`)
 * so `:core:privilege` never depends on daemon or AIDL implementations.
 */
interface PrivilegeDaemonBridge {
    fun isBoundAndAlive(backend: DaemonBackend): Boolean
    suspend fun ping(context: Context, backend: DaemonBackend): String?
    suspend fun forceStop(context: Context, backend: DaemonBackend, packageName: String): Result<Unit>
}

object PrivilegeDaemonBridgeRegistry {
    @Volatile
    private var registered: PrivilegeDaemonBridge? = null

    fun register(bridge: PrivilegeDaemonBridge) {
        registered = bridge
    }

    fun getOrResolve(): PrivilegeDaemonBridge? {
        registered?.let { return it }
        runCatching {
            Class.forName("com.revbackup.core.daemon.RevDaemonClient")
                .getDeclaredField("INSTANCE")
                .get(null)
        }
        return registered
    }
}

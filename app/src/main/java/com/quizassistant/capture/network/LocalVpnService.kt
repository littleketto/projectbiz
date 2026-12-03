package com.quizassistant.capture.network

import android.net.VpnService
import android.util.Log
import com.quizassistant.core.telemetry.LogTags

/**
 * Plan A: Local VpnService stub registered in Phase 1.
 * Full TUN packet reader & fast TLS fallback will be implemented in Phase 2.
 */
class LocalVpnService : VpnService() {
    override fun onCreate() {
        super.onCreate()
        Log.d(LogTags.VPN, "LocalVpnService initialized (Phase 1 stub).")
    }

    override fun onRevoke() {
        super.onRevoke()
        stopSelf()
    }
}

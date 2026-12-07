package com.example.secmon

import android.content.Context
import com.example.secmon.cli.*
import com.example.secmon.core.SessionManager
import com.example.secmon.detect.IntegrityChecker
import com.example.secmon.model.Source

object AppGraph {
    val sessions = SessionManager()
    lateinit var registry: CommandRegistry
    lateinit var consoleSession: String

    fun init(ctx: Context) {
        if (::registry.isInitialized) return
        registry = CommandRegistry(sessions).apply {
            register(IntegrityCheckCmd(ctx)); register(NetStatusCmd(ctx))
            register(ConnListCmd(sessions)); register(ConnApproveCmd(sessions))
        }
        consoleSession = sessions.open(Source.IN_APP, "in-app console")
        IntegrityChecker(ctx).run().filter { it.value }.forEach { (k, _) ->
            sessions.open(if (k == "adb_enabled") Source.ADB else Source.ROOT, k, flagReason = k)
        }
    }
}

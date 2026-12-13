package com.urumi.app.performance

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import com.urumi.core.performance.RamPlan
import com.urumi.core.performance.RamPlanner
import com.urumi.core.settings.AppSettings

class DeviceResourceManager(private val context: Context) {
    private var lastCpu = Process.getElapsedCpuTime()
    private var lastWall = SystemClock.elapsedRealtime()

    fun memory(): ActivityManager.MemoryInfo = ActivityManager.MemoryInfo().also {
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(it)
    }

    fun plan(s: AppSettings, modelBytes: Long): RamPlan = memory().let {
        RamPlanner.plan(it.totalMem, it.availMem, modelBytes, s.ramBudgetMb, s.contextSize, s.autoMemoryManagement)
    }

    fun appMemoryMb(): Int = (Debug.getPss() / 1024).toInt()

    /** Share of all cores used by this app since the previous call. */
    fun cpuPercent(): Int {
        val cpu = Process.getElapsedCpuTime()
        val wall = SystemClock.elapsedRealtime()
        val percent = (cpu - lastCpu) * 100 / ((wall - lastWall).coerceAtLeast(1) * Runtime.getRuntime().availableProcessors())
        lastCpu = cpu
        lastWall = wall
        return percent.toInt().coerceIn(0, 100)
    }

    fun isOnline(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

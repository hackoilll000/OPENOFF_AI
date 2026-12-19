package com.example.core.hardware

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ThermalLevel
import java.io.File
import kotlin.math.max

/**
 * 100% local Android hardware telemetry probe reading live RAM, /proc/meminfo,
 * big.LITTLE CPU frequency topology, SIMD extensions, Vulkan support, storage, and thermals.
 * Every system call is defensively guarded so restricted emulators/ROMs never crash startup.
 */
class DeviceProfiler(private val context: Context) {

    fun captureProfile(): HardwareProfile {
        val memInfo = ActivityManager.MemoryInfo()
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.getMemoryInfo(memInfo)
        }

        val procMem = readProcMemInfo()
        val fallbackTotal = 4L * 1024L * 1024L * 1024L
        val totalRam = max(memInfo.totalMem, procMem["MemTotal"] ?: 0L).let { if (it > 0L) it else fallbackTotal }
        val availRam = max(memInfo.availMem, procMem["MemAvailable"] ?: 0L).let { if (it > 0L) it else totalRam / 2L }
        val swapTotal = procMem["SwapTotal"] ?: 0L

        val (freeStorage, totalStorage) = runCatching {
            val statFs = StatFs(Environment.getDataDirectory().path)
            statFs.availableBytes to statFs.totalBytes
        }.getOrDefault(0L to 0L)

        val topology = probeCpuTopology()
        val cpuFlags = readCpuFlags()
        val primaryAbi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "unknown"
        val (hasVulkan, vulkanVer) = probeVulkan()
        val thermal = readThermalLevel()

        val tier = RamBudgetCalculator.classifyTier(totalRam)
        val safetyReserve = RamBudgetCalculator.computeOsSafetyReserveBytes(tier)
        val rawUsable = RamBudgetCalculator.computeUsableBudgetBytes(availRam, tier)
        // Android's MemAvailable already excludes critical kernel pages; floor usable budget at
        // 60% of free RAM so 4 GB phones with ~1 GB free can still load tiny 100–470 MB models.
        val usableBudget = max(rawUsable, (availRam * 0.60).toLong())

        return HardwareProfile(
            totalRamBytes = totalRam,
            availableRamBytes = availRam,
            swapTotalBytes = swapTotal,
            freeStorageBytes = freeStorage,
            totalStorageBytes = totalStorage,
            logicalCores = topology.first,
            perfCores = topology.second,
            effCores = topology.third,
            primaryAbi = primaryAbi,
            hasDotProd = containsWord(cpuFlags, "asimddp"),
            hasFp16 = containsWord(cpuFlags, "fphp") || containsWord(cpuFlags, "asimdhp"),
            hasI8mm = containsWord(cpuFlags, "i8mm"),
            hasBf16 = containsWord(cpuFlags, "bf16"),
            hasSve = containsWord(cpuFlags, "sve"),
            hasVulkan = hasVulkan,
            vulkanVersion = vulkanVer,
            thermalLevel = thermal,
            tier = tier,
            osSafetyReserveBytes = safetyReserve,
            usableBudgetBytes = usableBudget,
        )
    }

    private fun readProcMemInfo(): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        runCatching {
            File("/proc/meminfo").forEachLine { line ->
                val parts = line.split(":")
                if (parts.size == 2) {
                    val key = parts[0].trim()
                    val num = parts[1].trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()
                    if (num != null) result[key] = num * 1024L
                }
            }
        }
        return result
    }

    private fun probeCpuTopology(): Triple<Int, Int, Int> {
        val logical = max(1, Runtime.getRuntime().availableProcessors())
        val freqs = (0 until logical).map { idx ->
            runCatching {
                File("/sys/devices/system/cpu/cpu$idx/cpufreq/cpuinfo_max_freq")
                    .readText()
                    .trim()
                    .toLong()
            }.getOrDefault(0L)
        }
        val valid = freqs.filter { it > 0L }
        if (valid.isEmpty()) return Triple(logical, max(1, logical / 2), (logical - max(1, logical / 2)).coerceAtLeast(0))
        val minF = valid.min()
        val maxF = valid.max()
        if (minF == maxF) return Triple(logical, logical, 0)
        val threshold = minF + ((maxF - minF) * 0.35).toLong()
        val perf = freqs.count { it >= threshold }.coerceAtLeast(1)
        val eff = (logical - perf).coerceAtLeast(0)
        return Triple(logical, perf, eff)
    }

    private fun readCpuFlags(): String = runCatching {
        File("/proc/cpuinfo").useLines { lines ->
            lines.firstOrNull { it.startsWith("Features") || it.startsWith("flags") }
                ?.substringAfter(':', "")
                .orEmpty()
        }
    }.getOrDefault("")

    private fun probeVulkan(): Pair<Boolean, String> = runCatching {
        val features = context.packageManager?.systemAvailableFeatures ?: return@runCatching false to "Unavailable"
        val vulkanFeature = features.firstOrNull { it?.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
            ?: return@runCatching false to "Unavailable"
        val major = (vulkanFeature.version ushr 22) and 0x3FF
        val minor = (vulkanFeature.version ushr 12) and 0x3FF
        true to "Vulkan $major.$minor"
    }.getOrDefault(false to "Unavailable")

    private fun readThermalLevel(): ThermalLevel {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalLevel.NOMINAL
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching ThermalLevel.NOMINAL
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE,
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.NOMINAL
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalLevel.CRITICAL
                else -> ThermalLevel.NOMINAL
            }
        }.getOrDefault(ThermalLevel.NOMINAL)
    }

    private fun containsWord(source: String, token: String): Boolean {
        val regex = Regex("(^|\\s)${Regex.escape(token)}(\\s|$)")
        return regex.containsMatchIn(source)
    }
}

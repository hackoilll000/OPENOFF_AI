package com.example.core.thermal

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.example.domain.model.ThermalLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Observes Android OS thermal status callbacks so inference can step down threads
 * at MODERATE and cleanly pause generation at SEVERE/CRITICAL.
 */
class ThermalMonitor(private val context: Context) {
    private val _thermalLevel = MutableStateFlow(ThermalLevel.NOMINAL)
    val thermalLevel: StateFlow<ThermalLevel> = _thermalLevel.asStateFlow()

    private var listener: PowerManager.OnThermalStatusChangedListener? = null

    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || listener != null) return
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching
            _thermalLevel.value = mapStatus(pm.currentThermalStatus)
            val newListener = PowerManager.OnThermalStatusChangedListener { status ->
                _thermalLevel.value = mapStatus(status)
            }
            pm.addThermalStatusListener(newListener)
            listener = newListener
        }
    }

    fun stop() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val active = listener ?: return
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.removeThermalStatusListener(active)
        }
        listener = null
    }

    private fun mapStatus(status: Int): ThermalLevel = when (status) {
        PowerManager.THERMAL_STATUS_NONE,
        PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.NOMINAL
        PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
        PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
        PowerManager.THERMAL_STATUS_CRITICAL,
        PowerManager.THERMAL_STATUS_EMERGENCY,
        PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalLevel.CRITICAL
        else -> ThermalLevel.NOMINAL
    }
}

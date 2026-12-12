package com.fardriver.control

import android.content.Context
import kotlin.math.PI

/** Read-only telemetry calibration. Never writes to the controller. */
object FarDriverCalibrationV11 {
    private const val PREFS = "fardriver_my_setup_calibration_v11"

    data class Setup(
        val vehicle: String = "",
        val motor: String = "",
        val controller: String = "",
        val tireDiameterInches: Double? = null,
        val polePairs: Int? = null,
        val motorToWheelRatio: Double? = null, // motor revolutions per wheel revolution
        val rpmSignalIsElectrical: Boolean? = null,
        val speedSignalIsRpm: Boolean = false,
        val speedMultiplier: Double = 1.0,
        val voltageMultiplier: Double = 1.0,
        val currentMultiplier: Double = 1.0,
        val motorTempOffsetC: Double = 0.0,
        val controllerTempOffsetC: Double = 0.0
    )

    data class Result(
        val voltageV: Double? = null,
        val currentA: Double? = null,
        val powerW: Double? = null,
        val motorRpm: Double? = null,
        val mph: Double? = null,
        val throttlePercent: Double? = null,
        val motorTempC: Double? = null,
        val controllerTempC: Double? = null,
        val warnings: List<String> = emptyList()
    )

    fun load(context: Context): Setup {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val poles = p.getInt("pole_pairs", 0).takeIf { it in 1..100 }
        val rpmMode = when (p.getString("rpm_mode", "unknown")) {
            "electrical" -> true
            "mechanical" -> false
            else -> null
        }
        return Setup(
            vehicle = p.getString("vehicle", "") ?: "",
            motor = p.getString("motor", "") ?: "",
            controller = p.getString("controller", "") ?: "",
            tireDiameterInches = p.getFloat("tire_diameter_in", 0f).toDouble().takeIf { it in 4.0..40.0 },
            polePairs = poles,
            motorToWheelRatio = p.getFloat("motor_to_wheel_ratio", 0f).toDouble().takeIf { it.isFinite() && it > 0.0 },
            rpmSignalIsElectrical = rpmMode,
            speedSignalIsRpm = p.getBoolean("speed_is_rpm", false),
            speedMultiplier = p.getFloat("speed_multiplier", 1f).toDouble().coerceIn(0.001, 1000.0),
            voltageMultiplier = p.getFloat("voltage_multiplier", 1f).toDouble().coerceIn(0.001, 1000.0),
            currentMultiplier = p.getFloat("current_multiplier", 1f).toDouble().coerceIn(0.001, 1000.0),
            motorTempOffsetC = p.getFloat("motor_temp_offset_c", 0f).toDouble().coerceIn(-100.0, 100.0),
            controllerTempOffsetC = p.getFloat("controller_temp_offset_c", 0f).toDouble().coerceIn(-100.0, 100.0)
        )
    }

    fun save(context: Context, setup: Setup) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("vehicle", setup.vehicle)
            .putString("motor", setup.motor)
            .putString("controller", setup.controller)
            .putFloat("tire_diameter_in", (setup.tireDiameterInches?.takeIf { it.isFinite() && it in 4.0..40.0 } ?: 0.0).toFloat())
            .putInt("pole_pairs", setup.polePairs?.takeIf { it in 1..100 } ?: 0)
            .putFloat("motor_to_wheel_ratio", (setup.motorToWheelRatio?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0).toFloat())
            .putString("rpm_mode", when (setup.rpmSignalIsElectrical) { true -> "electrical"; false -> "mechanical"; null -> "unknown" })
            .putBoolean("speed_is_rpm", setup.speedSignalIsRpm)
            .putFloat("speed_multiplier", setup.speedMultiplier.coerceIn(0.001, 1000.0).toFloat())
            .putFloat("voltage_multiplier", setup.voltageMultiplier.coerceIn(0.001, 1000.0).toFloat())
            .putFloat("current_multiplier", setup.currentMultiplier.coerceIn(0.001, 1000.0).toFloat())
            .putFloat("motor_temp_offset_c", setup.motorTempOffsetC.coerceIn(-100.0, 100.0).toFloat())
            .putFloat("controller_temp_offset_c", setup.controllerTempOffsetC.coerceIn(-100.0, 100.0).toFloat())
            .apply()
    }

    /** Field keys must match FarDriverTelemetryDecoder; caller filters stale values. */
    fun calibrate(raw: Map<String, Double>, setup: Setup): Result {
        fun field(key: String): Double? = raw[key]?.takeIf { it.isFinite() }
        val warnings = mutableListOf<String>()
        val v = field("batteryVolts")?.times(setup.voltageMultiplier)
        val a = field("batteryAmps")?.times(setup.currentMultiplier)
        val watts = if (v != null && a != null) v * a else null
        val sourceRpm = field("motorSpeedRaw")
        val mechanicalRpm = when {
            sourceRpm == null -> null
            !setup.speedSignalIsRpm -> { warnings += "Speed raw units unverified"; null }
            setup.rpmSignalIsElectrical == false -> sourceRpm * setup.speedMultiplier
            setup.rpmSignalIsElectrical == true && setup.polePairs != null -> sourceRpm * setup.speedMultiplier / setup.polePairs
            else -> { warnings += "RPM source/pole pairs unverified"; null }
        }
        val ratio = setup.motorToWheelRatio?.takeIf { it.isFinite() && it > 0.0 }
        val tire = setup.tireDiameterInches?.takeIf { it.isFinite() && it in 4.0..40.0 }
        val mph = if (mechanicalRpm != null && ratio != null && tire != null)
            (mechanicalRpm / ratio) * PI * tire * 60.0 / 63360.0 else null
        if (tire == null) warnings += "Tire outside diameter not configured"
        if (ratio == null) warnings += "Motor-to-wheel ratio not configured"
        return Result(
            voltageV = v, currentA = a, powerW = watts,
            motorRpm = mechanicalRpm, mph = mph,
            throttlePercent = field("throttlePercent")?.takeIf { it in 0.0..100.0 },
            motorTempC = field("motorC")?.plus(setup.motorTempOffsetC),
            controllerTempC = field("controllerC")?.plus(setup.controllerTempOffsetC),
            warnings = warnings
        )
    }
}

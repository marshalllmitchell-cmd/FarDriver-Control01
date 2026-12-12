package com.fardriver.control

import android.content.Context
import kotlin.math.PI

/** Read-only calibration; never sends controller commands. */
object FarDriverCalibrationV11 {
    private const val PREFS = "fardriver_my_setup_calibration_v11"
    data class Setup(
        val vehicle: String = "", val motor: String = "", val controller: String = "",
        val tireDiameterInches: Double? = null, val polePairs: Int? = null,
        val motorToWheelRatio: Double? = null,
        val rpmSignalIsElectrical: Boolean? = null, val speedSignalIsRpm: Boolean = false,
        val speedMultiplier: Double = 1.0, val voltageMultiplier: Double = 1.0,
        val currentMultiplier: Double = 1.0, val motorTempOffsetC: Double = 0.0,
        val controllerTempOffsetC: Double = 0.0,
        val driveType: String = "unconfigured", val frontTeeth: Int? = null,
        val rearTeeth: Int? = null, val internalReduction: Double? = null
    )
    data class Result(
        val voltageV: Double? = null, val currentA: Double? = null,
        val powerW: Double? = null, val motorRpm: Double? = null,
        val mph: Double? = null, val throttlePercent: Double? = null,
        val motorTempC: Double? = null, val controllerTempC: Double? = null,
        val warnings: List<String> = emptyList()
    )
    /** Ratio is motor turns per wheel turn; null means gearing is unverified. */
    fun effectiveMotorToWheelRatio(s: Setup): Double? {
        val toothRatio = if (s.frontTeeth != null && s.rearTeeth != null && s.frontTeeth > 0 && s.rearTeeth > 0)
            s.rearTeeth.toDouble() / s.frontTeeth else null
        val internal = s.internalReduction?.takeIf { it.isFinite() && it > 0.0 }
        return when (s.driveType) {
            "direct" -> 1.0
            "chain", "belt" -> toothRatio
            "geared_hub" -> internal
            "multi_stage" -> if (toothRatio != null && internal != null) toothRatio * internal else null
            else -> null
        }
    }
    fun load(context: Context): Setup {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mode = when (p.getString("rpm_mode", "unknown")) {
            "electrical" -> true; "mechanical" -> false; else -> null
        }
        return Setup(
            vehicle = p.getString("vehicle", "") ?: "",
            motor = p.getString("motor", "") ?: "",
            controller = p.getString("controller", "") ?: "",
            tireDiameterInches = p.getFloat("tire_diameter_in", 0f).toDouble().takeIf { it in 4.0..40.0 },
            polePairs = p.getInt("pole_pairs", 0).takeIf { it in 1..100 },
            motorToWheelRatio = p.getFloat("motor_to_wheel_ratio", 0f).toDouble().takeIf { it > 0.0 },
            rpmSignalIsElectrical = mode,
            speedSignalIsRpm = p.getBoolean("speed_is_rpm", false),
            speedMultiplier = p.getFloat("speed_multiplier", 1f).toDouble().coerceIn(0.001, 1000.0),
            voltageMultiplier = p.getFloat("voltage_multiplier", 1f).toDouble().coerceIn(0.001, 1000.0),
            currentMultiplier = p.getFloat("current_multiplier", 1f).toDouble().coerceIn(0.001, 1000.0),
            motorTempOffsetC = p.getFloat("motor_temp_offset_c", 0f).toDouble().coerceIn(-100.0, 100.0),
            controllerTempOffsetC = p.getFloat("controller_temp_offset_c", 0f).toDouble().coerceIn(-100.0, 100.0),
            driveType = p.getString("drive_type", "unconfigured") ?: "unconfigured",
            frontTeeth = p.getInt("front_teeth", 0).takeIf { it in 1..1000 },
            rearTeeth = p.getInt("rear_teeth", 0).takeIf { it in 1..1000 },
            internalReduction = p.getFloat("internal_reduction", 0f).toDouble().takeIf { it.isFinite() && it > 0.0 }
        )
    }
    fun save(context: Context, s: Setup) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("vehicle", s.vehicle).putString("motor", s.motor).putString("controller", s.controller)
            .putFloat("tire_diameter_in", (s.tireDiameterInches?.takeIf { it.isFinite() && it in 4.0..40.0 } ?: 0.0).toFloat())
            .putInt("pole_pairs", s.polePairs?.takeIf { it in 1..100 } ?: 0)
            .putFloat("motor_to_wheel_ratio", (effectiveMotorToWheelRatio(s) ?: 0.0).toFloat())
            .putString("rpm_mode", when(s.rpmSignalIsElectrical) { true -> "electrical"; false -> "mechanical"; null -> "unknown" })
            .putBoolean("speed_is_rpm", s.speedSignalIsRpm)
            .putFloat("speed_multiplier", s.speedMultiplier.coerceIn(0.001, 1000.0).toFloat())
            .putFloat("voltage_multiplier", s.voltageMultiplier.coerceIn(0.001, 1000.0).toFloat())
            .putFloat("current_multiplier", s.currentMultiplier.coerceIn(0.001, 1000.0).toFloat())
            .putFloat("motor_temp_offset_c", s.motorTempOffsetC.coerceIn(-100.0, 100.0).toFloat())
            .putFloat("controller_temp_offset_c", s.controllerTempOffsetC.coerceIn(-100.0, 100.0).toFloat())
            .putString("drive_type", s.driveType)
            .putInt("front_teeth", s.frontTeeth?.takeIf { it in 1..1000 } ?: 0)
            .putInt("rear_teeth", s.rearTeeth?.takeIf { it in 1..1000 } ?: 0)
            .putFloat("internal_reduction", (s.internalReduction?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0).toFloat())
            .apply()
    }
    fun calibrate(raw: Map<String, Double>, setup: Setup): Result {
        fun field(k: String): Double? = raw[k]?.takeIf { it.isFinite() }
        val warnings = mutableListOf<String>()
        val v = field("batteryVolts")?.times(setup.voltageMultiplier)
        val a = field("batteryAmps")?.times(setup.currentMultiplier)
        val rpmRaw = field("motorSpeedRaw")
        val motorRpm = when {
            rpmRaw == null -> null
            !setup.speedSignalIsRpm -> { warnings += "Speed raw units unverified"; null }
            setup.rpmSignalIsElectrical == false -> rpmRaw * setup.speedMultiplier
            setup.rpmSignalIsElectrical == true && setup.polePairs != null -> rpmRaw * setup.speedMultiplier / setup.polePairs
            else -> { warnings += "RPM source/pole pairs unverified"; null }
        }
        val ratio = effectiveMotorToWheelRatio(setup)
        val diameter = setup.tireDiameterInches?.takeIf { it.isFinite() && it in 4.0..40.0 }
        val mph = if (motorRpm != null && ratio != null && diameter != null)
            (motorRpm / ratio) * PI * diameter * 60.0 / 63360.0 else null
        if (ratio == null) warnings += "Drivetrain gearing not configured"
        if (diameter == null) warnings += "Tire outside diameter not configured"
        return Result(
            voltageV = v, currentA = a, powerW = if (v != null && a != null) v*a else null,
            motorRpm = motorRpm, mph = mph,
            throttlePercent = field("throttlePercent")?.takeIf { it in 0.0..100.0 },
            motorTempC = field("motorC")?.plus(setup.motorTempOffsetC),
            controllerTempC = field("controllerC")?.plus(setup.controllerTempOffsetC),
            warnings = warnings
        )
    }
}

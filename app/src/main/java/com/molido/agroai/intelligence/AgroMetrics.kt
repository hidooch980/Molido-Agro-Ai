package com.molido.agroai.intelligence

import kotlin.math.exp

/** Pure calculations; no automatic irrigation or chemical dosing. */
object AgroMetrics {
    private fun positive(value: Double) {
        require(value.isFinite() && value > 0.0)
    }

    /** Applied water depth, not a crop-specific irrigation recommendation. */
    fun waterDepthMm(litres: Double, areaM2: Double): Double {
        require(litres.isFinite() && litres >= 0.0)
        positive(areaM2)
        return (litres / areaM2).also { require(it.isFinite()) }
    }

    /** Air VPD in kPa; assumes leaf temperature equals air temperature. */
    fun airVpdKpa(temperatureC: Double, relativeHumidity: Double): Double {
        require(temperatureC.isFinite() && temperatureC in -20.0..60.0)
        require(relativeHumidity.isFinite() && relativeHumidity in 0.0..100.0)
        val saturation = 0.6108 * exp(17.27 * temperatureC / (temperatureC + 237.3))
        return saturation * (1.0 - relativeHumidity / 100.0)
    }

    fun yieldKgPerM2(harvestKg: Double, areaM2: Double): Double {
        require(harvestKg.isFinite() && harvestKg >= 0.0)
        positive(areaM2)
        return (harvestKg / areaM2).also { require(it.isFinite()) }
    }

    enum class EcMethod { SATURATED_PASTE, WATER, SOIL_EXTRACT, UNKNOWN }

    data class SoilObservation(val ph: Double, val ecDsPerM: Double, val method: EcMethod) {
        init {
            require(ph.isFinite() && ph in 0.0..14.0)
            require(ecDsPerM.isFinite() && ecDsPerM >= 0.0)
        }
        // EC methods are not interchangeable. No crop-specific threshold inferred.
        val requiresMethodReview: Boolean get() = method == EcMethod.UNKNOWN
    }
}

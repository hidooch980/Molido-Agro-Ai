package com.molido.agroai.intelligence

import org.junit.Assert.*
import org.junit.Test

class AgroMetricsTest {
    @Test fun waterDepth() {
        assertEquals(10.0, AgroMetrics.waterDepthMm(3000.0, 300.0), 0.0001)
        assertEquals(0.0, AgroMetrics.waterDepthMm(0.0, 300.0), 0.0001)
    }
    @Test fun vpd() {
        assertEquals(1.109, AgroMetrics.airVpdKpa(25.0, 65.0), 0.005)
        assertEquals(0.0, AgroMetrics.airVpdKpa(25.0, 100.0), 0.0001)
    }
    @Test fun yield() {
        assertEquals(2.0, AgroMetrics.yieldKgPerM2(600.0, 300.0), 0.0001)
    }
    @Test(expected = IllegalArgumentException::class)
    fun zeroArea() { AgroMetrics.waterDepthMm(3000.0, 0.0) }
    @Test(expected = IllegalArgumentException::class)
    fun invalidHumidity() { AgroMetrics.airVpdKpa(25.0, 101.0) }
    @Test(expected = IllegalArgumentException::class)
    fun invalidPh() { AgroMetrics.SoilObservation(15.0, 2.0, AgroMetrics.EcMethod.UNKNOWN) }
    @Test(expected = IllegalArgumentException::class)
    fun nonFinite() { AgroMetrics.waterDepthMm(Double.NaN, 300.0) }
    @Test fun unknownEcMethod() {
        assertTrue(AgroMetrics.SoilObservation(7.8, 3.2, AgroMetrics.EcMethod.UNKNOWN).requiresMethodReview)
    }
}

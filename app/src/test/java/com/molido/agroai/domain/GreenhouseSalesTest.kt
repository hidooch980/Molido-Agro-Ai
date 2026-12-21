package com.molido.agroai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GreenhouseSalesTest {

    @Test
    fun salesAreSeparatePerGreenhouseAndUnassignedExcluded() {
        val totals = GreenhouseSales.saleTotals(
            sales = listOf(
                "gh1" to 1_000_000L,
                "gh2" to 2_500_000L,
                "gh1" to 500_000L,
                null to 700_000L, // old unassigned sale: «بدون گلخانه»
                "unknown" to 300_000L,
            ),
            knownGreenhouseIds = listOf("gh1", "gh2"),
        )
        assertEquals(1_500_000L, totals.perGreenhouse["gh1"])
        assertEquals(2_500_000L, totals.perGreenhouse["gh2"])
        assertEquals(1_000_000L, totals.unassigned)
        assertEquals(4_000_000L, totals.assignedTotal)
    }

    @Test
    fun saleRequiresExactlyOneKnownGreenhouse() {
        assertTrue(GreenhouseSales.isValidSale("gh1", listOf("gh1", "gh2")))
        assertFalse(GreenhouseSales.isValidSale(null, listOf("gh1")))
        assertFalse(GreenhouseSales.isValidSale("", listOf("gh1")))
        assertFalse(GreenhouseSales.isValidSale("ghX", listOf("gh1")))
    }

    @Test
    fun sharedCostSplitsByRecordedUsageExactly() {
        val allocations = GreenhouseSales.allocateSharedCost(
            totalRials = 1_000_001L,
            inputs = listOf(
                GreenhouseSales.ShareInput("gh1", usage = 3.0, areaSquareMeters = 1000.0),
                GreenhouseSales.ShareInput("gh2", usage = 1.0, areaSquareMeters = 9000.0),
            ),
        )
        assertEquals(1_000_001L, allocations.sumOf { it.amountRials })
        assertEquals(GreenhouseSales.AllocationBasis.USAGE, allocations[0].basis)
        assertTrue(allocations[0].amountRials > allocations[1].amountRials)
        assertEquals(750_001L, allocations[0].amountRials)
        assertEquals(250_000L, allocations[1].amountRials)
    }

    @Test
    fun sharedCostFallsBackToAreaWithExactRemainder() {
        val allocations = GreenhouseSales.allocateSharedCost(
            totalRials = 100L,
            inputs = listOf(
                GreenhouseSales.ShareInput("gh1", usage = null, areaSquareMeters = 100.0),
                GreenhouseSales.ShareInput("gh2", usage = null, areaSquareMeters = 100.0),
                GreenhouseSales.ShareInput("gh3", usage = null, areaSquareMeters = 100.0),
            ),
        )
        assertEquals(100L, allocations.sumOf { it.amountRials })
        assertEquals(GreenhouseSales.AllocationBasis.AREA, allocations[0].basis)
        assertEquals(listOf(34L, 33L, 33L), allocations.map { it.amountRials })
    }

    @Test
    fun allocationIdsAreDeterministicForIdempotentApply() {
        assertEquals(
            GreenhouseSales.allocationEntryId("p1", "gh1"),
            GreenhouseSales.allocationEntryId("p1", "gh1"),
        )
        assertTrue(
            GreenhouseSales.allocationEntryId("p1", "gh1") !=
                GreenhouseSales.allocationEntryId("p1", "gh2"),
        )
    }
}

package com.molido.agroai.domain

/**
 * Per-greenhouse sales separation + shared-purchase cost allocation.
 *
 * Elijah 2026-12-21:
 *  - «میخوام فروش محصول هر گلخانه جدا باشه» — product sales of each
 *    greenhouse are separate; every sale belongs to exactly one greenhouse.
 *  - «فقط خرید سم و لوازم مورد نیاز مشترک هست که بعدا اتوماتیک تقسیم بشه
 *    هزینه ها» — ONLY pesticide/supplies purchases are shared, and their
 *    costs are split automatically (by recorded consumption, else by area).
 *
 * Money is integer rials; allocations always sum exactly to the purchase
 * total (largest-remainder rounding, deterministic order).
 */
object GreenhouseSales {
    const val SHARED_PURCHASE_CATEGORY_PREFIX = "خرید مشترک"
    const val ALLOCATION_CATEGORY = "سهم هزینه مشترک"
    const val SHARED_POOL_TYPE = "SHARED_POOL"

    /** A sale (income) is valid only when tied to exactly one known greenhouse. */
    fun isValidSale(greenhouseId: String?, knownGreenhouseIds: Collection<String>): Boolean =
        !greenhouseId.isNullOrBlank() && greenhouseId in knownGreenhouseIds

    data class SaleTotals(
        /** greenhouseId -> total sales rials (only assigned sales). */
        val perGreenhouse: Map<String, Long>,
        /** Sales with no greenhouse («بدون گلخانه»): never in per-greenhouse totals. */
        val unassigned: Long,
        /** All assigned sales; shown only as a separate summary. */
        val assignedTotal: Long,
    )

    fun saleTotals(
        sales: List<Pair<String?, Long>>,
        knownGreenhouseIds: Collection<String>,
    ): SaleTotals {
        val per = knownGreenhouseIds.associateWith { 0L }.toMutableMap()
        var unassigned = 0L
        for ((greenhouseId, amount) in sales) {
            if (greenhouseId != null && greenhouseId in per) {
                per[greenhouseId] = per.getValue(greenhouseId) + amount
            } else {
                unassigned += amount
            }
        }
        return SaleTotals(per, unassigned, per.values.sum())
    }

    enum class AllocationBasis { USAGE, AREA }

    data class ShareInput(
        val greenhouseId: String,
        /** Recorded consumption of the shared supplies; null/0 = not recorded. */
        val usage: Double? = null,
        val areaSquareMeters: Double = 0.0,
    )

    data class Allocation(
        val greenhouseId: String,
        val amountRials: Long,
        val basis: AllocationBasis,
        /** Share of the total in basis points (10000 = 100%). */
        val shareBasisPoints: Int,
    )

    /**
     * Split [totalRials] across greenhouses. Primary basis: recorded usage
     * (greenhouses without recorded usage get 0 when others recorded usage).
     * Fallback when no usage is recorded at all: area share (equal split if
     * areas are also unknown). Exact integer sum via largest remainder.
     */
    fun allocateSharedCost(totalRials: Long, inputs: List<ShareInput>): List<Allocation> {
        require(totalRials >= 0L) { "مبلغ خرید مشترک نمی‌تواند منفی باشد" }
        require(inputs.isNotEmpty()) { "برای تقسیم هزینه حداقل یک گلخانه لازم است" }
        require(inputs.map { it.greenhouseId }.distinct().size == inputs.size) { "گلخانه تکراری" }
        val anyUsage = inputs.any { (it.usage ?: 0.0) > 0.0 }
        val basis = if (anyUsage) AllocationBasis.USAGE else AllocationBasis.AREA
        val weights = inputs.map {
            val w = if (anyUsage) (it.usage ?: 0.0) else it.areaSquareMeters
            if (w.isFinite() && w > 0.0) w else 0.0
        }
        val effective = if (weights.sum() > 0.0) weights else inputs.map { 1.0 }
        val weightSum = effective.sum()
        val raw = effective.map { totalRials.toDouble() * it / weightSum }
        val amounts = raw.map { it.toLong() }.toMutableList()
        var remainder = totalRials - amounts.sum()
        val order = raw.indices.sortedWith(
            compareByDescending<Int> { raw[it] - amounts[it] }.thenBy { inputs[it].greenhouseId },
        )
        var i = 0
        while (remainder > 0L && order.isNotEmpty()) {
            amounts[order[i % order.size]] += 1L
            remainder -= 1L
            i += 1
        }
        return inputs.mapIndexed { index, input ->
            Allocation(
                greenhouseId = input.greenhouseId,
                amountRials = amounts[index],
                basis = basis,
                shareBasisPoints = if (totalRials == 0L) 0
                else ((amounts[index].toDouble() / totalRials.toDouble()) * 10_000.0).toInt(),
            )
        }
    }

    /** Deterministic id: re-applying the same allocation never duplicates. */
    fun allocationEntryId(purchaseId: String, greenhouseId: String): String =
        "alloc-$purchaseId-$greenhouseId"

    fun allocationDescription(purchaseId: String, allocation: Allocation): String {
        val basisFa = if (allocation.basis == AllocationBasis.USAGE) "مصرف ثبت‌شده" else "مساحت گلخانه"
        return "تقسیم خودکار هزینه خرید مشترک $purchaseId | مبنا: $basisFa | سهم: ${allocation.shareBasisPoints / 100.0}٪"
    }
}

package com.molido.agroai.domain

/**
 * Structured greenhouse cultivation systems and food-crop-only primary crops.
 * Ornamental plants are intentionally excluded.
 */
object GreenhouseCatalog {
    val CULTIVATION_TYPES: List<String> = listOf(
        "خاکی",
        "هیدروپونیک",
        "کوکوپیت",
        "پرلیت",
        "ترکیبی",
    )

    val PRIMARY_FOOD_CROPS: List<String> = listOf(
        "خیار",
        "گوجه‌فرنگی",
        "فلفل دلمه‌ای",
        "بادمجان",
        "توت‌فرنگی",
        "سبزیجات برگی",
        "سایر صیفی‌جات",
    )

    const val DEFAULT_CULTIVATION_TYPE = "خاکی"

    fun normalizeCultivationMethod(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        return when (trimmed.uppercase()) {
            "", "SOIL" -> "خاکی"
            "HYDROPONIC", "HYDROPONICS" -> "هیدروپونیک"
            "COCOPEAT", "COCO_PEAT", "COCO" -> "کوکوپیت"
            "PERLITE" -> "پرلیت"
            "MIXED", "HYBRID" -> "ترکیبی"
            else -> if (trimmed in CULTIVATION_TYPES) trimmed else trimmed
        }
    }

    fun isSoilless(method: String?): Boolean {
        val norm = normalizeCultivationMethod(method)
        return norm == "هیدروپونیک" || norm == "کوکوپیت" || norm == "پرلیت"
    }

    fun badgeText(cultivationMethod: String?, primaryCrop: String?): String {
        val method = normalizeCultivationMethod(cultivationMethod)
        val crop = primaryCrop?.trim().orEmpty()
        return if (crop.isNotBlank()) "$method · $crop" else method
    }
}

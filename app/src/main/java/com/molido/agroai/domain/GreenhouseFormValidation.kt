package com.molido.agroai.domain

/** Validation for the "add / edit greenhouse" form, with Persian error messages the user can see. */
object GreenhouseFormValidation {
    const val MIN_AREA_SQM = 1.0
    const val MAX_AREA_SQM = 10_000_000.0

    data class Result(val areaSquareMeters: Double?, val errors: List<String>) {
        val isValid: Boolean get() = errors.isEmpty() && areaSquareMeters != null
    }

    fun validate(name: String, areaText: String, existingNames: Collection<String> = emptyList(), ignoreName: String? = null): Result {
        val errors = mutableListOf<String>()
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) errors += "نام گلخانه را وارد کنید."
        else if (existingNames.any { it.trim() == trimmedName && it.trim() != ignoreName?.trim() }) {
            errors += "گلخانه‌ای با نام «$trimmedName» قبلاً ثبت شده است؛ نام دیگری انتخاب کنید."
        }
        val area = LocalizedNumbers.parseDouble(areaText)
        when {
            areaText.isBlank() -> errors += "مساحت گلخانه را به مترمربع وارد کنید."
            area == null -> errors += "مساحت واردشده عدد معتبری نیست (مثال: ۱۲۰۰)."
            area < MIN_AREA_SQM || area > MAX_AREA_SQM -> errors += "مساحت باید بین ۱ تا ۱۰٬۰۰۰٬۰۰۰ مترمربع باشد."
        }
        return Result(area, errors)
    }
}

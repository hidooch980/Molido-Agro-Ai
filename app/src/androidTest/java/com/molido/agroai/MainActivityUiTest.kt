package com.molido.agroai

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MainActivityUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun waitForAuthOrDashboard() {
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("ورود با حساب محلی (حالت آفلاین)").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithText("وضعیت کلی مزرعه").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun ensureLockedOnAuthGate() {
        waitForAuthOrDashboard()
        val onDashboard = composeRule.onAllNodesWithText("وضعیت کلی مزرعه").fetchSemanticsNodes().isNotEmpty()
        if (onDashboard) {
            composeRule.onNodeWithText("خروج از حساب").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText("ورود با حساب محلی (حالت آفلاین)").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    private fun waitForDashboardReady() {
        waitForAuthOrDashboard()
        val onAuthGate = composeRule.onAllNodesWithText("ورود با حساب محلی (حالت آفلاین)").fetchSemanticsNodes().isNotEmpty()
        if (onAuthGate) {
            composeRule.onNodeWithText("ورود با حساب محلی (حالت آفلاین)").performScrollTo().performClick()
        }
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("وضعیت کلی مزرعه").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun authGateLocksAppUntilSignInAndShowsValidation() {
        ensureLockedOnAuthGate()
        composeRule.onNodeWithText("مولیدو آگرو").assertIsDisplayed()
        composeRule.onNodeWithText("ورود به حساب").performScrollTo().assertIsDisplayed()
        // No app data or tabs are visible before sign-in
        assertTrue(composeRule.onAllNodesWithText("وضعیت کلی مزرعه").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("مالی و فروش").fetchSemanticsNodes().isEmpty())

        // Validation on Create Account tab
        composeRule.onNodeWithText("ساخت حساب").performScrollTo().performClick()
        composeRule.onNodeWithText("ساخت حساب رایگان").performScrollTo().performClick()
        composeRule.onNodeWithText("نام کاربری باید ۳ تا ۶۴ نویسه", substring = true)
            .performScrollTo().assertIsDisplayed()

        // Invite code tab is available on AuthGate
        composeRule.onNodeWithText("کد دعوت").performScrollTo().performClick()
        composeRule.onNodeWithText("عضویت با کد دعوت").performScrollTo().assertIsDisplayed()

        // Sign in locally unlocks full 4-tab app
        composeRule.onNodeWithText("ورود").performScrollTo().performClick()
        composeRule.onNodeWithText("ورود با حساب محلی (حالت آفلاین)").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("وضعیت کلی مزرعه").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("خانه").assertIsDisplayed()
        composeRule.onNodeWithText("گلخانه").assertIsDisplayed()
        composeRule.onNodeWithText("کشت").assertIsDisplayed()
        composeRule.onNodeWithText("مالی و فروش").assertIsDisplayed()
        composeRule.onNodeWithText("تیم و دعوت زیرمجموعه").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun greenhouseCultivationTypeAndPrimaryCropAreSavedAndDisplayed() {
        waitForDashboardReady()
        composeRule.onNodeWithText("گلخانه").performClick()
        composeRule.onNodeWithText("ثبت گلخانه جدید").performScrollTo().performClick()
        composeRule.onNodeWithText("نام گلخانه").performScrollTo().performTextInput("گلخانه تست هیدوچ")
        composeRule.onNodeWithText("مساحت (مترمربع)").performScrollTo().performTextInput("2500")
        composeRule.onNodeWithText("هیدروپونیک").performScrollTo().performClick()
        composeRule.onNodeWithText("گوجه‌فرنگی").performScrollTo().performClick()
        composeRule.onNodeWithText("ذخیره گلخانه").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("هیدروپونیک · گوجه‌فرنگی").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("هیدروپونیک · گوجه‌فرنگی").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun greenhouseSavesWithPersianDigitsAndShowsValidationErrors() {
        ensureLockedOnAuthGate()
        // Sign in through the auth gate first
        composeRule.onNodeWithText("ورود با حساب محلی (حالت آفلاین)").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("وضعیت کلی مزرعه").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("گلخانه").performClick()
        composeRule.onNodeWithText("ثبت گلخانه جدید").performScrollTo().performClick()

        // Empty form: tapping save must explain what is missing instead of doing nothing
        composeRule.onNodeWithText("ذخیره گلخانه").performScrollTo().performClick()
        composeRule.onNodeWithText("نام گلخانه را وارد کنید.", substring = true).performScrollTo().assertIsDisplayed()

        val ghName = "گلخانه فارسی " + System.currentTimeMillis()
        composeRule.onNodeWithText("نام گلخانه").performScrollTo().performTextInput(ghName)
        composeRule.onNodeWithText("مساحت (مترمربع)").performScrollTo().performTextInput("۱۲۰۰")
        composeRule.onNodeWithText("هیدروپونیک").performScrollTo().performClick()
        composeRule.onNodeWithText("گوجه‌فرنگی").performScrollTo().performClick()
        composeRule.onNodeWithText("ذخیره گلخانه").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText(ghName).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(ghName).performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("هیدروپونیک · گوجه‌فرنگی")[0].assertExists()
        composeRule.onNodeWithText("۱٬۲۰۰ مترمربع").performScrollTo().assertIsDisplayed()

        // Duplicate name keeps the form open and shows the reason
        composeRule.onNodeWithText("ثبت گلخانه جدید").performScrollTo().performClick()
        composeRule.onNodeWithText("نام گلخانه").performScrollTo().performTextInput(ghName)
        composeRule.onNodeWithText("مساحت (مترمربع)").performScrollTo().performTextInput("۱۵۰۰")
        composeRule.onNodeWithText("ذخیره گلخانه").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("قبلاً ثبت شده است", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun fourTabNavigationAndQuickActionsWork() {
        waitForDashboardReady()
        composeRule.onNodeWithText("وضعیت کلی مزرعه").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ثبت سریع").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ثبت هزینه / درآمد").performScrollTo().performClick()
        composeRule.onNodeWithText("ثبت درآمد یا هزینه").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("انبار نهاده").performClick()
        composeRule.onNodeWithText("موجودی انبار نهاده").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun greenhouseWeatherCardDefaultsToHidoochAndLocationPickerWorks() {
        waitForDashboardReady()
        composeRule.onNodeWithText("آب‌وهوای محل گلخانه").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("هیدوچ، سیستان و بلوچستان").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("تغییر لوکیشن").performScrollTo().performClick()
        composeRule.onNodeWithText("انتخاب لوکیشن محل گلخانه").assertIsDisplayed()
        composeRule.onNodeWithText("جیرفت، کرمان").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("جیرفت، کرمان").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("گلخانه").performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("آب‌وهوای محل گلخانه").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("جیرفت، کرمان").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun customersAndSalesWorkspaceIsAvailableInPersianNavigation() {
        waitForDashboardReady()
        composeRule.onNodeWithText("مالی و فروش").performClick()
        composeRule.onNodeWithText("مشتریان و فروش").performClick()
        composeRule.onNodeWithText("مدیریت مشتری و کسب‌وکار").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("حالت محلی بدون حساب فعال است", substring = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ثبت مشتری").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun customersWorkspaceSavesEncryptedCustomerLocallyWithoutAccount() {
        waitForDashboardReady()
        composeRule.onNodeWithText("مالی و فروش").performClick()
        composeRule.onNodeWithText("مشتریان و فروش").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("نام مشتری").performScrollTo().performTextInput("مشتری محلی آزمایشی")
        composeRule.onNodeWithText("مشتری محلی آزمایشی").assertExists()
        composeRule.onNodeWithText("ثبت مشتری").performScrollTo().performClick()
        val saved = "اطلاعات رمزگذاری‌شده فقط روی این دستگاه ذخیره شد"
        val outcomes = listOf(saved, "ذخیره اطلاعات ناموفق بود", "نام مشتری را وارد کنید.")
        fun noticeVisible(text: String) =
            composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        composeRule.waitUntil(timeoutMillis = 90_000) { outcomes.any(::noticeVisible) }
        assertTrue(
            "ثبت مشتری نتیجه نداد؛ وضعیت صفحه:" + System.lineSeparator() + composeRule.onRoot().printToString(),
            noticeVisible(saved)
        )
        composeRule.onNodeWithText(saved, substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun legacyBusinessRecordsRemainReachable() {
        waitForDashboardReady()
        composeRule.onNodeWithText("مالی و فروش").performClick()
        composeRule.onNodeWithText("مشتریان و فروش").performClick()
        composeRule.onNodeWithText("سوابق عمومی قدیمی").performScrollTo().performClick()
        composeRule.onNodeWithText("سوابق عمومی فروش و کسب‌وکار").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ذخیره محلی و افزودن به صف همگام‌سازی")
            .performScrollTo().assertIsDisplayed()
    }
}

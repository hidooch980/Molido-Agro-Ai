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

    private fun waitForDashboardReady() {
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("وضعیت کلی مزرعه").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun dashboardAndNavigationRenderInPersian() {
        composeRule.onNodeWithText("مولیدو آگرو").assertIsDisplayed()
        composeRule.onNodeWithText("خانه").assertIsDisplayed()
        composeRule.onNodeWithText("گلخانه").assertIsDisplayed()
        composeRule.onNodeWithText("کشت").assertIsDisplayed()
        composeRule.onNodeWithText("مالی و فروش").assertIsDisplayed()
        composeRule.onNodeWithText("مدیریت هوشمند کشاورزی و گلخانه").assertIsDisplayed()
    }

    @Test
    fun createAccountButtonShowsValidationInsteadOfAppearingUnresponsive() {
        waitForDashboardReady()
        composeRule.onNodeWithText("ساخت حساب").performScrollTo().performClick()
        composeRule.onNodeWithText("نام کاربری باید ۳ تا ۶۴ نویسه", substring = true)
            .performScrollTo().assertIsDisplayed()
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
    fun greenhouseWeatherCardAndLocationPickerWork() {
        waitForDashboardReady()
        composeRule.onNodeWithText("آب‌وهوای محل گلخانه").performScrollTo().assertIsDisplayed()
        val hasPick = composeRule.onAllNodesWithText("انتخاب لوکیشن").fetchSemanticsNodes().isNotEmpty()
        if (hasPick) {
            composeRule.onNodeWithText("انتخاب لوکیشن").performScrollTo().performClick()
        } else {
            composeRule.onNodeWithText("تغییر لوکیشن").performScrollTo().performClick()
        }
        composeRule.onNodeWithText("انتخاب لوکیشن محل گلخانه").assertIsDisplayed()
        composeRule.onNodeWithText("هیدوچ، سیستان و بلوچستان").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("هیدوچ، سیستان و بلوچستان").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("هیدوچ، سیستان و بلوچستان").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("گلخانه").performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("آب‌وهوای محل گلخانه").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("هیدوچ، سیستان و بلوچستان").performScrollTo().assertIsDisplayed()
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

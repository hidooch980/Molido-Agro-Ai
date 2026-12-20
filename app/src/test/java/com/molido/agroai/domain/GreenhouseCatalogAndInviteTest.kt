package com.molido.agroai.domain

import com.molido.agroai.data.TeamInviteHelper
import com.molido.agroai.data.TeamInviteRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GreenhouseCatalogAndInviteTest {
    @Test
    fun cultivationTypesAndFoodCropsExcludeOrnamentals() {
        assertTrue("خاکی" in GreenhouseCatalog.CULTIVATION_TYPES)
        assertTrue("هیدروپونیک" in GreenhouseCatalog.CULTIVATION_TYPES)
        assertTrue("کوکوپیت" in GreenhouseCatalog.CULTIVATION_TYPES)
        assertTrue("خیار" in GreenhouseCatalog.PRIMARY_FOOD_CROPS)
        assertTrue("گوجه‌فرنگی" in GreenhouseCatalog.PRIMARY_FOOD_CROPS)
        assertFalse(GreenhouseCatalog.PRIMARY_FOOD_CROPS.any { it.contains("رز") || it.contains("گل زینتی") })
        assertEquals("خاکی", GreenhouseCatalog.normalizeCultivationMethod("SOIL"))
        assertEquals("هیدروپونیک", GreenhouseCatalog.normalizeCultivationMethod("HYDROPONIC"))
        assertTrue(GreenhouseCatalog.isSoilless("هیدروپونیک"))
        assertFalse(GreenhouseCatalog.isSoilless("خاکی"))
        assertEquals("هیدروپونیک · گوجه‌فرنگی", GreenhouseCatalog.badgeText("هیدروپونیک", "گوجه‌فرنگی"))
    }

    @Test
    fun inviteCodeValidationAndShareMessage() {
        assertTrue(TeamInviteHelper.isValidCode("AGRO-7K3M9P"))
        assertTrue(TeamInviteHelper.isValidCode("  agro-ab12cd  "))
        assertFalse(TeamInviteHelper.isValidCode("INVALID"))
        assertFalse(TeamInviteHelper.isValidCode("AGRO-123"))
        assertEquals("در انتظار", TeamInviteHelper.statusLabelFa("pending"))
        assertEquals("عضو شده", TeamInviteHelper.statusLabelFa("accepted"))
        assertEquals("لغو شده", TeamInviteHelper.statusLabelFa("revoked"))

        val invite = TeamInviteRecord(
            id = "1",
            inviteCode = "AGRO-7K3M9P",
            inviteeName = "علی",
            inviteePhone = "",
            role = "کارگر",
            greenhouseName = "گلخانه ۱",
            status = "pending",
            createdAt = "",
            expiresAt = "",
            acceptedUsername = null,
        )
        val msg = TeamInviteHelper.buildShareMessage(invite)
        assertTrue(msg.contains("AGRO-7K3M9P"))
        assertTrue(msg.contains("کارگر"))
        assertTrue(msg.contains("گلخانه ۱"))
    }
}

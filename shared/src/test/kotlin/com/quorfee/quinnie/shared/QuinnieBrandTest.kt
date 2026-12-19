package com.quorfee.quinnie.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class QuinnieBrandTest {
    @Test
    fun brandConstantsMatchAdr012AndBrandJson() {
        assertEquals("Quinnie", QuinnieBrand.APP_NAME)
        assertEquals("com.quorfee.quinnie", QuinnieBrand.APPLICATION_ID)
        assertEquals(0xFFF6EFE9L, QuinnieBrand.WARM_CREAM_ARGB)
        assertEquals(0xFF3E2217L, QuinnieBrand.ESPRESSO_BROWN_ARGB)
        assertEquals("Fredoka", QuinnieBrand.FONT_FAMILY_NAME)
    }
}

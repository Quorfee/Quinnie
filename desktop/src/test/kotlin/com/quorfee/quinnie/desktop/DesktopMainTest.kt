package com.quorfee.quinnie.desktop

import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopMainTest {
    @Test
    fun startupBannerIncludesAppNameAndForge() {
        val banner = startupBanner()
        assertTrue(banner.contains("Quinnie"))
        assertTrue(banner.contains("github"))
    }
}

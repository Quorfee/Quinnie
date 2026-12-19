package com.quorfee.quinnie.watch

import com.quorfee.quinnie.watch.ui.theme.QuinnieWatchColors
import com.quorfee.quinnie.watch.ui.theme.QuinnieWatchCream
import com.quorfee.quinnie.watch.ui.theme.QuinnieWatchEspresso
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchThemeSmokeTest {
    @Test
    fun watchColorsUseOledDarkPolarity() {
        assertEquals(QuinnieWatchEspresso, QuinnieWatchColors.background)
        assertEquals(QuinnieWatchCream, QuinnieWatchColors.onBackground)
    }
}

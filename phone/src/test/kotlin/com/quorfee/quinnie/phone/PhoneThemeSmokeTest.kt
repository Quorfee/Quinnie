package com.quorfee.quinnie.phone

import com.quorfee.quinnie.phone.ui.theme.QuinnieCream
import com.quorfee.quinnie.phone.ui.theme.QuinnieDarkColorScheme
import com.quorfee.quinnie.phone.ui.theme.QuinnieEspresso
import com.quorfee.quinnie.phone.ui.theme.QuinnieLightColorScheme
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneThemeSmokeTest {
    @Test
    fun lightAndDarkColorSchemesFollowAdr012Polarity() {
        assertEquals(QuinnieCream, QuinnieLightColorScheme.background)
        assertEquals(QuinnieEspresso, QuinnieLightColorScheme.onBackground)
        assertEquals(QuinnieEspresso, QuinnieDarkColorScheme.background)
        assertEquals(QuinnieCream, QuinnieDarkColorScheme.onBackground)
    }
}

package com.quorfee.quinnie.shared

/**
 * Canonical brand and identity constants shared across phone, watch, and desktop.
 *
 * Colour and polarity rules match branding/brand.json and docs/DECISIONS.md (ADR-012):
 * - Light mode: Espresso Brown (#3E2217) foreground on Warm Cream (#F6EFE9) background.
 * - Dark mode (default on Wear OS): Warm Cream (#F6EFE9) foreground on Espresso Brown (#3E2217) background.
 */
object QuinnieBrand {
    const val APP_NAME = "Quinnie"
    const val BYLINE = "by Quorfee"
    const val APPLICATION_ID = "com.quorfee.quinnie"

    const val WARM_CREAM_ARGB: Long = 0xFFF6EFE9L
    const val ESPRESSO_BROWN_ARGB: Long = 0xFF3E2217L

    const val FONT_FAMILY_NAME = "Fredoka"
}

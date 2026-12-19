package com.quorfee.quinnie.desktop

import com.quorfee.quinnie.forge.github.GitHubForgeModule
import com.quorfee.quinnie.shared.QuinnieBrand

fun startupBanner(): String =
    "${QuinnieBrand.APP_NAME} ${QuinnieBrand.BYLINE} — desktop companion (v0 scaffold, forge=${GitHubForgeModule.FORGE_ID})"

fun main() {
    println(startupBanner())
}

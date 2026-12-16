package com.fot.app

import androidx.compose.ui.test.junit4.createComposeRule
import org.robolectric.annotation.GraphicsMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Records visual identity, component library and state-system boards. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class BrandAndStatesScreenshotsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun board_brand_identity() = rule.captureFot("board_brand_identity") { BrandBoard() }

    @Test
    fun board_components() = rule.captureFot("board_components") { ComponentsBoard() }

    @Test
    fun board_states() = rule.captureFot("board_states") { StatesBoard() }
}

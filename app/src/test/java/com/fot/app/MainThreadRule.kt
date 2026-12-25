package com.fot.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher

/**
 * A rule that goes on with an effect on the thread of the screen, as a phone does. The usual rule goes on wherever the
 * work of the effect ended: after `withContext(Dispatchers.IO)` it draws the screen from a worker thread, which now and
 * then damages the tables of Compose and ends in an ArrayIndexOutOfBoundsException.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
fun mainThreadRule(): ComposeContentTestRule = createComposeRule(StandardTestDispatcher())

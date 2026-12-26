package com.fot.app

import androidx.compose.runtime.snapshots.Snapshot
import org.robolectric.shadows.ShadowLooper

/**
 * One turn of the main thread, for a test that waits. Compose tells the screen about a changed state with a message on the
 * main thread. All tests share one process, and between two of them Robolectric throws waiting messages away. When that
 * message is among them, Compose never sends another one, and a test that changes a state and then only waits would wait for
 * ever. So the notice is given here. An app that runs has one main thread from start to end and does not need it.
 */
internal fun mainTurn() {
    Snapshot.sendApplyNotifications()
    ShadowLooper.idleMainLooper()
}

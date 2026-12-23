package com.fot.core.p23.qx.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aRestartKeepsTheNewestMessagesAndTheSettings() {
        val store = ConversationStore(folder.root) { 1L }
        store.saveMessages((1L..230L).map { ChatMessage(it, it, it % 2 == 1L, "m$it") })
        store.saveSettings(MasterAiSettings("vendor/model", "2.5", readAloud = true))
        assertNull(store.problem)
        val again = ConversationStore(folder.root) { 2L }
        assertEquals((31L..230L).toList(), again.messages().map { it.id })
        assertEquals("vendor/model", again.settings().model)
        assertTrue(again.settings().readAloud)
    }

    @Test fun anUnreadableFileIsReportedAndNothingIsInvented() {
        folder.root.resolve("master_ai_chat.json").writeText("{broken")
        val store = ConversationStore(folder.root) { 1L }
        assertEquals(emptyList<ChatMessage>(), store.messages())
        assertNotNull(store.problem)
    }

    @Test fun theStandingConsentEndsWithItsModelOrLimit() {
        val agreed = MasterAiSettings("vendor/model", "2.50", answerAtOnce = true)
        assertTrue(agreed.mayAnswerAtOnce)
        assertTrue(agreed.with(" vendor/model ", "2.50").mayAnswerAtOnce)
        assertFalse(agreed.with(model = "vendor/other").mayAnswerAtOnce)
        assertFalse(agreed.with(limitUsd = "50").mayAnswerAtOnce)
        assertFalse(MasterAiSettings(limitUsd = "2.50", answerAtOnce = true).mayAnswerAtOnce)
        listOf("0", "-1", "1,5", "x", "").forEach { assertFalse(it, agreed.copy(limitUsd = it).mayAnswerAtOnce) }
    }
}

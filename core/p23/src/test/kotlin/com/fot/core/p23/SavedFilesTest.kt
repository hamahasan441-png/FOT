package com.fot.core.p23

import com.fot.core.p23.agent.loop.AgentLimits
import com.fot.core.p23.agent.loop.AgentMarket
import com.fot.core.p23.agent.loop.AgentRequest
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.RequestState
import com.fot.core.p23.omega.ai.AiModelPrice
import com.fot.core.p23.omega.dna.DnaSearch
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.qx.chat.MasterAiSettings
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Files that an earlier version saved have fewer fields. An update must read them and lose nothing. */
class SavedFilesTest {
    /** The settings of P23JsonStore. */
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    private fun without(e: JsonElement, names: Set<String>): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.filterKeys { it !in names }.mapValues { without(it.value, names) })
        is JsonArray -> JsonArray(e.map { without(it, names) })
        else -> e
    }

    private fun <T> readsWithout(serializer: KSerializer<T>, value: T, vararg names: String) {
        val now = json.encodeToJsonElement(serializer, value)
        val old = without(now, names.toSet())
        assertEquals("$names", value, json.decodeFromJsonElement(serializer, old))
    }

    @Test fun aTaskOfTheAiWithoutCountedTokens() {
        val task = AgentTask("agent-1", "Look at gold", "vendor/model", AgentMarket("XAUUSD", "5m", "feed", "", false, 0L), AgentLimits(4, 8, usd = "0.10"), 1L,
            requests = listOf(AgentRequest(1, "r-1", "Next step", RequestState.ANSWERED, "0.01", "1 call", true)))
        val request = json.encodeToJsonElement(AgentTask.serializer(), task).toString()
        assertTrue("the new fields are in the file", listOf("inputTokens", "outputTokens", "costUsd").all { "\"$it\"" in request })
        readsWithout(AgentTask.serializer(), task, "inputTokens", "outputTokens", "costUsd")
    }

    @Test fun theSettingsOfTheAiWithoutPrices() {
        val s = MasterAiSettings(model = "vendor/model", limitUsd = "2.50", answerAtOnce = true)
        readsWithout(MasterAiSettings.serializer(), s, "prices")
        assertTrue("the consent for the model holds", json.decodeFromString(MasterAiSettings.serializer(), """{"model":"vendor/model","limitUsd":"2.50","answerAtOnce":true}""").mayAnswerAtOnce)
        val priced = s.copy(prices = listOf(AiModelPrice("openai:some-model", "1", "8")))
        assertEquals(priced, json.decodeFromString(MasterAiSettings.serializer(), json.encodeToString(MasterAiSettings.serializer(), priced)))
    }

    /** These are part of what a hash or a comparison reads, so an unused field leaves no trace. */
    @Test fun missionsAndSearchesWithoutNewFieldsKeepTheirText() {
        val m = ResearchMission("00000000-0000-0000-0000-000000000001", 1L, ResearchGoal.parse("Research EURUSD on 5m bars", listOf("EURUSD")), MissionBudget())
        val search = SavedSearch(m.id, 1, DnaSearch.VERSION)
        val text = json.encodeToString(ResearchMission.serializer(), m) + json.encodeToString(SavedSearch.serializer(), search)
        for (name in listOf("notes", "prior")) assertFalse(name, "\"$name\"" in text)
        readsWithout(ResearchMission.serializer(), m, "baseline", "searches", "storedAtStart", "blocked")
        readsWithout(SavedSearch.serializer(), search)
    }
}

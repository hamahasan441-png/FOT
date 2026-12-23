package com.fot.core.p23.qx

import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.chat.ChatEvidence
import com.fot.core.p23.qx.chat.ChatMessage
import com.fot.core.p23.qx.chat.ChatPrompt
import java.math.BigDecimal
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QxDirectSessionTest {
    @get:Rule val folder = TemporaryFolder()
    private val ledger by lazy { QxBudgetLedger(folder.root.resolve("budget")) }
    private val idea = QxDirectIdea("local-id", "XAUUSD", Timeframe.M5, "vendor/model", "Test trend after costs")
    private val route = QxRoute("vendor/model-2026", "vendor/us", "Vendor", BigDecimal("0.000001"), BigDecimal("0.000002"))
    private val recipe = QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 10, 50, 14, 50, 1.5, 2.0,
        "An upward crossover may predict continuation after costs.", "Momentum may disappear outside trends.")
    private val message = JsonPrimitive(Json.encodeToString(QxStrategyRecipe.serializer(), recipe))
    private val response = """{"provider":"Vendor","model":"vendor/model","usage":{"cost":0.001,"prompt_tokens":420,"completion_tokens":120},"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":$message}}]}"""
    private val keyBytes = ByteArray(32) { 65 }
    private var reads = 0
    private var posts = 0
    private var now = 0L
    private var result = response
    private var payload = ""
    private var next = listOf(route)
    private var failure = false
    private var admit = true
    private var missing = false
    private val http = object : QxDirectHttp {
        override fun routes(model: String) = next
        override fun complete(key: ByteArray, payload: String): String {
            posts++
            assertTrue(ledger.total()!! > BigDecimal.ZERO)
            assertEquals(65, key.first().toInt())
            this@QxDirectSessionTest.payload = payload
            if (failure) error("private-provider-error")
            return result
        }
        override fun cancel() = Unit
    }
    private fun session() = QxDirectSession(ledger, { reads++; if (missing) null else keyBytes }, http, { admit }, { now })
    private fun QxDirectSession.quote() = (preview(idea, "0.01") as QxPreview.Ready).choices.single()

    @Test fun thePreviewShowsTheBackgroundAndTheDraftKeepsItsReferences() {
        val s = session()
        val with = QxDirectIdea("local-id", "XAUUSD", Timeframe.M5, "vendor/model", "Test trend after costs",
            com.fot.core.p23.agent.knowledge.KnowledgeBrief("- A lagging mean.", listOf("fot-core@1#ema")))
        val q = (s.preview(with, "0.01") as QxPreview.Ready).choices.single()
        assertTrue(q.prompt.contains("- A lagging mean."))
        assertEquals(listOf("fot-core@1#ema"), (s.send(q, true) as QxDiscoveryResult.Proposed).draft.knowledgeRefs)
        assertTrue(payload.contains("- A lagging mean."))
    }

    @Test fun oneConsentOnePostAndOnlyBoundedRecipeLeavesDevice() {
        val s = session()
        val q = s.quote()
        assertTrue(q.prompt.contains("fastPeriod, slowPeriod, rsiPeriod, rsiThreshold"))
        assertEquals(0, reads)
        assertTrue(s.send(q, false) is QxDiscoveryResult.Blocked)
        assertEquals(0, reads)
        val draft = (s.send(q, true) as QxDiscoveryResult.Proposed).draft
        assertEquals(idea.datasetId, draft.datasetId)
        assertEquals(recipe, draft.recipe)
        assertEquals(0, BigDecimal("0.009792").compareTo(ledger.total()))
        assertTrue(keyBytes.all { it.toInt() == 0 })
        assertTrue(s.send(q, true) is QxDiscoveryResult.Blocked)
        assertEquals(1, posts)
        assertFalse(payload.contains("local-id"))
        val wire = Json.parseToJsonElement(payload).jsonObject
        assertEquals("vendor/model", wire.getValue("model").jsonPrimitive.content)
        val p = wire.getValue("provider").jsonObject
        assertEquals("vendor/us", p.getValue("only").jsonArray.single().jsonPrimitive.content)
        assertEquals(JsonPrimitive(true), p["zdr"])
        assertEquals(JsonPrimitive(false), p["allow_fallbacks"])
        assertEquals(JsonPrimitive("deny"), p["data_collection"])
        assertEquals(JsonPrimitive("1"), p.getValue("max_price").jsonObject["prompt"])
        assertTrue(session().preview(idea, "0.01") is QxPreview.Blocked)
    }

    @Test fun aQuestionOfTheConversationUsesTheSameConsentAndBudget() {
        val question = checkNotNull(ChatPrompt.of("vendor/model", "Where is support?", ChatMessage(2, 0, false, "x", evidence = listOf(
            ChatEvidence("E1", "B03", "support 100", "support 100"), ChatEvidence("E2", "claim:1", "private words", "")))))
        val other = checkNotNull(ChatPrompt.of("vendor/model", "Another question", ChatMessage(2, 0, false, "x", evidence = question.evidence)))
        val content = JsonPrimitive("""{"answer":"Support is at 100.","cites":["E1"],"missing":""}""")
        result = response.replace(message.toString(), content.toString())
        val s = session()
        val q = (s.preview(question, "0.01") as QxPreview.Ready).choices.single()
        assertEquals("the price costs nothing", 0, reads + posts)
        assertTrue(s.send(question, q, false) is ChatPrompt.Result.Blocked)
        assertTrue(s.send(other, q, true) is ChatPrompt.Result.Blocked)
        assertTrue("a quote for a question is none for a recipe", s.send(q, true) is QxDiscoveryResult.Blocked)
        assertEquals(0, reads + posts)
        val answered = s.send(question, q, true) as ChatPrompt.Result.Answered
        assertEquals("Support is at 100.", answered.text)
        assertEquals(1, posts)
        assertFalse(payload.contains("private words"))
        assertTrue(s.send(question, q, true) is ChatPrompt.Result.Blocked)
        assertEquals(q.reservedUsd, ledger.total())
        val wrong = session()
        assertTrue(wrong.preview(checkNotNull(ChatPrompt.of("free", "Where is support?", ChatMessage(2, 0, false, "x", evidence = question.evidence))), "0.01") is QxPreview.Blocked)
    }

    @Test fun lostResponseIsRedactedAndNeverRefundedOrRetried() {
        failure = true
        val s = session()
        val q = s.quote()
        val blocked = s.send(q, true) as QxDiscoveryResult.Blocked
        assertFalse(blocked.reason.contains("private-provider-error"))
        assertTrue(s.send(q, true) is QxDiscoveryResult.Blocked)
        assertTrue(keyBytes.all { it.toInt() == 0 })
        assertEquals(1, posts)
        assertEquals(q.reservedUsd, QxBudgetLedger(folder.root.resolve("budget")).total())
    }

    @Test fun quoteCannotCrossSessionsOrSurviveCancellationOrExpiry() {
        val a = session()
        val b = session()
        val qa = a.quote()
        val qb = b.quote()
        assertTrue(a.send(qb, true) is QxDiscoveryResult.Blocked)
        a.cancel()
        assertTrue(a.send(qa, true) is QxDiscoveryResult.Blocked)
        now = 121_000_000_000L
        assertTrue(b.send(qb, true) is QxDiscoveryResult.Blocked)
        assertEquals(0, reads)
        assertEquals(0, posts)
    }

    @Test fun changedPriceRateLimitMissingCredentialAndCorruptionBlockDispatch() {
        val s = session()
        val q = s.quote()
        next = listOf(route.copy(input = BigDecimal("0.000002")))
        assertTrue(s.send(q, true) is QxDiscoveryResult.Blocked)
        next = listOf(route)
        admit = false
        session().let { assertTrue(it.send(it.quote(), true) is QxDiscoveryResult.Blocked) }
        assertEquals(0, reads)
        admit = true
        missing = true
        session().let { assertTrue(it.send(it.quote(), true) is QxDiscoveryResult.Blocked) }
        missing = false
        val last = session()
        val prior = last.quote()
        folder.root.resolve("budget").writeText("incomplete")
        assertTrue(last.send(prior, true) is QxDiscoveryResult.Blocked)
        assertTrue(session().preview(idea, "1") is QxPreview.Blocked)
        assertEquals(0, posts)
    }

    @Test fun mismatchesTruncationToolsAndUnverifiedUsageAreRejected() {
        for (invalid in listOf(response.replace("Vendor", "Other"), response.replace("vendor/model", "vendor/alias"),
            response.replace("stop", "length"), response.replace("120", "900"),
            response.replace("0.001", "0.25"), response.replace("assistant", "user"),
            response.replace("\"role\"", "\"tool_calls\":[],\"role\""), "{}")) {
            assertTrue(runCatching { QxDirectRequestContract.decode(idea.model, route.provider, invalid, BigDecimal("0.01")) }.isFailure)
        }
    }

    @Test fun endpointMetadataBindsCanonicalSlugAndRequiresExplicitPrivacyAndKnownPrice() {
        val c = QxDirectRequestContract
        val models = """{"data":[{"id":"vendor/model","canonical_slug":"vendor/model-2026","architecture":{"output_modalities":["text"]}}]}"""
        assertEquals(route.canonical, c.canonical(models, idea.model))
        val row = """{"model_id":"vendor/model","provider_name":"Vendor","tag":"vendor/us","status":0,"service_tier":null,"context_length":10000,"max_prompt_tokens":null,"max_completion_tokens":1000,"safety_retention":false,"supported_parameters":["response_format","max_tokens"],"pricing":{"prompt":"0.000001","completion":"0.000002"}}"""
        fun routes(rows: String) = c.routes("""{"data":[$rows]}""", idea.model, route.canonical)
        assertEquals(listOf(route), routes(row))
        for (bad in listOf("$row,$row", row.replace("false", "true"), row.replace("safety_retention", "unknown"),
            row.replace("0.000001", "-1"), row.replace("completion\"", "extra\""),
            row.replace("response_format", "tools"), row.replace("10000", "100"),
            row.replace("vendor/model", "vendor/other"))) assertTrue(routes(bad).isEmpty())
        assertFalse(c.exact("openrouter/auto"))
        assertFalse(c.exact("vendor/model:online"))
    }
}

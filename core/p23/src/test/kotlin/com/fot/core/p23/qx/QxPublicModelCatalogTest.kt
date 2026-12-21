package com.fot.core.p23.qx

import org.junit.Assert.*
import org.junit.Test

class QxPublicModelCatalogTest {
    @Test fun exactIdsPricesAndCapabilitiesAreParsedWithoutPrivacyClaims() {
        val records = QxPublicModelCatalog.parse("""
            {"data":[{"id":"vendor/model-a","name":"Model A","context_length":4096,
            "pricing":{"prompt":"0.000002","completion":"0.000004"},
            "supported_parameters":["temperature","structured_outputs","structured_outputs"],
            "architecture":{"output_modalities":["text"]},"zdr":true}]}
        """.trimIndent())
        val model = records.single()
        assertEquals("vendor/model-a", model.id)
        assertEquals(4096, model.contextLength)
        assertEquals(0.000002, model.promptPricePerToken!!, 0.00000000001)
        assertEquals(listOf("temperature", "structured_outputs"), model.supportedParameters)
        assertNull(model.endpointSupportsDataCollectionDeny)
        assertNull(model.endpointSupportsZdr)
        assertEquals(0, model.endpointCount)
    }

    @Test fun aliasesAmbiguousIdsNonTextAndInvalidRecordsAreExcluded() {
        val records = QxPublicModelCatalog.parse("""
            {"data":[{"id":"openrouter/auto"},{"id":"openrouter/free"},
            {"id":"vendor/duplicate"},{"id":"vendor/duplicate"},
            {"id":"vendor/image","architecture":{"output_modalities":["image"]}},
            {"id":"https://other.invalid"},{"id":"vendor/exact:free",
            "pricing":{"prompt":"-1","completion":"NaN"}}]}
        """.trimIndent())
        val model = records.single()
        assertEquals("vendor/exact:free", model.id)
        assertNull(model.promptPricePerToken)
        assertNull(model.completionPricePerToken)
    }

    @Test fun malformedOrEmptyCatalogCannotBecomeConfigured() {
        listOf("not json", "{}", """{"data":[]}""", """{"data":[{"id":"openrouter/auto"}]}""").forEach { raw ->
            assertTrue(runCatching { QxPublicModelCatalog.parse(raw) }.isFailure)
        }
    }

    @Test fun endpointIsFixedHttpsPublicMetadata() {
        assertEquals("https://openrouter.ai/api/v1/models", QxPublicModelCatalog.ENDPOINT)
    }
}

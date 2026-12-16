package com.fot.core.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRolesTest {
    @Test
    fun catalogDefinesExactlySeventeenBoundedRolesMatchingEnum() {
        val roles = AiRoleCatalog.roles
        assertEquals(17, roles.size)
        assertEquals(AiRoleId.entries.toList(), roles.map { it.id })
        assertEquals(17, AiRoleCatalog.roleIds.distinct().size)
        assertEquals(17, AiRoleId.entries.size)
    }

    @Test
    fun everyRoleHasDefinedInputsOutputsResponsibilityAndFailureBehavior() {
        AiRoleCatalog.roles.forEach { spec ->
            assertTrue("${spec.id} title blank", spec.title.isNotBlank())
            assertTrue("${spec.id} inputs empty", spec.inputs.isNotEmpty())
            assertTrue("${spec.id} inputs contain blank", spec.inputs.none { it.isBlank() })
            assertTrue("${spec.id} outputs empty", spec.outputSchema.isNotEmpty())
            assertTrue("${spec.id} outputs contain blank", spec.outputSchema.none { it.isBlank() })
            assertTrue("${spec.id} responsibility blank", spec.responsibility.isNotBlank())
            assertTrue("${spec.id} failure behavior blank", spec.failureBehavior.isNotBlank())
            assertTrue("${spec.id} responsibility too short", spec.responsibility.length > 30)
            assertTrue("${spec.id} failure behavior too short", spec.failureBehavior.length > 20)
        }
    }

    @Test
    fun rolesAreNonRedundant() {
        val roles = AiRoleCatalog.roles
        assertEquals("titles must be unique", roles.size, roles.map { it.title }.distinct().size)
        assertEquals("responsibilities must be unique", roles.size, roles.map { it.responsibility }.distinct().size)
        assertEquals("failure behaviors must be unique", roles.size, roles.map { it.failureBehavior }.distinct().size)
        val inputSignatures = roles.map { it.inputs.toSet() }
        // Two distinct roles may share some inputs, but not the identical full input set with an identical output set.
        val combined = roles.map { it.inputs.toSet() to it.outputSchema.toSet() }
        assertEquals("input/output schema pairs must be unique", roles.size, combined.distinct().size)
    }

    @Test
    fun specLookupReturnsRoleById() {
        AiRoleId.entries.forEach { id ->
            val spec = AiRoleCatalog.spec(id)
            assertNotNull(spec)
            assertEquals(id, spec.id)
        }
    }
}

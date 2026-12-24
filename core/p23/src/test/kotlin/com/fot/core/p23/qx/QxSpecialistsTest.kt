package com.fot.core.p23.qx

import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.qx.mission.MissionTopic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QxSpecialistsTest {
    @Test fun everyRoleNamesCodeAndToolsThatExist() {
        assertEquals(QxBrainRegistry.all().map { it.id }, QxSpecialists.all.map { it.roleId })
        val tools = AgentToolCatalog.all.mapTo(HashSet()) { it.name }
        for (w in QxSpecialists.all) {
            w.engines.forEach { Class.forName(it) }
            assertEquals("${w.roleId} names unknown tools", emptyList<String>(), w.tools - tools)
            assertEquals("${w.roleId}: only a role without an engine names none", w.state == SpecialistState.NONE, w.engines.isEmpty())
            if (w.state != SpecialistState.WORKING) assertTrue("${w.roleId} says what is missing", w.limit.isNotEmpty() && w.tools.isEmpty())
        }
        // The roles that analyse the visible chart have an engine.
        assertTrue(QxBrainRegistry.all().filter { it.wiring == QxWiring.CORE_ADAPTER }.all { QxSpecialists.of(it.id).state == SpecialistState.WORKING })
    }

    @Test fun everyCapabilityRestsOnWorkingRoles() {
        assertEquals(24, QxSpecialists.capabilities.size)
        assertEquals(24, QxSpecialists.capabilities.map { it.name }.toSet().size)
        for (c in QxSpecialists.capabilities) assertTrue(c.name, c.roles.isNotEmpty() && c.roles.all { QxSpecialists.of(it).state == SpecialistState.WORKING })
    }

    @Test fun aMissionTakesOnlyTheRolesOfItsTopics() {
        val levels = QxSpecialists.forMission(listOf(MissionTopic.LEVELS), aiProposals = false)
        val factors = QxSpecialists.forMission(listOf(MissionTopic.FACTORS), aiProposals = false)
        assertTrue("B03" in levels && "B30" !in levels && "B30" in factors && "B03" !in factors)
        val patterns = QxSpecialists.forMission(listOf(MissionTopic.PATTERNS), aiProposals = false)
        assertTrue("B29" in patterns && "B59" in patterns && "B29" !in levels && "B30" !in patterns)
        assertTrue("the checks are never left out", listOf("B43", "B45", "B47", "B48").all { it in levels && it in factors })
        assertTrue("B32" !in levels && "B32" in QxSpecialists.forMission(listOf(MissionTopic.LEVELS), aiProposals = true))
        assertTrue((levels + factors).all { QxSpecialists.of(it).state == SpecialistState.WORKING })
        assertTrue(levels.size < 30)
    }
}

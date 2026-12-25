package com.fot.core.p23.qx.researcher

import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.ResearchMission
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** How much FOT researched by itself, counted from the saved missions. Nothing else keeps a count that could be lost. */
data class ResearcherUse(val missionsTonight: Int, val rulesThisMonth: Int) {
    val missionsLeft: Int get() = (ResearcherLimits.MISSIONS_PER_NIGHT - missionsTonight).coerceAtLeast(0)
    val rulesLeft: Int get() = (ResearcherLimits.RULES_PER_MONTH - rulesThisMonth).coerceAtLeast(0)
    /** What one more mission may use, or null when a limit is reached. */
    val budget: MissionBudget? get() = if (missionsLeft == 0 || rulesLeft == 0) null else MissionBudget(minOf(ResearcherLimits.RULES_PER_MISSION, rulesLeft), ResearcherLimits.MINUTES_PER_MISSION)
}

/** The limits that the owner approved. Every tested rule makes the next test stricter, so more is not better. */
object ResearcherLimits {
    const val MISSIONS_PER_NIGHT = 2
    const val RULES_PER_MONTH = 100
    const val RULES_PER_MISSION = 6
    const val MINUTES_PER_MISSION = 60
    /** Hours of the phone's clock in which FOT starts by itself. */
    const val FROM_HOUR = 22
    const val TO_HOUR = 8

    fun isNight(ms: Long, zone: ZoneId): Boolean = Instant.ofEpochMilli(ms).atZone(zone).hour.let { it >= FROM_HOUR || it < TO_HOUR }

    /** The evening that a night belongs to. It runs from noon to noon, so what the owner starts in the afternoon counts for the night after it. */
    fun night(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime().minusHours(12).toLocalDate()

    private fun month(ms: Long, zone: ZoneId) = YearMonth.from(Instant.ofEpochMilli(ms).atZone(zone))

    /**
     * [missions] are all missions of this phone. A mission counts for every night in which it worked. Rules count for the
     * month in which their mission began, also those of the owner, because the tests cannot tell who asked. A mission of FOT
     * that still goes on counts with everything it may still use.
     */
    fun use(missions: List<ResearchMission>, nowMs: Long, zone: ZoneId): ResearcherUse {
        val night = night(nowMs, zone)
        val month = month(nowMs, zone)
        return ResearcherUse(
            missionsTonight = missions.count { m -> m.question != null && (night(m.createdAtMs, zone) == night || m.log.any { night(it.atMs, zone) == night }) },
            rulesThisMonth = missions.filter { month(it.createdAtMs, zone) == month }.sumOf { if (it.question != null && !it.over) maxOf(rules(it), it.budget.maxCandidates) else rules(it) },
        )
    }

    /** Rules that a mission tested, or started to test. */
    fun rules(m: ResearchMission): Int = m.candidates.count { it.state == CandidateState.TESTED || it.state == CandidateState.NOT_VALID || it.planId != null }
}

package com.fot.core.p23.qx.mission

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

enum class PhoneHeat(val label: String) { NORMAL("normal temperature"), WARM("warm"), HOT("hot") }

/** What the phone says about itself now. A null value is not known and holds nothing. */
data class PhoneState(val batteryPercent: Int? = null, val charging: Boolean = false, val heat: PhoneHeat = PhoneHeat.NORMAL, val freeBytes: Long? = null)

/** How many pictures in a second the app asks the screen for. */
enum class ScreenRate {
    /** 60 at most. */ SAVING,
    /** What Android chooses. */ SYSTEM,
    /** The most that this screen can show. */ FASTEST;

    /** One of [offered], or 0 when Android should choose. */
    fun of(offered: List<Float>): Float = when (this) {
        SYSTEM -> 0f
        SAVING -> offered.filter { it <= 61f }.maxOrNull() ?: 0f
        FASTEST -> offered.maxOrNull() ?: 0f
    }
}

/**
 * How much of the phone FOT may use. It decides how often and how fast something is calculated, never what comes out:
 * finished bars are always read, and the same tries of research give the same results in every profile.
 */
@Serializable
enum class ResourceProfile(
    val label: String, val about: String, val screen: ScreenRate,
    /** After a reading of the running bar, the next one waits this many times as long as the last one took. */
    val readingRest: Int,
    /** Priority of the thread of long research, in the numbers of Linux. Higher gives way more. */
    val researchNice: Int,
    /** What a new mission starts with in the form. */
    val minutes: Int, val tries: Int,
) {
    ECO("Eco", "Saves the battery: 60 pictures in a second at most, the running bar is read less often, and research only takes what is left over.", ScreenRate.SAVING, 39, 10, 15, 80),
    BALANCED("Balanced", "Android chooses the rate of the screen. Research gives way to the chart.", ScreenRate.SYSTEM, 9, 5, 60, 160),
    OMEGA("OMEGA", "Asks for the fastest rate of this screen, reads the running bar more often and gives research full speed. It takes more battery and warms the phone.", ScreenRate.FASTEST, 3, 0, 240, 400),
}

/** When long research must wait for the phone. Set by the owner; the limits for heat and storage are fixed. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PowerRules(
    /** Below this charge a mission waits for the charger. 0 never waits. */
    val minBattery: Int = 20,
    val onlyCharging: Boolean = false,
    /** Android may start the app again to finish a mission. */
    val inBackground: Boolean = true,
    /** Most storage that market data may take. */
    val maxDatasetBytes: Long = 2 * GB,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val profile: ResourceProfile = ResourceProfile.BALANCED,
    /** The owner paused a mission, so none of the queue begins by itself until the owner starts one. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val queueHeld: Boolean = false,
    /** Applies to new drafts only. Existing approved work and evidence remain accessible. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val levelStudies: Boolean = true,
) {
    /** What FOT may use now. A warm phone gets the smallest profile until it has cooled down. */
    fun pace(now: PhoneState): ResourceProfile = if (now.heat == PhoneHeat.NORMAL) profile else ResourceProfile.ECO

    /**
     * Why a mission must wait now, or null. A mission that already waits ([waiting]) goes on only when the
     * phone is clearly better, so it does not stop and start all the time.
     */
    fun hold(now: PhoneState, waiting: Boolean = false): String? {
        val battery = now.batteryPercent
        return when {
            now.heat == PhoneHeat.HOT || waiting && now.heat == PhoneHeat.WARM -> "The phone is ${now.heat.label}. The mission goes on when it has cooled down."
            now.freeBytes != null && now.freeBytes < MIN_FREE_BYTES * (if (waiting) 5 else 4) / 4 -> "Only ${now.freeBytes / MB} MB of storage are free. The mission needs ${MIN_FREE_BYTES / MB} MB."
            now.charging -> null
            onlyCharging -> "The mission goes on when the phone charges. This is your setting."
            battery != null && battery < minBattery + (if (waiting && minBattery > 0) 5 else 0) -> "The battery is at $battery %. The mission goes on when the phone charges."
            else -> null
        }
    }

    companion object {
        const val MB = 1_000_000L
        const val GB = 1_000_000_000L
        /** Below this Android itself starts to fail. */
        const val MIN_FREE_BYTES = 200 * MB
        val BATTERY_CHOICES = listOf(0, 20, 40)
        val DATASET_CHOICES = listOf(1 * GB, 2 * GB, 5 * GB)
    }
}

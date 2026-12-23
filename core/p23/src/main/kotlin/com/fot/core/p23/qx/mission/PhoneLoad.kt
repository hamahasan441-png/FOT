package com.fot.core.p23.qx.mission

import kotlinx.serialization.Serializable

enum class PhoneHeat(val label: String) { NORMAL("normal temperature"), WARM("warm"), HOT("hot") }

/** What the phone says about itself now. A null value is not known and holds nothing. */
data class PhoneState(val batteryPercent: Int? = null, val charging: Boolean = false, val heat: PhoneHeat = PhoneHeat.NORMAL, val freeBytes: Long? = null)

/** When long research must wait for the phone. Set by the owner; the limits for heat and storage are fixed. */
@Serializable
data class PowerRules(
    /** Below this charge a mission waits for the charger. 0 never waits. */
    val minBattery: Int = 20,
    val onlyCharging: Boolean = false,
    /** Android may start the app again to finish a mission. */
    val inBackground: Boolean = true,
    /** Most storage that market data may take. */
    val maxDatasetBytes: Long = 2 * GB,
) {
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

package com.fot.feature.autonomous

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.common.noted
import com.fot.core.p23.qx.mission.PhoneHeat
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.core.p23.qx.mission.PowerRules
import com.fot.core.p23.qx.mission.ResourceProfile
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import com.fot.core.p23.v4.OptimizationCancellation
import java.io.File
import kotlin.concurrent.thread

/** The owner's rules for long research and what the phone says now. */
class ResearchPower internal constructor(file: File?) {
    private val store = file?.let { P23JsonStore(it, PowerRules.serializer()) }
    var rules: PowerRules by mutableStateOf((store?.load() as? StoreLoadResult.Loaded)?.value ?: PowerRules())
        private set

    /** Reads the phone. The app sets it; without it nothing is held. */
    @Volatile var phone: () -> PhoneState = { PhoneState() }
    /** Asks Android to finish a mission after the app is gone. The app sets it. */
    @Volatile var finishLater: (needsNetwork: Boolean) -> Unit = {}
    /** One persistent wake-up per owner-scheduled mission. The saved queue remains authoritative. */
    @Volatile var scheduleStart: (id: String, atMs: Long, needsNetwork: Boolean) -> Unit = { _, _, _ -> }
    /** What FOT may use now: the profile of the owner, or less while the phone is warm. */
    var pace: ResourceProfile by mutableStateOf(rules.profile)
        private set
    /** Called on the thread of long research. Gives back what changes the priority of that thread. The app sets it. */
    @Volatile var threadPriority: () -> (Int) -> Unit = { {} }

    /** Time between two looks at the phone. */
    @Volatile var checkEveryMs = 15_000L

    /** Returns false when the choice could not be saved. It counts until the app ends. */
    fun change(next: PowerRules): Boolean {
        rules = next
        pace = next.profile
        return store?.save(next) ?: true
    }

    /** Keeps the queue of missions waiting, or lets it go on. It counts after a restart as well. */
    internal fun holdQueue(held: Boolean) {
        if (rules.queueHeld == held) return
        rules = rules.copy(queueHeld = held)
        store?.save(rules)
    }

    fun hold(waiting: Boolean = false): String? = look()?.let { rules.hold(it, waiting) }

    /** Reads the phone and slows FOT down while it is warm. Null when the phone cannot be read. */
    fun look(): PhoneState? = runCatching { phone() }.noted("State of the phone").getOrNull()?.also { pace = rules.pace(it) }

    /** Runs [work] and stops it at its next safe point when the phone needs a rest, or for a reason of [more]. */
    internal fun <T> guard(token: OptimizationCancellation, more: () -> String? = { null }, work: () -> T): T {
        fun hold() = this.hold() ?: more()
        hold()?.let(token::hold)
        val priority = threadPriority()
        priority(pace.researchNice)
        val watch = thread(name = "fot-power", isDaemon = true) {
            try { while (!token.isCancelled) { Thread.sleep(checkEveryMs); hold()?.let(token::hold); priority(pace.researchNice) } } catch (_: InterruptedException) { }
        }
        return try { work() } finally { watch.interrupt(); watch.join(); priority(0) }
    }
}

/** Battery, heat and free storage of this phone. Needs no permission. */
fun readPhone(context: Context): PhoneState {
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    fun extra(name: String) = battery?.getIntExtra(name, -1)?.takeIf { it >= 0 }
    val level = extra(BatteryManager.EXTRA_LEVEL)
    val scale = extra(BatteryManager.EXTRA_SCALE)?.takeIf { it > 0 }
    val thermal = if (Build.VERSION.SDK_INT >= 29) context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0 else 0
    val tenths = extra(BatteryManager.EXTRA_TEMPERATURE) ?: 0
    return PhoneState(
        batteryPercent = if (level != null && scale != null) level * 100 / scale else null,
        charging = (extra(BatteryManager.EXTRA_PLUGGED) ?: 0) > 0,
        heat = when {
            thermal >= THERMAL_SEVERE || tenths >= HOT_TENTHS -> PhoneHeat.HOT
            thermal >= THERMAL_MODERATE || tenths >= WARM_TENTHS -> PhoneHeat.WARM
            else -> PhoneHeat.NORMAL
        },
        freeBytes = context.filesDir.usableSpace,
    )
}

/** `PowerManager.THERMAL_STATUS_MODERATE` and `THERMAL_STATUS_SEVERE`. Android itself slows down from the second one on. */
private const val THERMAL_MODERATE = 2
private const val THERMAL_SEVERE = 3
/** Temperature of the battery in tenths of a degree, for phones that report no thermal status. */
private const val WARM_TENTHS = 420
private const val HOT_TENTHS = 460

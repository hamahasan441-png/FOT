package com.fot.core.p23.marketdata.live.jforex.shim.lang.management

import com.fot.core.p23.marketdata.live.jforex.shim.management.MBeanServer
import com.fot.core.p23.marketdata.live.jforex.shim.management.PlatformServer

/*
 * Stand-ins for `java.lang.management`, which Android lacks (see SdkRewriter). Only what the JForex SDK calls is here,
 * with the same names and types.
 */

/** The heap of the program, as Android's runtime knows it. */
class MemoryUsage(private val init: Long, private val used: Long, private val committed: Long, private val max: Long) {
    fun getInit(): Long = init
    fun getUsed(): Long = used
    fun getCommitted(): Long = committed
    fun getMax(): Long = max
    override fun toString(): String = "init = $init used = $used committed = $committed max = $max"
}

interface MemoryMXBean {
    fun getHeapMemoryUsage(): MemoryUsage?
}

interface RuntimeMXBean {
    /** The options the program was started with. An Android app has none. */
    fun getInputArguments(): List<String>?
}

object ManagementFactory {
    @JvmStatic
    fun getPlatformMBeanServer(): MBeanServer = PlatformServer

    @JvmStatic
    fun getMemoryMXBean(): MemoryMXBean = object : MemoryMXBean {
        override fun getHeapMemoryUsage(): MemoryUsage {
            val r = Runtime.getRuntime()
            return MemoryUsage(0L, r.totalMemory() - r.freeMemory(), r.totalMemory(), r.maxMemory())
        }
    }

    @JvmStatic
    fun getRuntimeMXBean(): RuntimeMXBean = object : RuntimeMXBean {
        override fun getInputArguments(): List<String> = emptyList()
    }
}

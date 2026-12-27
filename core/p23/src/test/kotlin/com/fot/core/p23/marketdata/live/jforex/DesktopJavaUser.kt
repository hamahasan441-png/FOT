package com.fot.core.p23.marketdata.live.jforex

import java.io.IOException
import java.util.concurrent.Callable

/**
 * Calls desktop parts of Java the way the JForex SDK does. On the desktop it compiles and runs. SdkRewriterTest rewrites
 * its class file and runs it where those parts are missing, as on a phone.
 */
class DesktopJavaUser : Callable<String> {
    interface CheckMBean {
        fun getCount(): Int
    }

    class Check : CheckMBean {
        override fun getCount(): Int = 1
    }

    override fun call(): String {
        val server = java.lang.management.ManagementFactory.getPlatformMBeanServer()
        val name = javax.management.ObjectName("fot.test:type=Check,name=" + System.nanoTime())
        server.registerMBean(Check(), name)
        val registered = server.isRegistered(name)
        server.unregisterMBean(name)
        val cpu = server.getAttributes(javax.management.ObjectName.getInstance("java.lang:type=OperatingSystem"), arrayOf("SystemCpuLoad"))
        val heap = java.lang.management.ManagementFactory.getMemoryMXBean().heapMemoryUsage
        val remote = try {
            throw java.rmi.RemoteException("The server did not answer.")
        } catch (e: IOException) {
            e.javaClass.name
        }
        val lookup = try {
            javax.naming.InitialContext().lookup("java:comp/env/log4j.xml")
            "found"
        } catch (e: javax.naming.NamingException) {
            "not found"
        }
        return listOf(
            server.javaClass.name, registered, cpu.isEmpty(), heap.used > 0, remote, lookup,
            1_234_567_890_123L, 2.718281828459045, "java.lang.management.ManagementFactory",
        ).joinToString("|")
    }
}

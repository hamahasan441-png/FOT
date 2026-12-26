package com.fot.core.p23.marketdata.live.jforex.shim.security.action

import java.security.PrivilegedAction

/** Stand-in for `sun.security.action.GetPropertyAction`, which Android lacks (see SdkRewriter). The log format of the SDK reads one system property with it. */
class GetPropertyAction @JvmOverloads constructor(private val name: String, private val fallback: String? = null) : PrivilegedAction<String?> {
    override fun run(): String? = System.getProperty(name, fallback)
}

package com.fot.core.p23.marketdata.live.jforex.shim.naming

/*
 * Stand-ins for `javax.naming`, which Android lacks (see SdkRewriter). A lookup helper of the SDK reads settings from a
 * naming service. A phone has none, so every lookup finds nothing, as on a desktop Java without one.
 */

open class NamingException @JvmOverloads constructor(message: String? = null) : Exception(message)
open class NameNotFoundException @JvmOverloads constructor(message: String? = null) : NamingException(message)
open class NoInitialContextException @JvmOverloads constructor(message: String? = null) : NamingException(message)

open class NameClassPair(private val name: String?, private val className: String?) {
    fun getName(): String? = name
    fun getClassName(): String? = className
}

interface NamingEnumeration<T> : java.util.Enumeration<T> {
    fun hasMore(): Boolean
    fun next(): T
    fun close()
}

interface Context {
    fun lookup(name: String?): Any?
    fun list(name: String?): NamingEnumeration<NameClassPair>?
    fun close()
}

open class InitialContext : Context {
    constructor()
    constructor(environment: java.util.Hashtable<*, *>?)

    override fun lookup(name: String?): Any? = throw NoInitialContextException("A phone has no naming service, so $name is not found.")
    override fun list(name: String?): NamingEnumeration<NameClassPair>? = throw NoInitialContextException("A phone has no naming service, so $name is not found.")
    override fun close() {}
}

package com.fot.core.p23.marketdata.live.jforex.shim.management

import java.util.concurrent.ConcurrentHashMap

/*
 * Stand-ins for `javax.management`, which Android lacks (see SdkRewriter). The SDK registers beans with statistics of
 * itself. Here they are kept in memory and read by nobody, as on a desktop Java that no monitoring tool watches. The
 * exceptions keep the family of the originals, so that the catch blocks of the SDK still catch them.
 */

open class JMException @JvmOverloads constructor(message: String? = null) : Exception(message)
open class OperationsException @JvmOverloads constructor(message: String? = null) : JMException(message)
open class MalformedObjectNameException @JvmOverloads constructor(message: String? = null) : OperationsException(message)
open class InstanceAlreadyExistsException @JvmOverloads constructor(message: String? = null) : OperationsException(message)
open class InstanceNotFoundException @JvmOverloads constructor(message: String? = null) : OperationsException(message)
open class NotCompliantMBeanException @JvmOverloads constructor(message: String? = null) : OperationsException(message)
open class AttributeNotFoundException @JvmOverloads constructor(message: String? = null) : OperationsException(message)
open class ListenerNotFoundException @JvmOverloads constructor(message: String? = null) : OperationsException(message)
open class InvalidAttributeValueException @JvmOverloads constructor(message: String? = null) : OperationsException(message)

open class MBeanException(private val target: Exception?, message: String?) : JMException(message) {
    constructor(target: Exception?) : this(target, target?.toString())
    fun getTargetException(): Exception? = target
    override val cause: Throwable? get() = target
}

open class MBeanRegistrationException : MBeanException {
    constructor(target: Exception?) : super(target)
    constructor(target: Exception?, message: String?) : super(target, message)
}

open class ReflectionException(private val target: Exception?, message: String?) : JMException(message) {
    constructor(target: Exception?) : this(target, target?.toString())
    fun getTargetException(): Exception? = target
    override val cause: Throwable? get() = target
}

open class JMRuntimeException @JvmOverloads constructor(message: String? = null) : RuntimeException(message)

open class RuntimeOperationsException(private val target: RuntimeException?, message: String?) : JMRuntimeException(message) {
    constructor(target: RuntimeException?) : this(target, target?.toString())
    fun getTargetException(): RuntimeException? = target
    override val cause: Throwable? get() = target
}

/** The name of a bean: a domain and keys, such as `java.lang:type=OperatingSystem`. */
class ObjectName(name: String?) {
    private val canonical: String

    init {
        if (name == null) throw NullPointerException("The name of a bean is null.")
        val colon = name.indexOf(':')
        if (colon < 0) throw MalformedObjectNameException("A bean name needs a domain and a colon: $name")
        val keys = name.substring(colon + 1).split(',').filter { it.isNotBlank() }
        if (keys.any { '=' !in it }) throw MalformedObjectNameException("Every key of a bean name needs a value: $name")
        canonical = name.substring(0, colon) + ":" + keys.map { it.trim() }.sortedBy { it.substringBefore('=') }.joinToString(",")
    }

    constructor(domain: String?, key: String?, value: String?) : this("$domain:$key=$value")

    fun getCanonicalName(): String = canonical
    override fun equals(other: Any?): Boolean = other is ObjectName && other.canonical == canonical
    override fun hashCode(): Int = canonical.hashCode()
    override fun toString(): String = canonical

    companion object {
        @JvmStatic
        fun getInstance(name: String?): ObjectName = ObjectName(name)
    }
}

class ObjectInstance(private val name: ObjectName?, private val className: String?) {
    constructor(name: String?, className: String?) : this(ObjectName(name), className)
    fun getObjectName(): ObjectName? = name
    fun getClassName(): String? = className
}

class Attribute(private val name: String?, private val value: Any?) {
    fun getName(): String? = name
    fun getValue(): Any? = value
}

class AttributeList : ArrayList<Any?> {
    constructor() : super()
    constructor(initialCapacity: Int) : super(initialCapacity)

    fun add(attribute: Attribute?) {
        super.add(attribute)
    }
}

interface MBeanServer {
    fun registerMBean(bean: Any?, name: ObjectName?): ObjectInstance?
    fun unregisterMBean(name: ObjectName?)
    fun isRegistered(name: ObjectName?): Boolean
    fun getAttributes(name: ObjectName?, attributes: Array<String?>?): AttributeList?
    fun getMBeanCount(): Int?
}

/** The beans of the SDK, kept in memory. Nothing reads their values. */
internal object PlatformServer : MBeanServer {
    private val beans = ConcurrentHashMap<ObjectName, Any>()

    override fun registerMBean(bean: Any?, name: ObjectName?): ObjectInstance {
        if (bean == null || name == null) throw RuntimeOperationsException(IllegalArgumentException("A bean and its name are needed."), "No bean registered.")
        if (beans.putIfAbsent(name, bean) != null) throw InstanceAlreadyExistsException(name.toString())
        return ObjectInstance(name, bean.javaClass.name)
    }

    override fun unregisterMBean(name: ObjectName?) {
        if (name == null || beans.remove(name) == null) throw InstanceNotFoundException(name.toString())
    }

    override fun isRegistered(name: ObjectName?): Boolean = name != null && beans.containsKey(name)

    /** No attribute of the platform is known on Android, such as the load of the processor. The SDK checks for an empty list. */
    override fun getAttributes(name: ObjectName?, attributes: Array<String?>?): AttributeList = AttributeList()

    override fun getMBeanCount(): Int = beans.size
}

object MBeanServerFactory {
    @JvmStatic
    fun createMBeanServer(): MBeanServer = PlatformServer
}

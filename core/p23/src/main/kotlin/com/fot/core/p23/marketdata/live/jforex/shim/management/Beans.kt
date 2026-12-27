package com.fot.core.p23.marketdata.live.jforex.shim.management

import java.lang.reflect.Constructor
import java.util.EventListener
import java.util.EventObject
import java.util.concurrent.CopyOnWriteArrayList

/*
 * Stand-ins for the parts of `javax.management` with which the log library of the SDK (log4j) describes loggers to a
 * monitoring tool (see SdkRewriter). They keep what they are given. A phone runs no such tool.
 */

/** Marks an interface as a bean with statistics. Nothing reads it on a phone. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class MXBean(val value: Boolean = true)

interface DynamicMBean {
    fun getAttribute(attribute: String?): Any?
    fun setAttribute(attribute: Attribute?)
    fun getAttributes(attributes: Array<String?>?): AttributeList?
    fun setAttributes(attributes: AttributeList?): AttributeList?
    fun invoke(actionName: String?, params: Array<Any?>?, signature: Array<String?>?): Any?
    fun getMBeanInfo(): MBeanInfo?
}

interface MBeanRegistration {
    fun preRegister(server: MBeanServer?, name: ObjectName?): ObjectName?
    fun postRegister(registrationDone: Boolean?)
    fun preDeregister()
    fun postDeregister()
}

open class MBeanFeatureInfo(private val name: String?, private val description: String?) {
    fun getName(): String? = name
    fun getDescription(): String? = description
}

open class MBeanAttributeInfo(
    name: String?,
    private val type: String?,
    description: String?,
    private val readable: Boolean,
    private val writable: Boolean,
    private val isIs: Boolean,
) : MBeanFeatureInfo(name, description) {
    fun getType(): String? = type
    fun isReadable(): Boolean = readable
    fun isWritable(): Boolean = writable
    fun isIs(): Boolean = isIs
}

open class MBeanConstructorInfo(description: String?, constructor: Constructor<*>?) : MBeanFeatureInfo(constructor?.name, description)

open class MBeanParameterInfo(name: String?, private val type: String?, description: String?) : MBeanFeatureInfo(name, description) {
    fun getType(): String? = type
}

open class MBeanOperationInfo(
    name: String?,
    description: String?,
    private val signature: Array<MBeanParameterInfo?>?,
    private val type: String?,
    private val impact: Int,
) : MBeanFeatureInfo(name, description) {
    fun getSignature(): Array<MBeanParameterInfo?> = signature?.clone() ?: emptyArray()
    fun getReturnType(): String? = type
    fun getImpact(): Int = impact

    companion object {
        const val INFO = 0
        const val ACTION = 1
        const val ACTION_INFO = 2
        const val UNKNOWN = 3
    }
}

open class MBeanNotificationInfo(private val types: Array<String?>?, name: String?, description: String?) : MBeanFeatureInfo(name, description) {
    fun getNotifTypes(): Array<String?> = types?.clone() ?: emptyArray()
}

open class MBeanInfo(
    private val className: String?,
    private val description: String?,
    private val attributes: Array<MBeanAttributeInfo?>?,
    private val constructors: Array<MBeanConstructorInfo?>?,
    private val operations: Array<MBeanOperationInfo?>?,
    private val notifications: Array<MBeanNotificationInfo?>?,
) {
    fun getClassName(): String? = className
    fun getDescription(): String? = description
    fun getAttributes(): Array<MBeanAttributeInfo?> = attributes?.clone() ?: emptyArray()
    fun getConstructors(): Array<MBeanConstructorInfo?> = constructors?.clone() ?: emptyArray()
    fun getOperations(): Array<MBeanOperationInfo?> = operations?.clone() ?: emptyArray()
    fun getNotifications(): Array<MBeanNotificationInfo?> = notifications?.clone() ?: emptyArray()
}

open class Notification(private val type: String?, source: Any, private val sequenceNumber: Long) : EventObject(source) {
    private var userData: Any? = null
    fun getType(): String? = type
    fun getSequenceNumber(): Long = sequenceNumber
    fun getUserData(): Any? = userData
    fun setUserData(userData: Any?) {
        this.userData = userData
    }
}

interface NotificationListener : EventListener {
    fun handleNotification(notification: Notification?, handback: Any?)
}

interface NotificationFilter : java.io.Serializable {
    fun isNotificationEnabled(notification: Notification?): Boolean
}

interface NotificationBroadcaster {
    fun addNotificationListener(listener: NotificationListener?, filter: NotificationFilter?, handback: Any?)
    fun removeNotificationListener(listener: NotificationListener?)
    fun getNotificationInfo(): Array<MBeanNotificationInfo?>?
}

open class NotificationFilterSupport : NotificationFilter {
    private val types = CopyOnWriteArrayList<String>()

    fun enableType(prefix: String?) {
        if (prefix == null) throw IllegalArgumentException("The type of a notification is null.")
        if (prefix !in types) types += prefix
    }

    override fun isNotificationEnabled(notification: Notification?): Boolean {
        val type = notification?.getType() ?: return false
        return types.any { type.startsWith(it) }
    }
}

/** Passes notifications on to the listeners in the same thread, as the original does without an executor. */
open class NotificationBroadcasterSupport : NotificationBroadcaster {
    private class Entry(val listener: NotificationListener, val filter: NotificationFilter?, val handback: Any?)
    private val entries = CopyOnWriteArrayList<Entry>()

    override fun addNotificationListener(listener: NotificationListener?, filter: NotificationFilter?, handback: Any?) {
        if (listener == null) throw IllegalArgumentException("The listener is null.")
        entries += Entry(listener, filter, handback)
    }

    override fun removeNotificationListener(listener: NotificationListener?) {
        if (!entries.removeAll { it.listener === listener }) throw ListenerNotFoundException("The listener is not registered.")
    }

    override fun getNotificationInfo(): Array<MBeanNotificationInfo?> = emptyArray()

    open fun sendNotification(notification: Notification?) {
        if (notification == null) return
        for (e in entries) {
            if (e.filter == null || e.filter.isNotificationEnabled(notification)) runCatching { e.listener.handleNotification(notification, e.handback) }
        }
    }
}

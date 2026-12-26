package com.fot.core.p23.marketdata.live.jforex.shim.management.openmbean

import com.fot.core.p23.marketdata.live.jforex.shim.management.JMException

/*
 * Stand-ins for `javax.management.openmbean` (see SdkRewriter). The SDK describes its statistics with these types. They
 * hold the values the SDK gives them and check nothing, because nobody reads them on a phone.
 */

open class OpenDataException @JvmOverloads constructor(message: String? = null) : JMException(message)

abstract class OpenType<T>(private val className: String?, private val typeName: String?, private val description: String?) {
    fun getClassName(): String? = className
    fun getTypeName(): String? = typeName
    fun getDescription(): String? = description
    override fun toString(): String = typeName.orEmpty()
}

class SimpleType<T> private constructor(className: String) : OpenType<T>(className, className, className) {
    companion object {
        @JvmField val VOID = SimpleType<Void>("java.lang.Void")
        @JvmField val BOOLEAN = SimpleType<Boolean>("java.lang.Boolean")
        @JvmField val CHARACTER = SimpleType<Char>("java.lang.Character")
        @JvmField val BYTE = SimpleType<Byte>("java.lang.Byte")
        @JvmField val SHORT = SimpleType<Short>("java.lang.Short")
        @JvmField val INTEGER = SimpleType<Int>("java.lang.Integer")
        @JvmField val LONG = SimpleType<Long>("java.lang.Long")
        @JvmField val FLOAT = SimpleType<Float>("java.lang.Float")
        @JvmField val DOUBLE = SimpleType<Double>("java.lang.Double")
        @JvmField val STRING = SimpleType<String>("java.lang.String")
        @JvmField val BIGDECIMAL = SimpleType<java.math.BigDecimal>("java.math.BigDecimal")
        @JvmField val BIGINTEGER = SimpleType<java.math.BigInteger>("java.math.BigInteger")
        @JvmField val DATE = SimpleType<java.util.Date>("java.util.Date")
    }
}

class CompositeType(
    typeName: String?,
    description: String?,
    private val itemNames: Array<String?>?,
    private val itemDescriptions: Array<String?>?,
    private val itemTypes: Array<OpenType<*>?>?,
) : OpenType<CompositeData>("javax.management.openmbean.CompositeData", typeName, description) {
    fun keySet(): Set<String> = itemNames.orEmpty().filterNotNull().toSet()
    fun containsKey(name: String?): Boolean = itemNames.orEmpty().contains(name)
    fun getDescription(name: String?): String? = itemNames?.indexOf(name)?.takeIf { it >= 0 }?.let { itemDescriptions?.getOrNull(it) }
    fun getType(name: String?): OpenType<*>? = itemNames?.indexOf(name)?.takeIf { it >= 0 }?.let { itemTypes?.getOrNull(it) }
}

class TabularType(typeName: String?, description: String?, private val rowType: CompositeType?, private val indexNames: Array<String?>?) :
    OpenType<TabularData>("javax.management.openmbean.TabularData", typeName, description) {
    fun getRowType(): CompositeType? = rowType
    fun getIndexNames(): List<String?> = indexNames.orEmpty().toList()
}

interface CompositeData {
    fun getCompositeType(): CompositeType?
    fun get(key: String?): Any?
    fun containsKey(key: String?): Boolean
    fun values(): Collection<*>?
}

interface TabularData {
    fun getTabularType(): TabularType?
    fun size(): Int
    fun isEmpty(): Boolean
    fun put(value: CompositeData?)
    fun values(): Collection<*>?
}

interface CompositeDataView {
    fun toCompositeData(type: CompositeType?): CompositeData?
}

class CompositeDataSupport(private val type: CompositeType?, items: Map<String?, *>?) : CompositeData {
    private val items: Map<String?, Any?> = LinkedHashMap(items.orEmpty())

    override fun getCompositeType(): CompositeType? = type
    override fun get(key: String?): Any? = items[key]
    override fun containsKey(key: String?): Boolean = items.containsKey(key)
    override fun values(): Collection<Any?> = items.values
}

class TabularDataSupport(private val type: TabularType?) : TabularData {
    private val rows = ArrayList<CompositeData?>()

    override fun getTabularType(): TabularType? = type
    override fun size(): Int = rows.size
    override fun isEmpty(): Boolean = rows.isEmpty()
    override fun put(value: CompositeData?) {
        rows += value
    }
    override fun values(): Collection<CompositeData?> = rows
}

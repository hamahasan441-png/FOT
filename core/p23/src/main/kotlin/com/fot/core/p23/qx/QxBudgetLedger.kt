package com.fot.core.p23.qx

import java.io.File
import java.io.RandomAccessFile
import java.math.BigDecimal

/**
 * Conservative lifetime reservation ledger. A reservation is charged before dispatch
 * and is never automatically refunded, including after process death or timeout.
 * Use a private, non-backed-up app directory. No credentials or prompts are stored.
 */
class QxBudgetLedger(private val file: File) {
    companion object { private val processLock = Any() }
    sealed interface Result {
        data class Reserved(val total: BigDecimal) : Result
        data class Blocked(val reason: String) : Result
    }

    fun reserve(id: String, amount: BigDecimal, cap: BigDecimal): Result = synchronized(processLock) {
        if (!Regex("[A-Za-z0-9_-]{1,80}").matches(id) || amount.signum() <= 0 ||
            cap.signum() <= 0 || amount.scale() !in 0..18 || cap.scale() !in 0..18 ||
            amount.precision() > 30 || cap.precision() > 30)
            return@synchronized Result.Blocked("Invalid reservation")
        try {
            file.parentFile?.mkdirs()
            RandomAccessFile(file, "rw").use { stream ->
                stream.channel.lock().use {
                    if (stream.length() > 1_048_576) return@synchronized Result.Blocked("Ledger full")
                    val bytes = ByteArray(stream.length().toInt())
                    stream.readFully(bytes)
                    val body = bytes.toString(Charsets.UTF_8)
                    if (body.isNotEmpty() && !body.endsWith("\n")) return@synchronized Result.Blocked("Incomplete ledger")
                    val ids = mutableSetOf<String>()
                    var total = BigDecimal.ZERO
                    for (line in body.lineSequence().filter { it.isNotEmpty() }) {
                        val parts = line.split('|')
                        require(parts.size == 2 && Regex("[A-Za-z0-9_-]{1,80}").matches(parts[0]) && ids.add(parts[0]))
                        val value = parts[1].toBigDecimal()
                        require(value.signum() > 0 && value.scale() in 0..18 && value.precision() <= 30)
                        total = total.add(value)
                    }
                    if (id in ids) return@synchronized Result.Blocked("Reservation already exists")
                    val next = total.add(amount)
                    if (next > cap) return@synchronized Result.Blocked("Budget exhausted")
                    stream.seek(stream.length())
                    stream.write((id + "|" + amount.toPlainString() + "\n").toByteArray(Charsets.UTF_8))
                    stream.fd.sync()
                    Result.Reserved(next)
                }
            }
        } catch (_: Exception) { Result.Blocked("Ledger unavailable or corrupt") }
    }
}

package com.fot.core.p23.marketdata.fetch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hours are counted from an arbitrary midnight in UTC. */
class BinancePerpetualTest {
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val midnight = 1_733_011_200_000L // 2024-12-01

    private fun paid(vararg atHour: Pair<Int, Double>, every: Int = 8) = atHour.map { (h, rate) -> FundingPayment(midnight + h * hour, rate, every) }
    /** Paid inside, paid at the close, newest rate, open interest and both ratios; an empty text for what is not known. */
    private fun BinancePerpetual.bar(openMs: Long, positions: List<OpenPositions> = emptyList()): List<String> = columns(openMs, positions).split(',').drop(1).also { assertEquals(6, it.size) }

    @Test fun aPaymentBelongsToWhoHeldThePositionThen() {
        val payments = paid(0 to 0.1, 8 to 0.2, 16 to 0.3, 24 to 0.4)
        val hours = BinancePerpetual(payments, hour)
        // The payment at midnight met who held a position in the bar before. That bar is not in the data.
        assertEquals(listOf("0.0", "0.0", "0.1", "", "", ""), hours.bar(midnight))
        for (h in 1..6) assertEquals(listOf("0.0", "0.0"), hours.bar(midnight + h * hour).take(2))
        assertEquals("paid at the close of the bar that ends at eight", listOf("0.0", "0.2", "0.2"), hours.bar(midnight + 7 * hour).take(3))
        assertEquals("and not in the bar that opens then", listOf("0.0", "0.0", "0.2"), hours.bar(midnight + 8 * hour).take(3))

        val day = BinancePerpetual(payments, 24 * hour).bar(midnight)
        assertEquals(0.5, day[0].toDouble(), 1e-15)
        assertEquals(listOf("0.4", "0.4"), day.subList(1, 3))

        val fourHours = BinancePerpetual(payments, 4 * hour).let { p -> (0 until 6).map { p.bar(midnight + it * 4 * hour).take(2) } }
        assertEquals(listOf("0.0" to "0.0", "0.0" to "0.2", "0.0" to "0.0", "0.0" to "0.3", "0.0" to "0.0", "0.0" to "0.4"), fourHours.map { it[0] to it[1] })
    }

    @Test fun theNewestRateCountsForEightHours() {
        val p = BinancePerpetual(paid(2 to 0.1, 4 to 0.2, every = 2) + paid(12 to 0.25), hour)
        assertEquals("nothing was paid before", "", p.bar(midnight)[2])
        assertEquals("0.4", p.bar(midnight + hour)[2])
        assertEquals("0.8", p.bar(midnight + 3 * hour)[2])
        assertEquals("0.25", p.bar(midnight + 11 * hour)[2])
    }

    /** Without the file of the next month nobody knows what is paid after the last known payment. That is not nothing. */
    @Test fun whatIsNotKnownIsNotCountedAsNothing() {
        val p = BinancePerpetual(paid(8 to 0.1, 16 to 0.2), hour)
        assertEquals(listOf("0.0", "0.2"), p.bar(midnight + 15 * hour).take(2))
        assertEquals("the next payment comes at midnight", listOf("0.0", "0.0"), p.bar(midnight + 22 * hour).take(2))
        assertEquals(listOf("", "", "0.2"), p.bar(midnight + 23 * hour).take(3))
        assertEquals(listOf("", ""), BinancePerpetual(emptyList(), hour).bar(midnight).take(2))
    }

    @Test fun aPaymentBetweenTwoBarsOfTheSourceIsCounted() {
        val p = BinancePerpetual(paid(8 to 0.1, 16 to 0.2, 24 to 0.3), hour)
        p.bar(midnight + 6 * hour)
        assertEquals("the payment at the close of a bar that is missing", listOf("0.0", "0.0", "0.1"), p.bar(midnight + 9 * hour).take(3))
        assertEquals(1, p.outside)
        p.bar(midnight + 15 * hour); p.bar(midnight + 23 * hour)
        assertEquals(1, p.outside)
    }

    @Test fun aBarReadsOnlyPositionsThatWerePublishedBeforeItsClose() {
        fun at(vararg minutes: Int) = minutes.map { OpenPositions(midnight + it * minute, 1_000.0 + it, 1.0 + it, null) }
        fun interest(vararg minutes: Int) = BinancePerpetual(emptyList(), hour).bar(midnight, at(*minutes)).drop(3)
        assertEquals("the row that ends with the bar may come later", listOf("1055.0", "56.0", ""), interest(50, 55, 60))
        assertEquals("1050.0", interest(45, 50, 60)[0])
        assertEquals("15 minutes more are allowed", "1040.0", interest(0, 40, 57)[0])
        assertEquals("an old value is not carried on", listOf("", "", ""), interest(0, 39))
        assertEquals(listOf("", "", ""), interest())
    }

    @Test fun theFilesAreReadByTheirHeader() {
        val funding = BinancePerpetual.payments(sequenceOf("calc_time,funding_interval_hours,last_funding_rate", "${midnight + 8 * hour + 47},8,-0.00012", "${midnight + 3},4,0.0001", "${midnight + 3},4,0.0001"))
        assertEquals(listOf(midnight to 0.0001, midnight + 8 * hour to -0.00012), funding.map { it.atMs to it.rate })
        assertEquals(listOf(4, 8), funding.map { it.hours })

        val header = "create_time,symbol,sum_open_interest,sum_open_interest_value,count_toptrader_long_short_ratio,sum_toptrader_long_short_ratio,count_long_short_ratio,sum_taker_long_short_vol_ratio"
        val rows = sequenceOf(header, "2024-12-01 00:10:00,\"BTCUSDT\",5.5,1,9,2.5,1.5,9", "2024-12-01 00:05:00,BTCUSDT,0,1,9,,1.25,9", "2024-12-01 00:10:00,BTCUSDT,5.5,1,9,2.5,1.5,9", "")
        val positions = BinancePerpetual.positions(rows, "BTCUSDT")
        assertEquals(listOf(5L, 10L), positions.map { (it.atMs - midnight) / minute })
        assertEquals("no value and zero are not known", listOf(null, 1.25, null), positions[0].run { listOf(openInterest, longShort, topLongShort) })
        assertEquals(listOf(5.5, 1.5, 2.5), positions[1].run { listOf(openInterest, longShort, topLongShort) })
    }

    @Test fun anotherFormOfAFileIsRefusedAndNotGuessed() {
        fun refused(message: String, read: () -> Unit) = assertThrows(ArchiveFormatException::class.java) { read() }.let { assertTrue(it.message, message in it.message) }
        val head = "calc_time,funding_interval_hours,last_funding_rate"
        refused("no column last_funding_rate") { BinancePerpetual.payments(sequenceOf("calc_time,funding_interval_hours,rate", "1,8,0.1")) }
        refused("no rows") { BinancePerpetual.payments(sequenceOf(head)) }
        refused("no rows") { BinancePerpetual.payments(emptySequence()) }
        for (row in listOf("x,8,0.1", "1,0,0.1", "1,8,NaN", "1,8,1.5", "1,8")) refused("Row 2 is not readable") { BinancePerpetual.payments(sequenceOf(head, "1,8,0.1", row)) }
        val columns = "create_time,symbol,sum_open_interest,count_long_short_ratio,sum_toptrader_long_short_ratio"
        refused("Row 1") { BinancePerpetual.positions(sequenceOf(columns, "2024-12-01 00:10:00,ETHUSDT,1,1,1"), "BTCUSDT") }
        refused("Row 1") { BinancePerpetual.positions(sequenceOf(columns, "yesterday,BTCUSDT,1,1,1"), "BTCUSDT") }
    }
}

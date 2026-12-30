package com.fot.app

import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import java.io.ByteArrayOutputStream
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The archive of the exchange: made candles for every market and month, with their checksum. [asked] gets every address. */
fun madeArchive(asked: MutableList<String>) = DownloadTransport { r ->
    asked += r.url
    val (symbol, bars, month) = Regex("spot/monthly/klines/([A-Z]+)/(4h|1h)/\\1-\\2-(\\d{4}-\\d{2})\\.zip").find(r.url)!!.destructured
    val name = "$symbol-$bars-$month"
    val from = YearMonth.parse(month)
    val start = from.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val end = from.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val step = if (bars == "4h") 14_400_000L else 3_600_000L
    val random = Random(name.hashCode().toLong())
    val text = StringBuilder()
    var p = 100.0
    for (t in start until end step step) {
        val q = p * (1 + 0.01 * random.nextGaussian())
        val volume = 10 + random.nextInt(9)
        text.append("$t,$p,${maxOf(p, q) * 1.002},${minOf(p, q) * 0.998},$q,$volume,${t + step - 1},${volume * (p + q) / 2},13,${volume * 0.5},${volume * p * 0.5},0\n")
        p = q
    }
    val zip = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { it.putNextEntry(ZipEntry("$name.csv").apply { time = 0 }); it.write(text.toString().toByteArray()); it.closeEntry() } }.toByteArray()
    val body = if (r.url.endsWith(".CHECKSUM")) "${Hashing.sha256(zip)}  $name.zip\n".toByteArray() else zip
    FetchResponse(200, null, null, null, body.inputStream(), body.size.toLong())
}

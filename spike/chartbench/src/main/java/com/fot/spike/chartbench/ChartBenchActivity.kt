package com.fot.spike.chartbench

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.fot.core.charts.SyntheticCandles
import com.fot.core.model.Candle
import com.github.mikephil.charting.charts.CandleStickChart
import com.github.mikephil.charting.components.AxisBase
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.components.YAxis
import com.github.mikephil.charting.data.CandleData
import com.github.mikephil.charting.data.CandleDataSet
import com.github.mikephil.charting.data.CandleEntry
import com.github.mikephil.charting.formatter.ValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.candlestickModel
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberCandlestickCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.resume

/**
 * Phase 2 chart renderer spike. Compares Vico 3.2.3, MPAndroidChart 3.1.0 and TradingView
 * Lightweight Charts 5.4.0 (WebView) on the same synthetic candle dataset (30,000 and 100,000
 * bars from SyntheticCandles.generate, timeframe 5m, seed 42) on the same device/emulator.
 *
 * Automated run: adb shell am start -n com.fot.spike.chartbench/.ChartBenchActivity --ez autorun true
 * Single render:  adb shell am start -n com.fot.spike.chartbench/.ChartBenchActivity --es candidate mpandroidchart --ei bars 30000 --ez render_only true
 * Results: logcat tag FOT_CHARTBENCH, and files/bench_results.jsonl via run-as (debug build).
 */
class ChartBenchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val autorun = intent.getBooleanExtra("autorun", false)
        val initialCandidate = intent.getStringExtra("candidate")
        val initialBars = intent.getIntExtra("bars", 0).takeIf { it > 0 }
        val renderOnly = intent.getBooleanExtra("render_only", false)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF070B12),
                    surface = Color(0xFF0E1622),
                    primary = Color(0xFF52E0C2),
                    onPrimary = Color(0xFF03110D),
                    onSurface = Color(0xFFEAF2FB),
                    onBackground = Color(0xFFEAF2FB),
                ),
            ) {
                ChartBenchScreen(autorun, initialCandidate, initialBars, renderOnly)
            }
        }
    }
}

enum class Candidate(val label: String, val key: String) {
    VICO("Vico 3.2.3", "vico"),
    MP("MPAndroidChart 3.1.0", "mpandroidchart"),
    LWC("Lightweight Charts 5.4.0", "lightweight-charts"),
}

data class BenchResult(
    val candidate: String,
    val bars: Int,
    val dataGenMs: Double,
    val dataPrepMs: Double,
    val renderMs: Double,
    val toFirstFrameMs: Double,
    val panZoomMs: Double?,
    val mainThreadCpuMs: Double?,
    val javaHeapAfterMb: Double,
    val processPssAfterMb: Double,
    val notes: String,
) {
    fun toJson(): String = JSONObject().apply {
        put("candidate", candidate)
        put("bars", bars)
        put("dataGenMs", dataGenMs)
        put("dataPrepMs", dataPrepMs)
        put("renderMs", renderMs)
        put("toFirstFrameMs", toFirstFrameMs)
        put("panZoomMs", panZoomMs ?: JSONObject.NULL)
        put("mainThreadCpuMs", mainThreadCpuMs ?: JSONObject.NULL)
        put("javaHeapAfterMB", javaHeapAfterMb)
        put("processPssAfterMB", processPssAfterMb)
        put("notes", notes)
    }.toString()

    fun summaryLine(): String = buildString {
        append(candidate.padEnd(20)).append(bars).append(" bars  ")
        append("prep=").append(dataPrepMs).append("ms  render=").append(renderMs).append("ms  frame=").append(toFirstFrameMs).append("ms  ")
        append("pan=").append(panZoomMs?.let { "$it ms" } ?: "n/a").append("  heap=").append(javaHeapAfterMb).append("MB  pss=").append(processPssAfterMb).append("MB")
    }
}

class MpChartHolder {
    var chart: CandleStickChart? = null
}

class LwcHolder {
    @Volatile var ready: Boolean = false
    @Volatile var webView: WebView? = null
    @Volatile var pendingResult: CompletableDeferred<String>? = null
}

object BenchFiles {
    fun append(context: Context, result: BenchResult) {
        runCatching {
            val file = File(context.filesDir, "bench_results.jsonl")
            file.appendText(result.toJson() + "\n")
        }
    }

    fun reset(context: Context) {
        runCatching { File(context.filesDir, "bench_results.jsonl").writeText("") }
    }
}

private fun elapsedMs(startNanos: Long): Double = (System.nanoTime() - startNanos) / 1_000_000.0
private fun round2(value: Double): Double = Math.round(value * 100.0) / 100.0

private fun heapMb(): Double {
    val runtime = Runtime.getRuntime()
    return round2((runtime.totalMemory() - runtime.freeMemory()) / 1048576.0)
}

private fun pssMb(): Double {
    return runCatching {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        round2(info.totalPss / 1024.0)
    }.getOrDefault(-1.0)
}

private suspend fun awaitFrame(): Long = suspendCancellableCoroutine { continuation ->
    val start = System.nanoTime()
    Choreographer.getInstance().postFrameCallback { continuation.resume(System.nanoTime() - start) }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createLwcWebView(context: Context, holder: LwcHolder): WebView {
    val web = WebView(context)
    web.setBackgroundColor(AndroidColor.rgb(7, 11, 18))
    web.settings.javaScriptEnabled = true
    web.settings.allowFileAccess = true
    web.settings.domStorageEnabled = false
    web.settings.builtInZoomControls = false
    web.addJavascriptInterface(
        object {
            @JavascriptInterface
            fun onReady() {
                holder.ready = true
                Log.i(TAG, "LWC bridge ready")
            }

            @JavascriptInterface
            fun onResult(json: String) {
                holder.pendingResult?.complete(json)
            }

            @JavascriptInterface
            fun onLog(message: String) {
                Log.i(TAG, "LWC JS: $message")
            }
        },
        "FotChartBridge",
    )
    web.webViewClient = object : WebViewClient() {
        override fun onPageFinished(view: WebView?, url: String?) {
            Log.i(TAG, "LWC page finished: $url")
        }

        override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) {
            holder.ready = false
            Log.w(TAG, "LWC error $errorCode $description $failingUrl")
        }
    }
    holder.webView = web
    holder.ready = false
    web.loadUrl("file:///android_asset/lightweight-charts/index.html")
    return web
}

private fun configureMpChart(chart: CandleStickChart) {
    chart.description.isEnabled = false
    chart.legend.isEnabled = false
    chart.setDrawGridBackground(false)
    chart.setBackgroundColor(AndroidColor.rgb(7, 11, 18))
    chart.setScaleEnabled(true)
    chart.setDragEnabled(true)
    chart.setPinchZoom(true)
    chart.setNoDataText("Synthetic demo data only")
    chart.axisRight.textColor = AndroidColor.rgb(159, 176, 195)
    chart.axisRight.setDrawGridLines(true)
    chart.axisRight.gridColor = AndroidColor.rgb(23, 37, 54)
    chart.axisLeft.isEnabled = false
    chart.xAxis.position = XAxis.XAxisPosition.BOTTOM
    chart.xAxis.textColor = AndroidColor.rgb(159, 176, 195)
    chart.xAxis.setDrawGridLines(false)
    chart.xAxis.valueFormatter = object : ValueFormatter() {
        override fun getAxisLabel(value: Float, axis: AxisBase?): String = ""
    }
}

class ChartBenchSession(
    private val context: Context,
    private val producer: CartesianChartModelProducer,
    private val mpHolder: MpChartHolder,
    private val lwcHolder: LwcHolder,
) {
    suspend fun runVico(candles: List<Candle>, genMs: Double): BenchResult {
        val prepStart = System.nanoTime()
        val opening = ArrayList<Double>(candles.size)
        val closing = ArrayList<Double>(candles.size)
        val low = ArrayList<Double>(candles.size)
        val high = ArrayList<Double>(candles.size)
        for (c in candles) {
            opening.add(c.open)
            closing.add(c.close)
            low.add(c.low)
            high.add(c.high)
        }
        val prepMs = elapsedMs(prepStart)
        val cpuBefore = Debug.threadCpuTimeNanos()
        val txStart = System.nanoTime()
        producer.runTransaction {
            candlestickModel(opening = opening, closing = closing, low = low, high = high)
        }
        val txMs = elapsedMs(txStart)
        val frameNs = awaitFrame()
        val cpuMs = (Debug.threadCpuTimeNanos() - cpuBefore) / 1_000_000.0
        return BenchResult(
            candidate = "vico",
            bars = candles.size,
            dataGenMs = round2(genMs),
            dataPrepMs = round2(prepMs),
            renderMs = round2(txMs),
            toFirstFrameMs = round2(txMs + frameNs / 1_000_000.0),
            panZoomMs = null,
            mainThreadCpuMs = round2(cpuMs),
            javaHeapAfterMb = heapMb(),
            processPssAfterMb = pssMb(),
            notes = "runTransaction wall time + next-frame callback; pan/zoom not scripted in harness (NOT TESTED); CPU = calling thread CPU during transaction and frame wait",
        )
    }

    suspend fun runMp(candles: List<Candle>, genMs: Double): BenchResult {
        val chart = mpHolder.chart ?: error("MPAndroidChart view is not attached yet")
        val prepStart = System.nanoTime()
        val entries = ArrayList<CandleEntry>(candles.size)
        for (i in candles.indices) {
            val c = candles[i]
            entries.add(CandleEntry(i.toFloat(), c.high.toFloat(), c.low.toFloat(), c.open.toFloat(), c.close.toFloat()))
        }
        val dataSet = CandleDataSet(entries, "SYNTHETIC").apply {
            increasingColor = AndroidColor.rgb(43, 214, 164)
            decreasingColor = AndroidColor.rgb(255, 107, 122)
            neutralColor = AndroidColor.rgb(159, 176, 195)
            increasingPaintStyle = Paint.Style.FILL
            decreasingPaintStyle = Paint.Style.STROKE
            setDrawValues(false)
            setDrawIcons(false)
            axisDependency = YAxis.AxisDependency.RIGHT
        }
        val data = CandleData(dataSet)
        val prepMs = elapsedMs(prepStart)
        val cpuBefore = Debug.threadCpuTimeNanos()
        val setStart = System.nanoTime()
        chart.setData(data)
        chart.notifyDataSetChanged()
        chart.invalidate()
        val setMs = elapsedMs(setStart)
        awaitFrame()
        awaitFrame()
        val frameMs = elapsedMs(setStart)
        val cpuMs = (Debug.threadCpuTimeNanos() - cpuBefore) / 1_000_000.0

        // Scripted pan: limit visible range, then move the viewport five times, timing each frame.
        chart.setVisibleXRangeMaximum(160f)
        chart.moveViewToX(chart.lowestVisibleX)
        chart.notifyDataSetChanged()
        chart.invalidate()
        awaitFrame()
        val panStart = System.nanoTime()
        val steps = 5
        for (step in 1..steps) {
            chart.moveViewToX(chart.lowestVisibleX + 400f)
            chart.invalidate()
            awaitFrame()
        }
        val panAvgMs = elapsedMs(panStart) / steps
        return BenchResult(
            candidate = "mpandroidchart",
            bars = candles.size,
            dataGenMs = round2(genMs),
            dataPrepMs = round2(prepMs),
            renderMs = round2(setMs),
            toFirstFrameMs = round2(frameMs),
            panZoomMs = round2(panAvgMs),
            mainThreadCpuMs = round2(cpuMs),
            javaHeapAfterMb = heapMb(),
            processPssAfterMb = pssMb(),
            notes = "setData+notifyDataSetChanged+invalidate; toFirstFrame = two Choreographer frame callbacks; pan = avg of 5 moveViewToX+invalidate+frame; CPU = main-thread CPU",
        )
    }

    suspend fun runLwc(candles: List<Candle>, genMs: Double): BenchResult {
        val web = lwcHolder.webView ?: error("WebView is not attached yet")
        var waited = 0
        while (!lwcHolder.ready && waited < 15_000) {
            delay(100)
            waited += 100
        }
        if (!lwcHolder.ready) error("Lightweight Charts page did not become ready")
        val prepStart = System.nanoTime()
        val json = buildString(candles.size * 26 + 2) {
            append('[')
            for (i in candles.indices) {
                val c = candles[i]
                if (i > 0) append(',')
                append('[').append(c.openTimeEpochMs / 1000).append(',')
                    .append(c.open).append(',').append(c.high).append(',')
                    .append(c.low).append(',').append(c.close).append(']')
            }
            append(']')
        }
        val prepMs = elapsedMs(prepStart)
        val deferred = CompletableDeferred<String>()
        lwcHolder.pendingResult = deferred
        val callStart = System.nanoTime()
        val js = "window.fotRun(" + JSONObject.quote(json) + ")"
        web.post { web.evaluateJavascript(js, null) }
        val resultJson = withTimeout(120_000) { deferred.await() }
        val wallMs = elapsedMs(callStart)
        lwcHolder.pendingResult = null
        val obj = JSONObject(resultJson)
        if (obj.has("error")) error("JS error: ${obj.optString("error")}")
        val setDataMs = obj.optDouble("setDataMs", 0.0)
        val pan = if (obj.isNull("logicalRangePanZoomMs")) null else obj.optDouble("logicalRangePanZoomMs")
        val jsHeap = if (obj.isNull("jsHeapMB")) "n/a" else obj.optDouble("jsHeapMB").toString()
        return BenchResult(
            candidate = "lightweight-charts",
            bars = candles.size,
            dataGenMs = round2(genMs),
            dataPrepMs = round2(prepMs),
            renderMs = round2(setDataMs),
            toFirstFrameMs = round2(wallMs),
            panZoomMs = pan?.let { round2(it) },
            mainThreadCpuMs = null,
            javaHeapAfterMb = heapMb(),
            processPssAfterMb = pssMb(),
            notes = "Kotlin JSON prep=${round2(prepMs)}ms; bridge wall (incl. parse+setData+paint)=${round2(wallMs)}ms; JS parseAndMap=${obj.optDouble("parseAndMapMs")}ms setData=${setDataMs}ms renderToFrame=${obj.optDouble("renderToFrameMs")}ms logicalRangePanZoom=${pan}ms jsHeap=${jsHeap}MB",
        )
    }
}

@Composable
fun ChartBenchScreen(
    autorun: Boolean,
    initialCandidate: String?,
    initialBars: Int?,
    renderOnly: Boolean,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val producer = remember { CartesianChartModelProducer() }
    val mpHolder = remember { MpChartHolder() }
    val lwcHolder = remember { LwcHolder() }
    val session = remember { ChartBenchSession(context, producer, mpHolder, lwcHolder) }
    var candidate by remember { mutableStateOf(Candidate.entries.firstOrNull { it.key == initialCandidate } ?: Candidate.VICO) }
    var barCount by remember { mutableStateOf(initialBars ?: 30_000) }
    var status by remember { mutableStateOf(if (autorun) "Starting benchmark…" else "Ready") }
    var running by remember { mutableStateOf(autorun) }
    val results = remember { mutableStateListOf<BenchResult>() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // Non-autorun mode: render whichever candidate/size is selected so charts can be screenshotted.
    LaunchedEffect(candidate, barCount) {
        if (autorun || running) return@LaunchedEffect
        status = "Rendering ${candidate.key} · ${barCount / 1000}k"
        val started = System.nanoTime()
        val candles = SyntheticCandles.generate(count = barCount, timeframeMinutes = 5)
        val genMs = elapsedMs(started)
        repeat(2) { withFrameNanos { } }
        delay(350)
        val outcome = runCatching {
            when (candidate) {
                Candidate.VICO -> session.runVico(candles, genMs)
                Candidate.MP -> session.runMp(candles, genMs)
                Candidate.LWC -> session.runLwc(candles, genMs)
            }
        }
        status = outcome.fold(
            onSuccess = { "Showing ${candidate.key} · ${barCount / 1000}k bars (single render, not logged)" },
            onFailure = { "Render error: ${it.javaClass.simpleName}: ${it.message}" },
        )
    }

    LaunchedEffect(autorun) {
        if (!autorun) return@LaunchedEffect
        BenchFiles.reset(context)
        running = true
        for (count in listOf(30_000, 100_000)) {
            val genStart = System.nanoTime()
            status = "Generating $count synthetic bars…"
            val candles = SyntheticCandles.generate(count = count, timeframeMinutes = 5)
            val genMs = elapsedMs(genStart)
            for (cand in Candidate.entries) {
                candidate = cand
                barCount = count
                status = "Benchmarking ${cand.key} · ${count / 1000}k bars…"
                repeat(3) { withFrameNanos { } }
                delay(500)
                val result = try {
                    when (cand) {
                        Candidate.VICO -> session.runVico(candles, genMs)
                        Candidate.MP -> session.runMp(candles, genMs)
                        Candidate.LWC -> session.runLwc(candles, genMs)
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "Benchmark failed for ${cand.key} $count", t)
                    BenchResult(
                        candidate = cand.key,
                        bars = count,
                        dataGenMs = round2(genMs),
                        dataPrepMs = -1.0,
                        renderMs = -1.0,
                        toFirstFrameMs = -1.0,
                        panZoomMs = null,
                        mainThreadCpuMs = null,
                        javaHeapAfterMb = heapMb(),
                        processPssAfterMb = pssMb(),
                        notes = "ERROR: ${t.javaClass.simpleName}: ${t.message}",
                    )
                }
                results.add(result)
                BenchFiles.append(context, result)
                Log.i(TAG, "FOT_CHARTBENCH ${result.toJson()}")
                status = "Done ${cand.key} · ${count / 1000}k"
                delay(500)
            }
        }
        status = "BENCH_DONE"
        running = false
        Log.i(TAG, "FOT_CHARTBENCH_DONE")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070B12))
            .statusBarsPadding(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text("FOT chart renderer spike · synthetic data only", color = Color(0xFF52E0C2), fontSize = 15.sp)
            Text(
                text = "${candidate.label} · ${barCount} bars · $status",
                color = Color(0xFF9FB0C3),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                Candidate.entries.forEach { c ->
                    if (candidate == c) {
                        Button(
                            onClick = { candidate = c },
                            enabled = !running,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(c.key, fontSize = 10.sp, maxLines = 1) }
                    } else {
                        OutlinedButton(
                            onClick = { candidate = c },
                            enabled = !running,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(c.key, fontSize = 10.sp, maxLines = 1) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                listOf(30_000, 100_000).forEach { count ->
                    OutlinedButton(
                        onClick = { barCount = count },
                        enabled = !running,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("${count / 1000}k bars", fontSize = 10.sp) }
                }
                Button(
                    onClick = {
                        scope.launch {
                            running = true
                            for (count in listOf(30_000, 100_000)) {
                                val genStart = System.nanoTime()
                                val candles = SyntheticCandles.generate(count = count, timeframeMinutes = 5)
                                val genMs = elapsedMs(genStart)
                                for (cand in Candidate.entries) {
                                    candidate = cand
                                    barCount = count
                                    status = "Benchmarking ${cand.key} · ${count / 1000}k bars…"
                                    repeat(3) { withFrameNanos { } }
                                    delay(500)
                                    val outcome = runCatching {
                                        when (cand) {
                                            Candidate.VICO -> session.runVico(candles, genMs)
                                            Candidate.MP -> session.runMp(candles, genMs)
                                            Candidate.LWC -> session.runLwc(candles, genMs)
                                        }
                                    }
                                    outcome.getOrNull()?.let { res ->
                                        results.add(res)
                                        BenchFiles.append(context, res)
                                        Log.i(TAG, "FOT_CHARTBENCH ${res.toJson()}")
                                    }
                                    outcome.exceptionOrNull()?.let { err -> status = "Error ${cand.key}: ${err.message}" }
                                    delay(300)
                                }
                            }
                            status = "BENCH_DONE"
                            running = false
                        }
                    },
                    enabled = !running,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.weight(1.4f),
                ) { Text("Run all", fontSize = 11.sp) }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().weight(0.58f).background(Color(0xFF0E1622))) {
            when (candidate) {
                Candidate.VICO -> CartesianChartHost(
                    chart = rememberCartesianChart(rememberCandlestickCartesianLayer()),
                    modelProducer = producer,
                    modifier = Modifier.fillMaxSize(),
                )
                Candidate.MP -> AndroidView(
                    factory = { ctx ->
                        CandleStickChart(ctx).also { chart ->
                            configureMpChart(chart)
                            mpHolder.chart = chart
                        }
                    },
                    update = { chart -> mpHolder.chart = chart },
                    modifier = Modifier.fillMaxSize(),
                )
                Candidate.LWC -> AndroidView(
                    factory = { ctx -> createLwcWebView(ctx, lwcHolder) },
                    update = { web -> lwcHolder.webView = web },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.42f)
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
        ) {
            Text(
                text = "Results (JSONL: files/bench_results.jsonl, logcat tag $TAG)",
                color = Color(0xFF52E0C2),
                fontSize = 10.sp,
            )
            if (results.isEmpty()) {
                Text("No benchmark recorded yet. Tap Run all or launch with --ez autorun true.", color = Color(0xFF9FB0C3), fontSize = 10.sp)
            }
            results.forEach { result ->
                Text(result.summaryLine(), color = Color(0xFF9FB0C3), fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            }
        }
        // Keep mainHandler referenced for potential future staged scheduling without warnings.
        if (renderOnly && initialCandidate == null) mainHandler.post { }
    }
}

private const val TAG = "FOT_CHARTBENCH"

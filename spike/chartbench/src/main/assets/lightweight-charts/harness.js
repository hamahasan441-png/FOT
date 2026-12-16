/*
 * FOT chart spike harness for TradingView Lightweight Charts 5.4.0 (offline asset WebView).
 * Receives the same synthetic OHLC bars as the Vico and MPAndroidChart candidates and returns
 * JS-side timings (parse/map, setData, render-to-next-frame, logical-range pan/zoom) through the
 * FotChartBridge JavascriptInterface. No network access is used or permitted.
 */
(function () {
  var chart = null;
  var series = null;

  function ensureChart() {
    if (chart) return;
    var el = document.getElementById('chart');
    chart = LightweightCharts.createChart(el, {
      autoSize: true,
      layout: {
        background: { color: '#070B12' },
        textColor: '#9FB0C3',
        fontSize: 11
      },
      grid: {
        vertLines: { color: '#172536' },
        horzLines: { color: '#172536' }
      },
      rightPriceScale: { borderColor: '#223247' },
      timeScale: { borderColor: '#223247', timeVisible: true, secondsVisible: false },
      crosshair: { mode: LightweightCharts.CrosshairMode.Normal }
    });
    series = chart.addSeries(LightweightCharts.CandlestickSeries, {
      upColor: '#2BD6A4',
      downColor: '#FF6B7A',
      borderUpColor: '#2BD6A4',
      borderDownColor: '#FF6B7A',
      wickUpColor: '#2BD6A4',
      wickDownColor: '#FF6B7A'
    });
  }

  function doubleRaf() {
    return new Promise(function (resolve) {
      requestAnimationFrame(function () {
        requestAnimationFrame(function () { resolve(performance.now()); });
      });
    });
  }

  ensureChart();

  window.fotRun = async function (barsJson) {
    try {
      var t0 = performance.now();
      var bars = JSON.parse(barsJson);
      var data = new Array(bars.length);
      for (var i = 0; i < bars.length; i++) {
        var b = bars[i];
        data[i] = { time: b[0], open: b[1], high: b[2], low: b[3], close: b[4] };
      }
      var tParse = performance.now();
      series.setData(data);
      var tSet = performance.now();
      await doubleRaf();
      var tFrame = performance.now();
      var tPanStart = performance.now();
      var len = data.length;
      var from = Math.max(0, len - 240);
      chart.timeScale().setVisibleLogicalRange({ from: from, to: len - 1 });
      await new Promise(function (resolve) {
        requestAnimationFrame(function () { resolve(); });
      });
      var tPan = performance.now();
      var heap = null;
      if (performance.memory && performance.memory.usedJSHeapSize) {
        heap = +(performance.memory.usedJSHeapSize / 1048576).toFixed(2);
      }
      FotChartBridge.onResult(JSON.stringify({
        candidate: 'lightweight-charts',
        bars: data.length,
        parseAndMapMs: +(tParse - t0).toFixed(2),
        setDataMs: +(tSet - tParse).toFixed(2),
        renderToFrameMs: +(tFrame - tSet).toFixed(2),
        totalToFirstFrameMs: +(tFrame - t0).toFixed(2),
        logicalRangePanZoomMs: +(tPan - tPanStart).toFixed(2),
        jsHeapMB: heap
      }));
    } catch (e) {
      FotChartBridge.onResult(JSON.stringify({ candidate: 'lightweight-charts', error: String(e) }));
    }
  };

  if (window.FotChartBridge && FotChartBridge.onReady) {
    FotChartBridge.onReady();
  }
})();

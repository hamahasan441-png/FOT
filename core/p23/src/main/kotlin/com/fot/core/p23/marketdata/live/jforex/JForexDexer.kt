package com.fot.core.p23.marketdata.live.jforex

import com.android.tools.r8.CompilationMode
import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.Diagnostic
import com.android.tools.r8.DiagnosticsHandler
import com.android.tools.r8.OutputMode
import com.android.tools.r8.Version
import java.io.File
import java.util.concurrent.Executors

/**
 * Android runs no Java class files, so the SDK is turned into Android code once, on the phone, with D8 of Google. Every
 * file of the SDK becomes a file of its own, so that a small heap is enough. Before that, [SdkRewriter] points the SDK
 * at stand-ins for the desktop parts of Java that Android lacks.
 */
object JForexDexer {
    /** Android 8: the oldest version whose Java has everything the SDK and D8 need. */
    const val MIN_API = 26

    /** Turns each of [jars] into `<name>.dex.jar` in [out] unless that is there for the same files, rewriting and D8. */
    fun dex(jars: List<File>, out: File, progress: (done: Int, of: Int) -> Unit = { _, _ -> }): List<File> {
        out.mkdirs()
        val stamp = File(out, "stamp")
        // A phone that turned the SDK into Android code before the rewriting does it again.
        val wanted = Version.getVersionString() + " rewrite " + SdkRewriter.VERSION + "\n" + jars.joinToString("\n") { "${it.name} ${it.length()}" }
        val dexed = jars.map { File(out, it.name.removeSuffix(".jar") + ".dex.jar") }
        if (stamp.isFile && stamp.readText() == wanted && dexed.all { it.isFile }) return dexed
        stamp.delete()
        val pool = Executors.newFixedThreadPool(2)
        try {
            jars.zip(dexed).forEachIndexed { index, (jar, dex) ->
                progress(index, jars.size)
                dex.delete()
                val part = File(out, dex.name + ".part.jar").apply { delete() }
                val rewritten = File(out, jar.name.removeSuffix(".jar") + ".rewritten.jar").apply { delete() }
                SdkRewriter.rewriteJar(jar, rewritten)
                D8.run(
                    D8Command.builder(Quiet).addProgramFiles(rewritten.toPath()).setMinApiLevel(MIN_API).setMode(CompilationMode.RELEASE)
                        .setOutput(part.toPath(), OutputMode.DexIndexed).build(),
                    pool,
                )
                rewritten.delete()
                check(part.renameTo(dex)) { "${dex.name} could not be stored." }
                // Android 14 loads no code from a file that the app could still change.
                dex.setReadOnly()
            }
        } finally {
            pool.shutdownNow()
        }
        progress(jars.size, jars.size)
        stamp.writeText(wanted)
        return dexed
    }

    /** The SDK refers to desktop parts that Android lacks. D8 warns about each; that is expected. */
    private object Quiet : DiagnosticsHandler {
        override fun warning(warning: Diagnostic) {}
        override fun info(info: Diagnostic) {}
    }
}

package com.athena.bayerlab

import java.io.File

/**
 * Runs read-only commands through the root shell (BakaSU / KernelSU).
 * If root is not granted, calls fail cleanly and the app still works.
 */
object Shell {

    data class Result(val code: Int, val text: String) {
        val ok: Boolean get() = code == 0
    }

    private val variants = listOf(
        arrayOf("/system/bin/su", "-c"),
        arrayOf("/data/adb/ksu/bin/su", "-c"),
        arrayOf("su", "-c")
    )

    fun root(cmd: String): Result {
        var last = Result(-1, "su not found")
        for (prefix in variants) {
            try {
                val p = ProcessBuilder(*(prefix + cmd))
                    .redirectErrorStream(true)
                    .start()
                val text = p.inputStream.bufferedReader().readText()
                val code = p.waitFor()
                last = Result(code, text)
                if (code == 0) return last
            } catch (e: Exception) {
                last = Result(-1, e.message ?: "error")
            }
        }
        return last
    }

    fun hasRoot(): Boolean = root("id").text.contains("uid=0")

    fun installTool(src: File): Result {
        root("cp '${src.absolutePath}' $TOOL && chmod 755 $TOOL")
        return root("ls -l $TOOL")
    }

    fun listNodes(): Result = root("$TOOL list 2>&1")

    const val TOOL = "/data/local/tmp/bayer_cap"
}

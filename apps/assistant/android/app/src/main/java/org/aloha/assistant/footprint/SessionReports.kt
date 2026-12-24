package org.aloha.assistant.footprint

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.Writer

/** Local session checkpoints contain no coordinates, and never enter CI or logs. */
internal object SessionReports {
    private fun directory(context: Context) = File(context.filesDir, "footprint-reports")
    fun write(context: Context, id: String, json: String) {
        val directory = directory(context)
        check(directory.isDirectory || directory.mkdirs())
        val file = AtomicFile(File(directory, "$id.json"))
        val output = file.startWrite()
        try {
            output.write(json.toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }
    fun latest(context: Context): String? = files(context).maxByOrNull { it.lastModified() }
        ?.let { AtomicFile(it).readFully().toString(Charsets.UTF_8) }
    fun export(context: Context, writer: Writer) {
        files(context).forEach {
            writer.append(AtomicFile(it).readFully().toString(Charsets.UTF_8)).append('\n')
        }
    }
    fun readAll(context:Context):List<String> = files(context).mapNotNull {
        runCatching { AtomicFile(it).readFully().toString(Charsets.UTF_8) }.getOrNull()
    }
    private fun files(context: Context) = directory(context).listFiles()
        ?.filter { it.isFile && it.name.endsWith(".json") }.orEmpty()
}

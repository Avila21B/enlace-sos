package com.enlacesos.app

import android.content.Context
import java.io.File

/** Historial guardado en el teléfono (una línea JSON por mensaje). */
object Store {
    private const val MAX = 800

    private fun file(ctx: Context) = File(ctx.filesDir, "historial.jsonl")

    @Synchronized
    fun load(ctx: Context): List<Msg> = try {
        val f = file(ctx)
        if (!f.exists()) emptyList() else f.readLines().mapNotNull { Msg.fromJson(it) }.takeLast(MAX)
    } catch (e: Exception) {
        emptyList()
    }

    @Synchronized
    fun append(ctx: Context, m: Msg) {
        try {
            val f = file(ctx)
            f.appendText(m.toJson() + "\n")
            // Recortar de vez en cuando para que no crezca sin límite
            if (f.length() > 600_000) {
                val keep = f.readLines().takeLast(MAX)
                f.writeText(keep.joinToString("\n", postfix = "\n"))
            }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}

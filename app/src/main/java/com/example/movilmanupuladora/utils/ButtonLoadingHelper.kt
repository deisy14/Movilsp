package com.example.movilmanupuladora.utils

import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Anima los puntos suspensivos de cualquier botón de carga:
 * "Guardando." -> "Guardando.." -> "Guardando..."
 */
object ButtonLoadingHelper {
    fun iniciarAnimacionPuntos(
        scope: CoroutineScope,
        target: TextView,
        textoBaseConPuntos: String,
        intervaloMs: Long = 350L
    ): Job {
        val base = textoBaseConPuntos.trimEnd('.')
        val spinners = listOf("◐", "◓", "◑", "◒")
        val puntos = listOf(".", "..", "...")
        target.animate().alpha(0.75f).scaleX(0.985f).scaleY(0.985f).setDuration(120L).start()
        target.text = "${spinners[0]} $base${puntos[0]}"
        val job = scope.launch {
            var idx = 0
            while (isActive) {
                val sp = spinners[idx % spinners.size]
                val pt = puntos[idx % puntos.size]
                target.text = "$sp $base$pt"
                idx++
                delay(intervaloMs)
            }
        }
        job.invokeOnCompletion {
            target.post {
                target.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(120L).start()
            }
        }
        return job
    }
}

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
        intervaloMs: Long = 380L
    ): Job {
        val base = textoBaseConPuntos.trimEnd('.')
        val estados = listOf("$base.", "$base..", "$base...")
        target.text = estados[2]
        return scope.launch {
            var idx = 0
            while (isActive) {
                target.text = estados[idx % estados.size]
                idx++
                delay(intervaloMs)
            }
        }
    }
}

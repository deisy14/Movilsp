package com.example.movilmanupuladora.ui.manipuladora_Jefe

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HistorialPreparacionItem(
    val componente: String,
    val plato: String,
    val servicio: String,
    val fecha: String,
    val hora: String
)

object PreparacionEstadoManager {

    private const val PREFS_NAME = "preparacion_estados_prefs"
    private const val PREFS_HISTORIAL = "historial_preparaciones_manipuladora"

    const val ESTADO_POR_HACER = "Por hacer"
    const val ESTADO_EN_PROCESO = "En proceso"
    const val ESTADO_FINALIZADA = "Finalizada"

    private fun normalizar(texto: String?): String {
        if (texto.isNullOrBlank()) return ""
        val sinTildes = Normalizer.normalize(texto, Normalizer.Form.NFD)
            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
        return sinTildes.lowercase().trim()
            .replace("@", "_")
            .replace(".", "_")
            .replace(" ", "_")
    }

    /**
     * Guarda el estado actual de la preparación tanto por componente como por persona y correo.
     * Funciona en tiempo real a través de SharedPreferences compartidas en la app.
     */
    fun guardarEstado(
        context: Context,
        persona: String,
        componente: String? = null,
        estado: String,
        correo: String? = null
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()

        // 1. Guardar por persona (nombre completo)
        val keyPersona = "est_per_" + normalizar(persona)
        editor.putString(keyPersona, estado)

        // 2. Guardar por primer nombre (ej: "Andrea", "Isa")
        val primerNombre = persona.trim().split(" ").firstOrNull() ?: ""
        if (primerNombre.isNotBlank()) {
            editor.putString("est_per_" + normalizar(primerNombre), estado)
        }

        // 3. Guardar por correo si existe
        if (!correo.isNullOrBlank()) {
            editor.putString("est_per_" + normalizar(correo), estado)
        }

        // 4. Guardar por componente
        if (!componente.isNullOrBlank()) {
            val keyComp = "est_comp_" + normalizar(componente)
            editor.putString(keyComp, estado)
        }

        // Guardar también en SIRAE_JEFA / ManipuladoraJefe para sincronización instantánea
        val jefaPrefs = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
        jefaPrefs.edit()
            .putString("estado_comp_" + normalizar(persona), estado)
            .apply()

        editor.apply()
    }

    /**
     * Obtiene el estado actual de la preparación de una persona o de su componente.
     * Si no tiene estado previo, devuelve "Por hacer".
     */
    fun obtenerEstado(
        context: Context,
        persona: String,
        componente: String? = null,
        correo: String? = null
    ): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // 1. Buscar primero por componente específico para no mezclar múltiples asignaciones
        if (!componente.isNullOrBlank()) {
            val estComp = prefs.getString("est_comp_" + normalizar(componente), null)
            if (!estComp.isNullOrBlank()) return estComp
        }

        // 2. Buscar por correo
        if (!correo.isNullOrBlank()) {
            val estCorreo = prefs.getString("est_per_" + normalizar(correo), null)
            if (!estCorreo.isNullOrBlank()) return estCorreo
        }

        // 2. Buscar por persona (nombre completo)
        val keyPersona = "est_per_" + normalizar(persona)
        val estadoPersona = prefs.getString(keyPersona, null)
        if (!estadoPersona.isNullOrBlank()) {
            return estadoPersona
        }

        // 3. Buscar por primer nombre
        val primerNombre = persona.trim().split(" ").firstOrNull() ?: ""
        if (primerNombre.isNotBlank()) {
            val estPrimerNombre = prefs.getString("est_per_" + normalizar(primerNombre), null)
            if (!estPrimerNombre.isNullOrBlank()) return estPrimerNombre
        }

        // 4. Buscar por componente
        if (!componente.isNullOrBlank()) {
            val keyComp = "est_comp_" + normalizar(componente)
            val estadoComp = prefs.getString(keyComp, null)
            if (!estadoComp.isNullOrBlank()) {
                return estadoComp
            }
        }

        return ESTADO_POR_HACER
    }

    /**
     * Limpia los estados de preparación (por ejemplo al cambiar de día o menú)
     */
    fun reiniciarEstados(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    /**
     * Registra una preparación de componente finalizada en el historial local de la manipuladora.
     */
    fun registrarFinalizacionEnHistorial(
        context: Context,
        correo: String?,
        persona: String,
        componente: String,
        plato: String,
        servicio: String = ""
    ) {
        val compLimpio = componente.trim().ifBlank { "Preparación general" }
        val platoLimpio = plato.trim().ifBlank { "Menú del día" }
        val servicioLimpio = servicio.trim().ifBlank { "Jornada" }
        val ahora = Date()
        val fecha = SimpleDateFormat("dd/MM/yyyy", Locale("es", "CO")).format(ahora)
        val hora = SimpleDateFormat("HH:mm", Locale("es", "CO")).format(ahora)

        val key = "hist_" + (normalizar(correo).ifBlank { normalizar(persona).ifBlank { "default" } })
        val prefs = context.getSharedPreferences(PREFS_HISTORIAL, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(key, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }

        val nuevoArr = JSONArray()
        nuevoArr.put(JSONObject().apply {
            put("componente", compLimpio)
            put("plato", platoLimpio)
            put("servicio", servicioLimpio)
            put("fecha", fecha)
            put("hora", hora)
        })

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val esDuplicado = obj.optString("componente").equals(compLimpio, true) &&
                obj.optString("plato").equals(platoLimpio, true) &&
                obj.optString("fecha") == fecha
            if (!esDuplicado) {
                nuevoArr.put(obj)
            }
            if (nuevoArr.length() >= 30) break
        }

        prefs.edit().putString(key, nuevoArr.toString()).apply()
    }

    /**
     * Obtiene el historial de preparaciones finalizadas de la manipuladora (más recientes primero).
     */
    fun obtenerHistorialFinalizado(
        context: Context,
        correo: String?,
        persona: String
    ): List<HistorialPreparacionItem> {
        val key = "hist_" + (normalizar(correo).ifBlank { normalizar(persona).ifBlank { "default" } })
        val prefs = context.getSharedPreferences(PREFS_HISTORIAL, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(key, "[]") ?: "[]")
        } catch (_: Exception) {
            return emptyList()
        }

        val resultado = mutableListOf<HistorialPreparacionItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            resultado.add(
                HistorialPreparacionItem(
                    componente = obj.optString("componente", "Preparación"),
                    plato = obj.optString("plato", "Menú del día"),
                    servicio = obj.optString("servicio", "Jornada"),
                    fecha = obj.optString("fecha", ""),
                    hora = obj.optString("hora", "")
                )
            )
        }
        return resultado
    }
}


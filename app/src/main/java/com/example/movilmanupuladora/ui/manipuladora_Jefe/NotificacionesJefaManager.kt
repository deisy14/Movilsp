package com.example.movilmanupuladora.ui.manipuladora_Jefe

import android.content.Context
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.utils.SessionManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NotificacionesJefaManager {

    data class NotificacionItem(
        val id: String,
        val titulo: String,
        val mensaje: String,
        val fecha: String,
        val categoria: String, // "Equipo", "Inventario", "Preparaciones", "Asistencia"
        val timestamp: Long = System.currentTimeMillis(),
        var leida: Boolean = false,
        val numeroRemision: String? = null
    )

    private val gson = Gson()

    /**
     * Obtiene el par de claves únicas de la sede de la Jefa actual:
     * (clave por ID numérico si existe, clave por nombre normalizado).
     * Esto previene que una notificación se pierda si la sede fue guardada primero
     * con nombre y luego sincronizada con ID, o viceversa.
     */
    fun obtenerClavesSede(context: Context): Pair<String, String> {
        val session = SessionManager(context)
        val userId = session.getUserId().takeIf { it > 0 } ?: 0
        val idSede = session.getSedeId().takeIf { it > 0 }
        val idKey = if (idSede != null) "u${userId}_sede_$idSede" else ""

        val nombre = session.getSedeNombre()?.trim()?.lowercase().orEmpty()
        val limpia = nombre
            .replace("i.e.", " ")
            .replace("i.e", " ")
            .replace("ie", " ")
            .replace("sede", " ")
            .replace("·", " ")
            .replace("-", " ")
            .trim()
            .replace("\\s+".toRegex(), "_")
        val nameKey = "u${userId}_sede_${limpia.ifBlank { "general" }}"
        return Pair(idKey, nameKey)
    }

    fun obtenerClaveSede(context: Context): String {
        val (idKey, nameKey) = obtenerClavesSede(context)
        return if (idKey.isNotBlank()) idKey else nameKey
    }

    /**
     * Retorna todas las notificaciones históricas de la sede actual,
     * ordenadas cronológicamente con las más recientes primero.
     * Busca tanto por ID de sede como por nombre de sede para compatibilidad total.
     */
    fun obtenerNotificacionesSede(context: Context): List<NotificacionItem> {
        val (idKey, nameKey) = obtenerClavesSede(context)
        val prefs = context.getSharedPreferences("JEFA_NOTIFS_STORE", Context.MODE_PRIVATE)

        var json: String? = null
        if (idKey.isNotBlank()) {
            json = prefs.getString("NOTIFS_$idKey", null)
        }
        if (json.isNullOrBlank()) {
            json = prefs.getString("NOTIFS_$nameKey", null)
        }
        if (json.isNullOrBlank()) return emptyList()

        val leidas = obtenerConjuntoLeidas(context)

        return try {
            val type = object : TypeToken<List<NotificacionItem>>() {}.type
            val lista: List<NotificacionItem> = gson.fromJson(json, type) ?: emptyList()
            lista.map {
                it.copy(leida = it.leida || leidas.contains(it.id))
            }.sortedWith(
                compareByDescending<NotificacionItem> { it.timestamp }
                    .thenByDescending { it.id.removePrefix("backend_").toIntOrNull() ?: 0 }
            )
        } catch (_: Exception) {
            emptyList()
        }
    }

    private const val PREFS_LEIDAS_PERSIST = "JEFA_NOTIFS_LEIDAS_PERSIST"

    private fun claveLeidasUsuario(context: Context): String {
        val userId = SessionManager(context).getUserId()
        return if (userId > 0) "NOTIFS_LEIDAS_CSV_$userId" else "NOTIFS_LEIDAS_CSV"
    }

    private fun obtenerConjuntoLeidas(context: Context): MutableSet<String> {
        val prefsPersist = context.getSharedPreferences(PREFS_LEIDAS_PERSIST, Context.MODE_PRIVATE)
        val prefsStore = context.getSharedPreferences("JEFA_NOTIFS_STORE", Context.MODE_PRIVATE)
        val key = claveLeidasUsuario(context)
        val csvPersist = prefsPersist.getString(key, "") ?: ""
        val csvStore = prefsStore.getString(key, "") ?: ""
        val set = (csvPersist.split("|") + csvStore.split("|"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        // Migrar si existían en el StringSet anterior
        val legacy = prefsStore.getStringSet("NOTIFS_LEIDAS", emptySet())
        if (!legacy.isNullOrEmpty()) {
            set.addAll(legacy)
        }
        return set
    }

    @Synchronized
    fun marcarLeida(context: Context, id: String) {
        val prefsPersist = context.getSharedPreferences(PREFS_LEIDAS_PERSIST, Context.MODE_PRIVATE)
        val leidas = obtenerConjuntoLeidas(context)
        if (leidas.add(id)) {
            prefsPersist.edit()
                .putString(claveLeidasUsuario(context), leidas.joinToString("|"))
                .apply()
        }
        val lista = obtenerNotificacionesSede(context)
        if (lista.any { it.id == id && !it.leida }) {
            guardarLista(context, lista.map { if (it.id == id) it.copy(leida = true) else it })
        }
    }

    fun esLeida(context: Context, id: String): Boolean {
        return obtenerConjuntoLeidas(context).contains(id)
    }

    fun obtenerConteoNoLeidas(context: Context): Int {
        val notifs = obtenerNotificacionesSede(context)
        val leidas = obtenerConjuntoLeidas(context)
        val prefsEntregas = context.getSharedPreferences("ENTREGAS_RECIBIDAS_PREFS", Context.MODE_PRIVATE)
        return notifs.count { notif ->
            val rem = notif.numeroRemision
            val keyRem = rem?.replace("[^A-Za-z0-9_-]".toRegex(), "")
            val entregaYaProcesada = !rem.isNullOrBlank() && (
                prefsEntregas.getBoolean("recibida_$rem", false) ||
                (!keyRem.isNullOrBlank() && prefsEntregas.getBoolean("remision_aceptada_$keyRem", false))
            )
            !notif.leida && !leidas.contains(notif.id) && !entregaYaProcesada
        }
    }

    /**
     * Registra una nueva notificación para la sede de la jefa actual
     * estampando la fecha y hora exacta del suceso.
     */
    @Synchronized
    fun agregarNotificacionSede(
        context: Context,
        titulo: String,
        mensaje: String,
        categoria: String
    ) {
        val listaActual = obtenerNotificacionesSede(context).toMutableList()

        val id = "${System.currentTimeMillis()}_${(100..999).random()}"
        val fechaFormateada = try {
            SimpleDateFormat("dd MMM, hh:mm a", Locale("es", "CO")).format(Date())
        } catch (_: Exception) {
            "Reciente"
        }

        val maxExistente = listaActual.maxOfOrNull { it.timestamp } ?: 0L
        val tsNuevo = maxOf(System.currentTimeMillis(), maxExistente + 1000L)

        val nueva = NotificacionItem(
            id = id,
            titulo = titulo,
            mensaje = mensaje,
            fecha = fechaFormateada,
            categoria = categoria,
            timestamp = tsNuevo
        )

        // Evitar duplicar exactamente la misma notificación en la misma sede
        if (listaActual.none { it.titulo == titulo && it.mensaje == mensaje }) {
            listaActual.add(0, nueva)
            synchronized(this) {
                val actualesAhora = obtenerNotificacionesSede(context)
                for (extra in actualesAhora) {
                    if (listaActual.none { it.id == extra.id || (it.titulo == extra.titulo && it.mensaje == extra.mensaje) }) {
                        listaActual.add(extra)
                    }
                }
                guardarLista(context, listaActual)
            }
        }
    }

    private const val TTL_SYNC_NOTIFS_MS = 30_000L
    private var ultimaSyncBackendMs = 0L

    /**
     * Sincroniza avisos y notificaciones históricas que provengan del backend (Django)
     * respetando sus fechas originales emitidas por el administrador o el sistema.
     */
    suspend fun sincronizarNotificacionesDelBackend(context: Context, forzar: Boolean = false) {
        val ahora = System.currentTimeMillis()
        if (!forzar && (ahora - ultimaSyncBackendMs) < TTL_SYNC_NOTIFS_MS) {
            return
        }
        try {
            val res = withContext(Dispatchers.IO) {
                RetrofitClient.apiService.obtenerNotificacionesRaw()
            }
            if (res.isSuccessful) {
                ultimaSyncBackendMs = System.currentTimeMillis()
            }
            val listaActual = obtenerNotificacionesSede(context).toMutableList()

            val notifsBackend: List<com.example.movilmanupuladora.data.model.Notificacion> =
                if (res.isSuccessful && res.body() != null) {
                    val root = res.body()!!
                    val arr = when {
                        root.isJsonArray -> root.asJsonArray
                        root.isJsonObject && root.asJsonObject.has("results") -> root.asJsonObject.getAsJsonArray("results")
                        root.isJsonObject && root.asJsonObject.has("data") -> root.asJsonObject.getAsJsonArray("data")
                        else -> null
                    }
                    val type = object : TypeToken<List<com.example.movilmanupuladora.data.model.Notificacion>>() {}.type
                    if (arr != null) gson.fromJson(arr, type) ?: emptyList() else emptyList()
                } else emptyList()

            if (notifsBackend.isNotEmpty()) {

                for (nb in notifsBackend) {
                    val tit = nb.titulo?.trim().orEmpty()
                    val msg = nb.mensaje?.trim().orEmpty()
                    if (tit.isBlank() && msg.isBlank()) continue
                    val txtLower = "$tit $msg".lowercase()
                    if (txtLower.contains("bodega central") ||
                        txtLower.contains("factura registrada") ||
                        txtLower.contains("despacho en camino")
                    ) {
                        continue
                    }

                    val fechaFormateada = formatearFechaBackend(nb.fecha)
                    val tsBackend = parsearTimestampBackend(nb.fecha) ?: (System.currentTimeMillis() - 86400000L)
                    val textoCompleto = "$tit $msg"
                    val esEntrega = textoCompleto.contains("entrega", ignoreCase = true) ||
                            textoCompleto.contains("remisi", ignoreCase = true) ||
                            textoCompleto.contains("despach", ignoreCase = true) ||
                            textoCompleto.contains("factura", ignoreCase = true) ||
                            textoCompleto.contains("FAC", ignoreCase = true) ||
                            textoCompleto.contains("#REM", ignoreCase = true)

                    val cat = when {
                        esEntrega -> "Inventario"
                        nb.tipo.equals("inventario", ignoreCase = true) || tit.contains("inventario", ignoreCase = true) -> "Inventario"
                        nb.tipo.equals("preparacion", ignoreCase = true) || tit.contains("prep", ignoreCase = true) || tit.contains("plato finalizado", ignoreCase = true) -> "Preparaciones"
                        nb.tipo.equals("asistencia", ignoreCase = true) || tit.contains("asist", ignoreCase = true) -> "Asistencia"
                        else -> "Equipo"
                    }

                    val remMatch = Regex("(?:#REM-|FAC-?)[0-9A-Za-z-]+", RegexOption.IGNORE_CASE).find(textoCompleto)?.value

                    val idNum = nb.idNotificacion
                    val notifId = "backend_${idNum ?: System.currentTimeMillis()}"
                    if (nb.leido == true) {
                        marcarLeida(context, notifId)
                    }
                    val idxExistente = listaActual.indexOfFirst {
                        it.id == notifId || (it.titulo == tit && it.mensaje == msg)
                    }
                    if (idxExistente < 0) {
                        listaActual.add(
                            NotificacionItem(
                                id = notifId,
                                titulo = tit,
                                mensaje = msg,
                                fecha = fechaFormateada,
                                categoria = cat,
                                timestamp = tsBackend,
                                leida = nb.leido == true || esLeida(context, notifId),
                                numeroRemision = remMatch
                            )
                        )
                    } else {
                        // Actualizar fecha real, timestamp y sincronizar lectura local pendiente hacia el backend
                        val previo = listaActual[idxExistente]
                        val leidaLocal = previo.leida || esLeida(context, previo.id) || esLeida(context, notifId)
                        if (leidaLocal) {
                            marcarLeida(context, notifId)
                            if (nb.leido != true && idNum != null && !esEntrega) {
                                withContext(Dispatchers.IO) {
                                    runCatching { RetrofitClient.apiService.marcarNotificacionLeida(idNum) }
                                }
                            }
                        }
                        listaActual[idxExistente] = previo.copy(
                            id = notifId,
                            fecha = if (fechaFormateada != "Reciente") fechaFormateada else previo.fecha,
                            timestamp = if (tsBackend > 0) tsBackend else previo.timestamp,
                            leida = leidaLocal || (nb.leido == true)
                        )
                    }
                }
            }

            // Sincronizar entregas en tránsito despachadas por el supervisor para esta sede
            try {
                val session = SessionManager(context)
                val idSede = session.getSedeId().takeIf { it > 0 }
                val resEntregas = withContext(Dispatchers.IO) {
                    RetrofitClient.apiService.obtenerEntregasRaw(
                        idSede = idSede,
                        estado = "EN_TRANSITO"
                    )
                }
                val entregas: List<com.example.movilmanupuladora.data.model.EntregaItem> = if (resEntregas.isSuccessful && resEntregas.body() != null) {
                    val root = resEntregas.body()!!
                    val arr = when {
                        root.isJsonArray -> root.asJsonArray
                        root.isJsonObject && root.asJsonObject.has("results") -> root.asJsonObject.getAsJsonArray("results")
                        root.isJsonObject && root.asJsonObject.has("data") -> root.asJsonObject.getAsJsonArray("data")
                        else -> null
                    }
                    val type = object : TypeToken<List<com.example.movilmanupuladora.data.model.EntregaItem>>() {}.type
                    if (arr != null) gson.fromJson(arr, type) ?: emptyList() else emptyList()
                } else emptyList()
                val entregasFiltradas = if (idSede != null) {
                    entregas.filter { it.idSede == null || it.idSede <= 0 || it.idSede == idSede }
                } else entregas
                if (entregasFiltradas.isNotEmpty()) {
                    val agrupadas = entregasFiltradas.groupBy {
                        it.documentoEntrega?.trim()?.takeIf { doc -> doc.isNotBlank() }
                            ?: "#REM-${it.idEntrega ?: 0}"
                    }

                    for ((rem, items) in agrupadas) {
                        val tit = "Nueva entrega despachada: $rem"
                        val nomSup = items.firstOrNull()?.observaciones?.let { obs ->
                            val match = Regex("Responsable:\\s*([^|;\\n]+)", RegexOption.IGNORE_CASE).find(obs)
                            match?.groupValues?.get(1)?.trim()
                        } ?: "Supervisor PAE"
                        val msg = "El $nomSup ha despachado la remisión $rem con ${items.size} alimentos para tu sede. Toca aquí para revisar cantidades y firmar el acta."

                        val entregaId = "entrega_$rem"
                        val yaExiste = listaActual.any { it.id == entregaId || it.numeroRemision == rem || it.titulo.endsWith(rem) }
                        if (!yaExiste) {
                            listaActual.add(
                                0,
                                NotificacionItem(
                                    id = entregaId,
                                    titulo = tit,
                                    mensaje = msg,
                                    fecha = SimpleDateFormat("dd MMM, hh:mm a", Locale("es", "CO")).format(Date()),
                                    categoria = "Inventario",
                                    timestamp = System.currentTimeMillis(),
                                    leida = esLeida(context, entregaId),
                                    numeroRemision = rem
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {}

            synchronized(this) {
                val actualesAhora = obtenerNotificacionesSede(context)
                for (extra in actualesAhora) {
                    if (listaActual.none { it.id == extra.id || (it.titulo == extra.titulo && it.mensaje == extra.mensaje) }) {
                        listaActual.add(extra)
                    }
                }
                guardarLista(context, listaActual)
            }
        } catch (_: Exception) { }
    }

    private fun parsearTimestampBackend(fechaRaw: String?): Long? {
        if (fechaRaw.isNullOrBlank()) return null
        // Normalizar fracciones de segundo a 3 dígitos (ms) para evitar que SimpleDateFormat sume microsegundos como ms
        val fechaNormalizada = fechaRaw.trim()
            .replace(Regex("\\.(\\d{3})\\d+"), ".$1")
            .replace(Regex("Z$"), "+00:00")
        val formatos = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd"
        )
        for (fmt in formatos) {
            try {
                val parser = SimpleDateFormat(fmt, Locale.getDefault())
                val fecha = parser.parse(fechaNormalizada)
                if (fecha != null) {
                    var ts = fecha.time
                    // Si el servidor serializa hora UTC con sufijo -05:00, queda ~5h en el futuro respecto al reloj local
                    if (ts > System.currentTimeMillis() + 60_000L) {
                        ts -= 5 * 3_600_000L
                    }
                    return ts
                }
            } catch (_: Exception) { }
        }
        return null
    }

    private fun formatearFechaBackend(fechaRaw: String?): String {
        if (fechaRaw.isNullOrBlank()) return "Reciente"
        if (fechaRaw.contains(",") || fechaRaw.contains("·")) return fechaRaw
        val ts = parsearTimestampBackend(fechaRaw) ?: return fechaRaw
        val diffMs = System.currentTimeMillis() - ts
        if (diffMs in 0..59_999L) return "Hace un momento"
        val mins = diffMs / 60_000L
        if (mins in 1..59) return "Hace $mins min"
        val horas = diffMs / 3_600_000L
        if (horas in 1..23) return "Hace $horas h"
        val dias = diffMs / 86_400_000L
        if (dias == 1L) return "Ayer"
        return try {
            SimpleDateFormat("dd MMM, hh:mm a", Locale("es", "CO")).format(Date(ts))
        } catch (_: Exception) {
            fechaRaw
        }
    }

    private fun guardarLista(context: Context, lista: List<NotificacionItem>) {
        val (idKey, nameKey) = obtenerClavesSede(context)
        val prefs = context.getSharedPreferences("JEFA_NOTIFS_STORE", Context.MODE_PRIVATE)
        val json = gson.toJson(lista)
        val editor = prefs.edit()
        if (idKey.isNotBlank()) {
            editor.putString("NOTIFS_$idKey", json)
        }
        editor.putString("NOTIFS_$nameKey", json)
        editor.apply()
    }

    fun obtenerCantidadNotificaciones(context: Context): Int {
        return obtenerNotificacionesSede(context).size
    }

    fun obtenerCantidadNoLeidas(context: Context): Int {
        return obtenerConteoNoLeidas(context)
    }

    fun marcarTodasComoLeidas(context: Context) {
        val lista = obtenerNotificacionesSede(context)
        if (lista.any { !it.leida }) {
            val actualizadas = lista.map { it.copy(leida = true) }
            guardarLista(context, actualizadas)
        }
    }
}

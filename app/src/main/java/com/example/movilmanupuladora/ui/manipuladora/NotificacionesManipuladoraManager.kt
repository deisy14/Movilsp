package com.example.movilmanupuladora.ui.manipuladora

import android.content.Context
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.Notificacion
import com.example.movilmanupuladora.utils.SedeContratoManager
import com.example.movilmanupuladora.utils.SessionManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NotificacionesManipuladoraManager {

    data class NotifManipItem(
        val id: String,
        val claveUnica: String,
        val titulo: String,
        val mensaje: String,
        val fecha: String,
        val categoria: String,
        val timestamp: Long = System.currentTimeMillis(),
        var leida: Boolean = false,
        val idBackend: Int? = null,
        val esLocal: Boolean = true
    )

    data class AsignacionEquipoSync(
        val servicio: String,
        val plato: String,
        val componente: String,
        val estado: String,
        val esMia: Boolean
    )

    private val gson = Gson()

    private fun claveAlmacen(context: Context): String {
        val session = SessionManager(context)
        val idSede = SedeContratoManager.resolverIdSedeEfectivo(session).takeIf { it > 0 }
            ?: session.getSedeId()
        val idUser = session.getUserId()
        return "MANIP_NOTIFS_sede_${idSede}_user_${idUser}"
    }

    private fun esFinalizada(estado: String?): Boolean {
        val s = estado?.trim()?.lowercase().orEmpty()
        return s.contains("final") || s.contains("complet") || s.contains("listo")
    }

    fun obtenerLocales(context: Context): List<NotifManipItem> {
        val prefs = context.getSharedPreferences("MANIP_NOTIFS_STORE", Context.MODE_PRIVATE)
        val json = prefs.getString(claveAlmacen(context), null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<NotifManipItem>>() {}.type
            (gson.fromJson<List<NotifManipItem>>(json, type) ?: emptyList())
                .sortedByDescending { it.timestamp }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun guardarLocales(context: Context, lista: List<NotifManipItem>) {
        val prefs = context.getSharedPreferences("MANIP_NOTIFS_STORE", Context.MODE_PRIVATE)
        prefs.edit().putString(claveAlmacen(context), gson.toJson(lista.take(60))).apply()
    }

    fun registrarEventoUnico(
        context: Context,
        claveUnica: String,
        titulo: String,
        mensaje: String,
        categoria: String
    ) {
        val actuales = obtenerLocales(context).toMutableList()
        if (actuales.any { it.claveUnica == claveUnica }) return
        val ahora = System.currentTimeMillis()
        val fechaFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale("es", "CO")).format(Date(ahora))
        actuales.add(
            0,
            NotifManipItem(
                id = "local_${ahora}_${claveUnica.hashCode()}",
                claveUnica = claveUnica,
                titulo = titulo,
                mensaje = mensaje,
                fecha = fechaFmt,
                categoria = categoria,
                timestamp = ahora,
                leida = false
            )
        )
        guardarLocales(context, actuales)
    }

    /**
     * Evalúa eventos reales dentro de la sede actual:
     * 1) Nuevo componente asignado a la manipuladora.
     * 2) Cambio de turno asignado.
     * 3) Plato finalizado SOLO cuando TODAS las manipuladoras completaron sus componentes del plato.
     */
    fun evaluarEventosDesdeSincronizacion(
        context: Context,
        asignacionesSede: List<AsignacionEquipoSync>
    ) {
        val session = SessionManager(context)
        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

        // 1. Nuevos componentes asignados a mí
        for (asig in asignacionesSede.filter { it.esMia && !esFinalizada(it.estado) }) {
            val clave = "comp_${fechaHoy}_${asig.servicio.lowercase()}_${asig.componente.lowercase()}"
            val platoTxt = if (asig.plato.isNotBlank()) " (${asig.servicio}: ${asig.plato})" else " (${asig.servicio})"
            registrarEventoUnico(
                context = context,
                claveUnica = clave,
                titulo = "Nuevo componente asignado",
                mensaje = "Se te asignó preparar \"${asig.componente}\"$platoTxt.",
                categoria = "Preparaciones"
            )
        }

        // 2. Cambio de turno asignado
        val turnoActual = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            .getString("plato_jornada", "")?.trim().orEmpty()
        if (turnoActual.isNotBlank()) {
            val prefs = context.getSharedPreferences("MANIP_NOTIFS_STORE", Context.MODE_PRIVATE)
            val turnoKey = "ultimo_turno_${claveAlmacen(context)}"
            val turnoAnterior = prefs.getString(turnoKey, null)
            if (!turnoAnterior.isNullOrBlank() && !turnoAnterior.equals(turnoActual, ignoreCase = true)) {
                registrarEventoUnico(
                    context = context,
                    claveUnica = "turno_${fechaHoy}_${turnoActual.lowercase()}",
                    titulo = "Cambio de turno asignado",
                    mensaje = "Tu turno asignado cambió de $turnoAnterior a $turnoActual.",
                    categoria = "General"
                )
            }
            prefs.edit().putString(turnoKey, turnoActual).apply()
        }

        // 3. Plato finalizado: SOLO si TODAS las manipuladoras completaron su componente en ese plato/servicio
        val porPlato = asignacionesSede.groupBy {
            Pair(it.servicio.lowercase().trim(), it.plato.lowercase().trim())
        }
        for ((keyPair, grupo) in porPlato) {
            if (grupo.isEmpty()) continue
            val todosFinalizados = grupo.all { esFinalizada(it.estado) }
            if (todosFinalizados) {
                val serv = grupo.first().servicio.ifBlank { "Servicio" }
                val platoNom = grupo.first().plato.ifBlank { "Menú del día" }
                registrarEventoUnico(
                    context = context,
                    claveUnica = "plato_fin_${fechaHoy}_${keyPair.first}_${keyPair.second}",
                    titulo = "Plato finalizado: $platoNom",
                    mensaje = "Todas las manipuladoras completaron sus componentes de $serv.",
                    categoria = "Preparaciones"
                )
            }
        }
    }

    fun marcarLocalLeida(context: Context, id: String) {
        val actuales = obtenerLocales(context)
        if (actuales.none { it.id == id && !it.leida }) return
        guardarLocales(context, actuales.map { if (it.id == id) it.copy(leida = true) else it })
    }

    fun marcarTodasLocalesLeidas(context: Context) {
        val actuales = obtenerLocales(context)
        if (actuales.none { !it.leida }) return
        guardarLocales(context, actuales.map { it.copy(leida = true) })
    }

    suspend fun obtenerNotificacionesUnificadas(context: Context): List<NotifManipItem> =
        withContext(Dispatchers.IO) {
            SessionManager.getToken(context)
            val locales = obtenerLocales(context).toMutableList()
            val backendList: List<Notificacion> = runCatching {
                val res = RetrofitClient.apiService.obtenerNotificaciones()
                if (res.isSuccessful) res.body().orEmpty() else emptyList()
            }.getOrDefault(emptyList())

            val combinadas = mutableListOf<NotifManipItem>()
            for (n in backendList) {
                if (esNotificacionSoloJefa(n.titulo, n.mensaje, n.tipo)) continue
                combinadas.add(
                    NotifManipItem(
                        id = "be_${n.idNotificacion ?: 0}",
                        claveUnica = "be_${n.idNotificacion ?: 0}",
                        titulo = n.titulo.orEmpty().ifBlank { "Aviso del sistema" },
                        mensaje = n.mensaje.orEmpty(),
                        fecha = n.fecha.orEmpty().take(16).replace("T", " "),
                        categoria = inferirCategoria(n.titulo, n.mensaje, n.tipo),
                        timestamp = (n.idNotificacion ?: 0).toLong(),
                        leida = n.leido == true,
                        idBackend = n.idNotificacion,
                        esLocal = false
                    )
                )
            }
            for (loc in locales) {
                if (combinadas.none { it.titulo == loc.titulo && it.mensaje == loc.mensaje }) {
                    combinadas.add(loc)
                }
            }
            combinadas.sortedByDescending { it.timestamp }
        }

    private fun esNotificacionSoloJefa(titulo: String?, mensaje: String?, tipo: String?): Boolean {
        val txt = "${titulo.orEmpty()} ${mensaje.orEmpty()} ${tipo.orEmpty()}".lowercase()
        return txt.contains("entrega") ||
            txt.contains("despacho") ||
            txt.contains("recepcion") ||
            txt.contains("recepción") ||
            txt.contains("remision") ||
            txt.contains("remisión") ||
            txt.contains("bodega central") ||
            txt.contains("factura") ||
            txt.contains("stock bajo") ||
            txt.contains("firmar") ||
            txt.contains("firma")
    }

    private fun inferirCategoria(titulo: String?, mensaje: String?, tipo: String?): String {
        val txt = "${titulo.orEmpty()} ${mensaje.orEmpty()} ${tipo.orEmpty()}".lowercase()
        return when {
            txt.contains("inventario") || txt.contains("stock") || txt.contains("insumo") || txt.contains("entrega") -> "Inventario"
            txt.contains("asistencia") || txt.contains("racion") || txt.contains("estudiante") -> "Asistencia"
            txt.contains("menu") || txt.contains("menú") || txt.contains("plato") || txt.contains("prepar") || txt.contains("componente") || txt.contains("ingrediente") -> "Preparaciones"
            else -> "General"
        }
    }
}

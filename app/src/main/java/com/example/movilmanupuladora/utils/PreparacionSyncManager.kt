package com.example.movilmanupuladora.utils

import android.content.Context
import android.util.Log
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.MenuPaeCatalog
import com.example.movilmanupuladora.data.model.PlatoResponse
import com.example.movilmanupuladora.data.model.Turno
import com.example.movilmanupuladora.ui.auth.LoginActivity
import com.example.movilmanupuladora.ui.manipuladora_Jefe.AsistenciaManager
import com.example.movilmanupuladora.ui.manipuladora_Jefe.ManipuladorasManager
import com.example.movilmanupuladora.ui.manipuladora_Jefe.PreparacionEstadoManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PreparacionSyncManager {

    data class MiAsignacionItem(
        val servicio: String,
        val plato: String,
        val componente: String,
        val estado: String
    )

    private const val TAG = "PreparacionSync"
    private const val PREFIX_PLATO = "PAE_PLATO:"
    private const val PREFIX_COMP = "PAE_COMP:"
    private const val PREFIX_PLATO_V2 = "PP:"
    private const val PREFIX_COMP_V2 = "PC:"
    private const val PREFIX_ASIST = "PAE_ASIST:"

    private fun fechaCompactaHoy(): String =
        SimpleDateFormat("yyMMdd", Locale.getDefault()).format(Date())

    private fun servicioACodigo(servicio: String): String = when {
        servicio.contains("almuerzo", ignoreCase = true) -> "A"
        servicio.contains("merienda", ignoreCase = true) -> "M"
        else -> "D"
    }

    private fun codigoAServicio(codigo: String): String = when (codigo.trim().uppercase()) {
        "A" -> "Almuerzo"
        "M" -> "Merienda"
        "D" -> "Desayuno"
        else -> when {
            codigo.contains("almuerzo", ignoreCase = true) -> "Almuerzo"
            codigo.contains("merienda", ignoreCase = true) -> "Merienda"
            else -> "Desayuno"
        }
    }

    private data class PlatoTurnoInfo(
        val platoNombre: String,
        val jornada: String,
        val idPlato: Int
    )

    private fun parsePlatoTurno(t: Turno): PlatoTurnoInfo? {
        val nom = t.obtenerNombreReal() ?: return null
        var platoNombre: String
        val jornada: String
        val idPlato: Int

        if (nom.startsWith(PREFIX_PLATO_V2)) {
            val parts = nom.removePrefix(PREFIX_PLATO_V2).split(":", limit = 4)
            if (parts.size < 4) return null
            jornada = codigoAServicio(parts[2])
            val tail = parts[3].split("#", limit = 2)
            idPlato = tail[0].trim().toIntOrNull() ?: -1
            platoNombre = if (tail.size > 1) tail[1].trim() else ""
        } else if (nom.startsWith(PREFIX_PLATO)) {
            val data = nom.removePrefix(PREFIX_PLATO).split("#")
            if (data.isEmpty()) return null
            platoNombre = data[0].trim()
            jornada = if (data.size > 1 && data[1].isNotBlank()) data[1].trim() else "Mañana"
            idPlato = if (data.size > 2) data[2].toIntOrNull() ?: -1 else -1
        } else {
            return null
        }

        if (platoNombre.isBlank() && idPlato in 1..20) {
            val itemPae = MenuPaeCatalog.menus.find { it.numeroMenu == idPlato || it.id == idPlato }
            if (itemPae != null) {
                platoNombre = itemPae.nombre
            }
        }
        return PlatoTurnoInfo(platoNombre, jornada, idPlato)
    }

    private data class CompTurnoInfo(
        val turno: Turno,
        val uid: Int,
        val servTag: String,
        val estado: String,
        val comp: String,
        val isV2: Boolean
    )

    data class AsignacionItem(
        val idUsuario: Int,
        val nombre: String,
        val correo: String,
        val componente: String?,
        val estado: String
    )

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
     * Sincroniza desde el backend el plato actual seleccionado, los componentes asignados con sus estados
     * y la asistencia de estudiantes del día.
     * Almacena todo en SharedPreferences locales de forma transparente para que cualquier móvil lo refleje.
     */
    @Volatile
    private var ultimaSyncBackendMs: Long = 0L

    @Volatile
    private var ultimoScopeSync: String = ""

    private val ultimaSyncMenusPorSede = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val platosCachePorSede = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<PlatoResponse>>>()

    @Volatile
    private var ultimoEquipoSyncSede: List<com.example.movilmanupuladora.ui.manipuladora.NotificacionesManipuladoraManager.AsignacionEquipoSync> = emptyList()
    private val menusRecienGuardados = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val menusGuardandoEnCurso = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private const val TTL_TURNOS_MS = 25_000L
    private const val TTL_MENUS_MS = 60_000L
    private val syncMutex = Mutex()
    private const val TTL_PLATOS_MS = 300_000L
    private const val TTL_RECIEN_GUARDADO_MS = 120_000L
    private const val PREFS_PENDIENTES_MENUS = "MENUS_PENDIENTES_SYNC"

    @Volatile
    var ultimoErrorMenuSync: String = ""
        private set

    @Volatile
    private var cachedJornadaManana: Int = 0
    @Volatile
    private var cachedJornadaTarde: Int = 0
    @Volatile
    private var cachedJornadasTimeMs: Long = 0L

    private fun marcarMenuPendienteSync(context: Context, idSede: Int, fecha: String, servKey: String, pendiente: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_PENDIENTES_MENUS, Context.MODE_PRIVATE)
        val set = (prefs.getStringSet("pendientes_$idSede", emptySet()) ?: emptySet()).toMutableSet()
        val clave = "${fecha}_${servKey}"
        if (pendiente) set.add(clave) else set.remove(clave)
        prefs.edit().putStringSet("pendientes_$idSede", set).apply()
    }

    private fun obtenerMenusPendientesSync(context: Context, idSede: Int): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_PENDIENTES_MENUS, Context.MODE_PRIVATE)
        return prefs.getStringSet("pendientes_$idSede", emptySet()) ?: emptySet()
    }

    fun limpiarCacheEnMemoria() {
        ultimaSyncBackendMs = 0L
        ultimoScopeSync = ""
        ultimaSyncMenusPorSede.clear()
        platosCachePorSede.clear()
        menusRecienGuardados.clear()
        menusGuardandoEnCurso.clear()
        com.example.movilmanupuladora.ui.manipuladora_Jefe.InventarioJefaActivity.invalidarCache()
    }

    private fun claveScopeSede(context: Context): String {
        val sm = SessionManager(context)
        val inst = sm.getInstitucionId()
        val sede = SedeContratoManager.resolverIdSedeEfectivo(sm)
        return "${inst}_${sede}"
    }

    suspend fun obtenerPlatosConCache(context: Context, forzar: Boolean = false): List<PlatoResponse> = withContext(Dispatchers.IO) {
        val scopeKey = claveScopeSede(context)
        val ahora = System.currentTimeMillis()
        val cached = platosCachePorSede[scopeKey]
        if (!forzar && cached != null && cached.second.isNotEmpty() && (ahora - cached.first) < TTL_PLATOS_MS) {
            MenuPaeCatalog.registrarPlatosDesdeBackend(cached.second)
            return@withContext cached.second
        }
        return@withContext try {
            SessionManager.getToken(context)
            val res = RetrofitClient.apiService.obtenerPlatos()
            if (res.isSuccessful && !res.body().isNullOrEmpty()) {
                val platos = res.body()!!
                MenuPaeCatalog.registrarPlatosDesdeBackend(platos)
                val sm = SessionManager(context)
                for (p in platos) {
                    val nom = p.nombrePlato?.trim().orEmpty()
                    if (nom.isNotBlank()) {
                        sm.savePlatoMetaCache(context, nom, p.imagenUrl, p.componente)
                    }
                }
                platosCachePorSede[scopeKey] = System.currentTimeMillis() to platos
                platos
            } else {
                cached?.second ?: emptyList()
            }
        } catch (_: Exception) {
            cached?.second ?: emptyList()
        }
    }

    suspend fun sincronizarDesdeBackend(context: Context, forzar: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            try {
                val sm = SessionManager(context)
                val scopeActual = "${sm.getUserId()}_${claveScopeSede(context)}"
                val ahora = System.currentTimeMillis()
                if (!forzar && scopeActual == ultimoScopeSync && (ahora - ultimaSyncBackendMs) < TTL_TURNOS_MS) {
                    return@withLock true
                }
                ultimoScopeSync = scopeActual
                SessionManager.getToken(context)
                val idSedeSinc = SedeContratoManager.resolverIdSedeEfectivo(sm).takeIf { it > 0 }
                val resp = coroutineScope {
                    val turnosDef = async { RetrofitClient.apiService.obtenerTurnos() }
                    val manipDef = async {
                        runCatching {
                            ManipuladorasManager.cargarDesdeBackend(
                                context = context,
                                idSedeJefa = idSedeSinc,
                                sedeNombreJefa = sm.getSedeNombre()
                            )
                        }
                    }
                    val menusFechaDef = async { runCatching { sincronizarMenusPorFechaDesdeBackend(context, forzar = forzar) } }
                    val r = turnosDef.await()
                    manipDef.await()
                    menusFechaDef.await()
                    r
                }
                ultimaSyncBackendMs = System.currentTimeMillis()
                if (!resp.isSuccessful || resp.body().isNullOrEmpty()) {
                    Log.d(TAG, "No se obtuvieron turnos o respuesta vacía: ${resp.code()}")
                    return@withLock false
                }

            val turnos = resp.body()!!
            val sessionMgr = SessionManager(context)
            val idSedeActual = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
            val jefaPrefs = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            val turnoPrefs = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            val jefaEditor = jefaPrefs.edit()
            val turnoEditor = turnoPrefs.edit()

            val listaManip = ManipuladorasManager.obtenerManipuladoras()

            var platoEncontrado = false

            // 1. Platos seleccionados por servicio (Desayuno, Almuerzo, Merienda)
            val hoyCompacta = fechaCompactaHoy()
            val turnosPlatos = turnos
                .filter { t ->
                    val nom = t.obtenerNombreReal() ?: return@filter false
                    when {
                        nom.startsWith(PREFIX_PLATO_V2) -> {
                            val parts = nom.removePrefix(PREFIX_PLATO_V2).split(":", limit = 4)
                            if (parts.size < 4) return@filter false
                            val sedeTag = parts[0].trim().toIntOrNull() ?: 0
                            val fechaTag = parts[1].trim()
                            fechaTag == hoyCompacta && (idSedeActual <= 0 || sedeTag == idSedeActual)
                        }
                        nom.startsWith(PREFIX_PLATO) -> {
                            if (idSedeActual <= 0) return@filter true
                            val obsSede = Regex("\\[SEDE:(\\d+)\\]").find(t.observaciones.orEmpty())
                                ?.groupValues?.getOrNull(1)?.toIntOrNull()
                            obsSede == idSedeActual
                        }
                        else -> false
                    }
                }
                .sortedBy { it.obtenerIdReal() ?: 0 }
            val fechaHoyStr = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
            val tieneV2HoyPorServicio = mutableSetOf<String>()
            for (t in turnosPlatos) {
                val nomRaw = t.obtenerNombreReal() ?: continue
                if (nomRaw.startsWith(PREFIX_PLATO_V2)) {
                    val infoV2 = parsePlatoTurno(t) ?: continue
                    val jNorm = infoV2.jornada.lowercase()
                    val sk = when {
                        jNorm.contains("desayuno") -> "desayuno"
                        jNorm.contains("almuerzo") -> "almuerzo"
                        jNorm.contains("merienda") -> "merienda"
                        else -> null
                    }
                    if (sk != null) tieneV2HoyPorServicio.add(sk)
                }
            }
            for (t in turnosPlatos) {
                val nomRaw = t.obtenerNombreReal() ?: continue
                val info = parsePlatoTurno(t) ?: continue
                if (info.platoNombre.isNotBlank()) {
                    val jNorm = info.jornada.lowercase()
                    val servKey = when {
                        jNorm.contains("desayuno") -> "desayuno"
                        jNorm.contains("almuerzo") -> "almuerzo"
                        jNorm.contains("merienda") -> "merienda"
                        else -> null
                    }
                    if (servKey != null) {
                        val esLegacy = nomRaw.startsWith(PREFIX_PLATO)
                        val servCap = servKey.replaceFirstChar { it.uppercase() }
                        val yaTienePlanHoy = !sessionMgr.getPlatoDiaServicio(context, fechaHoyStr, servCap).isNullOrBlank()
                        if (esLegacy && (tieneV2HoyPorServicio.contains(servKey) || yaTienePlanHoy)) {
                            continue
                        }
                        jefaEditor.putString("plato_$servKey", info.platoNombre)
                        jefaEditor.putInt("plato_${servKey}_id", info.idPlato)
                        turnoEditor.putString("plato_$servKey", info.platoNombre)
                        turnoEditor.putInt("plato_${servKey}_id", info.idPlato)
                    }
                }
            }

            val turnoPlatoMasReciente = turnosPlatos
                .sortedWith(compareBy<Turno> { it.obtenerNombreReal()?.startsWith(PREFIX_PLATO_V2) == true }.thenBy { it.obtenerIdReal() ?: 0 })
                .lastOrNull()

            if (turnoPlatoMasReciente != null) {
                val info = parsePlatoTurno(turnoPlatoMasReciente)
                if (info != null && info.platoNombre.isNotBlank()) {
                    sessionMgr.savePlatoSeleccionado(info.platoNombre, if (info.idPlato > 0) info.idPlato else null)

                    jefaEditor.putString("plato_actual", info.platoNombre)
                    jefaEditor.putString("jornada", info.jornada)

                    turnoEditor.putString("plato_nombre", info.platoNombre)
                    turnoEditor.putString("plato_jornada", info.jornada)
                    turnoEditor.putInt("plato_id", info.idPlato)
                    platoEncontrado = true
                    Log.d(TAG, "Plato sincronizado desde nube: ${info.platoNombre} (${info.jornada})")
                }
            }

            // 2. Componentes asignados: agrupar por UID y Servicio para que Desayuno, Almuerzo y Merienda mantengan sus propios componentes
            val misAsignacionesArray = org.json.JSONArray()
            val equipoSyncSede = mutableListOf<com.example.movilmanupuladora.ui.manipuladora.NotificacionesManipuladoraManager.AsignacionEquipoSync>()
            val miUidActual = sessionMgr.getUserId()
            val miCorreoActual = sessionMgr.getUserEmail()?.trim()?.lowercase().orEmpty()
            val miNombreActual = sessionMgr.getUserName()?.trim()?.lowercase().orEmpty()
            val sedePorUid = ManipuladorasManager.obtenerManipuladoras()
                .filter { it.idUsuario > 0 && (it.idSede ?: 0) > 0 }
                .associate { it.idUsuario to (it.idSede ?: 0) }
            val turnosComp = turnos.filter {
                val nom = it.obtenerNombreReal().orEmpty()
                nom.startsWith(PREFIX_COMP_V2) || nom.startsWith(PREFIX_COMP)
            }
            val parsedPorClave = mutableMapOf<String, CompTurnoInfo>()

            for (t in turnosComp) {
                val nom = t.obtenerNombreReal().orEmpty()
                val parsed: CompTurnoInfo? = if (nom.startsWith(PREFIX_COMP_V2)) {
                    val parts = nom.removePrefix(PREFIX_COMP_V2).split(":", limit = 6)
                    if (parts.size >= 6) {
                        val sedeTag = parts[0].trim().toIntOrNull() ?: 0
                        val fechaTag = parts[1].trim()
                        val uid = parts[2].trim().toIntOrNull()
                        if (uid != null && fechaTag == hoyCompacta && (idSedeActual <= 0 || sedeTag == idSedeActual)) {
                            val servTag = codigoAServicio(parts[3])
                            val estado = when (parts[4].trim()) {
                                "1" -> PreparacionEstadoManager.ESTADO_EN_PROCESO
                                "2" -> PreparacionEstadoManager.ESTADO_FINALIZADA
                                else -> PreparacionEstadoManager.ESTADO_POR_HACER
                            }
                            val comp = parts[5].trim()
                            CompTurnoInfo(t, uid, servTag, estado, comp, isV2 = true)
                        } else null
                    } else null
                } else {
                    val raw = nom.removePrefix(PREFIX_COMP)
                    val parts = raw.split(":")
                    if (parts.size >= 3) {
                        val uid = parts[0].trim().toIntOrNull()
                        val sedeUid = if (uid != null) sedePorUid[uid] else null
                        if (uid != null && (idSedeActual <= 0 || sedeUid == idSedeActual)) {
                            var estado: String
                            var comp: String
                            val servTag = when {
                                parts.size >= 4 && parts[1].contains("almuerzo", ignoreCase = true) -> "Almuerzo"
                                parts.size >= 4 && parts[1].contains("merienda", ignoreCase = true) -> "Merienda"
                                parts.size >= 4 && parts[1].contains("desayuno", ignoreCase = true) -> "Desayuno"
                                t.observaciones?.contains("almuerzo", ignoreCase = true) == true -> "Almuerzo"
                                t.observaciones?.contains("merienda", ignoreCase = true) == true -> "Merienda"
                                else -> "Desayuno"
                            }
                            if (parts.size >= 4) {
                                estado = when (parts[2].trim()) {
                                    "1" -> PreparacionEstadoManager.ESTADO_EN_PROCESO
                                    "2" -> PreparacionEstadoManager.ESTADO_FINALIZADA
                                    else -> PreparacionEstadoManager.ESTADO_POR_HACER
                                }
                                comp = parts.subList(3, parts.size).joinToString(":").trim()
                                CompTurnoInfo(t, uid, servTag, estado, comp, isV2 = false)
                            } else {
                                val p1 = parts[1].trim()
                                val p2 = parts.subList(2, parts.size).joinToString(":").trim()
                                if (p1 == "0" || p1 == "1" || p1 == "2") {
                                    estado = when (p1) {
                                        "1" -> PreparacionEstadoManager.ESTADO_EN_PROCESO
                                        "2" -> PreparacionEstadoManager.ESTADO_FINALIZADA
                                        else -> PreparacionEstadoManager.ESTADO_POR_HACER
                                    }
                                    comp = p2
                                } else {
                                    comp = p1
                                    estado = when {
                                        p2.contains("proceso", ignoreCase = true) -> PreparacionEstadoManager.ESTADO_EN_PROCESO
                                        p2.contains("final", ignoreCase = true) -> PreparacionEstadoManager.ESTADO_FINALIZADA
                                        else -> PreparacionEstadoManager.ESTADO_POR_HACER
                                    }
                                }
                                CompTurnoInfo(t, uid, servTag, estado, comp, isV2 = false)
                            }
                        } else null
                    } else null
                }

                if (parsed != null && parsed.comp.isNotBlank()) {
                    val key = "${parsed.uid}:${parsed.servTag}:${parsed.comp.lowercase()}"
                    val actual = parsedPorClave[key]
                    val reemplazar = actual == null ||
                        (parsed.isV2 && !actual.isV2) ||
                        (parsed.isV2 == actual.isV2 && (t.obtenerIdReal() ?: 0) > (actual.turno.obtenerIdReal() ?: 0))
                    if (reemplazar) {
                        parsedPorClave[key] = parsed
                    }
                }
            }

            val fechaHoySync = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            val claveCleanHoy = "clean_v3_$fechaHoySync"
            val asigPrefsSync = context.getSharedPreferences("ASIGNACIONES_PAE", Context.MODE_PRIVATE)
            if (asigPrefsSync.getString("ultima_fecha_comp", "") != claveCleanHoy) {
                val edAsigClean = asigPrefsSync.edit()
                asigPrefsSync.all.keys.filter {
                    it.startsWith("comp_") ||
                        it.startsWith("asig_${fechaHoySync}_") ||
                        it.startsWith("asig_uid_${fechaHoySync}_") ||
                        it.startsWith("asig_correo_${fechaHoySync}_") ||
                        it.startsWith("asig_pool_${fechaHoySync}_") ||
                        it.startsWith("asig_deis_${fechaHoySync}_")
                }.forEach { edAsigClean.remove(it) }
                edAsigClean.putString("ultima_fecha_comp", claveCleanHoy)
                edAsigClean.remove("mis_asignaciones_json")
                edAsigClean.apply()

                jefaPrefs.all.keys.filter { it.startsWith("comp_") }.forEach { jefaEditor.remove(it) }
            }

            for (info in parsedPorClave.values) {
                val t = info.turno
                val uid = info.uid
                val servTurno = info.servTag
                val estado = info.estado
                val comp = info.comp

                if (uid > 0 && comp.isNotBlank()) {
                    val obs = t.observaciones ?: ""
                    val obsParts = obs.split("#")
                    val obsCorreo = if (obsParts.isNotEmpty() && obsParts[0].contains("@")) obsParts[0].trim() else ""
                    val obsNombre = if (obsParts.size > 1 && obsParts[1].isNotBlank()) obsParts[1].trim() else ""

                    val rolSession = sessionMgr.getUserRole()?.lowercase() ?: ""
                    val emailSession = sessionMgr.getUserEmail()?.lowercase() ?: ""
                    val uidSession = sessionMgr.getUserId()

                    val esJefaTurno = LoginActivity.esUsuarioJefa(null, obsCorreo) ||
                            obsNombre.contains("jefa", true) ||
                            obsNombre.contains("jefe", true) ||
                            (rolSession.contains("jef") && (uid == uidSession || (obsCorreo.isNotBlank() && obsCorreo.equals(emailSession, true))))

                    val obsFechaGeneral = (if (obsParts.size > 6 && obsParts[6].isNotBlank()) obsParts[6].trim() else "")
                        .ifBlank { t.fecha?.take(10).orEmpty() }
                    if (obsFechaGeneral.isNotBlank() && obsFechaGeneral != fechaHoySync) {
                        val obsJornadaHist = if (obsParts.size > 5 && obsParts[5].isNotBlank()) obsParts[5].trim() else ""
                        val sKeyHist = if (servTurno.isNotBlank()) servTurno else when {
                            obsJornadaHist.contains("almuerzo", ignoreCase = true) -> "Almuerzo"
                            obsJornadaHist.contains("merienda", ignoreCase = true) -> "Merienda"
                            else -> "Desayuno"
                        }
                        asigPrefsSync.edit()
                            .putString("asig_${obsFechaGeneral}_${sKeyHist}_$comp", obsNombre.ifBlank { "Manipuladora" })
                            .putInt("asig_uid_${obsFechaGeneral}_${sKeyHist}_$comp", uid)
                            .apply()
                        continue
                    }

                    if (esJefaTurno) {
                        val nombreJ = if (obsNombre.isNotBlank()) obsNombre else (sessionMgr.getUserName() ?: "Jefa de Cocina")
                        val correoJ = if (obsCorreo.isNotBlank()) obsCorreo else emailSession
                        jefaEditor.putString("comp_jefa", comp)
                        jefaEditor.putString("comp_uid_$uid", comp)
                        PreparacionEstadoManager.guardarEstado(
                            context = context,
                            persona = nombreJ,
                            componente = comp,
                            estado = estado,
                            correo = correoJ
                        )
                        Log.d(TAG, "Componente Jefa sincronizado: $comp ($estado) para $nombreJ")
                    } else {
                        val obsJornada = if (obsParts.size > 5 && obsParts[5].isNotBlank()) obsParts[5].trim() else ""
                        val obsFecha = if (obsParts.size > 6 && obsParts[6].isNotBlank()) obsParts[6].trim() else ""

                        val manip = listaManip.firstOrNull { it.idUsuario == uid || it.id == uid }
                        val manipNombre = if (obsNombre.isNotBlank()) obsNombre else (manip?.nombre ?: jefaPrefs.getString("manip_nombre_uid_$uid", "Manipuladora") ?: "Manipuladora")
                        val manipCorreo = if (obsCorreo.isNotBlank()) obsCorreo else (manip?.correo ?: jefaPrefs.getString("manip_correo_uid_$uid", "") ?: "")

                        val normNombre = normalizar(manipNombre)
                        jefaEditor.putString("comp_$normNombre", comp)
                        jefaEditor.putString("comp_${servTurno}_$normNombre", comp)

                        val primerNombre = manipNombre.trim().split(" ").firstOrNull() ?: ""
                        if (primerNombre.isNotBlank()) {
                            jefaEditor.putString("comp_" + normalizar(primerNombre), comp)
                            jefaEditor.putString("comp_${servTurno}_" + normalizar(primerNombre), comp)
                        }

                        if (manipCorreo.isNotBlank()) {
                            val keyCorreo = "comp_correo_" + normalizar(manipCorreo)
                            jefaEditor.putString(keyCorreo, comp)
                            jefaEditor.putString("comp_correo_${servTurno}_" + normalizar(manipCorreo), comp)
                        }

                        jefaEditor.putString("comp_uid_$uid", comp)
                        jefaEditor.putString("comp_uid_${servTurno}_$uid", comp)
                        jefaEditor.putString("manip_nombre_uid_$uid", manipNombre)
                        jefaEditor.putString("manip_correo_uid_$uid", manipCorreo)

                        // Guardar también en SharedPreferences ASIGNACIONES_PAE para que cualquier vista lo encuentre
                        try {
                            val asigPrefs = context.getSharedPreferences("ASIGNACIONES_PAE", Context.MODE_PRIVATE)
                            val asigEd = asigPrefs.edit()
                            val fechaHoySync = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                            val fKey = if (obsFecha.isNotBlank()) obsFecha else fechaHoySync
                            val sKey = if (servTurno.isNotBlank()) servTurno else when {
                                obsJornada.contains("almuerzo", ignoreCase = true) -> "Almuerzo"
                                obsJornada.contains("merienda", ignoreCase = true) -> "Merienda"
                                else -> "Desayuno"
                            }

                            if (manipCorreo.isNotBlank()) {
                                val normC = normalizar(manipCorreo)
                                asigEd.putString("comp_correo_$normC", comp)
                                asigEd.putString("comp_correo_${sKey}_$normC", comp)
                                asigEd.putString("asig_correo_${fKey}_${sKey}_$comp", manipCorreo)
                            }
                            asigEd.putString("comp_uid_$uid", comp)
                            asigEd.putString("comp_uid_${sKey}_$uid", comp)
                            asigEd.putString("comp_nombre_$normNombre", comp)
                            asigEd.putString("comp_nombre_${sKey}_$normNombre", comp)
                            asigEd.putString("asig_${fKey}_${sKey}_$comp", manipNombre)
                            asigEd.putInt("asig_uid_${fKey}_${sKey}_$comp", uid)

                            // Mapeo directo explícito para Pool Gómez y Deisy
                            if (manipCorreo.contains("pool", true) || manipNombre.contains("pool", true) || uid == 21) {
                                asigEd.putString("comp_pool", comp)
                                asigEd.putString("comp_pool_$sKey", comp)
                                asigEd.putString("comp_uid_21", comp)
                                asigEd.putString("comp_uid_${sKey}_21", comp)
                                asigEd.putString("asig_pool_${fKey}_$sKey", comp)
                            }
                            if (manipCorreo.contains("deis", true) || manipNombre.contains("deis", true) || uid == 24) {
                                asigEd.putString("comp_deis", comp)
                                asigEd.putString("comp_deis_$sKey", comp)
                                asigEd.putString("comp_uid_24", comp)
                                asigEd.putString("comp_uid_${sKey}_24", comp)
                                asigEd.putString("asig_deis_${fKey}_$sKey", comp)
                            }

                            asigEd.apply()
                        } catch (_: Exception) { }

                        PreparacionEstadoManager.guardarEstado(
                            context = context,
                            persona = manipNombre,
                            componente = comp,
                            estado = estado,
                            correo = manipCorreo
                        )

                        val esMia = (miUidActual > 0 && uid == miUidActual) ||
                            (miCorreoActual.isNotBlank() && manipCorreo.equals(miCorreoActual, ignoreCase = true)) ||
                            (miNombreActual.isNotBlank() && normalizar(manipNombre) == normalizar(miNombreActual))
                        if (esMia) {
                            misAsignacionesArray.put(
                                org.json.JSONObject().apply {
                                    put("servicio", servTurno)
                                    put("componente", comp)
                                    put("estado", estado)
                                }
                            )
                        }

                        val platoServ = SessionManager(context).getPlatoServicio(context, servTurno).orEmpty()
                        equipoSyncSede.add(
                            com.example.movilmanupuladora.ui.manipuladora.NotificacionesManipuladoraManager.AsignacionEquipoSync(
                                servicio = servTurno,
                                plato = platoServ,
                                componente = comp,
                                estado = estado,
                                esMia = esMia
                            )
                        )

                        Log.d(TAG, "Componente de $manipNombre (uid=$uid, correo=$manipCorreo, serv=$servTurno) sincronizado: $comp ($estado)")
                    }
                }
            }

            context.getSharedPreferences("ASIGNACIONES_PAE", Context.MODE_PRIVATE).edit()
                .putString("mis_asignaciones_json", misAsignacionesArray.toString())
                .apply()

            if (equipoSyncSede.isNotEmpty()) {
                ultimoEquipoSyncSede = equipoSyncSede.toList()
                com.example.movilmanupuladora.ui.manipuladora.NotificacionesManipuladoraManager
                    .evaluarEventosDesdeSincronizacion(context, equipoSyncSede)

                val rolJefa = sessionMgr.getUserRole()?.lowercase().orEmpty()
                if (rolJefa.contains("jefa") || rolJefa.contains("jefe")) {
                    val fechaHoyFin = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                    val prefsFin = context.getSharedPreferences("PLATO_FINALIZADO_PREFS", Context.MODE_PRIVATE)
                    val porServicio = equipoSyncSede
                        .filter { it.componente.isNotBlank() && !it.componente.equals("Sin asignar", ignoreCase = true) }
                        .groupBy { it.servicio.ifBlank { "Desayuno" } }
                    for ((serv, itemsServ) in porServicio) {
                        if (itemsServ.isNotEmpty() && itemsServ.all { it.estado.contains("finaliz", ignoreCase = true) }) {
                            val platoServ = itemsServ.firstOrNull { it.plato.isNotBlank() }?.plato
                                ?: sessionMgr.getPlatoServicio(context, serv)?.takeIf { it.isNotBlank() }
                                ?: sessionMgr.getPlatoJefa(context).takeIf { it.isNotBlank() }
                                ?: "Menú del día"
                            val sedeNom = sessionMgr.getSedeNombre()?.takeIf { it.isNotBlank() } ?: "Sede"
                            val claveLocalNotif = "plato_fin_jefa_local_${idSedeActual}_${fechaHoyFin}_${serv.lowercase()}"
                            if (!prefsFin.getBoolean(claveLocalNotif, false)) {
                                com.example.movilmanupuladora.ui.manipuladora_Jefe.NotificacionesJefaManager.agregarNotificacionSede(
                                    context = context,
                                    titulo = "Plato finalizado - $serv ($sedeNom)",
                                    mensaje = "Todos los componentes del plato \"$platoServ\" ($serv) han sido finalizados.",
                                    categoria = "Preparaciones"
                                )
                                prefsFin.edit().putBoolean(claveLocalNotif, true).apply()
                            }
                            val claveFin = "plato_fin_notif_${idSedeActual}_${fechaHoyFin}_${serv.lowercase()}"
                            if (!prefsFin.getBoolean(claveFin, false)) {
                                verificarYNotificarPlatoFinalizado(
                                    context = context,
                                    componente = itemsServ.first().componente,
                                    sincronizarAntes = false
                                )
                            }
                        }
                    }
                }
            }

            // 3. Asistencia de estudiantes compartida en tiempo real (SOLO de la fecha actual, sin arrastrar días anteriores)
            val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            val claveCleanAsist = "clean_asist_v1_${fechaHoy}_${sessionMgr.getUserId()}"
            if (!asigPrefsSync.getBoolean(claveCleanAsist, false)) {
                AsistenciaManager.limpiarFecha(context, fechaHoy)
                asigPrefsSync.edit().putBoolean(claveCleanAsist, true).apply()
            }

            // Sincronizar asistencia de HOY desde /api/asistencia-diaria/ (incluyendo registros de la Jefa de esta sede)
            try {
                val resAsist = RetrofitClient.apiService.obtenerAsistenciaDiaria()
                if (resAsist.isSuccessful && resAsist.body() != null) {
                    val userIdActual = sessionMgr.getUserId()
                    val rolNorm = sessionMgr.getUserRole()?.lowercase().orEmpty()
                    val idsUsuariosSede = mutableSetOf<Int>()
                    val idsUsuariosOtraSede = mutableSetOf<Int>()

                    if (rolNorm.contains("jefa") || rolNorm.contains("jefe")) {
                        if (userIdActual > 0) idsUsuariosSede.add(userIdActual)
                    } else {
                        val sedeNomNorm = sessionMgr.getSedeNombre()?.trim()?.lowercase().orEmpty()
                        for (m in listaManip) {
                            val mid = m.idUsuario.takeIf { it > 0 } ?: m.id.takeIf { it > 0 } ?: continue
                            val mIdSede = m.idSede
                            val mSedeNom = m.sedeNombre?.trim()?.lowercase().orEmpty()
                            val coincide = (idSedeActual > 0 && mIdSede == idSedeActual) ||
                                (sedeNomNorm.isNotBlank() && mSedeNom.isNotBlank() &&
                                    (mSedeNom == sedeNomNorm || mSedeNom.contains(sedeNomNorm) || sedeNomNorm.contains(mSedeNom)))
                            val otra = (idSedeActual > 0 && mIdSede != null && mIdSede > 0 && mIdSede != idSedeActual) ||
                                (sedeNomNorm.isNotBlank() && mSedeNom.isNotBlank() && !coincide)
                            if (coincide) idsUsuariosSede.add(mid) else if (otra) idsUsuariosOtraSede.add(mid)
                        }

                        if (userIdActual > 0) idsUsuariosSede.add(userIdActual)
                    }

                    val registrosHoy = resAsist.body()!!.filter { reg ->
                        val f = reg.fecha.trim()
                        val esHoy = f.startsWith(fechaHoy) || f.replace("-0", "-").startsWith(fechaHoy.replace("-0", "-"))
                        if (!esHoy) return@filter false
                        val regUid = reg.idUsuarioManipuladora ?: reg.usuarioManipuladora
                        when {
                            regUid == null -> true
                            idsUsuariosSede.isNotEmpty() && regUid in idsUsuariosSede -> true
                            regUid in idsUsuariosOtraSede -> false
                            else -> !(rolNorm.contains("jefa") || rolNorm.contains("jefe"))
                        }
                    }
                    val ultimosHoy = registrosHoy
                        .groupBy { it.obtenerIdGradoReal() }
                        .mapValues { (_, items) -> items.maxByOrNull { it.obtenerIdReal() ?: 0 }!! }
                    val idsSec = setOf(11, 21, 22, 23, 24, 25)
                    var primHoy = 0
                    var secHoy = 0
                    for ((gid, reg) in ultimosHoy) {
                        if (gid in idsSec) secHoy += reg.ninosPresentes
                        else primHoy += reg.ninosPresentes
                    }
                    val totHoy = primHoy + secHoy
                    if (totHoy > 0) {
                        AsistenciaManager.sincronizarFechaDesdeBackend(
                            context,
                            fechaHoy,
                            ultimosHoy.mapValues { it.value.ninosPresentes }
                        )
                        Log.d(TAG, "Asistencia de hoy sincronizada desde /api/asistencia-diaria/ (sede=$idSedeActual): Prim=$primHoy, Sec=$secHoy")
                    } else if (idsUsuariosSede.isNotEmpty()) {
                        // El backend confirmó que hoy no hay asistencia para este usuario/sede.
                        AsistenciaManager.limpiarFecha(context, fechaHoy)
                        Log.d(TAG, "Asistencia de hoy sincronizada en cero (sede=$idSedeActual)")
                    }
                }
            } catch (_: Exception) { }

            jefaEditor.putBoolean("componentes_asignados_guardados", true)
            jefaEditor.apply()
            turnoEditor.apply()

            return@withLock platoEncontrado
        } catch (e: Exception) {
            Log.e(TAG, "Error sincronizando preparaciones: ${e.message}")
            return@withLock false
        }
        }
    }

    /**
     * Guarda en un solo lote atómico el plato seleccionado y las asignaciones de componentes de todo el equipo
     * realizando una sola lectura previa de turnos en el backend.
     */
    suspend fun guardarPlatoYAsignacionesCompleto(
        context: Context,
        nombreMenu: String,
        idPlato: Int?,
        jornada: String,
        asignaciones: List<AsignacionItem>
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val sessionMgr = SessionManager(context)
            sessionMgr.savePlatoSeleccionado(nombreMenu, idPlato)

            val jefaPrefs = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            val turnoPrefs = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            val jefaEditor = jefaPrefs.edit()
            val turnoEditor = turnoPrefs.edit()

            jefaEditor.putString("plato_actual", nombreMenu)
            jefaEditor.putString("jornada", jornada)
            turnoEditor.putString("plato_nombre", nombreMenu)
            turnoEditor.putString("plato_jornada", jornada)
            turnoEditor.putInt("plato_id", idPlato ?: -1)

            for (a in asignaciones) {
                val comp = a.componente ?: ""
                val normNombre = normalizar(a.nombre)
                jefaEditor.putString("comp_$normNombre", comp)

                val primerNombre = a.nombre.trim().split(" ").firstOrNull() ?: ""
                if (primerNombre.isNotBlank()) {
                    jefaEditor.putString("comp_" + normalizar(primerNombre), comp)
                }
                if (a.correo.isNotBlank()) {
                    val keyCorreo = "comp_correo_" + normalizar(a.correo)
                    jefaEditor.putString(keyCorreo, comp)
                }
                if (a.idUsuario > 0) {
                    jefaEditor.putString("comp_uid_${a.idUsuario}", comp)
                    jefaEditor.putString("manip_nombre_uid_${a.idUsuario}", a.nombre)
                    jefaEditor.putString("manip_correo_uid_${a.idUsuario}", a.correo)
                }
                val rolSession = sessionMgr.getUserRole()?.lowercase() ?: ""
                val emailSession = sessionMgr.getUserEmail()?.lowercase() ?: ""
                val uidSession = sessionMgr.getUserId()
                val esJefaAsignada = LoginActivity.esUsuarioJefa(null, a.correo) ||
                        a.nombre.contains("jefa", true) ||
                        a.nombre.contains("jefe", true) ||
                        (rolSession.contains("jef") && (a.idUsuario == uidSession || (a.correo.isNotBlank() && a.correo.equals(emailSession, true))))

                if (esJefaAsignada) {
                    jefaEditor.putString("comp_jefa", comp)
                }
                PreparacionEstadoManager.guardarEstado(
                    context = context,
                    persona = a.nombre,
                    componente = comp,
                    estado = a.estado,
                    correo = a.correo
                )
            }
            jefaEditor.putBoolean("componentes_asignados_guardados", true)
            jefaEditor.apply()
            turnoEditor.apply()

            // Sincronizar en la nube con UNA sola llamada GET inicial
            SessionManager.getToken(context)
            ultimaSyncBackendMs = 0L
            val res = RetrofitClient.apiService.obtenerTurnos()
            if (res.isSuccessful && res.body() != null) {
                val todosTurnos = res.body()!!

                // 1. Guardar o actualizar plato con aislamiento por sede y fecha compacta (<= 50 chars)
                val servLimpio = when {
                    jornada.contains("almuerzo", ignoreCase = true) -> "Almuerzo"
                    jornada.contains("merienda", ignoreCase = true) -> "Merienda"
                    else -> "Desayuno"
                }
                val idSedeGuardado = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr).coerceAtLeast(0)
                val hoyCompacta = fechaCompactaHoy()
                val servCode = servicioACodigo(servLimpio)
                val prefixPlatoV2 = "$PREFIX_PLATO_V2$idSedeGuardado:$hoyCompacta:$servCode:${idPlato ?: -1}#"
                val maxPlatoLen = (50 - prefixPlatoV2.length).coerceAtLeast(1)
                val tagPlato = "$prefixPlatoV2${nombreMenu.trim().take(maxPlatoLen)}"

                val existentePlato = todosTurnos.firstOrNull { t ->
                    val nom = t.obtenerNombreReal().orEmpty()
                    if (!nom.startsWith(PREFIX_PLATO_V2)) return@firstOrNull false
                    val p = nom.removePrefix(PREFIX_PLATO_V2).split(":", limit = 4)
                    p.size >= 4 &&
                        (p[0].trim().toIntOrNull() ?: 0) == idSedeGuardado &&
                        p[1].trim() == hoyCompacta &&
                        p[2].trim().equals(servCode, ignoreCase = true)
                }

                val obsSedeTag = if (idSedeGuardado > 0) "[SEDE:$idSedeGuardado]" else ""
                val idP = existentePlato?.obtenerIdReal()
                val fechaHoyObs = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

                coroutineScope {
                    // Plato en paralelo
                    launch {
                        if (idP != null) {
                            runCatching {
                                RetrofitClient.apiService.patchTurno(idP, mapOf("nombre_turno" to tagPlato))
                            }
                        } else {
                            runCatching {
                                RetrofitClient.apiService.crearTurno(
                                    Turno(nombreTurno = tagPlato, horaInicio = "06:00:00", horaFin = "14:00:00")
                                )
                            }
                        }
                    }

                    // 2. Limpiar turnos anteriores de este servicio/sede o días previos de esta sede y guardar los nuevos EN PARALELO
                    val tagsDeseados = mutableSetOf<String>()
                    val asignacionesConUid = asignaciones.map { a ->
                        val uidFinal = if (a.idUsuario > 0) a.idUsuario else {
                            val m = ManipuladorasManager.obtenerManipuladoras().firstOrNull {
                                it.correo.equals(a.correo, true) || it.nombre.equals(a.nombre, true)
                            }
                            when {
                                m != null && m.idUsuario > 0 -> m.idUsuario
                                a.correo.contains("pool", true) || a.nombre.contains("pool", true) -> 21
                                a.correo.contains("deis", true) || a.nombre.contains("deis", true) -> 24
                                a.correo.contains("andrea", true) || a.nombre.contains("andrea", true) -> 20
                                a.correo.contains("andres", true) || a.nombre.contains("andres", true) -> 30
                                else -> 20 + asignaciones.indexOf(a)
                            }
                        }
                        uidFinal to a
                    }

                    val sedePorUid = ManipuladorasManager.obtenerManipuladoras()
                        .filter { it.idUsuario > 0 && (it.idSede ?: 0) > 0 }
                        .associate { it.idUsuario to (it.idSede ?: 0) }
                    val uidsEnAsignacion = asignacionesConUid.map { it.first }.toSet()

                    // Eliminar turnos de esta sede+servicio (hoy) o de días anteriores de esta sede
                    val turnosServicioExistentes = todosTurnos.filter { t ->
                        val nom = t.obtenerNombreReal().orEmpty()
                        when {
                            nom.startsWith(PREFIX_COMP_V2) -> {
                                val p = nom.removePrefix(PREFIX_COMP_V2).split(":", limit = 6)
                                if (p.size < 6) return@filter false
                                val sedeT = p[0].trim().toIntOrNull() ?: 0
                                val fechaT = p[1].trim()
                                val servT = p[3].trim()
                                val mismaSede = (idSedeGuardado <= 0 && sedeT == 0) || sedeT == idSedeGuardado
                                mismaSede && (fechaT != hoyCompacta || servT.equals(servCode, ignoreCase = true))
                            }
                            nom.startsWith(PREFIX_COMP) && nom.contains(":$servLimpio:") -> {
                                val uidT = nom.removePrefix(PREFIX_COMP).split(":").firstOrNull()?.trim()?.toIntOrNull()
                                val sedeT = if (uidT != null) sedePorUid[uidT] else null
                                (uidT != null && uidsEnAsignacion.contains(uidT)) ||
                                    idSedeGuardado <= 0 || sedeT == null || sedeT == idSedeGuardado
                            }
                            else -> false
                        }
                    }
                    val existentesPorTag = mutableMapOf<String, MutableList<Turno>>()
                    for (ex in turnosServicioExistentes) {
                        val nom = ex.obtenerNombreReal().orEmpty()
                        existentesPorTag.getOrPut(nom) { mutableListOf() }.add(ex)
                    }

                    for ((uidFinal, a) in asignacionesConUid) {
                        if (a.componente.isNullOrBlank()) continue
                        val estadoCode = when {
                            a.estado.contains("proceso", ignoreCase = true) -> "1"
                            a.estado.contains("final", ignoreCase = true) -> "2"
                            else -> "0"
                        }
                        val prefixBase = "$PREFIX_COMP_V2$idSedeGuardado:$hoyCompacta:$uidFinal:$servCode:$estadoCode:"
                        val maxCompLen = (50 - prefixBase.length).coerceAtLeast(8)
                        val compLimpio = a.componente.trim().take(maxCompLen)
                        val tagComp = "$prefixBase$compLimpio"
                        tagsDeseados.add(tagComp)

                        if (existentesPorTag[tagComp].isNullOrEmpty()) {
                            launch {
                                runCatching {
                                    RetrofitClient.apiService.crearTurno(
                                        Turno(nombreTurno = tagComp.take(50), horaInicio = "06:00:00", horaFin = "14:00:00")
                                    )
                                }
                            }
                        }
                    }

                    // Borrar turnos sobrantes o duplicados de este servicio
                    for ((nom, listaEx) in existentesPorTag) {
                        val aBorrar = if (tagsDeseados.contains(nom)) listaEx.drop(1) else listaEx
                        for (ex in aBorrar) {
                            val idC = ex.obtenerIdReal() ?: continue
                            launch { runCatching { RetrofitClient.apiService.eliminarTurno(idC) } }
                        }
                    }
                }
                ultimaSyncBackendMs = 0L
                Log.d(TAG, "Asignaciones ($servLimpio, sede=$idSedeGuardado, fecha=$hoyCompacta) y plato guardados en nube")
                return@withContext true
            }
            return@withContext false
        } catch (e: Exception) {
            Log.e(TAG, "Error en guardarPlatoYAsignacionesCompleto: ${e.message}")
            return@withContext false
        }
    }

    /**
     * Guarda la asistencia del día en la nube a través del canal común de Turnos
     * para asegurar disponibilidad inmediata en todos los móviles.
     */
    suspend fun guardarAsistenciaEnNube(
        context: Context,
        primaria: Int,
        secundaria: Int,
        total: Int,
        jornada: String = "MANANA"
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            SessionManager.getToken(context)
            val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            val tag = "$PREFIX_ASIST$primaria:$secundaria:$total:$fechaHoy:$jornada"

            val detalle = AsistenciaManager.obtenerDetalleGradosHoy(context)
            val obsDetalle = if (detalle.isNotEmpty()) {
                detalle.entries.joinToString(";") { "${it.key}=${it.value}" }
            } else ""

            val res = RetrofitClient.apiService.obtenerTurnos()
            if (res.isSuccessful && res.body() != null) {
                val turnosAsist = res.body()!!.filter { it.obtenerNombreReal()?.startsWith(PREFIX_ASIST) == true }

                val turnoHoy = turnosAsist.firstOrNull { t ->
                    val p = t.obtenerNombreReal()!!.removePrefix(PREFIX_ASIST).split(":")
                    p.size >= 4 && (p[3].trim() == fechaHoy || p[3].trim().replace("-0", "-") == fechaHoy.replace("-0", "-"))
                } ?: turnosAsist.maxByOrNull { it.obtenerIdReal() ?: 0 }

                val maxId = turnoHoy?.obtenerIdReal()
                if (maxId != null) {
                    var patchRes = try {
                        RetrofitClient.apiService.patchTurno(maxId, mapOf("nombre_turno" to tag, "observaciones" to obsDetalle))
                    } catch (_: Exception) { null }

                    if (patchRes == null || !patchRes.isSuccessful) {
                        try {
                            RetrofitClient.apiService.patchTurno(maxId, mapOf("nombre_turno" to tag))
                        } catch (_: Exception) { }
                    }
                } else {
                    var postRes = try {
                        RetrofitClient.apiService.crearTurno(Turno(nombreTurno = tag, horaInicio = "06:00:00", horaFin = "14:00:00", observaciones = obsDetalle))
                    } catch (_: Exception) { null }

                    if (postRes == null || !postRes.isSuccessful) {
                        try {
                            RetrofitClient.apiService.crearTurno(Turno(nombreTurno = tag, horaInicio = "06:00:00", horaFin = "14:00:00"))
                        } catch (_: Exception) { }
                    }
                }
                // Sincronizar también cualquier otro turno duplicado para consistencia total
                for (otro in turnosAsist) {
                    val otroId = otro.obtenerIdReal()
                    if (otroId != null && otroId != maxId) {
                        try {
                            RetrofitClient.apiService.patchTurno(otroId, mapOf("nombre_turno" to tag))
                        } catch (_: Exception) { }
                    }
                }
                Log.d(TAG, "Asistencia guardada en Turnos en la nube: $tag")
                return@withContext true
            } else {
                Log.e(TAG, "Error al obtener turnos en guardarAsistenciaEnNube: HTTP ${res.code()}")
                return@withContext false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando asistencia en turnos: ${e.message}")
            return@withContext false
        }
    }

    /**
     * Guarda el plato seleccionado en el backend para que todos los dispositivos lo reciban.
     */
    suspend fun guardarPlatoSeleccionado(
        context: Context,
        nombrePlato: String,
        idPlato: Int?,
        jornada: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val sessionMgr = SessionManager(context)
            sessionMgr.savePlatoSeleccionado(nombrePlato, idPlato)
            context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE).edit()
                .putString("plato_actual", nombrePlato)
                .putString("jornada", jornada)
                .apply()
            context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE).edit()
                .putString("plato_nombre", nombrePlato)
                .putString("plato_jornada", jornada)
                .putInt("plato_id", idPlato ?: -1)
                .apply()

            val tag = "$PREFIX_PLATO${nombrePlato.trim().take(30)}#${jornada.trim()}#${idPlato ?: -1}"
            val res = RetrofitClient.apiService.obtenerTurnos()
            if (res.isSuccessful && res.body() != null) {
                val idSedeSel = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
                val obsSedeSel = if (idSedeSel > 0) "[SEDE:$idSedeSel]" else ""
                val existente = res.body()!!
                    .filter {
                        if (it.obtenerNombreReal()?.startsWith(PREFIX_PLATO) != true) return@filter false
                        val s = Regex("\\[SEDE:(\\d+)\\]").find(it.observaciones.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
                        idSedeSel <= 0 || s == idSedeSel
                    }
                    .maxByOrNull { it.obtenerIdReal() ?: 0 }
                val idT = existente?.obtenerIdReal()
                if (idT != null) {
                    val patchMap = if (obsSedeSel.isNotEmpty()) {
                        mapOf("nombre_turno" to tag, "observaciones" to obsSedeSel)
                    } else {
                        mapOf("nombre_turno" to tag)
                    }
                    RetrofitClient.apiService.patchTurno(idT, patchMap)
                } else {
                    RetrofitClient.apiService.crearTurno(Turno(nombreTurno = tag, observaciones = obsSedeSel.ifEmpty { null }))
                }
                Log.d(TAG, "Plato guardado exitosamente en nube: $tag")
                return@withContext true
            }
            return@withContext false
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando plato en backend: ${e.message}")
            return@withContext false
        }
    }

    /**
     * Guarda el plato para un servicio específico (Desayuno, Almuerzo, Merienda).
     * Si este mismo plato estaba seleccionado en otro servicio, lo desasigna de dicho servicio.
     * Si otro plato estaba asignado a este servicio, lo reemplaza.
     */
    private val syncScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )

    fun guardarPlatoServicioAsync(
        context: Context,
        servicio: String,
        nombrePlato: String,
        idPlato: Int?,
        fecha: String? = null,
        estadoMenu: String = "Aprobado"
    ) {
        val appCtx = context.applicationContext
        syncScope.launch {
            try {
                guardarPlatoServicio(appCtx, servicio, nombrePlato, idPlato, fecha, estadoMenu)
            } catch (_: Exception) { }
        }
    }

    suspend fun guardarPlatoServicio(
        context: Context,
        servicio: String,
        nombrePlato: String,
        idPlato: Int?,
        fecha: String? = null,
        estadoMenu: String = "Aprobado"
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val sessionMgr = SessionManager(context)
            val servCapitalizado = when (servicio.lowercase()) {
                "desayuno" -> "Desayuno"
                "almuerzo" -> "Almuerzo"
                "merienda" -> "Merienda"
                else -> servicio.replaceFirstChar { it.uppercase() }
            }
            val servKey = servCapitalizado.lowercase()

            // 1. Si este plato estaba asignado en otro servicio para esta fecha, desasignarlo de allí
            val otrosServicios = listOf("Desayuno", "Almuerzo", "Merienda").filter { !it.equals(servCapitalizado, ignoreCase = true) }
            for (otro in otrosServicios) {
                val platoOtro = if (!fecha.isNullOrBlank()) {
                    sessionMgr.getPlatoDiaServicio(context, fecha, otro)
                } else {
                    sessionMgr.getPlatoServicio(context, otro)
                }
                if (platoOtro != null && platoOtro.trim().equals(nombrePlato.trim(), ignoreCase = true)) {
                    if (!fecha.isNullOrBlank()) {
                        sessionMgr.desasignarPlatoDiaServicio(context, fecha, otro)
                    } else {
                        sessionMgr.desasignarPlatoServicio(context, otro)
                    }
                }
            }

            // 2. Guardar en SharedPreferences y SessionManager
            if (!fecha.isNullOrBlank()) {
                sessionMgr.savePlatoDiaServicio(context, fecha, servCapitalizado, nombrePlato, idPlato)
            } else {
                sessionMgr.savePlatoServicio(context, servCapitalizado, nombrePlato, idPlato)
            }
            sessionMgr.savePlatoSeleccionado(nombrePlato, idPlato)

            val jefaPrefs = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            val turnoPrefs = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)

            jefaPrefs.edit()
                .putString("plato_actual", nombrePlato)
                .putString("jornada", servCapitalizado)
                .putString("plato_$servKey", nombrePlato)
                .putInt("plato_${servKey}_id", idPlato ?: -1)
                .apply()

            turnoPrefs.edit()
                .putString("plato_nombre", nombrePlato)
                .putString("plato_jornada", servCapitalizado)
                .putInt("plato_id", idPlato ?: -1)
                .putString("plato_$servKey", nombrePlato)
                .putInt("plato_${servKey}_id", idPlato ?: -1)
                .apply()

            // 3. Persistir en la nube (backend DRF turnos + /api/menus/ para Minuta del Supervisor)
            val fechaEfectiva = if (!fecha.isNullOrBlank()) fecha else java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
            val idSedePend = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
            if (idSedePend > 0) {
                marcarMenuPendienteSync(context, idSedePend, fechaEfectiva, servKey, true)
            }
            val scopeKeyGuardado = claveScopeSede(context)
            val claveProteccion = "${scopeKeyGuardado}_${fechaEfectiva}_${servKey}"
            menusGuardandoEnCurso.compute(claveProteccion) { _, c -> (c ?: 0) + 1 }
            menusRecienGuardados[claveProteccion] = System.currentTimeMillis()
            val menuGuardado = try {
                sincronizarMenuConBackend(context, servCapitalizado, nombrePlato, idPlato, fechaEfectiva, estadoMenu)
            } finally {
                menusRecienGuardados[claveProteccion] = System.currentTimeMillis()
                menusGuardandoEnCurso.compute(claveProteccion) { _, c ->
                    val next = (c ?: 1) - 1
                    if (next > 0) next else null
                }
            }
            if (menuGuardado && idSedePend > 0) {
                marcarMenuPendienteSync(context, idSedePend, fechaEfectiva, servKey, false)
            }

            val tag = "$PREFIX_PLATO${nombrePlato.trim().take(30)}#${servCapitalizado}#${idPlato ?: -1}"
            val appCtxTurno = context.applicationContext
            syncScope.launch {
                try {
                    SessionManager.getToken(appCtxTurno)
                    val idSedeServ = SedeContratoManager.resolverIdSedeEfectivo(SessionManager(appCtxTurno))
                    val obsSedeServ = if (idSedeServ > 0) "[SEDE:$idSedeServ]" else ""
                    val res = RetrofitClient.apiService.obtenerTurnos()
                    if (res.isSuccessful && res.body() != null) {
                        val turnosPlatos = res.body()!!.filter {
                            if (it.obtenerNombreReal()?.startsWith(PREFIX_PLATO) != true) return@filter false
                            val s = Regex("\\[SEDE:(\\d+)\\]").find(it.observaciones.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
                            idSedeServ <= 0 || s == idSedeServ
                        }

                        var turnoActualizado = false
                        for (t in turnosPlatos) {
                            val raw = t.obtenerNombreReal()!!.removePrefix(PREFIX_PLATO).split("#")
                            if (raw.size > 1) {
                                val j = raw[1].trim()
                                val idT = t.obtenerIdReal() ?: continue

                                if (j.equals(servCapitalizado, ignoreCase = true)) {
                                    val patchMap = if (obsSedeServ.isNotEmpty()) {
                                        mapOf("nombre_turno" to tag, "observaciones" to obsSedeServ)
                                    } else {
                                        mapOf("nombre_turno" to tag)
                                    }
                                    RetrofitClient.apiService.patchTurno(idT, patchMap)
                                    Log.d(TAG, "Plato de $servCapitalizado actualizado en nube: $tag")
                                    turnoActualizado = true
                                    break
                                }
                            }
                        }

                        if (!turnoActualizado) {
                            RetrofitClient.apiService.crearTurno(Turno(nombreTurno = tag, observaciones = obsSedeServ.ifEmpty { null }))
                            Log.d(TAG, "Plato de $servCapitalizado creado en nube: $tag")
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "No se pudo actualizar turno de plato: ${e.message}")
                }
            }
            return@withContext menuGuardado
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando plato de servicio en backend: ${e.message}")
            return@withContext false
        }
    }

    /**
     * Registra o actualiza el menú programado en /api/menus/ para que sea visible
     * en el módulo Minuta del Supervisor (PaeVisual) para su revisión, aprobación o rechazo.
     */
    private suspend fun sincronizarMenuConBackend(
        context: Context,
        servicio: String,
        nombrePlato: String,
        idPlato: Int?,
        fecha: String,
        estadoMenu: String = "Aprobado"
    ): Boolean {
        try {
            ultimoErrorMenuSync = ""
            val sessionMgr = SessionManager(context)
            val idSede = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
            if (idSede <= 0) {
                ultimoErrorMenuSync = "idSede=$idSede inválido"
                Log.e(TAG, "sincronizarMenuConBackend abortado: idSede=$idSede")
                return false
            }

            val idInstitucion = sessionMgr.getInstitucionId()
            val idSeccion = when (servicio.lowercase()) {
                "desayuno" -> 1
                "merienda" -> 3
                else -> 2
            }
            var idJornada = if (idSeccion == 1) 3 else 5
            val ahoraJ = System.currentTimeMillis()
            if (cachedJornadasTimeMs > 0L && (ahoraJ - cachedJornadasTimeMs) < 600_000L &&
                (cachedJornadaManana > 0 || cachedJornadaTarde > 0)
            ) {
                idJornada = if (idSeccion == 1) {
                    cachedJornadaManana.takeIf { it > 0 } ?: 3
                } else {
                    cachedJornadaTarde.takeIf { it > 0 } ?: cachedJornadaManana.takeIf { it > 0 } ?: 5
                }
            } else {
                try {
                    val jRes = RetrofitClient.apiService.obtenerJornadasRaw()
                    if (jRes.isSuccessful && jRes.body() != null) {
                        val rootJ = jRes.body()!!
                        val arrJ = when {
                            rootJ.isJsonArray -> rootJ.asJsonArray
                            rootJ.isJsonObject && rootJ.asJsonObject.has("results") -> rootJ.asJsonObject.getAsJsonArray("results")
                            rootJ.isJsonObject && rootJ.asJsonObject.has("data") -> rootJ.asJsonObject.getAsJsonArray("data")
                            else -> null
                        }
                        if (arrJ != null) {
                            var jManana = 0
                            var jTarde = 0
                            var jFirst = 0
                            for (el in arrJ) {
                                if (!el.isJsonObject) continue
                                val obj = el.asJsonObject
                                val jid = if (obj.has("id_jornada") && obj.get("id_jornada").isJsonPrimitive) obj.get("id_jornada").asInt
                                else if (obj.has("id") && obj.get("id").isJsonPrimitive) obj.get("id").asInt else 0
                                val jnom = if (obj.has("nombre_jornada") && obj.get("nombre_jornada").isJsonPrimitive) obj.get("nombre_jornada").asString.lowercase()
                                else if (obj.has("nombre") && obj.get("nombre").isJsonPrimitive) obj.get("nombre").asString.lowercase() else ""
                                if (jid > 0) {
                                    if (jFirst == 0) jFirst = jid
                                    if (jManana == 0 && (jnom.contains("mañan") || jnom.contains("manan"))) jManana = jid
                                    if (jTarde == 0 && jnom.contains("tard")) jTarde = jid
                                }
                            }
                            cachedJornadaManana = jManana.takeIf { it > 0 } ?: jFirst
                            cachedJornadaTarde = jTarde.takeIf { it > 0 } ?: jManana.takeIf { it > 0 } ?: jFirst
                            cachedJornadasTimeMs = System.currentTimeMillis()
                            idJornada = if (idSeccion == 1) {
                                jManana.takeIf { it > 0 } ?: jFirst.takeIf { it > 0 } ?: 3
                            } else {
                                jTarde.takeIf { it > 0 } ?: jManana.takeIf { it > 0 } ?: jFirst.takeIf { it > 0 } ?: 5
                            }
                        }
                    }
                } catch (_: Exception) { }
            }

            val cal = java.util.Calendar.getInstance()
            try {
                val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                cal.time = sdf.parse(fecha) ?: java.util.Date()
            } catch (_: Exception) { }
            val diaSemanaIdx = when (cal.get(java.util.Calendar.DAY_OF_WEEK)) {
                java.util.Calendar.MONDAY -> 0
                java.util.Calendar.TUESDAY -> 1
                java.util.Calendar.WEDNESDAY -> 2
                java.util.Calendar.THURSDAY -> 3
                java.util.Calendar.FRIDAY -> 4
                else -> 0
            }
            val semanaMesIdx = ((cal.get(java.util.Calendar.WEEK_OF_MONTH) - 1).coerceIn(0, 3))
            val numMenuCiclo = (semanaMesIdx * 5 + diaSemanaIdx + 1).coerceIn(1, 20)

            var idContrato = SedeContratoManager.obtenerIdContrato(context)
            if (idContrato <= 0) {
                try {
                    SedeContratoManager.sincronizarSeccionesContrato(context, idSede, forzar = false)
                    idContrato = SedeContratoManager.obtenerIdContrato(context)
                } catch (_: Exception) { }
            }
            if (idContrato <= 0) {
                try {
                    val cRes = RetrofitClient.apiService.obtenerContratosRaw()
                    if (cRes.isSuccessful && cRes.body() != null) {
                        val root = cRes.body()!!
                        val arr = when {
                            root.isJsonArray -> root.asJsonArray
                            root.isJsonObject && root.asJsonObject.has("results") -> root.asJsonObject.getAsJsonArray("results")
                            root.isJsonObject && root.asJsonObject.has("data") -> root.asJsonObject.getAsJsonArray("data")
                            else -> null
                        }
                        if (arr != null) {
                            for (el in arr) {
                                if (!el.isJsonObject) continue
                                val obj = el.asJsonObject
                                val cid = if (obj.has("id_contrato") && obj.get("id_contrato").isJsonPrimitive) obj.get("id_contrato").asInt
                                else if (obj.has("id") && obj.get("id").isJsonPrimitive) obj.get("id").asInt else 0
                                val cSede = if (obj.has("id_sede") && obj.get("id_sede").isJsonPrimitive) obj.get("id_sede").asInt else 0
                                val cInst = if (obj.has("id_institucion") && obj.get("id_institucion").isJsonPrimitive) obj.get("id_institucion").asInt else 0
                                if (cid > 0 && ((cSede == idSede) || (idInstitucion > 0 && cInst == idInstitucion) || idContrato == 0)) {
                                    idContrato = cid
                                    if (cSede == idSede || (idInstitucion > 0 && cInst == idInstitucion)) break
                                }
                            }
                        }
                    }
                } catch (_: Exception) { }
            }
            if (idContrato <= 0) {
                ultimoErrorMenuSync = "Sin idContrato para sede $idSede"
                Log.e(TAG, "sincronizarMenuConBackend abortado: no se encontró idContrato para sede=$idSede")
                return false
            }

            val cupos = SedeContratoManager.obtenerCuposSede(context).takeIf { it > 0 } ?: 1
            val infoNutricional = "[SEDE:$idSede] [SEC:$idSeccion] [MENU_CICLO:$numMenuCiclo] [Elegido Jefa] $nombrePlato"
            val payload = mutableMapOf<String, Any?>(
                "id_jornada" to idJornada,
                "fecha" to fecha,
                "ninos_presentes" to cupos,
                "id_seccion" to idSeccion,
                "id_sede" to idSede,
                "estado" to estadoMenu,
                "informacion_nutricional" to infoNutricional
            )
            if (idContrato > 0) payload["id_contrato"] = idContrato
            val platosCatalogo = try { obtenerPlatosConCache(context) } catch (_: Exception) { emptyList() }
            val idPlatoValido = when {
                idPlato != null && idPlato > 0 && (platosCatalogo.isEmpty() || platosCatalogo.any { it.idPlato == idPlato }) -> idPlato
                else -> platosCatalogo.firstOrNull {
                    it.nombrePlato?.trim().equals(nombrePlato.trim(), ignoreCase = true)
                }?.idPlato
            }
            if (idPlatoValido != null && idPlatoValido > 0) payload["id_plato"] = idPlatoValido

            var idMenuExistente = 0
            var eraRechazado = false
            try {
                val mRes = RetrofitClient.apiService.obtenerMenusRaw()
                if (mRes.isSuccessful && mRes.body() != null) {
                    val root = mRes.body()!!
                    val arr = when {
                        root.isJsonArray -> root.asJsonArray
                        root.isJsonObject && root.asJsonObject.has("results") -> root.asJsonObject.getAsJsonArray("results")
                        root.isJsonObject && root.asJsonObject.has("data") -> root.asJsonObject.getAsJsonArray("data")
                        else -> null
                    }
                    if (arr != null) {
                        for (el in arr) {
                            if (!el.isJsonObject) continue
                            val obj = el.asJsonObject
                            val mFecha = if (obj.has("fecha") && obj.get("fecha").isJsonPrimitive) obj.get("fecha").asString else ""
                            val mSecRaw = if (obj.has("id_seccion") && obj.get("id_seccion").isJsonPrimitive) obj.get("id_seccion").asInt else 0
                            val mJorRaw = if (obj.has("id_jornada") && obj.get("id_jornada").isJsonPrimitive) obj.get("id_jornada").asInt else 0
                            val mSede = if (obj.has("id_sede") && obj.get("id_sede").isJsonPrimitive) obj.get("id_sede").asInt else 0
                            val mInfo = if (obj.has("informacion_nutricional") && obj.get("informacion_nutricional").isJsonPrimitive) obj.get("informacion_nutricional").asString else ""
                            val secDetectada = when {
                                mSecRaw > 0 -> mSecRaw
                                Regex("\\[SEC:(\\d+)\\]").find(mInfo)?.groupValues?.getOrNull(1)?.toIntOrNull() != null ->
                                    Regex("\\[SEC:(\\d+)\\]").find(mInfo)!!.groupValues[1].toInt()
                                mJorRaw == 3 -> when {
                        mInfo.contains("almuerzo", ignoreCase = true) -> 2
                        mInfo.contains("merienda", ignoreCase = true) -> 3
                        else -> 1
                    }
                                mJorRaw == 5 -> if (mInfo.contains("merienda", ignoreCase = true)) 3 else 2
                                else -> mJorRaw
                            }
                            if (mFecha.startsWith(fecha) && secDetectada == idSeccion && (mSede == idSede || mInfo.contains("[SEDE:$idSede]"))) {
                                idMenuExistente = if (obj.has("id_menu") && obj.get("id_menu").isJsonPrimitive) obj.get("id_menu").asInt
                                else if (obj.has("id") && obj.get("id").isJsonPrimitive) obj.get("id").asInt else 0
                                val estPrevio = if (obj.has("estado") && obj.get("estado").isJsonPrimitive) obj.get("estado").asString else ""
                                eraRechazado = estPrevio.contains("rechaz", ignoreCase = true)
                                if (idMenuExistente > 0) break
                            }
                        }
                    }
                }
            } catch (_: Exception) { }

            val payloadMinimo = mutableMapOf<String, Any?>(
                "id_jornada" to idJornada,
                "fecha" to fecha,
                "ninos_presentes" to cupos,
                "estado" to estadoMenu,
                "informacion_nutricional" to infoNutricional
            )
            if (idContrato > 0) payloadMinimo["id_contrato"] = idContrato

            if (idMenuExistente > 0) {
                var upRes = RetrofitClient.apiService.actualizarMenu(idMenuExistente, payload)
                if (!upRes.isSuccessful && payload.containsKey("id_plato")) {
                    val sinPlato = payload.toMutableMap().apply { remove("id_plato") }
                    upRes = RetrofitClient.apiService.actualizarMenu(idMenuExistente, sinPlato)
                }
                if (!upRes.isSuccessful) {
                    upRes = RetrofitClient.apiService.actualizarMenu(idMenuExistente, payloadMinimo)
                }
                if (!upRes.isSuccessful) {
                    val errBody = try { upRes.errorBody()?.string()?.take(180) } catch (_: Exception) { null }
                    ultimoErrorMenuSync = "PUT HTTP ${upRes.code()}: ${errBody ?: "error"}"
                    Log.e(TAG, "Error actualizarMenu($idMenuExistente): $ultimoErrorMenuSync")
                    return false
                }
                return true
            } else {
                var regRes = RetrofitClient.apiService.registrarMenu(payload)
                if (!regRes.isSuccessful && payload.containsKey("id_plato")) {
                    val sinPlato = payload.toMutableMap().apply { remove("id_plato") }
                    regRes = RetrofitClient.apiService.registrarMenu(sinPlato)
                }
                if (!regRes.isSuccessful) {
                    regRes = RetrofitClient.apiService.registrarMenu(payloadMinimo)
                }
                if (!regRes.isSuccessful) {
                    val errBody = try { regRes.errorBody()?.string()?.take(180) } catch (_: Exception) { null }
                    ultimoErrorMenuSync = "POST HTTP ${regRes.code()}: ${errBody ?: "error"}"
                    Log.e(TAG, "Error registrarMenu($fecha, $servicio): $ultimoErrorMenuSync")
                    return false
                }
                return true
            }
        } catch (e: Exception) {
            ultimoErrorMenuSync = e.message ?: "Excepción de red"
            Log.e(TAG, "Error sincronizarMenuConBackend", e)
            return false
        }
    }

    /**
     * Desasigna un plato de un servicio y fecha.
     */
    private suspend fun buscarIdMenuEnBackend(
        idSede: Int,
        fecha: String,
        idSeccion: Int
    ): Int {
        return try {
            val mRes = RetrofitClient.apiService.obtenerMenusRaw()
            if (!mRes.isSuccessful || mRes.body() == null) return 0
            val root = mRes.body()!!
            val arr = when {
                root.isJsonArray -> root.asJsonArray
                root.isJsonObject && root.asJsonObject.has("results") -> root.asJsonObject.getAsJsonArray("results")
                root.isJsonObject && root.asJsonObject.has("data") -> root.asJsonObject.getAsJsonArray("data")
                else -> null
            } ?: return 0

            for (el in arr) {
                if (!el.isJsonObject) continue
                val obj = el.asJsonObject
                val mFecha = if (obj.has("fecha") && obj.get("fecha").isJsonPrimitive) obj.get("fecha").asString else ""
                val mSecRaw = if (obj.has("id_seccion") && obj.get("id_seccion").isJsonPrimitive) obj.get("id_seccion").asInt else 0
                val mJorRaw = if (obj.has("id_jornada") && obj.get("id_jornada").isJsonPrimitive) obj.get("id_jornada").asInt else 0
                val mSede = if (obj.has("id_sede") && obj.get("id_sede").isJsonPrimitive) obj.get("id_sede").asInt else 0
                val mInfo = if (obj.has("informacion_nutricional") && obj.get("informacion_nutricional").isJsonPrimitive) obj.get("informacion_nutricional").asString else ""
                val secDetectada = when {
                    mSecRaw > 0 -> mSecRaw
                    Regex("\\[SEC:(\\d+)\\]").find(mInfo)?.groupValues?.getOrNull(1)?.toIntOrNull() != null ->
                        Regex("\\[SEC:(\\d+)\\]").find(mInfo)!!.groupValues[1].toInt()
                    mJorRaw == 3 -> when {
                        mInfo.contains("almuerzo", ignoreCase = true) -> 2
                        mInfo.contains("merienda", ignoreCase = true) -> 3
                        else -> 1
                    }
                    mJorRaw == 5 -> if (mInfo.contains("merienda", ignoreCase = true)) 3 else 2
                    else -> mJorRaw
                }
                if (mFecha.startsWith(fecha) && secDetectada == idSeccion && (mSede == idSede || mInfo.contains("[SEDE:$idSede]"))) {
                    val id = if (obj.has("id_menu") && obj.get("id_menu").isJsonPrimitive) obj.get("id_menu").asInt
                    else if (obj.has("id") && obj.get("id").isJsonPrimitive) obj.get("id").asInt else 0
                    if (id > 0) return id
                }
            }
            0
        } catch (_: Exception) {
            0
        }
    }

    suspend fun desasignarPlatoServicio(
        context: Context,
        servicio: String,
        fecha: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val sessionMgr = SessionManager(context)
            if (!fecha.isNullOrBlank()) {
                sessionMgr.desasignarPlatoDiaServicio(context, fecha, servicio)
                val idSedeDes = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
                if (idSedeDes > 0) {
                    marcarMenuPendienteSync(context, idSedeDes, fecha, servicio.lowercase(), false)
                    SessionManager.getToken(context)
                    val idSeccion = when (servicio.lowercase()) {
                        "desayuno" -> 1
                        "merienda" -> 3
                        else -> 2
                    }
                    val idMenu = buscarIdMenuEnBackend(idSedeDes, fecha, idSeccion)
                    if (idMenu > 0) {
                        val delRes = runCatching { RetrofitClient.apiService.eliminarMenu(idMenu) }.getOrNull()
                        if (delRes?.isSuccessful != true) {
                            Log.w(TAG, "No se pudo eliminar menú $idMenu en backend (HTTP ${delRes?.code()})")
                        }
                    }
                }
            } else {
                sessionMgr.desasignarPlatoServicio(context, servicio)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error desasignando plato de servicio: ${e.message}")
            false
        }
    }

    /**
     * Guarda o elimina en la nube las asignaciones de componentes de la Jefa y de las manipuladoras.
     */
    suspend fun guardarAsignacionEnBackend(
        idUsuario: Int,
        componente: String?,
        estado: String,
        idSede: Int = 0
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (idUsuario <= 0) return@withContext false

            val res = RetrofitClient.apiService.obtenerTurnos()
            if (res.isSuccessful && res.body() != null) {
                val hoyCompacta = fechaCompactaHoy()
                val turnosLista = res.body()!!
                val compNormBuscado = normalizar(componente)

                // Buscar primero en formato V2 (PC:<sede>:<yyMMdd>:<uid>:<serv>:<estado>:<comp>) de hoy y de la sede actual
                val existenteV2 = turnosLista.filter { t ->
                    val nom = t.obtenerNombreReal().orEmpty()
                    if (!nom.startsWith(PREFIX_COMP_V2)) return@filter false
                    val p = nom.removePrefix(PREFIX_COMP_V2).split(":", limit = 6)
                    if (p.size < 6) return@filter false
                    val sedeT = p[0].trim().toIntOrNull() ?: 0
                    p[1].trim() == hoyCompacta &&
                        p[2].trim().toIntOrNull() == idUsuario &&
                        (idSede <= 0 || sedeT == idSede)
                }.firstOrNull { t ->
                    if (compNormBuscado.isBlank()) true
                    else {
                        val compT = t.obtenerNombreReal()!!.removePrefix(PREFIX_COMP_V2).split(":", limit = 6)[5]
                        normalizar(compT).startsWith(compNormBuscado.take(15)) || compNormBuscado.startsWith(normalizar(compT))
                    }
                }

                val prefixUser = "$PREFIX_COMP$idUsuario:"
                val existenteLegacy = if (existenteV2 == null) {
                    turnosLista.firstOrNull { it.obtenerNombreReal()?.startsWith(prefixUser) == true }
                } else null

                val existente = existenteV2 ?: existenteLegacy
                val idT = existente?.obtenerIdReal()

                if (componente.isNullOrBlank()) {
                    if (idT != null) {
                        RetrofitClient.apiService.eliminarTurno(idT)
                        ultimaSyncBackendMs = 0L
                        Log.d(TAG, "Asignación eliminada de la nube para uid=$idUsuario")
                    }
                    return@withContext true
                }

                val estadoCode = when {
                    estado.contains("proceso", ignoreCase = true) -> "1"
                    estado.contains("final", ignoreCase = true) -> "2"
                    else -> "0"
                }

                val tag = if (existenteV2 != null) {
                    val p = existenteV2.obtenerNombreReal()!!.removePrefix(PREFIX_COMP_V2).split(":", limit = 6)
                    val prefixBase = "$PREFIX_COMP_V2${p[0]}:${p[1]}:${p[2]}:${p[3]}:$estadoCode:"
                    val maxLen = (50 - prefixBase.length).coerceAtLeast(8)
                    "$prefixBase${p[5].trim().take(maxLen)}"
                } else {
                    val sedeFinal = idSede.coerceAtLeast(0)
                    val prefixBase = "$PREFIX_COMP_V2$sedeFinal:$hoyCompacta:$idUsuario:D:$estadoCode:"
                    val maxLen = (50 - prefixBase.length).coerceAtLeast(8)
                    "$prefixBase${componente.trim().take(maxLen)}"
                }

                if (idT != null) {
                    RetrofitClient.apiService.patchTurno(idT, mapOf("nombre_turno" to tag))
                } else {
                    RetrofitClient.apiService.crearTurno(Turno(nombreTurno = tag))
                }
                ultimaSyncBackendMs = 0L
                Log.d(TAG, "Asignación guardada en nube para uid=$idUsuario: $tag")
                return@withContext true
            }
            return@withContext false
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando asignación uid=$idUsuario en backend: ${e.message}")
            return@withContext false
        }
    }

    /**
     * Actualiza el estado de preparación de un componente en el backend en tiempo real.
     */
    suspend fun actualizarEstadoEnBackend(
        context: Context,
        nuevoEstado: String,
        componente: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val sessionMgr = SessionManager(context)
            var uid = sessionMgr.getUserId()
            val correo = sessionMgr.getUserEmail()?.lowercase()?.trim() ?: ""
            val rol = sessionMgr.getUserRole()?.lowercase() ?: ""

            if (uid <= 0) {
                val enLista = ManipuladorasManager.obtenerManipuladoras().firstOrNull {
                    it.correo.equals(correo, ignoreCase = true)
                }
                uid = when {
                    enLista != null && enLista.idUsuario > 0 -> enLista.idUsuario
                    rol.contains("jef") || correo.contains("isa") -> 19
                    correo.contains("deis") -> 24
                    correo.contains("pool") -> 21
                    correo.contains("andres") -> 30
                    correo.contains("andrea") -> 20
                    else -> 24
                }
            }

            val idSedeActual = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr).coerceAtLeast(0)
            val comp = componente ?: sessionMgr.getComponenteAsignado(context) ?: "General"
            val guardado = guardarAsignacionEnBackend(uid, comp, nuevoEstado, idSedeActual)
            if (guardado && nuevoEstado.contains("finaliz", ignoreCase = true)) {
                verificarYNotificarPlatoFinalizado(context, comp)
            }
            return@withContext guardado
        } catch (e: Exception) {
            Log.e(TAG, "Error actualizando estado en backend: ${e.message}")
            return@withContext false
        }
    }

    suspend fun verificarYNotificarPlatoFinalizado(
        context: Context,
        componente: String,
        sincronizarAntes: Boolean = true
    ) {
        try {
            if (sincronizarAntes) {
                sincronizarDesdeBackend(context, forzar = true)
            }
            val equipo = ultimoEquipoSyncSede
            if (equipo.isEmpty()) return

            val compNorm = normalizar(componente)
            val itemActual = equipo.firstOrNull { normalizar(it.componente) == compNorm }
            val servicio = itemActual?.servicio?.takeIf { it.isNotBlank() } ?: "Desayuno"
            val delServicio = equipo.filter {
                it.servicio.equals(servicio, ignoreCase = true) &&
                    it.componente.isNotBlank() &&
                    !it.componente.equals("Sin asignar", ignoreCase = true)
            }
            if (delServicio.isEmpty()) return

            val todosFinalizados = delServicio.all {
                it.estado.contains("finaliz", ignoreCase = true)
            }
            if (!todosFinalizados) return

            val sessionMgr = SessionManager(context)
            val idSede = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
            val sedeNombre = sessionMgr.getSedeNombre()?.takeIf { it.isNotBlank() } ?: "Sede"
            val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            val platoNombre = delServicio.firstOrNull { it.plato.isNotBlank() }?.plato
                ?: sessionMgr.getPlatoServicio(context, servicio)?.takeIf { it.isNotBlank() }
                ?: sessionMgr.getPlatoJefa(context).takeIf { it.isNotBlank() }
                ?: "Menú del día"
            var idPlato = sessionMgr.getPlatoDiaServicioId(context, fechaHoy, servicio).takeIf { it > 0 }
                ?: sessionMgr.getPlatoServicioId(context, servicio)

            if (idPlato <= 0 && platoNombre.isNotBlank()) {
                val platoBusq = normalizar(SessionManager.limpiarPrefijoMenu(platoNombre))
                val platosRes = runCatching { RetrofitClient.apiService.obtenerPlatos() }.getOrNull()
                if (platosRes?.isSuccessful == true && !platosRes.body().isNullOrEmpty()) {
                    val match = platosRes.body()!!.firstOrNull { p ->
                        val pn = normalizar(SessionManager.limpiarPrefijoMenu(p.nombrePlato.orEmpty()))
                        pn.isNotBlank() && (pn == platoBusq || pn.contains(platoBusq) || platoBusq.contains(pn))
                    }
                    if (match != null && match.idPlato > 0) idPlato = match.idPlato
                }
            }

            var platoFinalizadoBackend = false
            if (idPlato > 0 && idSede > 0) {
                val subsPrefs = context.getSharedPreferences("SUSTITUCIONES_PLATO", Context.MODE_PRIVATE)
                val prefPrefix = "sub_${fechaHoy}_${idPlato}_"
                val sustituciones = mutableMapOf<String, Int>()
                for ((k, v) in subsPrefs.all) {
                    if (k.startsWith(prefPrefix) && v is Int && v > 0) {
                        sustituciones[k.removePrefix(prefPrefix)] = v
                    }
                }
                val finRes = runCatching {
                    RetrofitClient.apiService.finalizarPlatoCompleto(
                        com.example.movilmanupuladora.data.model.FinalizarPlatoRequest(
                            idPlato = idPlato,
                            idSede = idSede,
                            fecha = fechaHoy,
                            sustituciones = sustituciones.takeIf { it.isNotEmpty() },
                            forzar = false
                        )
                    )
                }.getOrNull()
                platoFinalizadoBackend = finRes?.isSuccessful == true
            }

            if (!platoFinalizadoBackend && platoNombre.isNotBlank()) {
                descontarInventarioPorFinalizacion(context, platoNombre, null)
            }

            val prefs = context.getSharedPreferences("PLATO_FINALIZADO_PREFS", Context.MODE_PRIVATE)
            val claveNotif = "plato_fin_notif_${idSede}_${fechaHoy}_${servicio.lowercase()}"
            if (!prefs.getBoolean(claveNotif, false)) {
                val tit = "Plato finalizado - $servicio ($sedeNombre)"
                    .toRequestBody("text/plain".toMediaTypeOrNull())
                val msg = "Todos los componentes del plato \"$platoNombre\" ($servicio) de la sede $sedeNombre han sido finalizados."
                    .toRequestBody("text/plain".toMediaTypeOrNull())
                val notifRes = runCatching {
                    RetrofitClient.apiService.enviarNotificacion(tit, msg, null)
                }.getOrNull()
                if (notifRes?.isSuccessful == true) {
                    prefs.edit().putBoolean(claveNotif, true).apply()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo verificar/notificar finalización completa del plato: ${e.message}")
        }
    }

    /**
     * Descuenta del inventario los ingredientes requeridos cuando un componente
     * o plato es marcado como FINALIZADO, usando la fórmula real por grado:
     *   Σ (niños_presentes_del_grado × gramaje_oficial_del_grado)
     * y registrando la salida formal en /api/ia/descontar-inventario/ (Inventario + SalidaInventario)
     * para que se refleje automáticamente en el Kárdex de las planillas.
     */
    suspend fun descontarInventarioPorFinalizacion(
        context: Context,
        nombrePlato: String,
        componente: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            SessionManager.getToken(context)
            val sessionMgr = SessionManager(context)
            val idSede = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
            if (idSede <= 0) return@withContext false

            val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            val prefs = context.getSharedPreferences("INVENTARIO_DEDUCCIONES", Context.MODE_PRIVATE)
            val platoNorm = normalizar(SessionManager.limpiarPrefijoMenu(nombrePlato))
            val compNorm = normalizar(componente ?: nombrePlato)
            val deduccionCompKey = "deduccion_comp_${idSede}_${fechaHoy}_${platoNorm}_$compNorm"
            if (prefs.getBoolean(deduccionCompKey, false)) {
                Log.d(TAG, "Componente ya descontado hoy: $componente ($nombrePlato)")
                return@withContext true
            }

            // 1. Cargar en paralelo: platos (recetas), asistencia diaria, gramajes por grado e inventario de la sede
            val (platosRes, asistRes, gramajesRes, invRes) = coroutineScope {
                val pDef = async { runCatching { RetrofitClient.apiService.obtenerPlatos() }.getOrNull() }
                val aDef = async { runCatching { RetrofitClient.apiService.obtenerAsistenciaDiaria() }.getOrNull() }
                val gDef = async { runCatching { RetrofitClient.apiService.obtenerGramajes() }.getOrNull() }
                val iDef = async { runCatching { RetrofitClient.apiService.obtenerInventario(idSede = idSede) }.getOrNull() }
                listOf(pDef.await(), aDef.await(), gDef.await(), iDef.await())
            }

            // 2. Obtener asistencia por grado de hoy (priorizando backend, fallback detalle local por grado)
            val ninosPorGrado = mutableMapOf<Int, Int>()
            val userId = sessionMgr.getUserId()
            @Suppress("UNCHECKED_CAST")
            val listaAsist = (asistRes as? retrofit2.Response<List<com.example.movilmanupuladora.data.model.AsistenciaDiaria>>)?.body().orEmpty()
            val asistHoy = listaAsist.filter { it.fecha.trim().startsWith(fechaHoy) }
            val asistPropia = if (userId > 0) {
                asistHoy.filter { (it.idUsuarioManipuladora ?: it.usuarioManipuladora) == userId }
                    .ifEmpty { asistHoy }
            } else asistHoy

            asistPropia.groupBy { it.obtenerIdGradoReal() }.forEach { (idGrado, items) ->
                val ultimo = items.maxByOrNull { it.obtenerIdReal() ?: 0 }
                if (ultimo != null && ultimo.ninosPresentes > 0) {
                    ninosPorGrado[idGrado] = ultimo.ninosPresentes
                }
            }

            if (ninosPorGrado.isEmpty()) {
                val mapaClaveId = mapOf(
                    "jar" to 20, "p1" to 15, "p2" to 9, "p3" to 19, "p4" to 16, "p5" to 13,
                    "s6" to 11, "s7" to 21, "s8" to 22, "s9" to 23, "s10" to 24, "s11" to 25
                )
                val detalleLocal = AsistenciaManager.obtenerDetalleGradosFecha(context, fechaHoy)
                for ((k, v) in detalleLocal) {
                    val cant = v.toIntOrNull() ?: 0
                    val gid = mapaClaveId[k]
                    if (cant > 0 && gid != null) ninosPorGrado[gid] = cant
                }
            }

            if (ninosPorGrado.isEmpty()) {
                val prim = AsistenciaManager.obtenerPrimariaFecha(context, fechaHoy).takeIf { it > 0 }
                    ?: AsistenciaManager.obtenerPrimaria(context)
                val sec = AsistenciaManager.obtenerSecundariaFecha(context, fechaHoy).takeIf { it > 0 }
                    ?: AsistenciaManager.obtenerSecundaria(context)
                if (prim > 0) ninosPorGrado[15] = prim
                if (sec > 0) ninosPorGrado[11] = sec
            }

            val totalNinos = ninosPorGrado.values.sum()
            if (totalNinos <= 0) {
                Log.d(TAG, "Sin asistencia registrada hoy ($fechaHoy); no se descuenta inventario.")
                return@withContext false
            }

            // 3. Buscar el plato y sus ingredientes de receta
            @Suppress("UNCHECKED_CAST")
            val platos = (platosRes as? retrofit2.Response<List<com.example.movilmanupuladora.data.model.PlatoResponse>>)?.body().orEmpty()
            val nombreLimpio = SessionManager.limpiarPrefijoMenu(nombrePlato).trim().lowercase()
            val platoObj = platos.firstOrNull {
                val pn = SessionManager.limpiarPrefijoMenu(it.nombrePlato.orEmpty()).trim().lowercase()
                pn == nombreLimpio || (pn.length > 4 && (pn.contains(nombreLimpio) || nombreLimpio.contains(pn)))
            }

            val recetaTodos = platoObj?.recetaComponentes.orEmpty().filter { (it.idIngrediente ?: 0) > 0 }
            if (recetaTodos.isEmpty()) {
                Log.w(TAG, "No se encontró receta con ingredientes para '$nombrePlato'.")
                return@withContext false
            }

            // Si hay un componente específico, priorizar sus ingredientes coincidentes; si ninguno coincide por nombre, descontar receta completa (protegido contra doble descuento por ingrediente)
            val tokensComp = normalizar(componente).split("_").filter { it.length >= 4 }
            val recetaFiltrada = if (tokensComp.isNotEmpty()) {
                recetaTodos.filter { rc ->
                    val ingN = normalizar(rc.nombreIngrediente)
                    tokensComp.any { tok -> ingN.contains(tok) || tok.contains(ingN) }
                }.ifEmpty { recetaTodos }
            } else recetaTodos

            // 4. Construir mapa de gramajes activos (id_ingrediente, id_grado) -> gramaje
            @Suppress("UNCHECKED_CAST")
            val listaGramajes = (gramajesRes as? retrofit2.Response<List<com.example.movilmanupuladora.data.model.gramaje>>)?.body().orEmpty()
                .filter { it.estado == null || it.estado.equals("ACTIVO", ignoreCase = true) }
            val gramajePorIngGrado = mutableMapOf<Pair<Int, Int>, com.example.movilmanupuladora.data.model.gramaje>()
            val gramajeFallbackPorIng = mutableMapOf<Int, com.example.movilmanupuladora.data.model.gramaje>()
            for (g in listaGramajes) {
                if (g.idIngrediente > 0 && g.cantidadGramaje > 0.0) {
                    if (g.idGrado > 0) gramajePorIngGrado[Pair(g.idIngrediente, g.idGrado)] = g
                    if (!gramajeFallbackPorIng.containsKey(g.idIngrediente)) gramajeFallbackPorIng[g.idIngrediente] = g
                }
            }

            // 5. Mapa de inventario actual de la sede para convertir a la unidad exacta de bodega (kg / L / Und)
            @Suppress("UNCHECKED_CAST")
            val inventariosSede = (invRes as? retrofit2.Response<List<com.example.movilmanupuladora.data.model.inventario>>)?.body().orEmpty()
                .filter { (it.idSede ?: it.sede ?: 0) == idSede }
            val invPorIng = inventariosSede.associateBy { it.obtenerIdIngredienteReal() ?: -1 }

            // 6. Calcular el total a descontar por cada ingrediente usando asistencia por grado × gramaje por grado
            val ingredientesReq = mutableListOf<com.example.movilmanupuladora.data.model.IngredienteCalculadoIA>()
            val clavesIngredientesNuevos = mutableListOf<String>()

            for (rc in recetaFiltrada) {
                val idIng = rc.idIngrediente ?: continue
                val ingDeduccionKey = "deduccion_ing_${idSede}_${fechaHoy}_${platoNorm}_$idIng"
                if (prefs.getBoolean(ingDeduccionKey, false)) continue

                val invItem = invPorIng[idIng]
                val invUnitId = invItem?.obtenerIdUnidadReal() ?: 1
                var totalConvertido = 0.0

                var usoGramajePorGrado = false
                for ((idGrado, cantNinos) in ninosPorGrado) {
                    val gObj = gramajePorIngGrado[Pair(idIng, idGrado)] ?: gramajeFallbackPorIng[idIng]
                    if (gObj != null && gObj.cantidadGramaje > 0.0) {
                        usoGramajePorGrado = true
                        val abrev = (gObj.abreviaturaUnidadMedida ?: "").lowercase().trim()
                        val esGramos = abrev == "gr" || abrev == "g" || gObj.idUnidadMedida == 8
                        val esMl = abrev == "ml" || abrev == "cc" || gObj.idUnidadMedida == 13
                        val cantBruta = gObj.cantidadGramaje * cantNinos
                        totalConvertido += when {
                            esGramos && invUnitId == 1 -> cantBruta / 1000.0 // gr -> kg
                            esMl && invUnitId == 2 -> cantBruta / 1000.0     // ml -> L
                            (esGramos || esMl) && invUnitId == 3 -> (rc.cantidad ?: 1.0) * cantNinos // Und
                            else -> cantBruta
                        }
                    }
                }

                if (!usoGramajePorGrado) {
                    val cantBase = rc.cantidad ?: 0.0
                    val esTotalReceta = rc.baseCantidad.equals("TOTAL_RECETA", ignoreCase = true)
                    totalConvertido = if (esTotalReceta) cantBase else (cantBase * totalNinos)
                    if (invUnitId == 1 || invUnitId == 2) {
                        // Si viene en gramos/ml (> 5 por niño) convertir a kg/L
                        if (!esTotalReceta && cantBase >= 5.0) totalConvertido /= 1000.0
                    }
                }

                if (totalConvertido > 0.0) {
                    val cantRedondeada = String.format(Locale.US, "%.2f", totalConvertido)
                    ingredientesReq.add(
                        com.example.movilmanupuladora.data.model.IngredienteCalculadoIA(
                            idIngrediente = idIng,
                            idInventario = invItem?.obtenerIdReal()?.takeIf { it > 0 },
                            nombreIngrediente = rc.nombreIngrediente ?: invItem?.nombreIngrediente ?: "Ingrediente #$idIng",
                            cantidadTotalValor = cantRedondeada
                        )
                    )
                    clavesIngredientesNuevos.add(ingDeduccionKey)
                }
            }

            if (ingredientesReq.isEmpty()) {
                prefs.edit().putBoolean(deduccionCompKey, true).apply()
                return@withContext true
            }

            val req = com.example.movilmanupuladora.data.model.DescontarInventarioRequest(
                idSede = idSede,
                idPlato = platoObj?.idPlato,
                nombrePlato = nombrePlato,
                nombrePreparacion = if (!componente.isNullOrBlank()) "$nombrePlato ($componente)" else nombrePlato,
                ninosPresentes = totalNinos,
                ingredientes = ingredientesReq
            )
            val respDesc = RetrofitClient.apiService.descontarInventario(req)
            if (respDesc.isSuccessful) {
                val ed = prefs.edit().putBoolean(deduccionCompKey, true)
                for (k in clavesIngredientesNuevos) ed.putBoolean(k, true)
                ed.apply()
                Log.d(TAG, "Descuento real por grado registrado en backend (${ingredientesReq.size} ingredientes, $totalNinos niños) para $nombrePlato")
                return@withContext true
            } else {
                Log.w(TAG, "Error descontando inventario en backend HTTP ${respDesc.code()}")
                return@withContext false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error al descontar inventario por finalización: ${e.message}")
            false
        }
    }

    fun obtenerMisAsignaciones(context: Context): List<MiAsignacionItem> {
        val sessionMgr = SessionManager(context)
        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val miNombre = sessionMgr.getUserName().orEmpty()
        val miCorreo = sessionMgr.getUserEmail().orEmpty()
        val asigPrefs = context.getSharedPreferences("ASIGNACIONES_PAE", Context.MODE_PRIVATE)
        val ultimaFecha = asigPrefs.getString("ultima_fecha_comp", "").orEmpty()
        if (ultimaFecha.isNotBlank() && !ultimaFecha.endsWith(fechaHoy)) {
            return emptyList()
        }
        val rawJson = asigPrefs.getString("mis_asignaciones_json", null)

        val resultado = mutableListOf<MiAsignacionItem>()
        if (!rawJson.isNullOrBlank()) {
            try {
                val arr = org.json.JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val serv = obj.optString("servicio", "Desayuno").ifBlank { "Desayuno" }
                    val comp = obj.optString("componente", "").trim()
                    if (comp.isBlank()) continue
                    val estadoCloud = obj.optString("estado", PreparacionEstadoManager.ESTADO_POR_HACER)
                    val estadoLocal = PreparacionEstadoManager.obtenerEstado(context, miNombre, comp, miCorreo)
                    val estadoFinal = if (
                        estadoLocal.contains("final", true) ||
                        estadoLocal.contains("complet", true) ||
                        estadoLocal.contains("proceso", true)
                    ) {
                        estadoLocal
                    } else {
                        estadoCloud
                    }
                    val plato = sessionMgr.getPlatoDiaServicio(context, fechaHoy, serv)
                        ?.takeIf { it.isNotBlank() }
                        ?: sessionMgr.getPlatoServicio(context, serv)?.takeIf { it.isNotBlank() }
                        ?: sessionMgr.getPlatoJefa(context)
                    if (resultado.none { it.servicio.equals(serv, true) && it.componente.equals(comp, true) }) {
                        resultado.add(MiAsignacionItem(serv, plato, comp, estadoFinal))
                    }
                }
            } catch (_: Exception) { }
        }

        if (resultado.isEmpty()) {
            for (serv in listOf("Desayuno", "Almuerzo", "Merienda")) {
                val comp = sessionMgr.getComponenteAsignado(context, serv)?.trim().orEmpty()
                if (comp.isNotBlank()) {
                    val estado = PreparacionEstadoManager.obtenerEstado(context, miNombre, comp, miCorreo)
                    val plato = sessionMgr.getPlatoDiaServicio(context, fechaHoy, serv)
                        ?.takeIf { it.isNotBlank() }
                        ?: sessionMgr.getPlatoServicio(context, serv)?.takeIf { it.isNotBlank() }
                        ?: sessionMgr.getPlatoJefa(context)
                    if (resultado.none { it.servicio.equals(serv, true) && it.componente.equals(comp, true) }) {
                        resultado.add(MiAsignacionItem(serv, plato, comp, estado))
                    }
                }
            }
        }
        return resultado.sortedBy {
            when {
                it.servicio.equals("Desayuno", ignoreCase = true) -> 0
                it.servicio.equals("Almuerzo", ignoreCase = true) -> 1
                it.servicio.equals("Merienda", ignoreCase = true) -> 2
                else -> 3
            }
        }
    }

    /**
     * Busca el estado más reciente de un componente en el equipo sincronizado de la sede,
     * tolerando truncamientos de nombre en Turno.nombre_turno.
     */
    fun obtenerEstadoComponenteEnEquipo(servicio: String, componente: String): String? {
        val compNorm = normalizar(componente)
        if (compNorm.isBlank()) return null
        val pref = compNorm.take(12)
        return ultimoEquipoSyncSede.firstOrNull { item ->
            if (!item.servicio.equals(servicio, ignoreCase = true)) return@firstOrNull false
            val itemNorm = normalizar(item.componente)
            itemNorm == compNorm ||
                (pref.length >= 4 && (itemNorm.startsWith(pref) || compNorm.startsWith(itemNorm.take(12))))
        }?.estado
    }

    /**
     * Indica si TODOS los componentes asignados del equipo para un servicio están finalizados.
     * Evita marcar el plato completo como "Finalizado ✓" cuando solo una manipuladora terminó su parte.
     */
    fun estaServicioFinalizadoEnEquipo(context: Context, servicio: String): Boolean {
        val delServicio = ultimoEquipoSyncSede.filter { it.servicio.equals(servicio, ignoreCase = true) }
        if (delServicio.isNotEmpty()) {
            return delServicio.all {
                it.estado.contains("final", ignoreCase = true) ||
                    it.estado.contains("complet", ignoreCase = true)
            }
        }
        val sessionMgr = SessionManager(context)
        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val estadoMenu = sessionMgr.getEstadoMenuDiaServicio(context, fechaHoy, servicio)
        return estadoMenu.contains("final", ignoreCase = true) ||
            estadoMenu.contains("complet", ignoreCase = true)
    }

    /**
     * Intenta cerrar el plato completo en el backend (/api/preparacion-asignada/finalizar-plato/)
     * para descontar inventario y registrar SalidaInventario en el Kárdex cuando todos los componentes terminaron.
     */
    suspend fun intentarCerrarPlatoCompleto(context: Context, platoNombre: String) {
        if (platoNombre.isBlank()) return
        try {
            SessionManager.getToken(context)
            val sessionMgr = SessionManager(context)
            val idSede = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
            if (idSede <= 0) return
            val platos = obtenerPlatosConCache(context)
            val buscado = normalizar(SessionManager.limpiarPrefijoMenu(platoNombre))
            val platoMatch = platos.firstOrNull { p ->
                val nom = normalizar(SessionManager.limpiarPrefijoMenu(p.nombrePlato.orEmpty()))
                buscado.isNotBlank() && nom.isNotBlank() &&
                    (nom == buscado || nom.contains(buscado) || buscado.contains(nom))
            } ?: return
            val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            RetrofitClient.apiService.finalizarPlatoCompleto(
                com.example.movilmanupuladora.data.model.FinalizarPlatoRequest(
                    idPlato = platoMatch.idPlato,
                    idSede = idSede,
                    fecha = fechaHoy,
                    forzar = false
                )
            )
        } catch (_: Exception) { }
    }

    /**
     * Sincroniza los menús programados en /api/menus/ del backend para la sede actual
     * hacia SessionManager por fecha y servicio, para que aparezcan en Historial y Menú del día.
     */
    suspend fun sincronizarMenusPorFechaDesdeBackend(context: Context, forzar: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        try {
            SessionManager.getToken(context)
            val sessionMgr = SessionManager(context)
            val idSede = SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
            if (idSede <= 0) return@withContext false

            val scopeKey = claveScopeSede(context)
            val ahora = System.currentTimeMillis()
            val ultima = ultimaSyncMenusPorSede[scopeKey] ?: 0L
            if (!forzar && (ahora - ultima) < TTL_MENUS_MS) {
                return@withContext true
            }

            val (mRes, platosLista) = coroutineScope {
                val mDef = async { RetrofitClient.apiService.obtenerMenusRaw() }
                val pDef = async { obtenerPlatosConCache(context, forzar = forzar) }
                Pair(mDef.await(), pDef.await())
            }
            if (!mRes.isSuccessful || mRes.body() == null) return@withContext false

            val platosMapa = mutableMapOf<Int, String>()
            for (p in platosLista) {
                val nom = p.nombrePlato?.trim()
                if (p.idPlato > 0 && !nom.isNullOrBlank()) {
                    platosMapa[p.idPlato] = nom
                }
            }

            val root = mRes.body()!!
            val arr = when {
                root.isJsonArray -> root.asJsonArray
                root.isJsonObject && root.asJsonObject.has("results") -> root.asJsonObject.getAsJsonArray("results")
                root.isJsonObject && root.asJsonObject.has("data") -> root.asJsonObject.getAsJsonArray("data")
                else -> null
            } ?: return@withContext false

            var sincronizados = 0
            val clavesActivas = mutableSetOf<String>()
            for (el in arr) {
                if (!el.isJsonObject) continue
                val obj = el.asJsonObject
                val mFechaRaw = if (obj.has("fecha") && obj.get("fecha").isJsonPrimitive) obj.get("fecha").asString.trim() else ""
                val mFecha = if (mFechaRaw.length >= 10) mFechaRaw.substring(0, 10) else mFechaRaw
                if (mFecha.length != 10) continue

                val mSede = when {
                    obj.has("id_sede") && obj.get("id_sede").isJsonPrimitive -> try { obj.get("id_sede").asInt } catch (_: Exception) { 0 }
                    obj.has("id_sede") && obj.get("id_sede").isJsonObject -> {
                        val so = obj.getAsJsonObject("id_sede")
                        if (so.has("id_sede") && so.get("id_sede").isJsonPrimitive) so.get("id_sede").asInt else 0
                    }
                    else -> 0
                }
                val mInfo = if (obj.has("informacion_nutricional") && obj.get("informacion_nutricional").isJsonPrimitive) {
                    obj.get("informacion_nutricional").asString.trim()
                } else ""

                if ((mSede > 0 && mSede != idSede) || (mInfo.contains("[SEDE:") && !mInfo.contains("[SEDE:$idSede]"))) continue

                val mSecRaw = when {
                    obj.has("id_seccion") && obj.get("id_seccion").isJsonPrimitive -> try { obj.get("id_seccion").asInt } catch (_: Exception) { 0 }
                    obj.has("id_seccion") && obj.get("id_seccion").isJsonObject -> {
                        val secObj = obj.getAsJsonObject("id_seccion")
                        if (secObj.has("id_seccion") && secObj.get("id_seccion").isJsonPrimitive) secObj.get("id_seccion").asInt else 0
                    }
                    else -> 0
                }
                val mJorRaw = when {
                    obj.has("id_jornada") && obj.get("id_jornada").isJsonPrimitive -> try { obj.get("id_jornada").asInt } catch (_: Exception) { 0 }
                    obj.has("id_jornada") && obj.get("id_jornada").isJsonObject -> {
                        val jo = obj.getAsJsonObject("id_jornada")
                        if (jo.has("id_jornada") && jo.get("id_jornada").isJsonPrimitive) jo.get("id_jornada").asInt else 0
                    }
                    else -> 0
                }
                val mSec = when {
                    mSecRaw > 0 -> mSecRaw
                    Regex("\\[SEC:(\\d+)\\]").find(mInfo)?.groupValues?.getOrNull(1)?.toIntOrNull() != null ->
                        Regex("\\[SEC:(\\d+)\\]").find(mInfo)!!.groupValues[1].toInt()
                    mJorRaw == 3 -> when {
                        mInfo.contains("almuerzo", ignoreCase = true) -> 2
                        mInfo.contains("merienda", ignoreCase = true) -> 3
                        else -> 1
                    }
                    mJorRaw == 5 -> if (mInfo.contains("merienda", ignoreCase = true)) 3 else 2
                    else -> mJorRaw
                }
                val servicio = when (mSec) {
                    1 -> "Desayuno"
                    3 -> "Merienda"
                    2 -> "Almuerzo"
                    else -> "Almuerzo"
                }

                val mPlatoId = when {
                    obj.has("id_plato") && obj.get("id_plato").isJsonPrimitive -> try { obj.get("id_plato").asInt } catch (_: Exception) { 0 }
                    obj.has("id_plato") && obj.get("id_plato").isJsonObject -> {
                        val po = obj.getAsJsonObject("id_plato")
                        if (po.has("id_plato") && po.get("id_plato").isJsonPrimitive) po.get("id_plato").asInt else 0
                    }
                    else -> 0
                }
                var nombrePlato = when {
                    obj.has("nombre_plato") && obj.get("nombre_plato").isJsonPrimitive -> obj.get("nombre_plato").asString.trim()
                    obj.has("id_plato") && obj.get("id_plato").isJsonObject -> {
                        val po = obj.getAsJsonObject("id_plato")
                        if (po.has("nombre_plato") && po.get("nombre_plato").isJsonPrimitive) po.get("nombre_plato").asString.trim() else ""
                    }
                    else -> ""
                }
                if (mInfo.contains("[Elegido Jefa]")) {
                    nombrePlato = mInfo.substringAfter("[Elegido Jefa]").trim()
                }
                if (nombrePlato.isBlank() && mPlatoId > 0) {
                    nombrePlato = platosMapa[mPlatoId].orEmpty()
                }
                if (nombrePlato.isBlank() && mInfo.isNotBlank()) {
                    nombrePlato = mInfo.replace(Regex("\\[[^\\]]+\\]\\s*"), "").trim()
                }

                if (nombrePlato.isNotBlank()) {
                    clavesActivas.add("${mFecha}_${servicio.lowercase()}")
                    val mNinos = if (obj.has("ninos_presentes") && obj.get("ninos_presentes").isJsonPrimitive) {
                        try { obj.get("ninos_presentes").asInt } catch (_: Exception) { 0 }
                    } else 0
                    if (mNinos > 0) {
                        sessionMgr.saveNinosPresentesMenuDia(context, mFecha, mNinos)
                    }
                    val mEstado = if (obj.has("estado") && obj.get("estado").isJsonPrimitive) {
                        obj.get("estado").asString.trim()
                    } else "Pendiente"
                    sessionMgr.savePlatoDiaServicio(
                        context,
                        mFecha,
                        servicio,
                        nombrePlato,
                        if (mPlatoId > 0) mPlatoId else null
                    )
                    sessionMgr.saveEstadoMenuDiaServicio(context, mFecha, servicio, mEstado)
                    if (mEstado.contains("rechaz", ignoreCase = true)) {
                        sessionMgr.savePlatoRechazadoDiaServicio(context, mFecha, servicio, nombrePlato)
                    } else if (mEstado.contains("aprob", ignoreCase = true)) {
                        sessionMgr.savePlatoRechazadoDiaServicio(context, mFecha, servicio, "")
                    }
                    if (obj.has("id_plato") && obj.get("id_plato").isJsonObject) {
                        val po = obj.getAsJsonObject("id_plato")
                        val imgUrl = if (po.has("imagen_url") && po.get("imagen_url").isJsonPrimitive) po.get("imagen_url").asString else null
                        val compStr = if (po.has("componente") && po.get("componente").isJsonPrimitive) po.get("componente").asString else null
                        val imgFinal = if (mInfo.contains("[Elegido Jefa]")) {
                            sessionMgr.getPlatoImagenUrlCache(context, nombrePlato) ?: imgUrl
                        } else imgUrl
                        sessionMgr.savePlatoMetaCache(context, nombrePlato, imgFinal, compStr)
                    }
                    sincronizados++
                }
            }
            val ahoraReconcil = System.currentTimeMillis()
            val prefijoScope = "${scopeKey}_"
            for (k in menusGuardandoEnCurso.keys) {
                if (k.startsWith(prefijoScope)) {
                    clavesActivas.add(k.removePrefix(prefijoScope))
                }
            }
            for ((k, ts) in menusRecienGuardados.entries) {
                if (k.startsWith(prefijoScope) && (ahoraReconcil - ts) < TTL_RECIEN_GUARDADO_MS) {
                    clavesActivas.add(k.removePrefix(prefijoScope))
                }
            }
            clavesActivas.addAll(obtenerMenusPendientesSync(context, idSede))
            sessionMgr.reconciliarMenusSedeDesdeBackend(context, idSede, clavesActivas)
            ultimaSyncMenusPorSede[scopeKey] = System.currentTimeMillis()
            sincronizados > 0
        } catch (e: Exception) {
            Log.e(TAG, "Error sincronizando menus por fecha: ${e.message}")
            false
        }
    }
}

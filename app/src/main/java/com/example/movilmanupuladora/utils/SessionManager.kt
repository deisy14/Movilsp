
package com.example.movilmanupuladora.utils

import android.content.Context
import android.content.SharedPreferences
import com.example.movilmanupuladora.data.api.RetrofitClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SessionManager(context: Context) {

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREF_NAME = "SIRAE_SESSION"
        private const val KEY_TOKEN = "auth_token"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_USER_ROLE = "user_role"
        private const val KEY_USER_EMAIL = "user_email"
        private const val KEY_USER_PHONE = "user_phone"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_SEDE_ID = "sede_id"
        private const val KEY_SEDE_NOMBRE = "sede_nombre"
        private const val KEY_INSTITUCION_ID = "institucion_id"
        private const val KEY_INSTITUCION_NOMBRE = "institucion_nombre"

        var currentToken: String?
            get() = RetrofitClient.authToken
            set(value) {
                RetrofitClient.authToken = value
            }

        fun saveToken(context: Context, token: String?) {
            currentToken = token
            SessionManager(context).saveAuthToken(token ?: "")
        }

        fun getToken(context: Context): String? {
            val token = SessionManager(context).fetchAuthToken()
            currentToken = token
            return token
        }

        fun limpiarPrefijoMenu(nombre: String): String {
            return nombre
                .replace(Regex("^Sugerencia\\s*IA\\s*[:\\-–]\\s*", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^Men[uú]\\s*\\d+\\s*[:\\-–]\\s*", RegexOption.IGNORE_CASE), "")
                .trim()
        }
    }

    // Guarda el token JWT de acceso.
    fun saveAuthToken(token: String) {
        prefs.edit().putString(KEY_TOKEN, token).apply()
        RetrofitClient.authToken = token
    }

    // Recupera el token guardado.
    fun fetchAuthToken(): String? {
        val token = prefs.getString(KEY_TOKEN, null)

        if (!token.isNullOrEmpty()) {
            RetrofitClient.authToken = token
        }

        return token
    }

    /**
     * Valida si existe una sesión activa.
     * La sesión permanece abierta indefinidamente hasta que el usuario
     * presiona explícitamente "Cerrar sesión".
     */
    fun esSesionValidaHorario(): Boolean {
        return isLoggedIn()
    }

    // Guarda los datos del usuario autenticado, su sede e institución.
    fun saveUserData(
        name: String,
        role: String?,
        email: String? = null,
        idUsuario: Int? = null,
        idSede: Int? = null,
        sedeNombre: String? = null,
        idInstitucion: Int? = null,
        institucionNombre: String? = null
    ) {
        val editor = prefs.edit()

        editor.putString(KEY_USER_NAME, name)
        editor.putString(KEY_USER_ROLE, role ?: "Manipuladora PAE")

        if (!email.isNullOrEmpty()) {
            editor.putString(KEY_USER_EMAIL, email)
        }

        if (idUsuario != null && idUsuario > 0) {
            editor.putInt(KEY_USER_ID, idUsuario)
        }

        if (idSede != null && idSede > 0) {
            editor.putInt(KEY_SEDE_ID, idSede)
        } else {
            editor.remove(KEY_SEDE_ID)
        }

        if (!sedeNombre.isNullOrBlank()) {
            editor.putString(KEY_SEDE_NOMBRE, sedeNombre)
        } else {
            editor.remove(KEY_SEDE_NOMBRE)
        }

        if (idInstitucion != null && idInstitucion > 0) {
            editor.putInt(KEY_INSTITUCION_ID, idInstitucion)
        } else {
            editor.remove(KEY_INSTITUCION_ID)
        }

        if (!institucionNombre.isNullOrBlank()) {
            editor.putString(KEY_INSTITUCION_NOMBRE, institucionNombre)
        } else {
            editor.remove(KEY_INSTITUCION_NOMBRE)
        }

        editor.apply()
    }

    fun getUserId(): Int =
        prefs.getInt(KEY_USER_ID, -1)

    // Devuelve el ID de la sede asociada al usuario.
    fun getSedeId(): Int =
        prefs.getInt(KEY_SEDE_ID, -1)

    fun getSedeNombre(): String? =
        prefs.getString(KEY_SEDE_NOMBRE, null)

    fun getInstitucionId(): Int =
        prefs.getInt(KEY_INSTITUCION_ID, -1)

    fun getInstitucionNombre(): String? =
        prefs.getString(KEY_INSTITUCION_NOMBRE, null)

    /**
     * Retorna la institución y sede formateadas (ej: "I.E. Técnico San José · Sede Principal")
     */
    fun getUbicacionCompleta(): String {
        val inst = getInstitucionNombre()?.trim().orEmpty()
        val sede = getSedeNombre()?.trim().orEmpty()
        return when {
            inst.isNotBlank() && sede.isNotBlank() && !inst.equals(sede, ignoreCase = true) ->
                "$inst · $sede"
            sede.isNotBlank() -> sede
            inst.isNotBlank() -> inst
            else -> "Sede Principal"
        }
    }

    fun saveUserPhone(phone: String) {
        prefs.edit().putString(KEY_USER_PHONE, phone).apply()
    }

    // Limpia completamente la sesión.
    fun clearSession() {

        // Obtener los identificadores antes de borrar la sesión.
        val institucionId = getInstitucionId()
        val sedeId = getSedeId()
        val usuarioId = getUserId()

        // Limpiar la asistencia de este usuario y esta sede.
        appContext.getSharedPreferences(
            "asistencia_prefs_${institucionId}_${sedeId}_${usuarioId}",
            Context.MODE_PRIVATE
        ).edit().clear().apply()

        // Limpiar los datos de sesión.
        prefs.edit().clear().apply()
        appContext.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            .edit().clear().apply()
        appContext.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .edit().clear().apply()
        appContext.getSharedPreferences("ASIGNACIONES_PAE", Context.MODE_PRIVATE)
            .edit().clear().apply()
        appContext.getSharedPreferences("ASISTENCIA_PAE", Context.MODE_PRIVATE)
            .edit().clear().apply()

        // Limpiar el almacenamiento antiguo y caches por cuenta/sede.
        appContext.getSharedPreferences("asistencia_prefs", Context.MODE_PRIVATE)
            .edit().clear().apply()
        appContext.getSharedPreferences("JEFA_NOTIFS_STORE", Context.MODE_PRIVATE)
            .edit().clear().apply()
        appContext.getSharedPreferences("MANIP_NOTIFS_STORE", Context.MODE_PRIVATE)
            .edit().clear().apply()
        appContext.getSharedPreferences("ENTREGAS_RECIBIDAS_PREFS", Context.MODE_PRIVATE)
            .edit().clear().apply()
        appContext.getSharedPreferences("SUSTITUCIONES_PLATO", Context.MODE_PRIVATE)
            .edit().clear().apply()
        com.example.movilmanupuladora.ui.manipuladora_Jefe.InventarioManager.limpiarProductos(appContext)
        PreparacionSyncManager.limpiarCacheEnMemoria()

        RetrofitClient.authToken = null
    }

    // Comprueba si hay una sesión activa.
    fun isLoggedIn(): Boolean {
        return !fetchAuthToken().isNullOrEmpty()
    }

    fun getUserName(): String? =
        prefs.getString(KEY_USER_NAME, null)

    fun getUserRole(): String? =
        prefs.getString(KEY_USER_ROLE, null)

    fun getUserEmail(): String? =
        prefs.getString(KEY_USER_EMAIL, null)

    fun getUserPhone(): String? =
        prefs.getString(KEY_USER_PHONE, null)

    // Guarda el plato seleccionado en todas las preferencias de sincronización (SIRAE_SESSION, ManipuladoraJefe, TURNO_PAE)
    fun savePlatoSeleccionado(nombre: String, id: Int? = null) {
        val editor = prefs.edit()
            .putString("plato_seleccionado_nombre", nombre)

        if (id != null && id > 0) {
            editor.putInt("plato_seleccionado_id", id)
        } else {
            editor.remove("plato_seleccionado_id")
        }
        editor.apply()

        try {
            val jefaPrefs = appContext.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            val jefaEditor = jefaPrefs.edit().putString("plato_actual", nombre)
            if (id != null && id > 0) jefaEditor.putInt("plato_id", id)
            jefaEditor.apply()

            val turnoPrefs = appContext.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            val turnoEditor = turnoPrefs.edit().putString("plato_nombre", nombre)
            if (id != null && id > 0) turnoEditor.putInt("plato_id", id)
            turnoEditor.apply()
        } catch (_: Exception) { }
    }

    fun getPlatoSeleccionadoNombre(): String =
        prefs.getString(
            "plato_seleccionado_nombre",
            ""
        ) ?: ""

    fun getPlatoSeleccionadoId(): Int =
        prefs.getInt("plato_seleccionado_id", -1)

    /**
     * Obtiene el plato seleccionado por la Jefa para el turno actual.
     */
    fun getPlatoJefa(context: Context): String {
        val fechaHoy = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
        getPlatoDiaServicio(context, fechaHoy, "Desayuno")?.takeIf { it.isNotBlank() }?.let { return it }
        getPlatoDiaServicio(context, fechaHoy, "Almuerzo")?.takeIf { it.isNotBlank() }?.let { return it }
        getPlatoDiaServicio(context, fechaHoy, "Merienda")?.takeIf { it.isNotBlank() }?.let { return it }

        val turnoPref = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
        val jefaPref = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)

        return turnoPref.getString("plato_desayuno", null)?.takeIf { it.isNotBlank() }
            ?: turnoPref.getString("plato_almuerzo", null)?.takeIf { it.isNotBlank() }
            ?: turnoPref.getString("plato_merienda", null)?.takeIf { it.isNotBlank() }
            ?: jefaPref.getString("plato_desayuno", null)?.takeIf { it.isNotBlank() }
            ?: jefaPref.getString("plato_almuerzo", null)?.takeIf { it.isNotBlank() }
            ?: jefaPref.getString("plato_merienda", null)?.takeIf { it.isNotBlank() }
            ?: turnoPref.getString("plato_nombre", null)?.takeIf { it.isNotBlank() }
            ?: jefaPref.getString("plato_actual", null)?.takeIf { it.isNotBlank() }
            ?: prefs.getString("plato_seleccionado_nombre", null)?.takeIf { it.isNotBlank() }
            ?: ""
    }

    /**
     * Guarda el plato asignado a un servicio específico (Desayuno, Almuerzo, Merienda).
     */
    fun savePlatoServicio(context: Context, servicio: String, nombre: String, id: Int? = null) {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val turnoPref = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE).edit()
        val jefaPref = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE).edit()

        turnoPref.putString("plato_$servKey", nombre)
        jefaPref.putString("plato_$servKey", nombre)

        if (id != null && id > 0) {
            turnoPref.putInt("plato_${servKey}_id", id)
            jefaPref.putInt("plato_${servKey}_id", id)
        } else {
            turnoPref.remove("plato_${servKey}_id")
            jefaPref.remove("plato_${servKey}_id")
        }
        turnoPref.apply()
        jefaPref.apply()
    }

    /**
     * Elimina la asignación de un servicio específico.
     */
    fun desasignarPlatoServicio(context: Context, servicio: String) {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE).edit()
            .remove("plato_$servKey")
            .remove("plato_${servKey}_id")
            .apply()
        context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE).edit()
            .remove("plato_$servKey")
            .remove("plato_${servKey}_id")
            .apply()
    }

    /**
     * Obtiene el nombre del plato asignado a un servicio específico.
     */
    fun getPlatoServicio(context: Context, servicio: String): String? {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val turnoVal = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            .getString("plato_$servKey", null)
        if (!turnoVal.isNullOrBlank()) return turnoVal

        return context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .getString("plato_$servKey", null)
    }

    /**
     * Obtiene el ID del plato asignado a un servicio específico.
     */
    fun getPlatoServicioId(context: Context, servicio: String): Int {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val tId = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            .getInt("plato_${servKey}_id", -1)
        if (tId != -1) return tId

        return context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .getInt("plato_${servKey}_id", -1)
    }

    private fun clavePlanDiaSede(fecha: String, servKey: String): String {
        val idSede = getSedeId()
        return if (idSede > 0) "plan_${idSede}_${fecha}_${servKey}" else "plan_${fecha}_${servKey}"
    }

    fun saveNinosPresentesMenuDia(context: Context, fecha: String, ninos: Int) {
        if (ninos <= 0) return
        val key = clavePlanDiaSede(fecha, "ninos_presentes")
        context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .edit()
            .putInt(key, ninos)
            .apply()
    }

    fun getNinosPresentesMenuDia(context: Context, fecha: String): Int {
        val key = clavePlanDiaSede(fecha, "ninos_presentes")
        return context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .getInt(key, 0)
    }

    /**
     * Guarda el plato asignado a un día específico (fecha yyyy-MM-dd) y servicio (Desayuno, Almuerzo, Merienda) aislado por sede.
     */
    fun savePlatoDiaServicio(context: Context, fecha: String, servicio: String, nombre: String, id: Int? = null) {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val key = clavePlanDiaSede(fecha, servKey)
        val turnoPref = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE).edit()
        val jefaPref = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE).edit()

        turnoPref.putString(key, nombre)
        jefaPref.putString(key, nombre)

        if (id != null && id > 0) {
            turnoPref.putInt("${key}_id", id)
            jefaPref.putInt("${key}_id", id)
        } else {
            turnoPref.remove("${key}_id")
            jefaPref.remove("${key}_id")
        }
        turnoPref.apply()
        jefaPref.apply()

        // También actualiza la clave general del servicio para que la manipuladora lo vea inmediatamente
        savePlatoServicio(context, servicio, nombre, id)
    }

    /**
     * Desasigna el plato de un día y servicio específico de la sede actual.
     */
    fun desasignarPlatoDiaServicio(context: Context, fecha: String, servicio: String) {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val key = clavePlanDiaSede(fecha, servKey)
        context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE).edit()
            .remove(key)
            .remove("${key}_id")
            .apply()
        context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE).edit()
            .remove(key)
            .remove("${key}_id")
            .apply()

        desasignarPlatoServicio(context, servicio)
    }

    /**
     * Elimina de la caché local de esta sede cualquier menú (fecha + servicio) que ya no exista
     * en la respuesta oficial de /api/menus/ del backend. Solo debe llamarse tras respuesta HTTP exitosa.
     */
    fun reconciliarMenusSedeDesdeBackend(context: Context, idSede: Int, clavesActivas: Set<String>) {
        val prefijoPlan = if (idSede > 0) "plan_${idSede}_" else "plan_"
        val servicios = setOf("desayuno", "almuerzo", "merienda")
        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

        listOf("TURNO_PAE", "ManipuladoraJefe").forEach { prefName ->
            val sp = context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val editor = sp.edit()
            var cambios = false
            for (key in sp.all.keys.toList()) {
                if (!key.startsWith(prefijoPlan)) continue
                val sufijo = key.removePrefix(prefijoPlan)
                val serv = servicios.firstOrNull { sufijo.endsWith("_$it") } ?: continue
                if (sufijo !in clavesActivas) {
                    editor.remove(key)
                    editor.remove("${key}_id")
                    cambios = true
                }
            }
            for (serv in servicios) {
                if ("${fechaHoy}_${serv}" !in clavesActivas) {
                    editor.remove("plato_${serv}")
                    editor.remove("plato_${serv}_id")
                    cambios = true
                }
            }
            if (cambios) editor.apply()
        }
    }

    private val FECHAS_20_DIAS = listOf(
        "2026-10-19", "2026-10-20", "2026-10-21", "2026-10-22", "2026-10-23",
        "2026-10-26", "2026-10-27", "2026-10-28", "2026-10-29", "2026-10-30",
        "2026-11-02", "2026-11-03", "2026-11-04", "2026-11-05", "2026-11-06",
        "2026-11-09", "2026-11-10", "2026-11-11", "2026-11-12", "2026-11-13"
    )

    private val PLATOS_DESAYUNO_20 = listOf(
        "Huevos pericos con arroz blanco",
        "Chocolate con arepa de maíz y queso",
        "Huevos revueltos con tajadas de maduro",
        "Colada de avena con galletas de soda",
        "Huevos cocidos con arepa de choclo",
        "Sorbete de guayaba con tostadas",
        "Huevos pericos con chocolate en leche",
        "Colada de quinua con panela y arepa",
        "Huevos revueltos con tomate y cebolla",
        "Avena caliente con galleta cuca",
        "Huevos tibios con arepa redonda",
        "Chocolate tradicional con queso campesino",
        "Tortilla de huevo con verduras",
        "Bebida láctea con arepa y huevo",
        "Colada de maicena con galletas",
        "Huevos revueltos con arroz y fruta",
        "Chocolate en leche con pan integral",
        "Huevos con hogao y arepa blanca",
        "Avena con leche y fruta picada",
        "Huevos pericos con colada casera"
    )

    private val PLATOS_ALMUERZO_20 = listOf(
        "Pollo en salsa blanca con arroz y ensalada",
        "Lentejas guisadas con colada de quinua",
        "Carne de res guisada con arroz y maduro",
        "Frijoles guisados con papa y arroz con fideos",
        "Torta de huevo con arroz y verduras al vapor",
        "Sancocho de pollo escolar con arroz blanco",
        "Carne molida con lentejas y arroz",
        "Guiso de carne de cerdo con papa y arroz",
        "Pollo a la plancha con arroz y puré de papa",
        "Frijol rojo con plátano y arroz blanco",
        "Albóndigas de carne en salsa con arroz",
        "Pechuga de pollo desmechada con arroz y ensalada",
        "Lentejas con huevo cocido y arroz",
        "Carne en bistec con arroz y papa cocida",
        "Estofado de pollo campesino con arroz",
        "Arroz con pollo y verduras acompañado de ensalada",
        "Carne de res salteada con verduras y arroz",
        "Sopa de lentejas con carne y arroz",
        "Pollo guisado con zanahoria y habichuela",
        "Cazuela escolar de frijoles con arroz y ensalada"
    )

    private val PLATOS_MERIENDA_20 = listOf(
        "Leche con galleta cuca y mango",
        "Yogurt con galleta de soda y mandarina",
        "Refresco de avena con arequipe y galleta",
        "Bocadillo con queso y bebida láctea",
        "Leche con galletas dulces kraker y banano",
        "Jugo de naranja con galleta de soda",
        "Colada de maicena con fruta fresca",
        "Leche con galleta cuca y papaya picada",
        "Yogurt con galletas dulces y manzana",
        "Refresco de guayaba con tostada y fruta",
        "Bebida láctea con galleta y mandarina",
        "Leche con panela y galletas kraker",
        "Yogurt con fruta de temporada y galleta",
        "Refresco de fruta natural con galleta de soda",
        "Leche chocolatada con galleta dulce",
        "Colada con fruta picada y galleta",
        "Leche con galleta y porción de banano",
        "Yogurt con queso y galleta de agua",
        "Bebida de avena con fruta y galleta dulce",
        "Leche con galleta cuca y fruta fresca"
    )

    fun saveEstadoMenuDiaServicio(context: Context, fecha: String, servicio: String, estado: String) {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val key = "${clavePlanDiaSede(fecha, servKey)}_estado"
        context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE).edit()
            .putString(key, estado)
            .apply()
        context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE).edit()
            .putString(key, estado)
            .apply()
    }

    fun getEstadoMenuDiaServicio(context: Context, fecha: String, servicio: String): String {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val key = "${clavePlanDiaSede(fecha, servKey)}_estado"
        val tEst = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            .getString(key, null)
        if (!tEst.isNullOrBlank()) return tEst
        val jEst = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .getString(key, null)
        return jEst ?: ""
    }

    fun savePlatoRechazadoDiaServicio(context: Context, fecha: String, servicio: String, nombrePlato: String) {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val key = "${clavePlanDiaSede(fecha, servKey)}_rechazado_plato"
        val prefs = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE).edit()
        if (nombrePlato.isBlank()) prefs.remove(key) else prefs.putString(key, nombrePlato.trim())
        prefs.apply()
    }

    fun getPlatoRechazadoDiaServicio(context: Context, fecha: String, servicio: String): String {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val key = "${clavePlanDiaSede(fecha, servKey)}_rechazado_plato"
        return context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .getString(key, null) ?: ""
    }

    fun savePlatoMetaCache(context: Context, nombrePlato: String, imagenUrl: String?, componentes: String?) {
        val norm = nombrePlato.trim().lowercase()
        if (norm.isBlank()) return
        val normLimpio = limpiarPrefijoMenu(nombrePlato).trim().lowercase()
        val editor = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE).edit()
        if (!imagenUrl.isNullOrBlank()) {
            val urlTrim = imagenUrl.trim()
            editor.putString("plato_cache_img_$norm", urlTrim)
            if (normLimpio.isNotBlank() && normLimpio != norm) {
                editor.putString("plato_cache_img_$normLimpio", urlTrim)
            }
        }
        if (!componentes.isNullOrBlank()) {
            val compTrim = componentes.trim()
            editor.putString("plato_cache_comp_$norm", compTrim)
            if (normLimpio.isNotBlank() && normLimpio != norm) {
                editor.putString("plato_cache_comp_$normLimpio", compTrim)
            }
        }
        editor.apply()
    }

    fun getPlatoImagenUrlCache(context: Context, nombrePlato: String): String? {
        val norm = nombrePlato.trim().lowercase()
        if (norm.isBlank()) return null
        val prefs = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
        val directa = prefs.getString("plato_cache_img_$norm", null)?.takeIf { it.isNotBlank() }
        if (directa != null) return directa
        val normLimpio = limpiarPrefijoMenu(nombrePlato).trim().lowercase()
        if (normLimpio.isNotBlank() && normLimpio != norm) {
            val porLimpio = prefs.getString("plato_cache_img_$normLimpio", null)?.takeIf { it.isNotBlank() }
            if (porLimpio != null) return porLimpio
        }
        // Respaldo: si no hay URL de Cloudinary en caché, generar URL determinística de imagen IA para el plato
        return com.example.movilmanupuladora.data.model.SugerenciaIAItem(nombrePlato = nombrePlato)
            .obtenerUrlImagenReal()
    }

    fun getPlatoComponentesCache(context: Context, nombrePlato: String): String? {
        val norm = nombrePlato.trim().lowercase()
        if (norm.isBlank()) return null
        return context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .getString("plato_cache_comp_$norm", null)
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * Retorna true si el día tiene al menos un plato ya enviado al supervisor
     * que aún está pendiente de aprobación (excluye Borrador y Aprobado).
     */
    fun estaDiaPendienteAprobacion(context: Context, fecha: String): Boolean {
        val servicios = listOf("Desayuno", "Almuerzo", "Merienda")
        for (serv in servicios) {
            val plato = getPlatoDiaServicio(context, fecha, serv)
            if (!plato.isNullOrBlank()) {
                val estado = getEstadoMenuDiaServicio(context, fecha, serv).trim()
                val esBorrador = estado.isBlank() || estado.equals("Borrador", ignoreCase = true)
                val esAprobado = estado.equals("Aprobado", ignoreCase = true) ||
                    estado.equals("Aprobada", ignoreCase = true)
                if (!esBorrador && !esAprobado) return true
            }
        }
        return false
    }

    /**
     * Obtiene el plato de un día y servicio específico.
     */
    fun getPlatoDiaServicio(context: Context, fecha: String, servicio: String): String? {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val key = clavePlanDiaSede(fecha, servKey)
        val tVal = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            .getString(key, null)
        if (!tVal.isNullOrBlank()) return limpiarPrefijoMenu(tVal)

        val jVal = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .getString(key, null)
        if (!jVal.isNullOrBlank()) return limpiarPrefijoMenu(jVal)

        return null
    }

    /**
     * Obtiene el ID del plato de un día y servicio específico.
     */
    fun getPlatoDiaServicioId(context: Context, fecha: String, servicio: String): Int {
        val servKey = when (servicio.lowercase()) {
            "desayuno" -> "desayuno"
            "almuerzo" -> "almuerzo"
            "merienda" -> "merienda"
            else -> "desayuno"
        }
        val key = clavePlanDiaSede(fecha, servKey)
        val tId = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE)
            .getInt("${key}_id", -1)
        if (tId != -1) return tId

        val jId = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
            .getInt("${key}_id", -1)
        if (jId != -1) return jId

        return -1
    }

    /**
     * Obtiene el ID del plato que seleccionó la Jefa.
     */
    fun getPlatoJefaId(context: Context): Int {
        val turnoId = context.getSharedPreferences("TURNO_PAE", Context.MODE_PRIVATE).getInt("plato_id", -1)
        if (turnoId > 0) return turnoId

        val jefaId = context.getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE).getInt("plato_id", -1)
        if (jefaId > 0) return jefaId

        return prefs.getInt("plato_seleccionado_id", -1)
    }

    /**
     * Busca el componente asignado al usuario actualmente autenticado.
     *
     * Permite consultar por servicio específico (Desayuno, Almuerzo, Merienda)
     * o general del día.
     */
    fun getComponenteAsignado(context: Context, servicio: String? = null): String? {
        val jefaPrefs = context.getSharedPreferences(
            "ManipuladoraJefe",
            Context.MODE_PRIVATE
        )
        val asigPrefs = context.getSharedPreferences(
            "ASIGNACIONES_PAE",
            Context.MODE_PRIVATE
        )
        val fechaHoyComp = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
        val ultimaFechaComp = asigPrefs.getString("ultima_fecha_comp", "").orEmpty()
        if (ultimaFechaComp.isNotBlank() && !ultimaFechaComp.endsWith(fechaHoyComp)) {
            return null
        }

        val rol = getUserRole()?.lowercase() ?: ""
        val compJefa = jefaPrefs.getString("comp_jefa", null)
        val correoUser = getUserEmail()?.trim()?.lowercase()
        val nombreUser = getUserName()?.trim()?.lowercase()

        // Si el usuario es la Jefa o tiene rol de coordinación.
        if (!compJefa.isNullOrBlank() &&
            (
                rol.contains("jef") ||
                rol.contains("coord") ||
                nombreUser?.contains("isa") == true ||
                correoUser?.contains("isa") == true
            )
        ) {
            return compJefa
        }

        val myUid = getUserId()
        val keyCorreo = correoUser?.replace("@", "_")?.replace(".", "_") ?: ""
        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val serv = servicio ?: "Desayuno"

        // PRIORIDAD ABSOLUTA: Asignación directa guardada por la Jefa por correo, UID o nombre
        if (keyCorreo.isNotBlank()) {
            val cServCorreo = jefaPrefs.getString("comp_correo_${serv}_$keyCorreo", null)
                ?: jefaPrefs.getString("comp_correo_$keyCorreo", null)
                ?: asigPrefs.getString("comp_correo_${serv}_$keyCorreo", null)
                ?: asigPrefs.getString("comp_correo_$keyCorreo", null)
            if (!cServCorreo.isNullOrBlank()) return cServCorreo
        }

        if (myUid > 0) {
            val cServUid = jefaPrefs.getString("comp_uid_${serv}_$myUid", null)
                ?: jefaPrefs.getString("comp_uid_$myUid", null)
                ?: asigPrefs.getString("comp_uid_${serv}_$myUid", null)
                ?: asigPrefs.getString("comp_uid_$myUid", null)
            if (!cServUid.isNullOrBlank()) return cServUid
        }

        if (!nombreUser.isNullOrBlank()) {
            val normNombre = normalizar(nombreUser)
            val cNombre = jefaPrefs.getString("comp_${serv}_$normNombre", null)
                ?: jefaPrefs.getString("comp_$normNombre", null)
                ?: asigPrefs.getString("comp_${serv}_$normNombre", null)
                ?: asigPrefs.getString("comp_$normNombre", null)
            if (!cNombre.isNullOrBlank()) return cNombre

            val primerNombre = nombreUser.trim().split(" ").firstOrNull() ?: ""
            if (primerNombre.isNotBlank()) {
                val normPrimer = normalizar(primerNombre)
                val cPrimer = jefaPrefs.getString("comp_${serv}_$normPrimer", null)
                    ?: jefaPrefs.getString("comp_$normPrimer", null)
                    ?: asigPrefs.getString("comp_${serv}_$normPrimer", null)
                    ?: asigPrefs.getString("comp_$normPrimer", null)
                if (!cPrimer.isNullOrBlank()) return cPrimer
            }
        }

        // PRIORIDAD 2: Asignación por servicio específico en claves comp_correo_ / comp_uid_
        if (correoUser?.contains("pool") == true || nombreUser?.contains("pool") == true || myUid == 21) {
            val pServ = asigPrefs.getString("asig_pool_${fechaHoy}_${serv}", null)
                ?: asigPrefs.getString("comp_pool_${serv}", null)
                ?: asigPrefs.getString("comp_uid_${serv}_21", null)
                ?: asigPrefs.getString("comp_pool", null)
                ?: asigPrefs.getString("comp_uid_21", null)
            if (!pServ.isNullOrBlank()) return pServ
        }
        if (correoUser?.contains("deis") == true || nombreUser?.contains("deis") == true || myUid == 24) {
            val dServ = asigPrefs.getString("asig_deis_${fechaHoy}_${serv}", null)
                ?: asigPrefs.getString("comp_deis_${serv}", null)
                ?: asigPrefs.getString("comp_uid_${serv}_24", null)
                ?: asigPrefs.getString("comp_deis", null)
                ?: asigPrefs.getString("comp_uid_24", null)
            if (!dServ.isNullOrBlank()) return dServ
        }

        if (keyCorreo.isNotBlank()) {
            val cServ = asigPrefs.getString("comp_correo_${serv}_$keyCorreo", null)
                ?: jefaPrefs.getString("comp_correo_${serv}_$keyCorreo", null)
            if (!cServ.isNullOrBlank()) return cServ
        }
        if (myUid > 0) {
            val cServUid = asigPrefs.getString("comp_uid_${serv}_$myUid", null)
                ?: jefaPrefs.getString("comp_uid_${serv}_$myUid", null)
            if (!cServUid.isNullOrBlank()) return cServUid
        }

        // PRIORIDAD 3: Asignación en cualquier servicio de la fecha de hoy
        val prefixHoy = "asig_${fechaHoy}_"
        val prefixCorreoHoy = "asig_correo_${fechaHoy}_"
        for ((k, v) in asigPrefs.all) {
            if (k.startsWith(prefixCorreoHoy) && v is String && correoUser != null) {
                if (v.trim().equals(correoUser, ignoreCase = true)) {
                    val resto = k.removePrefix(prefixCorreoHoy)
                    val partes = resto.split("_")
                    if (partes.size >= 2) return partes.subList(1, partes.size).joinToString("_")
                }
            }
            if (k.startsWith(prefixHoy) && !k.startsWith("asig_correo_") && !k.startsWith("asig_uid_") && v is String) {
                val cocineraNombre = v.trim().lowercase()
                if (nombreUser != null && (cocineraNombre.contains(nombreUser) || nombreUser.contains(cocineraNombre))) {
                    val resto = k.removePrefix(prefixHoy)
                    val partes = resto.split("_")
                    if (partes.size >= 2) return partes.subList(1, partes.size).joinToString("_")
                }
                if (correoUser?.contains("pool") == true && cocineraNombre.contains("pool")) {
                    val resto = k.removePrefix(prefixHoy)
                    val partes = resto.split("_")
                    if (partes.size >= 2) return partes.subList(1, partes.size).joinToString("_")
                }
                if (correoUser?.contains("deis") == true && cocineraNombre.contains("deis")) {
                    val resto = k.removePrefix(prefixHoy)
                    val partes = resto.split("_")
                    if (partes.size >= 2) return partes.subList(1, partes.size).joinToString("_")
                }
            }
        }

        // PRIORIDAD 4: Claves directas comp_correo_ / comp_uid_
        if (keyCorreo.isNotBlank()) {
            val cGen = asigPrefs.getString("comp_correo_$keyCorreo", null)
                ?: jefaPrefs.getString("comp_correo_$keyCorreo", null)
            if (!cGen.isNullOrBlank()) return cGen
        }
        if (myUid > 0) {
            val cGenUid = asigPrefs.getString("comp_uid_$myUid", null)
                ?: jefaPrefs.getString("comp_uid_$myUid", null)
            if (!cGenUid.isNullOrBlank()) return cGenUid
        }

        // PRIORIDAD 5: Mapeo por ID conocido o correo de las manipuladoras
        val uidKnown = when {
            correoUser?.contains("pool") == true || nombreUser?.contains("pool") == true -> 21
            correoUser?.contains("deis") == true || nombreUser?.contains("deis") == true -> 24
            correoUser?.contains("andrea") == true || nombreUser?.contains("andrea") == true -> 20
            correoUser?.contains("andres") == true || nombreUser?.contains("andres") == true -> 30
            else -> null
        }
        if (uidKnown != null) {
            val compK = asigPrefs.getString("comp_uid_${serv}_$uidKnown", null)
                ?: asigPrefs.getString("comp_uid_$uidKnown", null)
                ?: jefaPrefs.getString("comp_uid_$uidKnown", null)
            if (!compK.isNullOrBlank()) return compK
        }

        // PRIORIDAD 6: Búsqueda directa por nombre completo o primer nombre del usuario en jefaPrefs
        if (!nombreUser.isNullOrBlank()) {
            val normNombre = normalizar(nombreUser)
            val cNombre = jefaPrefs.getString("comp_$normNombre", null)
                ?: asigPrefs.getString("comp_$normNombre", null)
            if (!cNombre.isNullOrBlank()) return cNombre

            val primerNombre = nombreUser.trim().split(" ").firstOrNull() ?: ""
            if (primerNombre.isNotBlank()) {
                val normPrimer = normalizar(primerNombre)
                val cPrimer = jefaPrefs.getString("comp_$normPrimer", null)
                    ?: asigPrefs.getString("comp_$normPrimer", null)
                if (!cPrimer.isNullOrBlank()) return cPrimer
            }
        }

        return null
    }

    private fun normalizar(texto: String?): String {
        if (texto.isNullOrBlank()) return ""
        val sinTildes = java.text.Normalizer.normalize(texto, java.text.Normalizer.Form.NFD)
            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
        return sinTildes.lowercase().trim()
            .replace("@", "_")
            .replace(".", "_")
            .replace(" ", "_")
    }
}

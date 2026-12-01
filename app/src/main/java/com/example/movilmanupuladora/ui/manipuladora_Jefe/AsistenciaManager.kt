package com.example.movilmanupuladora.ui.manipuladora_Jefe

import android.content.Context
import android.content.SharedPreferences
import com.example.movilmanupuladora.utils.SessionManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AsistenciaManager {

    private const val PREFS_NAME = "asistencia_prefs"

    private fun getPrefs(context: Context): SharedPreferences {
        val sm = SessionManager(context)
        val instId = sm.getInstitucionId()
        val sedeId = sm.getSedeId()
        val userId = sm.getUserId()
        val nombre = if (userId > 0) {
            "asistencia_prefs_${instId}_${sedeId}_${userId}"
        } else {
            PREFS_NAME
        }
        return context.getSharedPreferences(nombre, Context.MODE_PRIVATE)
    }
    private const val KEY_MANANA = "asistencia_manana"
    private const val KEY_TARDE = "asistencia_tarde"
    private const val KEY_PRIMARIA = "asistencia_primaria"
    private const val KEY_SECUNDARIA = "asistencia_secundaria"
    private const val KEY_FECHA_DETALLE = "fecha_detalle_grados"
    private const val KEY_FECHA_ASISTENCIA = "fecha_asistencia"

    // Claves por grado
    private const val KEY_JAR = "grado_jar"
    private const val KEY_P1 = "grado_p1"
    private const val KEY_P2 = "grado_p2"
    private const val KEY_P3 = "grado_p3"
    private const val KEY_P4 = "grado_p4"
    private const val KEY_P5 = "grado_p5"

    private const val KEY_S6 = "grado_s6"
    private const val KEY_S7 = "grado_s7"
    private const val KEY_S8 = "grado_s8"
    private const val KEY_S9 = "grado_s9"
    private const val KEY_S10 = "grado_s10"
    private const val KEY_S11 = "grado_s11"

    private fun obtenerFechaHoy(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
    }

    // =========================================================
    // GUARDAR Y OBTENER DETALLE POR GRADO (Por Fecha Dinámica)
    // =========================================================

    fun guardarDetalleGradosFecha(context: Context, fecha: String, detalle: Map<String, String>) {
        val editor = getPrefs(context).edit()
        val prefix = "asist_${fecha}_"
        editor.putString(KEY_FECHA_DETALLE, fecha)
        editor.putString(prefix + KEY_JAR, detalle["jar"].orEmpty())
        editor.putString(prefix + KEY_P1, detalle["p1"].orEmpty())
        editor.putString(prefix + KEY_P2, detalle["p2"].orEmpty())
        editor.putString(prefix + KEY_P3, detalle["p3"].orEmpty())
        editor.putString(prefix + KEY_P4, detalle["p4"].orEmpty())
        editor.putString(prefix + KEY_P5, detalle["p5"].orEmpty())

        editor.putString(prefix + KEY_S6, detalle["s6"].orEmpty())
        editor.putString(prefix + KEY_S7, detalle["s7"].orEmpty())
        editor.putString(prefix + KEY_S8, detalle["s8"].orEmpty())
        editor.putString(prefix + KEY_S9, detalle["s9"].orEmpty())
        editor.putString(prefix + KEY_S10, detalle["s10"].orEmpty())
        editor.putString(prefix + KEY_S11, detalle["s11"].orEmpty())
        editor.apply()
    }

    fun guardarDetalleGradosFechaJornada(
        context: Context,
        fecha: String,
        jornada: String,
        detalle: Map<String, String>
    ) {
        val j = jornada.uppercase(Locale.getDefault())
        val editor = getPrefs(context).edit()
        val prefix = "asist_${fecha}_${j}_"
        val claves = listOf("jar", "p1", "p2", "p3", "p4", "p5", "s6", "s7", "s8", "s9", "s10", "s11")
        for (c in claves) {
            editor.putString(prefix + c, detalle[c].orEmpty())
        }
        editor.apply()

        // Actualizar también el detalle combinado de la fecha (Mañana + Tarde)
        val otraJornada = if (j == "MANANA") "TARDE" else "MANANA"
        val otroDetalle = obtenerDetalleGradosFechaJornada(context, fecha, otraJornada)
        val combinado = claves.associateWith { c ->
            val v1 = detalle[c]?.toIntOrNull() ?: 0
            val v2 = otroDetalle[c]?.toIntOrNull() ?: 0
            val sum = v1 + v2
            if (sum > 0) sum.toString() else ""
        }
        guardarDetalleGradosFecha(context, fecha, combinado)
    }

    fun obtenerDetalleGradosFechaJornada(
        context: Context,
        fecha: String,
        jornada: String
    ): Map<String, String> {
        val j = jornada.uppercase(Locale.getDefault())
        val prefs = getPrefs(context)
        val prefix = "asist_${fecha}_${j}_"
        val claves = listOf("jar", "p1", "p2", "p3", "p4", "p5", "s6", "s7", "s8", "s9", "s10", "s11")
        val mapa = claves.associateWith { c -> prefs.getString(prefix + c, "") ?: "" }
        if (mapa.values.any { it.isNotBlank() }) {
            return mapa
        }
        // Retrocompatibilidad: si es MANANA y no hay clave por jornada, usar el detalle general de la fecha
        // siempre que TARDE no tenga ya registros propios
        if (j == "MANANA") {
            val prefixTarde = "asist_${fecha}_TARDE_"
            val tieneTarde = claves.any { (prefs.getString(prefixTarde + it, "") ?: "").isNotBlank() }
            if (!tieneTarde) {
                return obtenerDetalleGradosFecha(context, fecha)
            }
        }
        return emptyMap()
    }

    fun guardarDetalleGradosHoy(context: Context, detalle: Map<String, String>) {
        guardarDetalleGradosFecha(context, obtenerFechaHoy(), detalle)
    }

    fun obtenerDetalleGradosFecha(context: Context, fecha: String): Map<String, String> {
        val prefs = getPrefs(context)
        val prefix = "asist_${fecha}_"

        val jar = prefs.getString(prefix + KEY_JAR, "") ?: ""
        val p1 = prefs.getString(prefix + KEY_P1, "") ?: ""
        val p2 = prefs.getString(prefix + KEY_P2, "") ?: ""
        val p3 = prefs.getString(prefix + KEY_P3, "") ?: ""
        val p4 = prefs.getString(prefix + KEY_P4, "") ?: ""
        val p5 = prefs.getString(prefix + KEY_P5, "") ?: ""
        val s6 = prefs.getString(prefix + KEY_S6, "") ?: ""
        val s7 = prefs.getString(prefix + KEY_S7, "") ?: ""
        val s8 = prefs.getString(prefix + KEY_S8, "") ?: ""
        val s9 = prefs.getString(prefix + KEY_S9, "") ?: ""
        val s10 = prefs.getString(prefix + KEY_S10, "") ?: ""
        val s11 = prefs.getString(prefix + KEY_S11, "") ?: ""

        // Si se guardó específicamente para esta fecha
        if (jar.isNotBlank() || p1.isNotBlank() || p2.isNotBlank() || p3.isNotBlank() ||
            p4.isNotBlank() || p5.isNotBlank() || s6.isNotBlank() || s7.isNotBlank() ||
            s8.isNotBlank() || s9.isNotBlank() || s10.isNotBlank() || s11.isNotBlank()) {
            return mapOf(
                "jar" to jar, "p1" to p1, "p2" to p2, "p3" to p3,
                "p4" to p4, "p5" to p5, "s6" to s6, "s7" to s7,
                "s8" to s8, "s9" to s9, "s10" to s10, "s11" to s11
            )
        }

        // Retrocompatibilidad con la fecha del día registrada previamente
        val fechaGuardada = prefs.getString(KEY_FECHA_DETALLE, null)
        if (fechaGuardada == fecha) {
            return mapOf(
                "jar" to (prefs.getString(KEY_JAR, "") ?: ""),
                "p1" to (prefs.getString(KEY_P1, "") ?: ""),
                "p2" to (prefs.getString(KEY_P2, "") ?: ""),
                "p3" to (prefs.getString(KEY_P3, "") ?: ""),
                "p4" to (prefs.getString(KEY_P4, "") ?: ""),
                "p5" to (prefs.getString(KEY_P5, "") ?: ""),
                "s6" to (prefs.getString(KEY_S6, "") ?: ""),
                "s7" to (prefs.getString(KEY_S7, "") ?: ""),
                "s8" to (prefs.getString(KEY_S8, "") ?: ""),
                "s9" to (prefs.getString(KEY_S9, "") ?: ""),
                "s10" to (prefs.getString(KEY_S10, "") ?: ""),
                "s11" to (prefs.getString(KEY_S11, "") ?: "")
            )
        }

        // Si no hay registro para esta fecha (ej. no hubo clases, día futuro o sin reporte): devuelve vacío
        return emptyMap()
    }

    fun obtenerTotalFecha(context: Context, fecha: String): Int {
        val prefs = getPrefs(context)
        val p = prefs.getInt("asist_${fecha}_primaria", -1)
        val s = prefs.getInt("asist_${fecha}_secundaria", -1)
        if (p >= 0 || s >= 0) {
            return (p.coerceAtLeast(0)) + (s.coerceAtLeast(0))
        }
        val detalle = obtenerDetalleGradosFecha(context, fecha)
        if (detalle.isEmpty()) return 0
        return detalle.values.mapNotNull { it.toIntOrNull() }.sum()
    }

    fun guardarTotalFecha(context: Context, fecha: String, primaria: Int, secundaria: Int) {
        getPrefs(context)
            .edit()
            .putInt("asist_${fecha}_primaria", primaria)
            .putInt("asist_${fecha}_secundaria", secundaria)
            .apply()
    }

    fun guardarTotalFechaJornada(
        context: Context,
        fecha: String,
        jornada: String,
        primaria: Int,
        secundaria: Int
    ) {
        val j = jornada.uppercase(Locale.getDefault())
        getPrefs(context)
            .edit()
            .putInt("asist_${fecha}_${j}_primaria", primaria)
            .putInt("asist_${fecha}_${j}_secundaria", secundaria)
            .apply()

        val pM = obtenerPrimariaFechaJornada(context, fecha, "MANANA")
        val sM = obtenerSecundariaFechaJornada(context, fecha, "MANANA")
        val pT = obtenerPrimariaFechaJornada(context, fecha, "TARDE")
        val sT = obtenerSecundariaFechaJornada(context, fecha, "TARDE")
        guardarTotalFecha(context, fecha, pM + pT, sM + sT)
    }

    fun obtenerPrimariaFechaJornada(context: Context, fecha: String, jornada: String): Int {
        val j = jornada.uppercase(Locale.getDefault())
        val prefs = getPrefs(context)
        val saved = prefs.getInt("asist_${fecha}_${j}_primaria", -1)
        if (saved >= 0) return saved
        val det = obtenerDetalleGradosFechaJornada(context, fecha, j)
        if (det.isNotEmpty()) {
            return listOf("jar", "p1", "p2", "p3", "p4", "p5").sumOf { det[it]?.toIntOrNull() ?: 0 }
        }
        if (j == "MANANA") {
            val savedTarde = prefs.getInt("asist_${fecha}_TARDE_primaria", -1)
            if (savedTarde < 0) return obtenerPrimariaFecha(context, fecha)
        }
        return 0
    }

    fun obtenerSecundariaFechaJornada(context: Context, fecha: String, jornada: String): Int {
        val j = jornada.uppercase(Locale.getDefault())
        val prefs = getPrefs(context)
        val saved = prefs.getInt("asist_${fecha}_${j}_secundaria", -1)
        if (saved >= 0) return saved
        val det = obtenerDetalleGradosFechaJornada(context, fecha, j)
        if (det.isNotEmpty()) {
            return listOf("s6", "s7", "s8", "s9", "s10", "s11").sumOf { det[it]?.toIntOrNull() ?: 0 }
        }
        if (j == "MANANA") {
            val savedTarde = prefs.getInt("asist_${fecha}_TARDE_secundaria", -1)
            if (savedTarde < 0) return obtenerSecundariaFecha(context, fecha)
        }
        return 0
    }

    fun obtenerPrimariaFecha(context: Context, fecha: String): Int {
        val prefs = getPrefs(context)
        val saved = prefs.getInt("asist_${fecha}_primaria", -1)
        if (saved >= 0) return saved
        val det = obtenerDetalleGradosFecha(context, fecha)
        if (det.isEmpty()) return 0
        return listOf("jar", "p1", "p2", "p3", "p4", "p5").sumOf { det[it]?.toIntOrNull() ?: 0 }
    }

    fun obtenerSecundariaFecha(context: Context, fecha: String): Int {
        val prefs = getPrefs(context)
        val saved = prefs.getInt("asist_${fecha}_secundaria", -1)
        if (saved >= 0) return saved
        val det = obtenerDetalleGradosFecha(context, fecha)
        if (det.isEmpty()) return 0
        return listOf("s6", "s7", "s8", "s9", "s10", "s11").sumOf { det[it]?.toIntOrNull() ?: 0 }
    }

    fun obtenerDetalleGradosHoy(context: Context): Map<String, String> {
        return obtenerDetalleGradosFecha(context, obtenerFechaHoy())
    }

    // =========================================================
    // VALIDACIÓN DE FECHA DE ASISTENCIA
    // =========================================================

    fun esAsistenciaDeHoy(context: Context): Boolean {
        val prefs = getPrefs(context)
        val fechaGuardada = prefs.getString(KEY_FECHA_ASISTENCIA, null)
        return fechaGuardada != null && fechaGuardada == obtenerFechaHoy()
    }

    // =========================================================
    // GUARDAR Y OBTENER PRIMARIA (TRANSICIÓN A 5°)
    // =========================================================

    fun guardarPrimaria(context: Context, cantidad: Int) {
        val editor = getPrefs(context).edit()
        editor.putInt(KEY_PRIMARIA, cantidad)
        editor.putString(KEY_FECHA_ASISTENCIA, obtenerFechaHoy())
        editor.apply()
    }

    fun obtenerPrimaria(context: Context): Int {
        if (!esAsistenciaDeHoy(context)) return 0
        return getPrefs(context)
            .getInt(KEY_PRIMARIA, 0)
    }

    // =========================================================
    // GUARDAR Y OBTENER SECUNDARIA (6° A 11°)
    // =========================================================

    fun guardarSecundaria(context: Context, cantidad: Int) {
        val editor = getPrefs(context).edit()
        editor.putInt(KEY_SECUNDARIA, cantidad)
        editor.putString(KEY_FECHA_ASISTENCIA, obtenerFechaHoy())
        editor.apply()
    }

    fun obtenerSecundaria(context: Context): Int {
        if (!esAsistenciaDeHoy(context)) return 0
        return getPrefs(context)
            .getInt(KEY_SECUNDARIA, 0)
    }

    // =========================================================
    // ASISTENCIA POR JORNADA
    // =========================================================

    fun guardarManana(context: Context, cantidad: Int) {
        val editor = getPrefs(context).edit()
        editor.putInt(KEY_MANANA, cantidad)
        editor.putString(KEY_FECHA_ASISTENCIA, obtenerFechaHoy())
        editor.apply()
    }

    fun guardarTarde(context: Context, cantidad: Int) {
        val editor = getPrefs(context).edit()
        editor.putInt(KEY_TARDE, cantidad)
        editor.putString(KEY_FECHA_ASISTENCIA, obtenerFechaHoy())
        editor.apply()
    }

    fun obtenerManana(context: Context): Int {
        if (!esAsistenciaDeHoy(context)) return 0
        return getPrefs(context)
            .getInt(KEY_MANANA, 0)
    }

    fun obtenerTarde(context: Context): Int {
        if (!esAsistenciaDeHoy(context)) return 0
        return getPrefs(context)
            .getInt(KEY_TARDE, 0)
    }

    fun obtenerTotal(context: Context): Int {
        if (!esAsistenciaDeHoy(context)) return 0
        val p = obtenerPrimaria(context)
        val s = obtenerSecundaria(context)
        val suma = p + s
        return if (suma > 0) suma else obtenerManana(context)
    }

    fun tieneAsistenciaValida(context: Context): Boolean {
        return esAsistenciaDeHoy(context) && obtenerTotal(context) > 0
    }

    // =========================================================
    // BORRAR ASISTENCIA
    // =========================================================

    fun limpiarAsistencia(context: Context) {
        getPrefs(context)
            .edit()
            .clear()
            .apply()
    }

    fun limpiarFecha(context: Context, fecha: String) {
        val editor = getPrefs(context).edit()
        val claves = listOf("jar", "p1", "p2", "p3", "p4", "p5", "s6", "s7", "s8", "s9", "s10", "s11")
        for (c in claves) {
            editor.remove("asist_${fecha}_$c")
            editor.remove("asist_${fecha}_MANANA_$c")
            editor.remove("asist_${fecha}_TARDE_$c")
        }
        editor.remove("asist_${fecha}_primaria")
        editor.remove("asist_${fecha}_secundaria")
        editor.remove("asist_${fecha}_total")
        editor.remove("asist_${fecha}_MANANA_primaria")
        editor.remove("asist_${fecha}_MANANA_secundaria")
        editor.remove("asist_${fecha}_TARDE_primaria")
        editor.remove("asist_${fecha}_TARDE_secundaria")
        if (fecha == obtenerFechaHoy()) {
            editor.remove(KEY_PRIMARIA)
            editor.remove(KEY_SECUNDARIA)
            editor.remove(KEY_MANANA)
            editor.remove(KEY_TARDE)
            editor.remove(KEY_FECHA_ASISTENCIA)
        }
        editor.apply()
    }

    fun sincronizarFechaDesdeBackend(context: Context, fecha: String, porGradoId: Map<Int, Int>) {
        val idsSec = setOf(11, 21, 22, 23, 24, 25)
        val idAKey = mapOf(
            20 to "jar", 15 to "p1", 9 to "p2", 19 to "p3", 16 to "p4", 13 to "p5",
            11 to "s6", 21 to "s7", 22 to "s8", 23 to "s9", 24 to "s10", 25 to "s11"
        )
        var prim = 0
        var sec = 0
        val detalle = mutableMapOf<String, String>()
        for ((gid, cant) in porGradoId) {
            if (gid in idsSec) sec += cant else prim += cant
            val key = idAKey[gid]
            if (key != null && cant > 0) {
                detalle[key] = cant.toString()
            }
        }
        val totalBackend = prim + sec
        if (totalBackend <= 0) {
            limpiarFecha(context, fecha)
            return
        }

        guardarDetalleGradosFecha(context, fecha, detalle)
        guardarTotalFecha(context, fecha, prim, sec)

        val mananaLocal = obtenerPrimariaFechaJornada(context, fecha, "MANANA") +
            obtenerSecundariaFechaJornada(context, fecha, "MANANA")
        val tardeLocal = obtenerPrimariaFechaJornada(context, fecha, "TARDE") +
            obtenerSecundariaFechaJornada(context, fecha, "TARDE")
        val coincideSplitLocal = (mananaLocal + tardeLocal) == totalBackend && (mananaLocal > 0 || tardeLocal > 0)

        if (!coincideSplitLocal) {
            guardarDetalleGradosFechaJornada(context, fecha, "MANANA", detalle)
            guardarTotalFechaJornada(context, fecha, "MANANA", prim, sec)
            guardarTotalFechaJornada(context, fecha, "TARDE", 0, 0)
        }

        if (fecha == obtenerFechaHoy()) {
            guardarPrimaria(context, prim)
            guardarSecundaria(context, sec)
            if (!coincideSplitLocal) {
                guardarManana(context, totalBackend)
                guardarTarde(context, 0)
            }
        }
    }
}
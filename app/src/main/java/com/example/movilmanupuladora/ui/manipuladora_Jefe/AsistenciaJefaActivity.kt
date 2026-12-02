package com.example.movilmanupuladora.ui.manipuladora_Jefe

import com.example.movilmanupuladora.utils.PailaLoaderHelper

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.AsistenciaDiaria
import com.example.movilmanupuladora.data.repository.AsistenciaRepository
import com.example.movilmanupuladora.databinding.ActivityAsistenciaJefaBinding
import com.example.movilmanupuladora.utils.PreparacionSyncManager
import com.example.movilmanupuladora.utils.SedeContratoManager
import com.example.movilmanupuladora.utils.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AsistenciaJefaActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAsistenciaJefaBinding
    private lateinit var asistenciaRepository: AsistenciaRepository
    private lateinit var sessionManager: SessionManager

    private var jornadaActual = "MANANA"

    // Asistencia separada por nivel (Primaria vs Secundaria)
    private var primariaManana = 0
    private var secundariaManana = 0

    private var primariaTarde = 0
    private var secundariaTarde = 0

    // IDs de asistencia para update (PUT)
    private var idAsistenciaPrimariaManana: Int? = null
    private var idAsistenciaSecundariaManana: Int? = null
    private var idAsistenciaPrimariaTarde: Int? = null
    private var idAsistenciaSecundariaTarde: Int? = null

    // IDs de grado en el backend (fallback por nivel y mapa exacto por grado individual)
    private var idGradoPrimaria: Int = 15
    private var idGradoSecundaria: Int = 11
    private val mapaGradoKeyAId = mutableMapOf(
        "jar" to 20, "p1" to 15, "p2" to 9, "p3" to 19, "p4" to 16, "p5" to 13,
        "s6" to 11, "s7" to 21, "s8" to 22, "s9" to 23, "s10" to 24, "s11" to 25
    )
    private val idAsistenciaPorGradoId = mutableMapOf<Int, Int>()

    private val CLAVES_PRIMARIA = listOf("jar", "p1", "p2", "p3", "p4", "p5")
    private val CLAVES_SECUNDARIA = listOf("s6", "s7", "s8", "s9", "s10", "s11")

    // Gramajes PAE oficiales (kg por ración)
    private val GRAMAJE_KG_JARDIN = 0.15
    private val GRAMAJE_KG_PRIMARIA = 0.25
    private val GRAMAJE_KG_SECUNDARIA = 0.38

    private val fechaHoy: String
        get() = intent.getStringExtra("fecha_seleccionada")?.takeIf { it.isNotBlank() }
            ?: SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

    private val esFechaHoy: Boolean
        get() = fechaHoy == SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)?.apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        binding = ActivityAsistenciaJefaBinding.inflate(layoutInflater)
        setContentView(binding.root)

        asistenciaRepository = AsistenciaRepository(RetrofitClient.apiService)
        sessionManager = SessionManager(this)
        sessionManager.fetchAuthToken()

        configurarFecha()
        cargarAsistenciaGuardada()
        configurarJornadas()
        configurarBotones()
        actualizarInterfaz()

        cargarAsistenciaDelBackend()
    }

    private fun configurarFecha() {
        val dateObjetivo = try {
            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).parse(fechaHoy) ?: Date()
        } catch (_: Exception) {
            Date()
        }
        try {
            val formato = SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-CO"))
            val fecha = formato.format(dateObjetivo).replaceFirstChar { it.uppercase() }
            binding.txtFechaAsistencia.text = fecha
        } catch (_: Exception) {
            val formato = SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", Locale.getDefault())
            val fecha = formato.format(dateObjetivo).replaceFirstChar { it.uppercase() }
            binding.txtFechaAsistencia.text = fecha
        }
    }

    private fun cargarAsistenciaGuardada() {
        primariaManana = AsistenciaManager.obtenerPrimariaFechaJornada(this, fechaHoy, "MANANA")
        secundariaManana = AsistenciaManager.obtenerSecundariaFechaJornada(this, fechaHoy, "MANANA")
        primariaTarde = AsistenciaManager.obtenerPrimariaFechaJornada(this, fechaHoy, "TARDE")
        secundariaTarde = AsistenciaManager.obtenerSecundariaFechaJornada(this, fechaHoy, "TARDE")
    }

    private fun cargarAsistenciaDelBackend() {
        val hayDatosPrevios = (primariaManana + secundariaManana + primariaTarde + secundariaTarde) > 0 ||
                SedeContratoManager.obtenerJornadasActivas(this).isNotEmpty()
        if (!hayDatosPrevios) {
            PailaLoaderHelper.mostrar(this, "Cargando asistencia...")
        }
        lifecycleScope.launch {
            try {
                sessionManager.fetchAuthToken()
                try {
                    val sedeIdSync = SedeContratoManager.resolverIdSedeEfectivo(sessionManager)
                    SedeContratoManager.sincronizarSeccionesContrato(this@AsistenciaJefaActivity, sedeIdSync)
                    aplicarJornadasPermitidasContrato()
                    actualizarInterfaz()
                } catch (_: Exception) { }

                // Cargar lo guardado localmente para ESA fecha y jornada (sin inyectar datos de Turnos)
                primariaManana = AsistenciaManager.obtenerPrimariaFechaJornada(this@AsistenciaJefaActivity, fechaHoy, "MANANA")
                secundariaManana = AsistenciaManager.obtenerSecundariaFechaJornada(this@AsistenciaJefaActivity, fechaHoy, "MANANA")
                primariaTarde = AsistenciaManager.obtenerPrimariaFechaJornada(this@AsistenciaJefaActivity, fechaHoy, "TARDE")
                secundariaTarde = AsistenciaManager.obtenerSecundariaFechaJornada(this@AsistenciaJefaActivity, fechaHoy, "TARDE")

                // 2. Identificar IDs de grados válidos del catálogo en el backend (por cada grado individual)
                val gradosRes = asistenciaRepository.obtenerGrados()
                if (gradosRes.isSuccessful && !gradosRes.body().isNullOrEmpty()) {
                    val grados = gradosRes.body()!!
                    val idsDisponibles = grados.mapNotNull { it.obtenerIdReal() }

                    fun normalizarGrado(s: String): String {
                        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
                            .lowercase().trim()
                    }
                    for (g in grados) {
                        val gid = g.obtenerIdReal() ?: continue
                        val nom = normalizarGrado(g.obtenerNombreReal())
                        val key = when {
                            nom.contains("preescolar") || nom.contains("jardin") || nom.contains("transicion") -> "jar"
                            nom.contains("primero") || nom == "1" || nom == "1°" -> "p1"
                            nom.contains("segundo") || nom == "2" || nom == "2°" -> "p2"
                            nom.contains("tercero") || nom == "3" || nom == "3°" -> "p3"
                            nom.contains("cuarto") || nom == "4" || nom == "4°" -> "p4"
                            nom.contains("quinto") || nom == "5" || nom == "5°" -> "p5"
                            nom.contains("sexto") || nom == "6" || nom == "6°" -> "s6"
                            nom.contains("septimo") || nom == "7" || nom == "7°" -> "s7"
                            nom.contains("octavo") || nom == "8" || nom == "8°" -> "s8"
                            nom.contains("noveno") || nom == "9" || nom == "9°" -> "s9"
                            nom.contains("decimo") || nom == "10" || nom == "10°" -> "s10"
                            nom.contains("once") || nom == "11" || nom == "11°" -> "s11"
                            else -> null
                        }
                        if (key != null) mapaGradoKeyAId[key] = gid
                    }

                    idGradoPrimaria = mapaGradoKeyAId["p1"]
                        ?: (if (idsDisponibles.contains(15)) 15 else idsDisponibles.firstOrNull() ?: 15)
                    idGradoSecundaria = mapaGradoKeyAId["s6"]
                        ?: (if (idsDisponibles.contains(11)) 11 else idsDisponibles.lastOrNull() ?: idGradoPrimaria)
                }

                // 3. Obtener asistencias de la fecha seleccionada del backend (filtrando por usuario actual)
                val res = asistenciaRepository.obtenerAsistencias()
                if (res.isSuccessful && res.body() != null) {
                    val lista = res.body()!!
                    val userIdActual = sessionManager.getUserId()
                    val registrosFechaTodos = lista.filter { it.fecha.trim().startsWith(fechaHoy) }
                    val registrosFecha = if (userIdActual > 0) {
                        val propios = registrosFechaTodos.filter {
                            (it.idUsuarioManipuladora ?: it.usuarioManipuladora) == userIdActual
                        }
                        propios
                    } else {
                        registrosFechaTodos
                    }

                    idAsistenciaPorGradoId.clear()
                    val idAKey = mapaGradoKeyAId.entries.associate { (k, v) -> v to k }
                    val ultimosPorGrado = registrosFecha
                        .groupBy { it.obtenerIdGradoReal() }
                        .mapValues { (_, items) -> items.maxByOrNull { it.obtenerIdReal() ?: 0 }!! }

                    if (ultimosPorGrado.isNotEmpty()) {
                        val detalleReconstruido = mutableMapOf<String, String>()
                        var sumPrim = 0
                        var sumSec = 0
                        for ((gid, reg) in ultimosPorGrado) {
                            reg.obtenerIdReal()?.let { idAsistenciaPorGradoId[gid] = it }
                            val key = idAKey[gid]
                            if (key != null) {
                                if (reg.ninosPresentes > 0) detalleReconstruido[key] = reg.ninosPresentes.toString()
                                if (key in CLAVES_PRIMARIA) sumPrim += reg.ninosPresentes
                                else if (key in CLAVES_SECUNDARIA) sumSec += reg.ninosPresentes
                            } else {
                                sumPrim += reg.ninosPresentes
                            }
                        }

                        val tieneTardeLocal = primariaTarde > 0 || secundariaTarde > 0
                        val tieneMananaLocal = primariaManana > 0 || secundariaManana > 0
                        if (!tieneTardeLocal && !tieneMananaLocal) {
                            primariaManana = sumPrim
                            secundariaManana = sumSec
                        }
                        idAsistenciaPrimariaManana = idAsistenciaPorGradoId[idGradoPrimaria]
                        idAsistenciaSecundariaManana = idAsistenciaPorGradoId[idGradoSecundaria]

                        if (detalleReconstruido.isNotEmpty()) {
                            val existenteLocal = AsistenciaManager.obtenerDetalleGradosFecha(this@AsistenciaJefaActivity, fechaHoy)
                            val sumaLocal = existenteLocal.values.sumOf { it.toIntOrNull() ?: 0 }
                            // Solo sobreescribir detalle local si backend tiene desglose multi-grado o no había detalle local
                            if (!tieneTardeLocal && (detalleReconstruido.size > 2 || sumaLocal == 0)) {
                                AsistenciaManager.guardarDetalleGradosFecha(this@AsistenciaJefaActivity, fechaHoy, detalleReconstruido)
                            }
                        }
                    }

                    val totalCalculado = primariaManana + secundariaManana + primariaTarde + secundariaTarde
                    if (totalCalculado > 0) {
                        AsistenciaManager.guardarTotalFecha(
                            this@AsistenciaJefaActivity,
                            fechaHoy,
                            primariaManana + primariaTarde,
                            secundariaManana + secundariaTarde
                        )
                        if (esFechaHoy) {
                            AsistenciaManager.guardarPrimaria(this@AsistenciaJefaActivity, primariaManana)
                            AsistenciaManager.guardarSecundaria(this@AsistenciaJefaActivity, secundariaManana)
                            AsistenciaManager.guardarManana(this@AsistenciaJefaActivity, primariaManana + secundariaManana)
                            AsistenciaManager.guardarTarde(this@AsistenciaJefaActivity, primariaTarde + secundariaTarde)
                        }
                    }
                }

                actualizarInterfaz()
            } catch (e: Exception) {
                actualizarInterfaz()
            } finally {
                PailaLoaderHelper.ocultar(this@AsistenciaJefaActivity)
            }
        }
    }

    private fun configurarJornadas() {
        aplicarJornadasPermitidasContrato()

        binding.btnManana.setOnClickListener {
            jornadaActual = "MANANA"
            actualizarInterfaz()
        }

        binding.btnTarde.setOnClickListener {
            jornadaActual = "TARDE"
            actualizarInterfaz()
        }
    }

    private fun aplicarJornadasPermitidasContrato() {
        val jornadas = SedeContratoManager.obtenerJornadasActivas(this)
        val tieneManana = jornadas.any { it.contains("mañan", ignoreCase = true) || it.contains("manan", ignoreCase = true) }
        val tieneTarde = jornadas.any { it.contains("tard", ignoreCase = true) }

        if (tieneManana || tieneTarde) {
            binding.btnManana.visibility = if (tieneManana) View.VISIBLE else View.GONE
            binding.btnTarde.visibility = if (tieneTarde) View.VISIBLE else View.GONE
            if (jornadaActual == "MANANA" && !tieneManana && tieneTarde) {
                jornadaActual = "TARDE"
            } else if (jornadaActual == "TARDE" && !tieneTarde && tieneManana) {
                jornadaActual = "MANANA"
            }
        }
    }

    private fun configurarBotones() {
        binding.btnVolver.setOnClickListener {
            finish()
        }

        binding.cardNivelPrimaria.setOnClickListener {
            mostrarDialogoAsistencia(modoInicial = "PRIMARIA")
        }

        binding.cardNivelSecundaria.setOnClickListener {
            mostrarDialogoAsistencia(modoInicial = "SECUNDARIA")
        }

        binding.btnRegistrarAsistencia.setOnClickListener {
            val (p, s) = obtenerAsistenciaActualPorGrado()
            val total = p + s
            if (total == 0) {
                mostrarDialogoAsistencia(modoInicial = null)
            } else {
                guardarAsistenciaEnBackend(p, s, total, dialog = null, btnGuardarModal = null)
            }
        }
    }

    private fun actualizarInterfaz() {
        actualizarBotonesJornada()
        actualizarDatosAsistencia()
    }

    private fun actualizarBotonesJornada() {
        val colorAmarillo = Color.parseColor("#F4B41F")
        val colorVerdeOscuro = Color.parseColor("#1B3317")
        val colorBlanco = Color.WHITE
        val colorBordeGris = Color.parseColor("#CBD5E1")

        if (jornadaActual == "MANANA") {
            binding.btnManana.backgroundTintList = ColorStateList.valueOf(colorAmarillo)
            binding.btnManana.setTextColor(colorVerdeOscuro)
            binding.btnManana.iconTint = ColorStateList.valueOf(colorVerdeOscuro)
            binding.btnManana.strokeWidth = 0

            binding.btnTarde.backgroundTintList = ColorStateList.valueOf(colorBlanco)
            binding.btnTarde.setTextColor(colorVerdeOscuro)
            binding.btnTarde.iconTint = ColorStateList.valueOf(colorVerdeOscuro)
            binding.btnTarde.strokeColor = ColorStateList.valueOf(colorBordeGris)
            binding.btnTarde.strokeWidth = dpToPx(1f)
        } else {
            binding.btnTarde.backgroundTintList = ColorStateList.valueOf(colorAmarillo)
            binding.btnTarde.setTextColor(colorVerdeOscuro)
            binding.btnTarde.iconTint = ColorStateList.valueOf(colorVerdeOscuro)
            binding.btnTarde.strokeWidth = 0

            binding.btnManana.backgroundTintList = ColorStateList.valueOf(colorBlanco)
            binding.btnManana.setTextColor(colorVerdeOscuro)
            binding.btnManana.iconTint = ColorStateList.valueOf(colorVerdeOscuro)
            binding.btnManana.strokeColor = ColorStateList.valueOf(colorBordeGris)
            binding.btnManana.strokeWidth = dpToPx(1f)
        }
    }

    private fun actualizarDatosAsistencia() {
        val (prim, sec) = obtenerAsistenciaActualPorGrado()

        // Actualizar subtítulos en las tarjetas de nivel según la jornada seleccionada
        if (prim > 0) {
            binding.txtSubtituloPrimaria.text = "$prim estudiantes registrados"
            binding.txtSubtituloPrimaria.setTextColor(Color.parseColor("#1B3317"))
        } else {
            binding.txtSubtituloPrimaria.text = "Registro de asistencia"
            binding.txtSubtituloPrimaria.setTextColor(Color.parseColor("#64748B"))
        }

        if (sec > 0) {
            binding.txtSubtituloSecundaria.text = "$sec estudiantes registrados"
            binding.txtSubtituloSecundaria.setTextColor(Color.parseColor("#1B3317"))
        } else {
            binding.txtSubtituloSecundaria.text = "Registro de asistencia"
            binding.txtSubtituloSecundaria.setTextColor(Color.parseColor("#64748B"))
        }

        // Actualizar tabla de resumen (Mañana vs Tarde)
        val totManana = primariaManana + secundariaManana
        val totTarde = primariaTarde + secundariaTarde

        binding.tvResumenPrimariaManana.text = primariaManana.toString()
        binding.tvResumenPrimariaTarde.text = primariaTarde.toString()

        binding.tvResumenSecundariaManana.text = secundariaManana.toString()
        binding.tvResumenSecundariaTarde.text = secundariaTarde.toString()

        binding.tvResumenTotalManana.text = totManana.toString()
        binding.tvResumenTotalTarde.text = totTarde.toString()
    }

    private fun obtenerAsistenciaActualPorGrado(): Pair<Int, Int> {
        return if (jornadaActual == "MANANA") {
            Pair(primariaManana, secundariaManana)
        } else {
            Pair(primariaTarde, secundariaTarde)
        }
    }

    private fun mostrarDialogoAsistencia(modoInicial: String? = null) {
        val vistaDialogo = LayoutInflater.from(this).inflate(
            R.layout.dialog_registrar_asistencia,
            null
        )

        val txtTitulo = vistaDialogo.findViewById<TextView>(R.id.txtTituloDialog)
        val txtJornada = vistaDialogo.findViewById<TextView>(R.id.txtJornadaDialog)
        val edtJardin = vistaDialogo.findViewById<EditText>(R.id.edtGradoJardin)
        val edtP1 = vistaDialogo.findViewById<EditText>(R.id.edtGradoPrimero)
        val edtP2 = vistaDialogo.findViewById<EditText>(R.id.edtGradoSegundo)
        val edtP3 = vistaDialogo.findViewById<EditText>(R.id.edtGradoTercero)
        val edtP4 = vistaDialogo.findViewById<EditText>(R.id.edtGradoCuarto)
        val edtP5 = vistaDialogo.findViewById<EditText>(R.id.edtGradoQuinto)

        val edtS6 = vistaDialogo.findViewById<EditText>(R.id.edtGradoSexto)
        val edtS7 = vistaDialogo.findViewById<EditText>(R.id.edtGradoSeptimo)
        val edtS8 = vistaDialogo.findViewById<EditText>(R.id.edtGradoOctavo)
        val edtS9 = vistaDialogo.findViewById<EditText>(R.id.edtGradoNoveno)
        val edtS10 = vistaDialogo.findViewById<EditText>(R.id.edtGradoDecimo)
        val edtS11 = vistaDialogo.findViewById<EditText>(R.id.edtCantidadSecundaria)

        val txtTotalCalc = vistaDialogo.findViewById<TextView>(R.id.txtTotalEstudiantesCalculado)
        val txtGramajeCalc = vistaDialogo.findViewById<TextView>(R.id.txtGramajeTotalEstimado)

        val btnCancelar = vistaDialogo.findViewById<Button>(R.id.btnCancelarAsistencia)
        val btnGuardar = vistaDialogo.findViewById<Button>(R.id.btnGuardarAsistencia)

        val layoutPrimaria = vistaDialogo.findViewById<LinearLayout>(R.id.layoutPrimaria)
        val layoutSecundaria = vistaDialogo.findViewById<LinearLayout>(R.id.layoutSecundaria)

        txtJornada.text = "Jornada: ${obtenerNombreJornada()}"
        if (modoInicial == "PRIMARIA") {
            txtTitulo.text = "Registro de Asistencia: Primaria (Jardín a 5°)"
            layoutPrimaria.visibility = View.VISIBLE
            layoutSecundaria.visibility = View.GONE
        } else if (modoInicial == "SECUNDARIA") {
            txtTitulo.text = "Registro de Asistencia: Secundaria (6° a 11°)"
            layoutPrimaria.visibility = View.GONE
            layoutSecundaria.visibility = View.VISIBLE
        } else {
            txtTitulo.text = "Registrar Asistencia por Grado"
            layoutPrimaria.visibility = View.VISIBLE
            layoutSecundaria.visibility = View.VISIBLE
        }

        // Cargar los valores guardados previamente para la fecha y jornada seleccionada
        val detalle = AsistenciaManager.obtenerDetalleGradosFechaJornada(this, fechaHoy, jornadaActual)
        edtJardin.setText(detalle["jar"].orEmpty())
        edtP1.setText(detalle["p1"].orEmpty())
        edtP2.setText(detalle["p2"].orEmpty())
        edtP3.setText(detalle["p3"].orEmpty())
        edtP4.setText(detalle["p4"].orEmpty())
        edtP5.setText(detalle["p5"].orEmpty())

        edtS6.setText(detalle["s6"].orEmpty())
        edtS7.setText(detalle["s7"].orEmpty())
        edtS8.setText(detalle["s8"].orEmpty())
        edtS9.setText(detalle["s9"].orEmpty())
        edtS10.setText(detalle["s10"].orEmpty())
        edtS11.setText(detalle["s11"].orEmpty())

        // Ocultar e inhabilitar los grados que tengan 0 cupos en el contrato para esta sede y jornada
        val idSedeContrato = com.example.movilmanupuladora.utils.SedeContratoManager
            .resolverIdSedeEfectivo(SessionManager(this))
        val camposPrimaria = listOf(
            "jar" to edtJardin, "p1" to edtP1, "p2" to edtP2,
            "p3" to edtP3, "p4" to edtP4, "p5" to edtP5
        )
        val camposSecundaria = listOf(
            "s6" to edtS6, "s7" to edtS7, "s8" to edtS8,
            "s9" to edtS9, "s10" to edtS10, "s11" to edtS11
        )
        fun aplicarVisibilidadPorCupo(campos: List<Pair<String, EditText>>): Boolean {
            var algunoVisible = false
            for ((clave, edt) in campos) {
                val tope = com.example.movilmanupuladora.utils.SedeContratoManager
                    .obtenerTopeCupoGrado(this, idSedeContrato, jornadaActual, clave)
                val habilitado = tope == null || tope > 0
                (edt.parent as? View)?.visibility = if (habilitado) View.VISIBLE else View.GONE
                edt.isEnabled = habilitado
                if (!habilitado) {
                    edt.setText("")
                } else {
                    algunoVisible = true
                    if (tope != null) {
                        edt.hint = "Máx $tope"
                    }
                }
            }
            return algunoVisible
        }
        if (!aplicarVisibilidadPorCupo(camposPrimaria)) layoutPrimaria.visibility = View.GONE
        if (!aplicarVisibilidadPorCupo(camposSecundaria)) layoutSecundaria.visibility = View.GONE

        fun recalcularCalculosModal() {
            val jar = edtJardin.text.toString().trim().toIntOrNull() ?: 0
            val p1 = edtP1.text.toString().trim().toIntOrNull() ?: 0
            val p2 = edtP2.text.toString().trim().toIntOrNull() ?: 0
            val p3 = edtP3.text.toString().trim().toIntOrNull() ?: 0
            val p4 = edtP4.text.toString().trim().toIntOrNull() ?: 0
            val p5 = edtP5.text.toString().trim().toIntOrNull() ?: 0

            val s6 = edtS6.text.toString().trim().toIntOrNull() ?: 0
            val s7 = edtS7.text.toString().trim().toIntOrNull() ?: 0
            val s8 = edtS8.text.toString().trim().toIntOrNull() ?: 0
            val s9 = edtS9.text.toString().trim().toIntOrNull() ?: 0
            val s10 = edtS10.text.toString().trim().toIntOrNull() ?: 0
            val s11 = edtS11.text.toString().trim().toIntOrNull() ?: 0

            val totalPrimaria = jar + p1 + p2 + p3 + p4 + p5
            val totalSecundaria = s6 + s7 + s8 + s9 + s10 + s11
            val total = totalPrimaria + totalSecundaria

            val gramajeKg = (jar * GRAMAJE_KG_JARDIN) + ((p1 + p2 + p3 + p4 + p5) * GRAMAJE_KG_PRIMARIA) + (totalSecundaria * GRAMAJE_KG_SECUNDARIA)

            txtTotalCalc.text = "Total Estudiantes: $total (Primaria: $totalPrimaria | Secundaria: $totalSecundaria)"
            txtGramajeCalc.text = String.format(Locale.US, "Gramaje total estimado: %.1f kg a cocinar", gramajeKg)
        }

        val idSedeTope = SedeContratoManager.resolverIdSedeEfectivo(SessionManager(this))
        val etiquetasTope = mapOf(
            "jar" to "Preescolar", "p1" to "Primero", "p2" to "Segundo",
            "p3" to "Tercero", "p4" to "Cuarto", "p5" to "Quinto",
            "s6" to "Sexto", "s7" to "Séptimo", "s8" to "Octavo",
            "s9" to "Noveno", "s10" to "Décimo", "s11" to "Once"
        )
        var ultimoAvisoTope = ""

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                recalcularCalculosModal()
                val actuales = mapOf(
                    "jar" to (edtJardin.text.toString().trim().toIntOrNull() ?: 0),
                    "p1" to (edtP1.text.toString().trim().toIntOrNull() ?: 0),
                    "p2" to (edtP2.text.toString().trim().toIntOrNull() ?: 0),
                    "p3" to (edtP3.text.toString().trim().toIntOrNull() ?: 0),
                    "p4" to (edtP4.text.toString().trim().toIntOrNull() ?: 0),
                    "p5" to (edtP5.text.toString().trim().toIntOrNull() ?: 0),
                    "s6" to (edtS6.text.toString().trim().toIntOrNull() ?: 0),
                    "s7" to (edtS7.text.toString().trim().toIntOrNull() ?: 0),
                    "s8" to (edtS8.text.toString().trim().toIntOrNull() ?: 0),
                    "s9" to (edtS9.text.toString().trim().toIntOrNull() ?: 0),
                    "s10" to (edtS10.text.toString().trim().toIntOrNull() ?: 0),
                    "s11" to (edtS11.text.toString().trim().toIntOrNull() ?: 0)
                )
                for ((clave, cant) in actuales) {
                    val tope = SedeContratoManager.obtenerTopeCupoGrado(this@AsistenciaJefaActivity, idSedeTope, jornadaActual, clave)
                    if (tope != null && cant > tope) {
                        val msg = "Máx. $tope cupos en ${etiquetasTope[clave] ?: clave}"
                        if (msg != ultimoAvisoTope) {
                            ultimoAvisoTope = msg
                            mostrarAlertaTopeSuperiorDerecha(msg)
                        }
                        break
                    }
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        }

        edtJardin.addTextChangedListener(watcher)
        edtP1.addTextChangedListener(watcher)
        edtP2.addTextChangedListener(watcher)
        edtP3.addTextChangedListener(watcher)
        edtP4.addTextChangedListener(watcher)
        edtP5.addTextChangedListener(watcher)
        edtS6.addTextChangedListener(watcher)
        edtS7.addTextChangedListener(watcher)
        edtS8.addTextChangedListener(watcher)
        edtS9.addTextChangedListener(watcher)
        edtS10.addTextChangedListener(watcher)
        edtS11.addTextChangedListener(watcher)
        recalcularCalculosModal()

        val dialog = AlertDialog.Builder(this)
            .setView(vistaDialogo)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnCancelar.setOnClickListener { dialog.dismiss() }

        btnGuardar.setOnClickListener {
            val strJar = edtJardin.text.toString().trim()
            val strP1 = edtP1.text.toString().trim()
            val strP2 = edtP2.text.toString().trim()
            val strP3 = edtP3.text.toString().trim()
            val strP4 = edtP4.text.toString().trim()
            val strP5 = edtP5.text.toString().trim()

            val strS6 = edtS6.text.toString().trim()
            val strS7 = edtS7.text.toString().trim()
            val strS8 = edtS8.text.toString().trim()
            val strS9 = edtS9.text.toString().trim()
            val strS10 = edtS10.text.toString().trim()
            val strS11 = edtS11.text.toString().trim()

            val jar = strJar.toIntOrNull() ?: 0
            val p1 = strP1.toIntOrNull() ?: 0
            val p2 = strP2.toIntOrNull() ?: 0
            val p3 = strP3.toIntOrNull() ?: 0
            val p4 = strP4.toIntOrNull() ?: 0
            val p5 = strP5.toIntOrNull() ?: 0

            val s6 = strS6.toIntOrNull() ?: 0
            val s7 = strS7.toIntOrNull() ?: 0
            val s8 = strS8.toIntOrNull() ?: 0
            val s9 = strS9.toIntOrNull() ?: 0
            val s10 = strS10.toIntOrNull() ?: 0
            val s11 = strS11.toIntOrNull() ?: 0

            val totalPrimaria = jar + p1 + p2 + p3 + p4 + p5
            val totalSecundaria = s6 + s7 + s8 + s9 + s10 + s11
            val total = totalPrimaria + totalSecundaria

            // Persistir los campos vacíos o con números en el gestor local para la fecha y jornada actual
            val mapaDetalle = mapOf(
                "jar" to strJar, "p1" to strP1, "p2" to strP2, "p3" to strP3, "p4" to strP4, "p5" to strP5,
                "s6" to strS6, "s7" to strS7, "s8" to strS8, "s9" to strS9, "s10" to strS10, "s11" to strS11
            )
            AsistenciaManager.guardarDetalleGradosFechaJornada(this@AsistenciaJefaActivity, fechaHoy, jornadaActual, mapaDetalle)

            val detalleInt = mapOf(
                "jar" to jar, "p1" to p1, "p2" to p2, "p3" to p3, "p4" to p4, "p5" to p5,
                "s6" to s6, "s7" to s7, "s8" to s8, "s9" to s9, "s10" to s10, "s11" to s11
            )

            // Validar que ningún grado supere el tope autorizado en el contrato para esta sede y jornada
            val idSedeAct = com.example.movilmanupuladora.utils.SedeContratoManager
                .resolverIdSedeEfectivo(SessionManager(this))
            val etiquetasGrado = mapOf(
                "jar" to "Preescolar / Transición", "p1" to "Primero", "p2" to "Segundo",
                "p3" to "Tercero", "p4" to "Cuarto", "p5" to "Quinto",
                "s6" to "Sexto", "s7" to "Séptimo", "s8" to "Octavo",
                "s9" to "Noveno", "s10" to "Décimo", "s11" to "Once"
            )
            val excedidos = mutableListOf<String>()
            for ((clave, cant) in detalleInt) {
                val tope = com.example.movilmanupuladora.utils.SedeContratoManager
                    .obtenerTopeCupoGrado(this, idSedeAct, jornadaActual, clave)
                if (tope != null && cant > tope) {
                    excedidos.add("Máx. $tope cupos en ${etiquetasGrado[clave] ?: clave}")
                }
            }
            if (excedidos.isNotEmpty()) {
                mostrarAlertaTopeSuperiorDerecha(excedidos.first())
                return@setOnClickListener
            }

            if (total == 0) {
                AlertDialog.Builder(this)
                    .setTitle("Sin asistencia registrada")
                    .setMessage("Todos los campos están en 0. ¿Deseas registrar este día sin estudiantes?")
                    .setPositiveButton("Sí, guardar 0") { _, _ ->
                        guardarAsistenciaEnBackend(0, 0, 0, dialog, btnGuardar, detalleInt)
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
                return@setOnClickListener
            }

            guardarAsistenciaEnBackend(totalPrimaria, totalSecundaria, total, dialog, btnGuardar, detalleInt)
        }

        dialog.show()

        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun guardarAsistenciaEnBackend(
        totalPrimaria: Int,
        totalSecundaria: Int,
        total: Int,
        dialog: AlertDialog? = null,
        btnGuardarModal: Button? = null,
        detallePorGrado: Map<String, Int>? = null
    ) {
        btnGuardarModal?.isEnabled = false
        btnGuardarModal?.text = "Guardando..."
        binding.btnRegistrarAsistencia.isEnabled = false
        binding.btnRegistrarAsistencia.text = "Guardando asistencia..."

        // 1. Guardar localmente para la fecha y jornada seleccionada (y solo tocar los totales de hoy si es hoy)
        if (jornadaActual == "MANANA") {
            primariaManana = totalPrimaria
            secundariaManana = totalSecundaria
            if (esFechaHoy) AsistenciaManager.guardarManana(this@AsistenciaJefaActivity, total)
        } else {
            primariaTarde = totalPrimaria
            secundariaTarde = totalSecundaria
            if (esFechaHoy) AsistenciaManager.guardarTarde(this@AsistenciaJefaActivity, total)
        }
        AsistenciaManager.guardarTotalFechaJornada(this@AsistenciaJefaActivity, fechaHoy, jornadaActual, totalPrimaria, totalSecundaria)
        if (esFechaHoy) {
            AsistenciaManager.guardarPrimaria(this@AsistenciaJefaActivity, totalPrimaria)
            AsistenciaManager.guardarSecundaria(this@AsistenciaJefaActivity, totalSecundaria)
        }
        actualizarDatosAsistencia()

        // Para el backend, enviar el consolidado del día (Mañana + Tarde) para que ninguna jornada sobrescriba a la otra
        val detalleCombinado = AsistenciaManager
            .obtenerDetalleGradosFecha(this@AsistenciaJefaActivity, fechaHoy)
            .mapValues { it.value.toIntOrNull() ?: 0 }
        val detalleEfectivo = if (detalleCombinado.values.any { it > 0 } || detallePorGrado == null) {
            detalleCombinado
        } else {
            detallePorGrado
        }

        lifecycleScope.launch {
            val animModalJob = btnGuardarModal?.let {
                com.example.movilmanupuladora.utils.ButtonLoadingHelper.iniciarAnimacionPuntos(
                    this, it, "Guardando..."
                )
            }
            val animBtnJob = com.example.movilmanupuladora.utils.ButtonLoadingHelper.iniciarAnimacionPuntos(
                this, binding.btnRegistrarAsistencia, "Guardando asistencia..."
            )
            var errorServidor: String? = null
            try {
                // 2. Sincronizar en la nube en Turnos solo cuando es el día de hoy
                if (esFechaHoy) {
                    PreparacionSyncManager.guardarAsistenciaEnNube(
                        context = applicationContext,
                        primaria = totalPrimaria,
                        secundaria = totalSecundaria,
                        total = total,
                        jornada = jornadaActual
                    )
                }

                // 3. Persistir por grado individual en /api/asistencia-diaria/ para que el supervisor y planillas lo consuman
                sessionManager.fetchAuthToken()
                val userId = sessionManager.getUserId().takeIf { it > 0 } ?: 19
                val tieneDesglosePorGrado = detalleEfectivo.values.any { it > 0 } || idAsistenciaPorGradoId.isNotEmpty()

                if (tieneDesglosePorGrado) {
                    val pendientes = (CLAVES_PRIMARIA + CLAVES_SECUNDARIA).mapNotNull { clave ->
                        val idGrado = mapaGradoKeyAId[clave] ?: return@mapNotNull null
                        val cant = detalleEfectivo[clave] ?: 0
                        val idExist = idAsistenciaPorGradoId[idGrado]
                        if (cant > 0 || idExist != null) Triple(clave, idGrado, cant to idExist) else null
                    }

                    // Ejecutar en lotes paralelos de 6 (máximo 2 rondas para los 12 grados)
                    for (lote in pendientes.chunked(6)) {
                        val resultados = coroutineScope {
                            lote.map { (clave, idGrado, datos) ->
                                val (cant, idExist) = datos
                                async {
                                    val resG = asistenciaRepository.guardarAsistenciaLimpia(
                                        idExistente = idExist,
                                        idGrado = idGrado,
                                        fecha = fechaHoy,
                                        ninosPresentes = cant,
                                        idUsuario = userId
                                    )
                                    Triple(clave, idGrado, resG)
                                }
                            }.awaitAll()
                        }

                        for ((clave, idGrado, resG) in resultados) {
                            if (resG.isSuccessful && resG.body() != null) {
                                resG.body()!!.obtenerIdReal()?.let { idAsistenciaPorGradoId[idGrado] = it }
                            } else if (!resG.isSuccessful) {
                                val err = try { resG.errorBody()?.string() } catch (_: Exception) { null }
                                errorServidor = "HTTP ${resG.code()}: ${err ?: "Error guardando grado $clave"}"
                                android.util.Log.e("AsistenciaJefa", "Error grado $clave: $errorServidor")
                            }
                        }
                    }
                } else {
                    val idP = if (jornadaActual == "MANANA") idAsistenciaPrimariaManana else idAsistenciaPrimariaTarde
                    val idS = if (jornadaActual == "MANANA") idAsistenciaSecundariaManana else idAsistenciaSecundariaTarde

                    val (resP, resS) = coroutineScope {
                        val deferredP = async {
                            asistenciaRepository.guardarAsistenciaLimpia(
                                idExistente = idP,
                                idGrado = idGradoPrimaria,
                                fecha = fechaHoy,
                                ninosPresentes = primariaManana + primariaTarde,
                                idUsuario = userId
                            )
                        }
                        val deferredS = async {
                            asistenciaRepository.guardarAsistenciaLimpia(
                                idExistente = idS,
                                idGrado = idGradoSecundaria,
                                fecha = fechaHoy,
                                ninosPresentes = secundariaManana + secundariaTarde,
                                idUsuario = userId
                            )
                        }
                        deferredP.await() to deferredS.await()
                    }
                    if (resP.isSuccessful && resP.body() != null) {
                        val nuevoId = resP.body()!!.obtenerIdReal()
                        if (jornadaActual == "MANANA") idAsistenciaPrimariaManana = nuevoId
                        else idAsistenciaPrimariaTarde = nuevoId
                    } else if (!resP.isSuccessful) {
                        val err = try { resP.errorBody()?.string() } catch (_: Exception) { null }
                        errorServidor = "HTTP ${resP.code()}: ${err ?: "Error guardando Primaria"}"
                        android.util.Log.e("AsistenciaJefa", "Error Primaria: $errorServidor")
                    }

                    if (resS.isSuccessful && resS.body() != null) {
                        val nuevoId = resS.body()!!.obtenerIdReal()
                        if (jornadaActual == "MANANA") idAsistenciaSecundariaManana = nuevoId
                        else idAsistenciaSecundariaTarde = nuevoId
                    } else if (!resS.isSuccessful) {
                        val err = try { resS.errorBody()?.string() } catch (_: Exception) { null }
                        errorServidor = "HTTP ${resS.code()}: ${err ?: "Error guardando Secundaria"}"
                        android.util.Log.e("AsistenciaJefa", "Error Secundaria: $errorServidor")
                    }
                }

                animModalJob?.cancel()
                animBtnJob.cancel()
                dialog?.dismiss()
                binding.btnRegistrarAsistencia.isEnabled = true
                binding.btnRegistrarAsistencia.text = "Guardar asistencia"

                if (errorServidor != null) {
                    Toast.makeText(
                        this@AsistenciaJefaActivity,
                        "Guardado local, pero falló en servidor ($errorServidor)",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(
                        this@AsistenciaJefaActivity,
                        if (esFechaHoy) "¡Asistencia sincronizada!" else "¡Asistencia del $fechaHoy guardada!",
                        Toast.LENGTH_SHORT
                    ).show()
                }

            } catch (e: Exception) {
                animModalJob?.cancel()
                animBtnJob.cancel()
                android.util.Log.e("AsistenciaJefa", "Excepción guardando asistencia: ${e.message}")
                dialog?.dismiss()
                binding.btnRegistrarAsistencia.isEnabled = true
                binding.btnRegistrarAsistencia.text = "Guardar asistencia"

                Toast.makeText(
                    this@AsistenciaJefaActivity,
                    "Guardado local, error de conexión: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private var alertaTopePopup: android.widget.PopupWindow? = null

    private fun mostrarAlertaTopeSuperiorDerecha(mensaje: String) {
        if (isFinishing || isDestroyed) return
        alertaTopePopup?.dismiss()

        val card = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dpToPx(10f), dpToPx(8f), dpToPx(14f), dpToPx(8f))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#FFFFFF"))
                cornerRadius = dpToPx(14f).toFloat()
                setStroke(dpToPx(1f), Color.parseColor("#FDE68A"))
            }
            elevation = dpToPx(8f).toFloat()
        }

        val icono = TextView(this).apply {
            text = "!"
            gravity = android.view.Gravity.CENTER
            setTextColor(Color.parseColor("#B45309"))
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.parseColor("#FEF3C7"))
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(dpToPx(24f), dpToPx(24f)).apply {
                marginEnd = dpToPx(8f)
            }
        }

        val textos = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        val lblTitulo = TextView(this).apply {
            text = "Cupo excedido"
            setTextColor(Color.parseColor("#92400E"))
            textSize = 11.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val lblDetalle = TextView(this).apply {
            text = mensaje
            setTextColor(Color.parseColor("#475569"))
            textSize = 11f
        }
        textos.addView(lblTitulo)
        textos.addView(lblDetalle)
        card.addView(icono)
        card.addView(textos)

        val popup = android.widget.PopupWindow(
            card,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = true
        }

        window.decorView.post {
            if (!isFinishing && !isDestroyed) {
                card.alpha = 0f
                card.translationX = dpToPx(24f).toFloat()
                popup.showAtLocation(
                    window.decorView,
                    android.view.Gravity.TOP or android.view.Gravity.END,
                    dpToPx(12f),
                    dpToPx(44f)
                )
                card.animate().alpha(1f).translationX(0f).setDuration(180L).start()
                alertaTopePopup = popup
                card.postDelayed({
                    if (alertaTopePopup === popup && popup.isShowing) {
                        popup.dismiss()
                    }
                }, 2500L)
            }
        }
    }

    private fun obtenerNombreJornada(): String {
        return if (jornadaActual == "MANANA") "Mañana" else "Tarde"
    }

    private fun dpToPx(dp: Float): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}

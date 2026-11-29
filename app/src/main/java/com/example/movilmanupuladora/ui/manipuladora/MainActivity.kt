package com.example.movilmanupuladora.ui.manipuladora

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.DetallePlato
import com.example.movilmanupuladora.data.model.MenuPaeCatalog
import com.example.movilmanupuladora.data.model.PlatoResponse
import com.example.movilmanupuladora.data.model.SeccionMenu
import com.example.movilmanupuladora.data.repository.AsistenciaRepository
import com.example.movilmanupuladora.data.repository.MenuRepository
import com.example.movilmanupuladora.databinding.ActivityMainBinding
import com.example.movilmanupuladora.databinding.DialogDetallePlatoBinding
import com.example.movilmanupuladora.databinding.PopupNotificacionesBinding
import com.example.movilmanupuladora.ui.manipuladora_Jefe.AsistenciaManager
import com.example.movilmanupuladora.ui.manipuladora_Jefe.InicioJefaActivity
import com.example.movilmanupuladora.utils.NavigationHelper
import com.example.movilmanupuladora.utils.SessionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val menuRepository = MenuRepository(RetrofitClient.apiService)
    private val asistenciaRepository = AsistenciaRepository(RetrofitClient.apiService)
    private var jobPollingAsistencia: Job? = null
    private var idPrimariaCache: Int = 16
    private var idSecundariaCache: Int = 19
    private var gradosCargados: Boolean = false

    private var listaPlatos: List<PlatoResponse> = emptyList()
    private var listaSecciones: List<SeccionMenu> = emptyList()
    private var listaDetalles: List<DetallePlato> = emptyList()

    private var platoActualSeleccionado: PlatoResponse? = null

    private val seccionesNombres = listOf("Desayuno", "Almuerzo", "Merienda")
    private var seccionSeleccionada = 0

    private var jornadaActualInicio = "MANANA"

    private val platosBaseRespaldo = emptyList<PlatoResponse>()

    private val seccionesRespaldo = listOf(
        SeccionMenu(idSeccion = 1, idJornada = 3, nombreSeccion = "Desayuno"),
        SeccionMenu(idSeccion = 2, idJornada = 5, nombreSeccion = "Almuerzo"),
        SeccionMenu(idSeccion = 3, idJornada = 5, nombreSeccion = "Merienda")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
            insets
        }

        SessionManager.getToken(this)

        val sessionMgr = SessionManager(this)
        NavigationHelper.setupStickyTopBar(this, binding.root, lifecycleScope)
        binding.tvSaludo.text = "Jornada de Servicio PAE"

        val fechaFormatted = SimpleDateFormat(
            "EEEE / d / MMM / yyyy",
            Locale.forLanguageTag("es-CO")
        ).format(Date()).uppercase()
        binding.tvFecha.text = "BIENVENIDA · $fechaFormatted"

        listaPlatos = platosBaseRespaldo
        listaSecciones = seccionesRespaldo

        configurarBotonesJornadaInicio()
        configurarGiroRuleta()
        actualizarBadgeNotificaciones()
        cargarDatosDesdeBackend()
        actualizarSumatoriaAsistencia()

        lifecycleScope.launch {
            aplicarFiltrosContratoSede()
            try {
                com.example.movilmanupuladora.utils.SedeContratoManager.sincronizarSeccionesContrato(
                    this@MainActivity,
                    SessionManager(this@MainActivity).getSedeId()
                )
                aplicarFiltrosContratoSede()
                actualizarEstadoJornadaInicio()
                com.example.movilmanupuladora.utils.PreparacionSyncManager.sincronizarDesdeBackend(this@MainActivity)
                actualizarInformacionSeccion()
                cargarAsistenciaLocal()
            } catch (_: Exception) { }
        }

        binding.includeStickyBar.btnNotificaciones.setOnClickListener {
            mostrarPopupNotificaciones()
        }

        // Detectar plato y componente asignado por la Jefa
        binding.btnVerPreparacion.setOnClickListener {
            abrirPreparacionODetalles()
        }

        binding.cardPlatoMain.setOnClickListener {
            abrirPreparacionODetalles()
        }

        configurarMenusAnteriores()

        // Configurar tarjeta de asistencia de estudiantes
        cargarAsistenciaLocal()
        configurarCardAsistencia()

        // Configurar barra de navegación inferior
        NavigationHelper.setupBarraNavegacion(
            this,
            binding.barraNavegacion,
            NavigationHelper.Tab.INICIO
        )
    }

    override fun onResume() {
        super.onResume()
        cargarAsistenciaLocal()
        actualizarBadgeNotificaciones()
        iniciarPollingAsistenciaEnVivo()
        lifecycleScope.launch {
            aplicarFiltrosContratoSede()
            try {
                com.example.movilmanupuladora.utils.SedeContratoManager.sincronizarSeccionesContrato(
                    this@MainActivity,
                    SessionManager(this@MainActivity).getSedeId()
                )
                aplicarFiltrosContratoSede()
                actualizarEstadoJornadaInicio()
                com.example.movilmanupuladora.utils.PreparacionSyncManager.sincronizarDesdeBackend(this@MainActivity)
                actualizarInformacionSeccion()
                cargarAsistenciaLocal()
            } catch (_: Exception) { }
        }
    }

    override fun onPause() {
        super.onPause()
        jobPollingAsistencia?.cancel()
    }

    private fun iniciarPollingAsistenciaEnVivo() {
        jobPollingAsistencia?.cancel()
        jobPollingAsistencia = lifecycleScope.launch {
            while (isActive) {
                try {
                    // 1. Sincronizar en tiempo real el plato, componente asignado a la manipuladora y asistencia
                    com.example.movilmanupuladora.utils.PreparacionSyncManager.sincronizarDesdeBackend(this@MainActivity)

                    // 2. Sincronizar también con la tabla de asistencia diaria del backend
                    cargarAsistenciaBackend()

                    // 3. Actualizar interfaz de forma reactiva en el hilo principal
                    withContext(Dispatchers.Main) {
                        actualizarInformacionSeccion()
                        cargarAsistenciaLocal()
                    }
                } catch (e: Exception) {
                    Log.e("POLLING_MA", "Error en polling en vivo: ${e.message}")
                }
                delay(3000)
            }
        }
    }

    private fun actualizarSumatoriaAsistencia() {
        cargarAsistenciaLocal()
    }

    // =========================================================
    // BOTONES DE JORNADA (MAÑANA Y TARDE)
    // =========================================================

    private fun configurarBotonesJornadaInicio() {
        binding.btnJornadaManana.setOnClickListener {
            jornadaActualInicio = "MANANA"
            actualizarEstadoJornadaInicio()
            actualizarSumatoriaAsistencia()
        }

        binding.btnJornadaTarde.setOnClickListener {
            jornadaActualInicio = "TARDE"
            actualizarEstadoJornadaInicio()
            actualizarSumatoriaAsistencia()
        }

        actualizarEstadoJornadaInicio()
        aplicarFiltrosContratoSede()
    }

    private fun aplicarFiltrosContratoSede() {
        val jornadas = com.example.movilmanupuladora.utils.SedeContratoManager.obtenerJornadasActivas(this)
        val tieneManana = jornadas.any { it.contains("mañan", ignoreCase = true) || it.contains("manan", ignoreCase = true) }
        val tieneTarde = jornadas.any { it.contains("tard", ignoreCase = true) }
        if (tieneManana || tieneTarde) {
            binding.btnJornadaManana.visibility = if (tieneManana) View.VISIBLE else View.GONE
            binding.btnJornadaTarde.visibility = if (tieneTarde) View.VISIBLE else View.GONE
            if (jornadaActualInicio == "MANANA" && !tieneManana && tieneTarde) {
                jornadaActualInicio = "TARDE"
            } else if (jornadaActualInicio == "TARDE" && !tieneTarde && tieneManana) {
                jornadaActualInicio = "MANANA"
            }
        }

        val secciones = com.example.movilmanupuladora.utils.SedeContratoManager.obtenerSeccionesActivas(this)
            .ifEmpty { setOf("Desayuno") }
        binding.btnSeccionDesayuno.visibility = if (secciones.contains("Desayuno")) View.VISIBLE else View.GONE
        binding.btnSeccionAlmuerzo.visibility = if (secciones.contains("Almuerzo")) View.VISIBLE else View.GONE
        binding.btnSeccionMerienda.visibility = if (secciones.contains("Merienda")) View.VISIBLE else View.GONE

        val secActual = seccionesNombres.getOrNull(seccionSeleccionada) ?: "Desayuno"
        if (!secciones.contains(secActual)) {
            val nuevaIdx = when (secciones.first()) {
                "Almuerzo" -> 1
                "Merienda" -> 2
                else -> 0
            }
            seleccionarSeccion(nuevaIdx)
        }
    }

    private fun actualizarEstadoJornadaInicio() {
        val secciones = com.example.movilmanupuladora.utils.SedeContratoManager.obtenerSeccionesActivas(this)
        val tieneDesayuno = secciones.isEmpty() || secciones.contains("Desayuno")
        val tieneAlmuerzo = secciones.contains("Almuerzo")
        val tieneMerienda = secciones.contains("Merienda")

        binding.btnSeccionDesayuno.visibility = if (tieneDesayuno) View.VISIBLE else View.GONE
        binding.btnSeccionAlmuerzo.visibility = if (tieneAlmuerzo) View.VISIBLE else View.GONE
        binding.btnSeccionMerienda.visibility = if (tieneMerienda) View.VISIBLE else View.GONE

        binding.btnSeccionDesayuno.alpha = 1.0f
        binding.btnSeccionDesayuno.isEnabled = tieneDesayuno
        binding.btnSeccionAlmuerzo.alpha = 1.0f
        binding.btnSeccionAlmuerzo.isEnabled = tieneAlmuerzo
        binding.btnSeccionMerienda.alpha = 1.0f
        binding.btnSeccionMerienda.isEnabled = tieneMerienda

        if (jornadaActualInicio == "MANANA") {
            binding.btnJornadaManana.setBackgroundResource(R.drawable.bg_pill_verde_manipuladora)
            binding.btnJornadaManana.setTextColor(Color.parseColor("#2B5424"))

            binding.btnJornadaTarde.setBackgroundResource(0)
            binding.btnJornadaTarde.setTextColor(Color.parseColor("#64748B"))

            val idxDef = when {
                tieneDesayuno -> 0
                tieneAlmuerzo -> 1
                else -> 2
            }
            seleccionarSeccion(idxDef)
        } else {
            binding.btnJornadaTarde.setBackgroundResource(R.drawable.bg_pill_verde_manipuladora)
            binding.btnJornadaTarde.setTextColor(Color.parseColor("#2B5424"))

            binding.btnJornadaManana.setBackgroundResource(0)
            binding.btnJornadaManana.setTextColor(Color.parseColor("#64748B"))

            val idxDef = when {
                tieneMerienda -> 2
                tieneAlmuerzo -> 1
                else -> 0
            }
            seleccionarSeccion(idxDef)
        }
    }

    private fun actualizarBadgeNotificaciones() {
        lifecycleScope.launch {
            try {
                val response = RetrofitClient.apiService.obtenerNotificaciones()
                if (response.isSuccessful && !response.body().isNullOrEmpty()) {
                    val noLeidas = response.body()!!.count { it.leido == false }
                    if (noLeidas > 0) {
                        binding.includeStickyBar.badgeNotificacionesSticky.visibility = View.VISIBLE
                    } else {
                        binding.includeStickyBar.badgeNotificacionesSticky.visibility = View.GONE
                    }
                } else {
                    binding.includeStickyBar.badgeNotificacionesSticky.visibility = View.GONE
                }
            } catch (_: Exception) {
                binding.includeStickyBar.badgeNotificacionesSticky.visibility = View.GONE
            }
        }
    }

    private fun mostrarPopupNotificaciones() {
        val popupBinding = PopupNotificacionesBinding.inflate(layoutInflater)
        popupBinding.txtCantidadNotificaciones.text = "0"
        popupBinding.contenedorSinNotificaciones.visibility = View.GONE
        popupBinding.contenedorNotificaciones.visibility = View.VISIBLE

        lifecycleScope.launch {
            try {
                val response = RetrofitClient.apiService.obtenerNotificaciones()
                if (response.isSuccessful && !response.body().isNullOrEmpty()) {
                    val notifs = response.body()!!
                    val noLeidas = notifs.count { it.leido == false }
                    popupBinding.txtCantidadNotificaciones.text = noLeidas.toString()
                    if (notifs.isEmpty()) {
                        popupBinding.contenedorNotificaciones.visibility = View.GONE
                        popupBinding.contenedorSinNotificaciones.visibility = View.VISIBLE
                    } else {
                        popupBinding.contenedorNotificaciones.visibility = View.VISIBLE
                        popupBinding.contenedorSinNotificaciones.visibility = View.GONE
                    }
                } else {
                    popupBinding.txtCantidadNotificaciones.text = "0"
                    popupBinding.contenedorNotificaciones.visibility = View.GONE
                    popupBinding.contenedorSinNotificaciones.visibility = View.VISIBLE
                }
            } catch (_: Exception) {
                popupBinding.txtCantidadNotificaciones.text = "0"
                popupBinding.contenedorNotificaciones.visibility = View.GONE
                popupBinding.contenedorSinNotificaciones.visibility = View.VISIBLE
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(popupBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        popupBinding.notificacionPreparacion.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, PreparacionActivity::class.java).apply {
                platoActualSeleccionado?.let { plato ->
                    putExtra("id_plato", plato.idPlato)
                    putExtra("nombre_plato", plato.nombrePlato)
                }
            }
            startActivity(intent)
        }

        popupBinding.notificacionInventario.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, InventarioActivity::class.java)
            startActivity(intent)
        }

        popupBinding.notificacionAsistencia.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, AsignadasActivity::class.java)
            startActivity(intent)
        }

        popupBinding.btnVerTodasNotificaciones.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, AvisosActivity::class.java)
            startActivity(intent)
        }

        dialog.show()
    }

    private fun configurarGiroRuleta() {
        binding.layoutMenuHoyHeader.setOnClickListener {
            val intent = Intent(this, MenuDiaActivity::class.java)
            startActivity(intent)
        }
        binding.btnVerMenuCompleto.setOnClickListener {
            val intent = Intent(this, MenuDiaActivity::class.java)
            startActivity(intent)
        }
        binding.btnSeccionDesayuno.setOnClickListener {
            if (jornadaActualInicio == "MANANA") {
                seleccionarSeccion(0)
            }
        }

        binding.btnSeccionAlmuerzo.setOnClickListener {
            if (jornadaActualInicio == "MANANA") {
                seleccionarSeccion(1)
            }
        }

        binding.btnSeccionMerienda.setOnClickListener {
            if (jornadaActualInicio == "TARDE") {
                seleccionarSeccion(2)
            }
        }
    }

    private fun seleccionarSeccion(index: Int) {
        seccionSeleccionada = index

        val colorActivo = Color.parseColor("#FFFFFF")
        val colorInactivo = Color.parseColor("#F8FAFC")
        val strokeActivo = Color.parseColor("#2B5424")
        val strokeInactivo = Color.parseColor("#E2E8F0")

        binding.btnSeccionDesayuno.setCardBackgroundColor(if (index == 0) colorActivo else colorInactivo)
        binding.btnSeccionDesayuno.strokeColor = if (index == 0) strokeActivo else strokeInactivo
        binding.tvLabelDesayuno.setTextColor(if (index == 0) Color.parseColor("#0F172A") else Color.parseColor("#64748B"))

        binding.btnSeccionAlmuerzo.setCardBackgroundColor(if (index == 1) colorActivo else colorInactivo)
        binding.btnSeccionAlmuerzo.strokeColor = if (index == 1) strokeActivo else strokeInactivo
        binding.tvLabelAlmuerzo.setTextColor(if (index == 1) Color.parseColor("#0F172A") else Color.parseColor("#64748B"))

        binding.btnSeccionMerienda.setCardBackgroundColor(if (index == 2) colorActivo else colorInactivo)
        binding.btnSeccionMerienda.strokeColor = if (index == 2) strokeActivo else strokeInactivo
        binding.tvLabelMerienda.setTextColor(if (index == 2) Color.parseColor("#0F172A") else Color.parseColor("#64748B"))

        val horario = when (index) {
            0 -> "07:00 - 08:15"
            1 -> "11:30 - 13:00"
            else -> "09:30 - 10:15"
        }
        binding.tvHorarioServicio.text = horario

        actualizarInformacionSeccion()
    }

    private fun resaltarCard(card: com.google.android.material.card.MaterialCardView, activa: Boolean) {
        val density = resources.displayMetrics.density
        val params = card.layoutParams
        val sizePx = if (activa) (92 * density).toInt() else (52 * density).toInt()
        params.width = sizePx
        params.height = sizePx
        card.radius = sizePx / 2f
        card.shapeAppearanceModel = card.shapeAppearanceModel
            .toBuilder()
            .setAllCornerSizes(sizePx / 2f)
            .build()
        card.strokeWidth = if (activa) (4 * density).toInt() else (2 * density).toInt()
        card.cardElevation = if (activa) 12 * density else 2 * density
        card.layoutParams = params
    }

    private fun abrirPreparacionODetalles() {
        val sessionMgr = SessionManager(this)
        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val nombreSeccion = seccionesNombres[seccionSeleccionada]

        val platoDia = sessionMgr.getPlatoDiaServicio(this, fechaHoy, nombreSeccion)
            ?: sessionMgr.getPlatoServicio(this, nombreSeccion)
            ?: sessionMgr.getPlatoJefa(this).takeIf { it.isNotBlank() }

        val comp = sessionMgr.getComponenteAsignado(this, nombreSeccion)

        val intent = Intent(this, PreparacionActivity::class.java).apply {
            putExtra("nombre_plato", platoDia)
            putExtra("componente_seleccionado", comp)
            putExtra("servicio_seleccionado", nombreSeccion)
            if (!platoDia.isNullOrBlank()) {
                putExtra("id_imagen", InicioJefaActivity.obtenerImagenPlatoPorNombre(platoDia))
            }
        }
        startActivity(intent)
    }

    private fun actualizarInformacionSeccion() {
        val sessionMgr = SessionManager(this)
        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

        // 1. Obtener los platos asignados por la Jefa para los 3 servicios del día
        val platoDes = sessionMgr.getPlatoDiaServicio(this, fechaHoy, "Desayuno")
            ?: sessionMgr.getPlatoServicio(this, "Desayuno")

        val platoAlm = sessionMgr.getPlatoDiaServicio(this, fechaHoy, "Almuerzo")
            ?: sessionMgr.getPlatoServicio(this, "Almuerzo")

        val platoMer = sessionMgr.getPlatoDiaServicio(this, fechaHoy, "Merienda")
            ?: sessionMgr.getPlatoServicio(this, "Merienda")

        // 2. Asignar imágenes circulares correspondientes a cada sector de la ruleta si existen
        if (!platoDes.isNullOrBlank()) {
            binding.imgRuletaDesayuno.setImageResource(
                InicioJefaActivity.obtenerImagenPlatoPorNombre(platoDes)
            )
        }
        if (!platoAlm.isNullOrBlank()) {
            binding.imgRuletaAlmuerzo.setImageResource(
                InicioJefaActivity.obtenerImagenPlatoPorNombre(platoAlm)
            )
        }
        if (!platoMer.isNullOrBlank()) {
            binding.imgRuletaMerienda.setImageResource(
                InicioJefaActivity.obtenerImagenPlatoPorNombre(platoMer)
            )
        }

        // 3. Actualizar información de la sección actualmente seleccionada
        val nombreSeccion = seccionesNombres[seccionSeleccionada]
        binding.tvTagSeccionSeleccionada.text = "TU COMPONENTE · ${nombreSeccion.uppercase()}"
        binding.tvSeccionSeleccionada.text = nombreSeccion.uppercase()

        val platoActivoRaw = when (seccionSeleccionada) {
            0 -> platoDes
            1 -> platoAlm
            else -> platoMer
        }?.takeIf { it.isNotBlank() } ?: sessionMgr.getPlatoJefa(this).takeIf { it.isNotBlank() }
        val platoActivo = platoActivoRaw?.trim()
            ?.replace(Regex("(?i)^men[uú]\\s*(?:n[°o.]?\\s*)?\\d*\\s*:\\s*"), "")
            ?.trim()
            ?.ifBlank { platoActivoRaw.trim() }

        if (!platoActivo.isNullOrBlank()) {
            binding.imgPlatoMain.setImageResource(
                InicioJefaActivity.obtenerImagenPlatoPorNombre(platoActivo)
            )
        }

        // 4. Mostrar componente asignado a esta manipuladora o estado correspondiente
        val componenteJefa = sessionMgr.getComponenteAsignado(this, nombreSeccion)

        if (platoActivo.isNullOrBlank()) {
            // Caso 1: La jefa aún no ha seleccionado nada del menú
            binding.tvComponenteAsignado.text = "La jefa aún no ha seleccionado el menú de hoy"
            binding.tvPlatoSeleccionado.text = "Servicio: $nombreSeccion · Menú pendiente"
            binding.tvSubtituloCardAsignadas.text = "Toca para ver el menú del día y asistencia"
        } else if (componenteJefa.isNullOrBlank()) {
            // Caso 2: La jefa ya eligió menú pero no le asignó componente a ella
            binding.tvComponenteAsignado.text = "Sin componente asignado"
            binding.tvPlatoSeleccionado.text = "Menú: $platoActivo"
            binding.tvSubtituloCardAsignadas.text = "Toca para ver detalles y preparación"
        } else {
            // Caso 3: La jefa eligió menú y le asignó componente
            binding.tvComponenteAsignado.text = componenteJefa
            binding.tvPlatoSeleccionado.text = "Menú: $platoActivo"
            binding.tvSubtituloCardAsignadas.text = "Tu tarea: $componenteJefa · $platoActivo"
        }

        val miNombre = sessionMgr.getUserName() ?: "Manipuladora"
        val miCorreo = sessionMgr.getUserEmail() ?: ""
        val comp = componenteJefa ?: "Preparación general"
        val estadoLocal = com.example.movilmanupuladora.ui.manipuladora_Jefe.PreparacionEstadoManager.obtenerEstado(this, miNombre, comp, miCorreo)
        val asigSeccion = com.example.movilmanupuladora.utils.PreparacionSyncManager
            .obtenerMisAsignaciones(this)
            .firstOrNull { it.servicio.equals(nombreSeccion, true) && (componenteJefa.isNullOrBlank() || it.componente.equals(componenteJefa, true)) }
        val estadoActual = asigSeccion?.estado ?: estadoLocal
        val estaFinalizada = estadoActual.contains("final", true) ||
            estadoActual.contains("complet", true) ||
            estadoActual.contains("listo", true)

        val compVisible = asigSeccion?.componente?.takeIf { it.isNotBlank() }
            ?: componenteJefa?.takeIf { it.isNotBlank() }
            ?: "Pendiente de asignación"

        if (estaFinalizada) {
            binding.tvSubtituloBebida.text = "Tu componente asignado: $compVisible"
            binding.tvSubtituloRacionesCalculadas.text = "Estado: Finalizada ✓"
            binding.btnVerPreparacion.isEnabled = false
            binding.btnVerPreparacion.text = "Preparación finalizada ✓"
            binding.btnVerPreparacion.backgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE6EDE2.toInt())
            binding.btnVerPreparacion.setTextColor(0xFF2B5424.toInt())
            binding.cardPlatoMain.isEnabled = false
            binding.tvEtapasJornada.text = "3/3 etapas (Finalizada)"
        } else {
            val enProceso = estadoActual.contains("proceso", true) || estadoActual.contains("preparac", true)
            binding.tvSubtituloBebida.text = "Tu componente asignado: $compVisible"
            binding.tvSubtituloRacionesCalculadas.text = if (enProceso) "Estado: En preparación" else "Estado: Por hacer"
            binding.btnVerPreparacion.isEnabled = true
            binding.btnVerPreparacion.text = if (enProceso) "Continuar preparación →" else "Comenzar preparación →"
            binding.btnVerPreparacion.backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF2B5424.toInt())
            binding.btnVerPreparacion.setTextColor(Color.WHITE)
            binding.cardPlatoMain.isEnabled = true
            binding.tvEtapasJornada.text = if (enProceso) "2/3 etapas (En preparación)" else "1/3 etapas (Por hacer)"
        }

        // Actualizar gráfica de Aporte Nutricional por Menú
        if (platoActivo.isNullOrBlank()) {
            binding.tvNutriMenuNombre.text = "$nombreSeccion · Sin menú asignado"
            binding.tvNutriBadgeNivel.text = nombreSeccion
            binding.tvNutriProt.text = "0 g"
            binding.tvNutriCarb.text = "0 g"
            binding.tvNutriGrasa.text = "0 g"
            binding.tvNutriCalc.text = "0 mg"
            binding.chartNutricionMenu.setData(0, 0f, 0f, 0f, 0f)
        } else {
            val compsMenu = com.example.movilmanupuladora.data.model.MenuPaeCatalog.obtenerComponentesPorNombre(platoActivo)
            var protTotal = 0f
            var carbTotal = 0f
            var grasTotal = 0f
            var calcTotal = 0
            for (c in compsMenu) {
                val cl = c.lowercase()
                when {
                    cl.contains("prote") || cl.contains("carne") || cl.contains("pollo") || cl.contains("huevo") -> {
                        protTotal += 16f; carbTotal += 4f; grasTotal += 9f; calcTotal += 45
                    }
                    cl.contains("cereal") || cl.contains("arroz") || cl.contains("pasta") || cl.contains("pan") || cl.contains("harina") -> {
                        protTotal += 5f; carbTotal += 38f; grasTotal += 3f; calcTotal += 25
                    }
                    cl.contains("legum") || cl.contains("frijol") || cl.contains("lenteja") -> {
                        protTotal += 11f; carbTotal += 26f; grasTotal += 2f; calcTotal += 50
                    }
                    cl.contains("lacte") || cl.contains("leche") || cl.contains("yogur") || cl.contains("bebida") -> {
                        protTotal += 7f; carbTotal += 14f; grasTotal += 6f; calcTotal += 180
                    }
                    else -> {
                        protTotal += 2f; carbTotal += 12f; grasTotal += 2f; calcTotal += 30
                    }
                }
            }
            if (compsMenu.isEmpty()) {
                protTotal = 14f; carbTotal = 45f; grasTotal = 12f; calcTotal = 180
            }
            val kcalCalc = (protTotal * 4f + carbTotal * 4f + grasTotal * 9f).toInt()
            binding.tvNutriMenuNombre.text = "$nombreSeccion · $platoActivo"
            binding.tvNutriBadgeNivel.text = nombreSeccion
            binding.tvNutriProt.text = "${protTotal.toInt()} g"
            binding.tvNutriCarb.text = "${carbTotal.toInt()} g"
            binding.tvNutriGrasa.text = "${grasTotal.toInt()} g"
            binding.tvNutriCalc.text = "$calcTotal mg"
            binding.chartNutricionMenu.setData(kcalCalc, protTotal, carbTotal, grasTotal)
        }
    }

    private fun cargarDatosDesdeBackend() {
        lifecycleScope.launch {
            try {
                val resPlatos = menuRepository.obtenerPlatos()
                if (resPlatos.isSuccessful && !resPlatos.body().isNullOrEmpty()) {
                    listaPlatos = resPlatos.body()!!
                    com.example.movilmanupuladora.data.model.MenuPaeCatalog.registrarPlatosDesdeBackend(listaPlatos)
                }

                val resSecciones = menuRepository.obtenerSeccionesMenu()
                if (resSecciones.isSuccessful && !resSecciones.body().isNullOrEmpty()) {
                    listaSecciones = resSecciones.body()!!
                }

                val resDetalles = menuRepository.obtenerDetallePlatos()
                if (resDetalles.isSuccessful && !resDetalles.body().isNullOrEmpty()) {
                    listaDetalles = resDetalles.body()!!
                }

                actualizarInformacionSeccion()
                configurarMenusAnteriores()
                cargarAsistenciaBackend()

            } catch (e: Exception) {
                Log.e("BACKEND_SIRAE", "Error al conectar con el servidor: ${e.message}")
            }
        }
    }

    private fun esFinDeSemanaHoy(): Boolean {
        val dow = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK)
        return dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY
    }

    private suspend fun cargarAsistenciaBackend() {
        if (esFinDeSemanaHoy()) {
            withContext(Dispatchers.Main) {
                actualizarVistaAsistencia(0, 0, 0, hayRegistro = false)
            }
            return
        }
        withContext(Dispatchers.IO) {
            try {
                SessionManager.getToken(this@MainActivity)

                if (!gradosCargados) {
                    val gradosRes = asistenciaRepository.obtenerGrados()
                    if (gradosRes.isSuccessful && !gradosRes.body().isNullOrEmpty()) {
                        val listaGrados = gradosRes.body()!!
                        idPrimariaCache = listaGrados.find { it.obtenerNombreReal().contains("primaria", ignoreCase = true) }?.obtenerIdReal() ?: 16
                        idSecundariaCache = listaGrados.find { it.obtenerNombreReal().contains("secundaria", ignoreCase = true) }?.obtenerIdReal() ?: 19
                        gradosCargados = true
                    }
                }

                val asistenciasRes = asistenciaRepository.obtenerAsistencias()
                if (asistenciasRes.isSuccessful && !asistenciasRes.body().isNullOrEmpty()) {
                    val todas = asistenciasRes.body()!!
                    val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

                    // 1. Filtrar registros con la fecha de hoy (soporta variaciones de formato y ceros)
                    val registrosFecha = todas.filter {
                        val f = it.fecha.trim()
                        f.startsWith(fechaHoy) || f.replace("-0", "-").startsWith(fechaHoy.replace("-0", "-"))
                    }

                    // 2. Tomar el registro de Primaria y Secundaria del día de hoy
                    val regPrimaria = registrosFecha
                        .filter { it.obtenerIdGradoReal() == idPrimariaCache || it.obtenerIdGradoReal() == 16 }
                        .maxByOrNull { it.obtenerIdReal() ?: 0 }

                    val regSecundaria = registrosFecha
                        .filter { it.obtenerIdGradoReal() == idSecundariaCache || it.obtenerIdGradoReal() == 19 }
                        .maxByOrNull { it.obtenerIdReal() ?: 0 }

                    var totalPrimaria = regPrimaria?.ninosPresentes ?: 0
                    var totalSecundaria = regSecundaria?.ninosPresentes ?: 0

                    if (regPrimaria == null && regSecundaria == null && registrosFecha.isNotEmpty()) {
                        val sumTot = registrosFecha.sumOf { it.ninosPresentes }
                        totalPrimaria = (sumTot * 0.6).toInt()
                        totalSecundaria = sumTot - totalPrimaria
                    }

                    var totalEstudiantes = totalPrimaria + totalSecundaria
                    if (totalEstudiantes == 0 && registrosFecha.isNotEmpty()) {
                        totalEstudiantes = registrosFecha.sumOf { it.ninosPresentes }
                        totalPrimaria = (totalEstudiantes * 0.6).toInt()
                        totalSecundaria = totalEstudiantes - totalPrimaria
                    }

                    if (totalEstudiantes == 0) {
                        val totFecha = AsistenciaManager.obtenerTotalFecha(this@MainActivity, fechaHoy)
                        if (totFecha > 0) {
                            totalEstudiantes = totFecha
                            totalPrimaria = AsistenciaManager.obtenerPrimariaFecha(this@MainActivity, fechaHoy)
                            totalSecundaria = AsistenciaManager.obtenerSecundariaFecha(this@MainActivity, fechaHoy)
                        }
                    }

                    // Solo actualizar la caché si el servidor devolvió datos reales de hoy (> 0)
                    if (totalEstudiantes > 0) {
                        AsistenciaManager.guardarPrimaria(this@MainActivity, totalPrimaria)
                        AsistenciaManager.guardarSecundaria(this@MainActivity, totalSecundaria)
                        AsistenciaManager.guardarManana(this@MainActivity, totalEstudiantes)

                        withContext(Dispatchers.Main) {
                            actualizarVistaAsistencia(
                                primaria = totalPrimaria,
                                secundaria = totalSecundaria,
                                total = totalEstudiantes,
                                hayRegistro = true
                            )
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            cargarAsistenciaLocal()
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        cargarAsistenciaLocal()
                    }
                }
            } catch (e: Exception) {
                Log.e("ASISTENCIA_SYNC", "Error al sincronizar asistencia con el servidor: ${e.message}")
                withContext(Dispatchers.Main) {
                    cargarAsistenciaLocal()
                }
            }
        }
    }

    private fun cargarAsistenciaLocal() {
        if (esFinDeSemanaHoy()) {
            actualizarVistaAsistencia(0, 0, 0, hayRegistro = false)
            return
        }
        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val p = AsistenciaManager.obtenerPrimariaFecha(this, fechaHoy)
        val s = AsistenciaManager.obtenerSecundariaFecha(this, fechaHoy)
        val total = AsistenciaManager.obtenerTotalFecha(this, fechaHoy).takeIf { it > 0 } ?: (p + s)
        actualizarVistaAsistencia(p, s, total, hayRegistro = (total > 0))
    }

    private fun actualizarVistaAsistencia(primaria: Int, secundaria: Int, total: Int, hayRegistro: Boolean = true) {
        val esFinSem = esFinDeSemanaHoy()
        if (!esFinSem && hayRegistro && total > 0) {
            binding.tvTotalAsistenciaSumatoria.text = "$total est."
            binding.tvDesgloseAsistencia.text = "Prim: $primaria · Sec: $secundaria"
            binding.tvRacionesBadge.text = total.toString()
        } else {
            binding.tvTotalAsistenciaSumatoria.text = "—"
            binding.tvDesgloseAsistencia.text = if (esFinSem) "Fin de semana" else "Sin registro aún"
            binding.tvRacionesBadge.text = "—"
        }
    }

    private fun configurarCardAsistencia() {
        binding.cardAsistenciaSumatoria.setOnClickListener {
            lifecycleScope.launch {
                cargarAsistenciaBackend()
                mostrarDialogoAsistenciaPorGrados()
            }
        }
    }

    private fun mostrarDialogoAsistenciaPorGrados() {
        val dialogBinding = com.example.movilmanupuladora.databinding.DialogDetalleAsistenciaBinding.inflate(layoutInflater)

        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val hayHoy = !esFinDeSemanaHoy() && AsistenciaManager.obtenerTotalFecha(this, fechaHoy) > 0
        val detalle = if (hayHoy) AsistenciaManager.obtenerDetalleGradosHoy(this) else emptyMap()

        val jar = detalle["jar"]?.toIntOrNull() ?: 0
        val p1 = detalle["p1"]?.toIntOrNull() ?: 0
        val p2 = detalle["p2"]?.toIntOrNull() ?: 0
        val p3 = detalle["p3"]?.toIntOrNull() ?: 0
        val p4 = detalle["p4"]?.toIntOrNull() ?: 0
        val p5 = detalle["p5"]?.toIntOrNull() ?: 0

        val s6 = detalle["s6"]?.toIntOrNull() ?: 0
        val s7 = detalle["s7"]?.toIntOrNull() ?: 0
        val s8 = detalle["s8"]?.toIntOrNull() ?: 0
        val s9 = detalle["s9"]?.toIntOrNull() ?: 0
        val s10 = detalle["s10"]?.toIntOrNull() ?: 0
        val s11 = detalle["s11"]?.toIntOrNull() ?: 0

        val pSaved = if (hayHoy) AsistenciaManager.obtenerPrimariaFecha(this, fechaHoy) else 0
        val sSaved = if (hayHoy) AsistenciaManager.obtenerSecundariaFecha(this, fechaHoy) else 0

        val finalP = if (detalle.isEmpty() || detalle.values.all { it.isBlank() }) {
            pSaved
        } else {
            jar + p1 + p2 + p3 + p4 + p5
        }

        val finalS = if (detalle.isEmpty() || detalle.values.all { it.isBlank() }) {
            sSaved
        } else {
            s6 + s7 + s8 + s9 + s10 + s11
        }

        val total = finalP + finalS

        // Asignar textos a la vista de detalle de asistencia de la manipuladora
        dialogBinding.tvValJardin.text = jar.toString()
        dialogBinding.tvValPrimaria.text = finalP.toString()
        dialogBinding.tvValSecundaria.text = finalS.toString()
        dialogBinding.chipPrimariaAsistencia.text = "Primaria ($finalP)"
        dialogBinding.chipSecundariaAsistencia.text = "Secundaria ($finalS)"

        dialogBinding.txtTotalEstudiantesCalculado.text = "Total Estudiantes: $total (Primaria: $finalP | Secundaria: $finalS)"
        val gramajeKg = (finalP * 0.25) + (finalS * 0.38)
        dialogBinding.txtGramajeTotalEstimado.text = String.format(Locale.US, "Gramaje total estimado: %.1f kg a cocinar", gramajeKg)

        // Chips de filtro
        dialogBinding.chipTodosAsistencia.setOnClickListener {
            dialogBinding.chipTodosAsistencia.setBackgroundResource(R.drawable.bg_pill_green)
            dialogBinding.chipTodosAsistencia.setTextColor(Color.WHITE)
            dialogBinding.chipPrimariaAsistencia.setBackgroundResource(0)
            dialogBinding.chipPrimariaAsistencia.setTextColor(Color.parseColor("#64748B"))
            dialogBinding.chipSecundariaAsistencia.setBackgroundResource(0)
            dialogBinding.chipSecundariaAsistencia.setTextColor(Color.parseColor("#64748B"))
            dialogBinding.layoutPrimaria.visibility = View.VISIBLE
            dialogBinding.layoutSecundaria.visibility = View.VISIBLE
        }

        dialogBinding.chipPrimariaAsistencia.setOnClickListener {
            dialogBinding.chipPrimariaAsistencia.setBackgroundResource(R.drawable.bg_pill_green)
            dialogBinding.chipPrimariaAsistencia.setTextColor(Color.WHITE)
            dialogBinding.chipTodosAsistencia.setBackgroundResource(0)
            dialogBinding.chipTodosAsistencia.setTextColor(Color.parseColor("#64748B"))
            dialogBinding.chipSecundariaAsistencia.setBackgroundResource(0)
            dialogBinding.chipSecundariaAsistencia.setTextColor(Color.parseColor("#64748B"))
            dialogBinding.layoutPrimaria.visibility = View.VISIBLE
            dialogBinding.layoutSecundaria.visibility = View.GONE
        }

        dialogBinding.chipSecundariaAsistencia.setOnClickListener {
            dialogBinding.chipSecundariaAsistencia.setBackgroundResource(R.drawable.bg_pill_green)
            dialogBinding.chipSecundariaAsistencia.setTextColor(Color.WHITE)
            dialogBinding.chipTodosAsistencia.setBackgroundResource(0)
            dialogBinding.chipTodosAsistencia.setTextColor(Color.parseColor("#64748B"))
            dialogBinding.chipPrimariaAsistencia.setBackgroundResource(0)
            dialogBinding.chipPrimariaAsistencia.setTextColor(Color.parseColor("#64748B"))
            dialogBinding.layoutPrimaria.visibility = View.GONE
            dialogBinding.layoutSecundaria.visibility = View.VISIBLE
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.btnEntendidoAsistencia.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun obtenerPlatoPorSeccion(nombreSeccion: String): PlatoResponse? {
        val seccion = listaSecciones.firstOrNull {
            it.nombreSeccion.equals(nombreSeccion, ignoreCase = true)
        }

        if (seccion != null) {
            val platoPorId = listaPlatos.firstOrNull { it.idSeccion == seccion.idSeccion }
            if (platoPorId != null) return platoPorId
        }

        return when {
            nombreSeccion.equals("Desayuno", ignoreCase = true) -> {
                listaPlatos.firstOrNull {
                    it.nombrePlato?.contains("café", true) == true ||
                            it.nombrePlato?.contains("huevo", true) == true ||
                            it.idSeccion == 1
                } ?: platosBaseRespaldo[0]
            }
            nombreSeccion.equals("Almuerzo", ignoreCase = true) -> {
                listaPlatos.firstOrNull {
                    it.nombrePlato?.contains("pollo", true) == true ||
                            it.nombrePlato?.contains("bandeja", true) == true ||
                            it.idSeccion == 2
                } ?: platosBaseRespaldo[1]
            }
            nombreSeccion.equals("Merienda", ignoreCase = true) -> {
                listaPlatos.firstOrNull {
                    it.nombrePlato?.contains("muffin", true) == true ||
                            it.nombrePlato?.contains("leche", true) == true ||
                            it.idSeccion == 3
                } ?: platosBaseRespaldo[2]
            }
            else -> null
        }
    }

    private fun obtenerImagenPlato(plato: PlatoResponse): Int {
        if (plato.idPlato in 1..20) {
            return MenuPaeCatalog.obtenerMenuPorId(plato.idPlato).imagenRes
        }
        return MenuPaeCatalog.obtenerImagenPorNombre(plato.nombrePlato ?: plato.componente)
    }

    private fun configurarMenusAnteriores() {
        val sessionMgr = SessionManager(this)
        val fmtIso = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val fmtCorto = SimpleDateFormat("dd MMM", Locale.forLanguageTag("es-CO"))

        data class HistItem(val servicio: String, val plato: String, val fechaCorta: String)
        val reales = mutableListOf<HistItem>()

        for (diasAtras in 1..7) {
            if (reales.size >= 3) break
            val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -diasAtras) }
            val fIso = fmtIso.format(cal.time)
            val fCorta = fmtCorto.format(cal.time)
            for (serv in listOf("Desayuno", "Almuerzo", "Merienda")) {
                if (reales.size >= 3) break
                val p = sessionMgr.getPlatoDiaServicio(this, fIso, serv)?.takeIf { it.isNotBlank() } ?: continue
                reales.add(HistItem(serv, p, fCorta))
            }
        }

        val cards = listOf(
            Triple(binding.cardMenuAnterior1, binding.tvPlatoAnterior1, Pair(binding.tvSubtituloAnterior1, binding.tvFechaAnterior1)),
            Triple(binding.cardMenuAnterior2, binding.tvPlatoAnterior2, Pair(binding.tvSubtituloAnterior2, binding.tvFechaAnterior2)),
            Triple(binding.cardMenuAnterior3, binding.tvPlatoAnterior3, Pair(binding.tvSubtituloAnterior3, binding.tvFechaAnterior3))
        )
        val imgs = listOf(binding.imgMenuAnterior1, binding.imgMenuAnterior2, binding.imgMenuAnterior3)

        for (i in cards.indices) {
            val item = reales.getOrNull(i)
            val (card, tvTit, pairSub) = cards[i]
            if (item != null) {
                card.visibility = View.VISIBLE
                tvTit.text = item.servicio
                pairSub.first.text = formatearNombrePlato(item.plato)
                pairSub.second.text = item.fechaCorta
                imgs[i].setImageResource(InicioJefaActivity.obtenerImagenPlatoPorNombre(item.plato))
                card.setOnClickListener { abrirPreparacionODetalles() }
            } else {
                card.visibility = View.GONE
            }
        }
    }

    private fun formatearNombrePlato(nombre: String?): String {
        return nombre
            ?.split(" ")
            ?.joinToString(" ") { palabra ->
                palabra.replaceFirstChar {
                    if (it.isLowerCase()) it.titlecase() else it.toString()
                }
            }
            ?: "Menú por asignar"
    }

    private fun mostrarDialogoPlato(plato: PlatoResponse) {
        val seccion = listaSecciones.firstOrNull { it.idSeccion == plato.idSeccion }
        val nombreSeccion = seccion?.nombreSeccion ?: when (plato.idSeccion) {
            1 -> "Desayuno"
            2 -> "Almuerzo"
            3 -> "Merienda"
            else -> "Almuerzo"
        }

        val detalle = listaDetalles.firstOrNull { it.idPlato == plato.idPlato }
        val porcion = detalle?.porcionPorNino ?: "100g aprox."
        val totalPreparar = detalle?.totalAPreparar ?: "50"
        val unidad = detalle?.unidadTotal ?: "porciones"
        val estado = detalle?.estadoPreparacion ?: "Asignado"
        val componenteTipo = if (!plato.componente.isNullOrEmpty()) plato.componente else "Sopas, Sazón y Proteína"

        val dialogBinding = DialogDetallePlatoBinding.inflate(layoutInflater)

        dialogBinding.tvTituloPlatoModal.text = formatearNombrePlato(plato.nombrePlato)
        dialogBinding.tvSeccionModal.text = nombreSeccion
        dialogBinding.tvComponenteModal.text = "Componente: $componenteTipo"
        dialogBinding.tvPorcionModal.text = porcion
        dialogBinding.tvTotalPrepararModal.text = "$totalPreparar $unidad"
        dialogBinding.tvBadgeEstadoModal.text = estado
        dialogBinding.imgPlatoModal.setImageResource(obtenerImagenPlato(plato))

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.btnCerrarModal.setOnClickListener {
            dialog.dismiss()
        }

        dialogBinding.btnVerComponentesModal.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, IngredientesActivity::class.java).apply {
                putExtra("id_plato", plato.idPlato)
                putExtra("id_seccion", plato.idSeccion ?: -1)
                putExtra("nombre_plato", plato.nombrePlato)
                putExtra("componente_seleccionado", componenteTipo)
            }
            startActivity(intent)
        }

        dialogBinding.btnOtroAleatorioModal.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, PreparacionActivity::class.java).apply {
                putExtra("id_plato", plato.idPlato)
                putExtra("nombre_plato", plato.nombrePlato)
                putExtra("componente_seleccionado", componenteTipo)
            }
            startActivity(intent)
        }

        dialog.show()
    }
}
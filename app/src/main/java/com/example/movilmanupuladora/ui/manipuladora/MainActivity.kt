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
import com.example.movilmanupuladora.utils.SedeContratoManager
import com.example.movilmanupuladora.utils.SessionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    private var asignacionActivaAuto: com.example.movilmanupuladora.utils.PreparacionSyncManager.MiAsignacionItem? = null

    private fun esEstadoFinalizado(estado: String): Boolean =
        estado.contains("final", ignoreCase = true) ||
            estado.contains("complet", ignoreCase = true) ||
            estado.contains("listo", ignoreCase = true)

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
        primeraCargaEnCurso = true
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
            } catch (_: Exception) {
            } finally {
                primeraCargaEnCurso = false
            }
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
        configurarSwipeRefresh()

        // Configurar barra de navegación inferior
        NavigationHelper.setupBarraNavegacion(
            this,
            binding.barraNavegacion,
            NavigationHelper.Tab.INICIO
        )
    }

    private var primeraCargaEnCurso = false
    private var ultimaCargaDatosMs = 0L

    override fun onResume() {
        super.onResume()
        cargarAsistenciaLocal()
        actualizarBadgeNotificaciones()
        iniciarPollingAsistenciaEnVivo()
        if (primeraCargaEnCurso) {
            return
        }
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
        jobPollingAsistencia = null
    }

    private fun iniciarPollingAsistenciaEnVivo() {
        jobPollingAsistencia?.cancel()
        jobPollingAsistencia = lifecycleScope.launch {
            while (isActive) {
                delay(15000)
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
            }
        }
    }

    private fun configurarSwipeRefresh() {
        binding.swipeRefreshMain.setColorSchemeColors(
            Color.parseColor("#2B5424"),
            Color.parseColor("#F4B41F")
        )
        binding.swipeRefreshMain.setOnRefreshListener {
            lifecycleScope.launch {
                try {
                    com.example.movilmanupuladora.utils.PreparacionSyncManager
                        .sincronizarDesdeBackend(this@MainActivity, forzar = true)
                    cargarAsistenciaBackend()
                    actualizarInformacionSeccion()
                    cargarAsistenciaLocal()
                } catch (_: Exception) {
                } finally {
                    binding.swipeRefreshMain.isRefreshing = false
                }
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
            .ifEmpty { setOf("Desayuno", "Almuerzo") }
        val tieneAsigAlm = com.example.movilmanupuladora.utils.PreparacionSyncManager
            .obtenerMisAsignaciones(this)
            .any { it.servicio.equals("Almuerzo", ignoreCase = true) }
        val tieneAsigMer = com.example.movilmanupuladora.utils.PreparacionSyncManager
            .obtenerMisAsignaciones(this)
            .any { it.servicio.equals("Merienda", ignoreCase = true) }
        val sessionMgr = SessionManager(this)
        val fechaHoy = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
        val mostrarDes = secciones.contains("Desayuno") || !sessionMgr.getPlatoDiaServicio(this, fechaHoy, "Desayuno").isNullOrBlank()
        val mostrarAlm = secciones.contains("Almuerzo") || tieneAsigAlm || !sessionMgr.getPlatoDiaServicio(this, fechaHoy, "Almuerzo").isNullOrBlank()
        val mostrarMer = secciones.contains("Merienda") || tieneAsigMer || !sessionMgr.getPlatoDiaServicio(this, fechaHoy, "Merienda").isNullOrBlank()
        (binding.btnSeccionDesayuno.parent as? View)?.visibility = View.VISIBLE
        binding.btnSeccionDesayuno.visibility = if (mostrarDes) View.VISIBLE else View.GONE
        binding.btnSeccionAlmuerzo.visibility = if (mostrarAlm) View.VISIBLE else View.GONE
        binding.btnSeccionMerienda.visibility = if (mostrarMer) View.VISIBLE else View.GONE

        val seccionesVisibles = buildSet {
            if (mostrarDes) add("Desayuno")
            if (mostrarAlm) add("Almuerzo")
            if (mostrarMer) add("Merienda")
        }.ifEmpty { secciones }
        val secActual = seccionesNombres.getOrNull(seccionSeleccionada) ?: "Desayuno"
        if (!seccionesVisibles.contains(secActual)) {
            val nuevaIdx = when (seccionesVisibles.first()) {
                "Almuerzo" -> 1
                "Merienda" -> 2
                else -> 0
            }
            seleccionarSeccion(nuevaIdx)
        }
    }

    private fun actualizarEstadoJornadaInicio() {
        val secciones = com.example.movilmanupuladora.utils.SedeContratoManager.obtenerSeccionesActivas(this)
        val misAsigsEst = com.example.movilmanupuladora.utils.PreparacionSyncManager.obtenerMisAsignaciones(this)
        val sessionMgr = SessionManager(this)
        val fechaHoyEst = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
        val tieneDesayuno = secciones.isEmpty() || secciones.contains("Desayuno") ||
            !sessionMgr.getPlatoDiaServicio(this, fechaHoyEst, "Desayuno").isNullOrBlank()
        val tieneAlmuerzo = secciones.contains("Almuerzo") ||
            misAsigsEst.any { it.servicio.equals("Almuerzo", ignoreCase = true) } ||
            !sessionMgr.getPlatoDiaServicio(this, fechaHoyEst, "Almuerzo").isNullOrBlank()
        val tieneMerienda = secciones.contains("Merienda") ||
            misAsigsEst.any { it.servicio.equals("Merienda", ignoreCase = true) } ||
            !sessionMgr.getPlatoDiaServicio(this, fechaHoyEst, "Merienda").isNullOrBlank()

        (binding.btnSeccionDesayuno.parent as? View)?.visibility = View.VISIBLE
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
                val notifs = NotificacionesManipuladoraManager.obtenerNotificacionesUnificadas(this@MainActivity)
                val noLeidas = notifs.count { !it.leida }
                binding.includeStickyBar.badgeNotificacionesSticky.visibility =
                    if (noLeidas > 0) View.VISIBLE else View.GONE
            } catch (_: Exception) {
                binding.includeStickyBar.badgeNotificacionesSticky.visibility = View.GONE
            }
        }
    }

    private fun mostrarPopupNotificaciones() {
        val popupBinding = PopupNotificacionesBinding.inflate(layoutInflater)
        popupBinding.txtCantidadNotificaciones.text = "..."
        popupBinding.contenedorSinNotificaciones.visibility = View.GONE
        popupBinding.contenedorNotificaciones.visibility = View.VISIBLE
        popupBinding.contenedorNotificaciones.removeAllViews()

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(popupBinding.root)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        lifecycleScope.launch {
            try {
                val notifs = NotificacionesManipuladoraManager.obtenerNotificacionesUnificadas(this@MainActivity)
                val noLeidas = notifs.count { !it.leida }
                popupBinding.txtCantidadNotificaciones.text = noLeidas.toString()
                popupBinding.contenedorNotificaciones.removeAllViews()

                if (notifs.isEmpty()) {
                    popupBinding.contenedorNotificaciones.visibility = View.GONE
                    popupBinding.contenedorSinNotificaciones.visibility = View.VISIBLE
                } else {
                    popupBinding.contenedorNotificaciones.visibility = View.VISIBLE
                    popupBinding.contenedorSinNotificaciones.visibility = View.GONE

                    val density = resources.displayMetrics.density
                    for (n in notifs.take(4)) {
                        val itemBinding = com.example.movilmanupuladora.databinding.ItemNotificacionJefaBinding.inflate(
                            layoutInflater,
                            popupBinding.contenedorNotificaciones,
                            false
                        )
                        itemBinding.txtTituloNotif.text = n.titulo
                        itemBinding.txtMensajeNotif.text = n.mensaje
                        itemBinding.txtFechaNotif.text = n.fecha
                        itemBinding.imgFlechaDerecha.visibility = View.GONE
                        itemBinding.layoutDetallesEntrega.visibility = View.GONE
                        if (n.leida) {
                            itemBinding.cardItemNotificacion.setCardBackgroundColor(android.graphics.Color.WHITE)
                            itemBinding.cardItemNotificacion.strokeColor = android.graphics.Color.parseColor("#E2E8F0")
                            itemBinding.cardItemNotificacion.strokeWidth = (1 * density).toInt()
                            itemBinding.viewBarraAcento.setBackgroundColor(android.graphics.Color.parseColor("#94A3B8"))
                            itemBinding.badgeEstadoNotif.text = "Leída"
                            itemBinding.badgeEstadoNotif.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#E2E8F0"))
                            itemBinding.badgeEstadoNotif.setTextColor(android.graphics.Color.parseColor("#475569"))
                        } else {
                            itemBinding.cardItemNotificacion.setCardBackgroundColor(android.graphics.Color.parseColor("#F3F6F0"))
                            itemBinding.cardItemNotificacion.strokeColor = android.graphics.Color.parseColor("#B9CCB2")
                            itemBinding.cardItemNotificacion.strokeWidth = (1.5f * density).toInt()
                            itemBinding.viewBarraAcento.setBackgroundColor(android.graphics.Color.parseColor("#2B5424"))
                            itemBinding.badgeEstadoNotif.text = "Nueva"
                            itemBinding.badgeEstadoNotif.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#E6EDE2"))
                            itemBinding.badgeEstadoNotif.setTextColor(android.graphics.Color.parseColor("#2B5424"))
                        }
                        itemBinding.root.setOnClickListener {
                            dialog.dismiss()
                            startActivity(Intent(this@MainActivity, AvisosActivity::class.java))
                        }
                        popupBinding.contenedorNotificaciones.addView(itemBinding.root)
                    }
                }
            } catch (_: Exception) {
                popupBinding.txtCantidadNotificaciones.text = "0"
                popupBinding.contenedorNotificaciones.visibility = View.GONE
                popupBinding.contenedorSinNotificaciones.visibility = View.VISIBLE
            }
        }

        popupBinding.btnVerTodasNotificaciones.setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, AvisosActivity::class.java))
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
        val activa = asignacionActivaAuto
        val nombreSeccion = activa?.servicio?.takeIf { it.isNotBlank() } ?: seccionesNombres[seccionSeleccionada]

        val platoDia = activa?.plato?.takeIf { it.isNotBlank() }
            ?: sessionMgr.getPlatoDiaServicio(this, fechaHoy, nombreSeccion)
            ?: sessionMgr.getPlatoServicio(this, nombreSeccion)
            ?: sessionMgr.getPlatoJefa(this).takeIf { it.isNotBlank() }

        val comp = activa?.componente?.takeIf { it.isNotBlank() }
            ?: sessionMgr.getComponenteAsignado(this, nombreSeccion)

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

        val platoAlm = sessionMgr.getPlatoDiaServicio(this, fechaHoy, "Almuerzo")

        val platoMer = sessionMgr.getPlatoDiaServicio(this, fechaHoy, "Merienda")

        // 2. Asignar imágenes correspondientes a cada sector de la ruleta si existen (priorizando imagen IA/URL si existe)
        if (!platoDes.isNullOrBlank()) {
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgRuletaDesayuno,
                sessionMgr.getPlatoImagenUrlCache(this, platoDes),
                InicioJefaActivity.obtenerImagenPlatoPorNombre(platoDes)
            )
        }
        if (!platoAlm.isNullOrBlank()) {
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgRuletaAlmuerzo,
                sessionMgr.getPlatoImagenUrlCache(this, platoAlm),
                InicioJefaActivity.obtenerImagenPlatoPorNombre(platoAlm)
            )
        }
        if (!platoMer.isNullOrBlank()) {
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgRuletaMerienda,
                sessionMgr.getPlatoImagenUrlCache(this, platoMer),
                InicioJefaActivity.obtenerImagenPlatoPorNombre(platoMer)
            )
        }

        // 3. Mostrar la asignación de la sección seleccionada (respetando la pestaña que eligió la manipuladora)
        val misAsignaciones = com.example.movilmanupuladora.utils.PreparacionSyncManager
            .obtenerMisAsignaciones(this)
        val nombreSeccionActual = seccionesNombres.getOrNull(seccionSeleccionada) ?: "Desayuno"
        val asigSeccionActual = misAsignaciones.firstOrNull {
            it.servicio.equals(nombreSeccionActual, ignoreCase = true) && !esEstadoFinalizado(it.estado)
        } ?: misAsignaciones.lastOrNull {
            it.servicio.equals(nombreSeccionActual, ignoreCase = true)
        }
        val siguientePendiente = asigSeccionActual ?: misAsignaciones.firstOrNull { !esEstadoFinalizado(it.estado) }
        val todasFinalizadas = misAsignaciones.isNotEmpty() && misAsignaciones.all { esEstadoFinalizado(it.estado) }
        asignacionActivaAuto = asigSeccionActual ?: siguientePendiente

        val itemReferencia = asigSeccionActual
        if (itemReferencia == null && misAsignaciones.isNotEmpty() &&
            platoDes.isNullOrBlank() && platoAlm.isNullOrBlank() && platoMer.isNullOrBlank()) {
            val fallbackAsig = misAsignaciones.firstOrNull { !esEstadoFinalizado(it.estado) } ?: misAsignaciones.last()
            seccionSeleccionada = when {
                fallbackAsig.servicio.equals("Almuerzo", ignoreCase = true) -> 1
                fallbackAsig.servicio.equals("Merienda", ignoreCase = true) -> 2
                else -> 0
            }
        }

        val nombreSeccion = itemReferencia?.servicio?.takeIf { it.isNotBlank() } ?: seccionesNombres[seccionSeleccionada]
        binding.tvHorarioServicio.text = when (seccionSeleccionada) {
            0 -> "07:00 - 08:15"
            1 -> "11:30 - 13:00"
            else -> "09:30 - 10:15"
        }
        binding.tvTagSeccionSeleccionada.text = "TU COMPONENTE · ${nombreSeccion.uppercase()}"
        binding.tvSeccionSeleccionada.text = nombreSeccion.uppercase()

        val platoActivoRaw = itemReferencia?.plato?.takeIf { it.isNotBlank() }
            ?: when (seccionSeleccionada) {
                0 -> platoDes
                1 -> platoAlm
                else -> platoMer
            }?.takeIf { it.isNotBlank() }
        val platoActivo = platoActivoRaw?.trim()
            ?.replace(Regex("(?i)^men[uú]\\s*(?:n[°o.]?\\s*)?\\d*\\s*:\\s*"), "")
            ?.trim()
            ?.ifBlank { platoActivoRaw.trim() }

        if (!platoActivo.isNullOrBlank()) {
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgPlatoMain,
                sessionMgr.getPlatoImagenUrlCache(this, platoActivo),
                InicioJefaActivity.obtenerImagenPlatoPorNombre(platoActivo)
            )
        }

        // 4. Mostrar componente asignado a esta manipuladora o estado correspondiente
        val compVisible = itemReferencia?.componente?.takeIf { it.isNotBlank() }
            ?: sessionMgr.getComponenteAsignado(this, nombreSeccion)?.takeIf { it.isNotBlank() }

        if (compVisible.isNullOrBlank()) {
            // Sin componente asignado (o sin menú aún): mostrar animación de paila sin tarjeta de plato
            binding.layoutSinComponenteAnimado.visibility = View.VISIBLE
            binding.layoutMenuHoyHeader.visibility = View.GONE
            binding.cardComponentePrincipal.visibility = View.GONE
        } else {
            binding.layoutSinComponenteAnimado.visibility = View.GONE
            binding.layoutMenuHoyHeader.visibility = View.VISIBLE
            binding.cardComponentePrincipal.visibility = View.VISIBLE
        }

        if (platoActivo.isNullOrBlank()) {
            // Caso 1: La jefa aún no ha seleccionado nada del menú
            binding.tvComponenteAsignado.text = "Aún no hay ningún componente asignado"
            binding.tvPlatoSeleccionado.text = "Aún no hay ningún componente asignado"
            binding.tvSubtituloCardAsignadas.text = "Aún no hay ningún componente asignado"
        } else if (compVisible.isNullOrBlank()) {
            // Caso 2: La jefa ya eligió menú pero no le asignó componente a ella
            binding.tvComponenteAsignado.text = "Hoy prepararemos:"
            binding.tvPlatoSeleccionado.text = "Aún no hay ningún componente asignado."
            binding.tvSubtituloCardAsignadas.text = "Aún no hay ningún componente asignado."
        } else {
            // Caso 3: La jefa eligió menú y le asignó componente
            val compFormateado = compVisible.trim().replaceFirstChar { it.uppercase() }
            binding.tvComponenteAsignado.text = "Hoy prepararemos:"
            binding.tvPlatoSeleccionado.text = compFormateado
            binding.tvSubtituloCardAsignadas.text = "Tu tarea: $compFormateado · $platoActivo"
        }

        val miNombre = sessionMgr.getUserName() ?: "Manipuladora"
        val miCorreo = sessionMgr.getUserEmail() ?: ""
        val estadoLocal = if (!compVisible.isNullOrBlank()) {
            com.example.movilmanupuladora.ui.manipuladora_Jefe.PreparacionEstadoManager.obtenerEstado(this, miNombre, compVisible, miCorreo)
        } else {
            ""
        }
        val estadoActual = itemReferencia?.estado ?: estadoLocal
        val estaFinalizada = todasFinalizadas || esEstadoFinalizado(estadoActual)

        if (compVisible == null) {
            binding.tvSubtituloBebida.text = "Aún no hay ningún componente asignado"
            binding.tvSubtituloRacionesCalculadas.text = ""
            binding.btnVerPreparacion.isEnabled = false
            binding.btnVerPreparacion.text = "Aún no hay ningún componente asignado"
            binding.btnVerPreparacion.backgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE2E8F0.toInt())
            binding.btnVerPreparacion.setTextColor(0xFF64748B.toInt())
            binding.cardPlatoMain.isEnabled = false
            binding.tvEtapasJornada.text = ""
        } else if (estaFinalizada) {
            binding.tvComponenteAsignado.text = "¡Todo listo por hoy!"
            binding.tvPlatoSeleccionado.text = "Sin platos asignados pendientes"
            binding.tvSubtituloCardAsignadas.text = "¡Excelente trabajo! Ya completaste tus platos asignados ✓"
            binding.tvSubtituloBebida.text = "Sin platos asignados pendientes"
            binding.tvSubtituloRacionesCalculadas.text = ""
            binding.btnVerPreparacion.isEnabled = false
            binding.btnVerPreparacion.text = "¡Platos finalizados! ✓"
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
        val ahora = System.currentTimeMillis()
        if (ahora - ultimaCargaDatosMs < 120_000L && listaPlatos.isNotEmpty() && listaSecciones.isNotEmpty()) {
            return
        }
        lifecycleScope.launch {
            try {
                val (platosCargados, resSecciones, resDetalles) = coroutineScope {
                    val dPlatos = async(Dispatchers.IO) {
                        com.example.movilmanupuladora.utils.PreparacionSyncManager.obtenerPlatosConCache(this@MainActivity)
                    }
                    val dSecciones = async(Dispatchers.IO) { menuRepository.obtenerSeccionesMenu() }
                    val dDetalles = async(Dispatchers.IO) { menuRepository.obtenerDetallePlatos() }
                    Triple(dPlatos.await(), dSecciones.await(), dDetalles.await())
                }

                if (platosCargados.isNotEmpty()) {
                    listaPlatos = platosCargados
                }
                if (resSecciones.isSuccessful && !resSecciones.body().isNullOrEmpty()) {
                    listaSecciones = resSecciones.body()!!
                }
                if (resDetalles.isSuccessful && !resDetalles.body().isNullOrEmpty()) {
                    listaDetalles = resDetalles.body()!!
                }
                ultimaCargaDatosMs = System.currentTimeMillis()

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

                val sm = SessionManager(this@MainActivity)
                val idSedeActual = SedeContratoManager.resolverIdSedeEfectivo(sm)
                    .takeIf { it > 0 } ?: sm.getSedeId()
                val sedeNomNorm = sm.getSedeNombre()?.trim()?.lowercase().orEmpty()

                val (asistenciasRes, usuariosRes, gradosRes) = coroutineScope {
                    val aDef = async { asistenciaRepository.obtenerAsistencias() }
                    val uDef = async { runCatching { RetrofitClient.apiService.obtenerUsuarios() }.getOrNull() }
                    val gDef = async { runCatching { RetrofitClient.apiService.obtenerGrados() }.getOrNull() }
                    Triple(aDef.await(), uDef.await(), gDef.await())
                }

                if (asistenciasRes.isSuccessful && asistenciasRes.body() != null) {
                    val todas = asistenciasRes.body()!!
                    val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

                    // Identificar los usuarios pertenecientes a la sede actual vs otras sedes (incluyendo la Jefa)
                    val idsUsuariosSede = mutableSetOf<Int>()
                    val idsUsuariosOtraSede = mutableSetOf<Int>()
                    if (usuariosRes != null && usuariosRes.isSuccessful && usuariosRes.body() != null) {
                        for (u in usuariosRes.body()!!) {
                            val uid = u.idUsuario?.takeIf { it > 0 } ?: continue
                            val rolNom = u.nombreRol?.lowercase().orEmpty()
                            val esAdmin = rolNom.contains("admin")
                            if (esAdmin) continue
                            val uSedeNom = u.sedeNombre?.trim()?.lowercase().orEmpty()
                            val coincideSede = (idSedeActual > 0 && u.idSede == idSedeActual) ||
                                (sedeNomNorm.isNotBlank() && uSedeNom.isNotBlank() &&
                                    (uSedeNom == sedeNomNorm || uSedeNom.contains(sedeNomNorm) || sedeNomNorm.contains(uSedeNom)))
                            val otraSede = (idSedeActual > 0 && u.idSede != null && u.idSede > 0 && u.idSede != idSedeActual) ||
                                (sedeNomNorm.isNotBlank() && uSedeNom.isNotBlank() && !coincideSede)
                            if (coincideSede) {
                                idsUsuariosSede.add(uid)
                            } else if (otraSede) {
                                idsUsuariosOtraSede.add(uid)
                            }
                        }
                    }

                    // Filtrar registros de HOY pertenecientes a esta sede (o sin sede explícita diferente)
                    val registrosFecha = todas.filter { reg ->
                        val f = reg.fecha.trim()
                        val esHoy = f.startsWith(fechaHoy) || f.replace("-0", "-").startsWith(fechaHoy.replace("-0", "-"))
                        if (!esHoy) return@filter false
                        val regUid = reg.idUsuarioManipuladora ?: reg.usuarioManipuladora
                        when {
                            regUid == null -> true
                            idsUsuariosSede.isNotEmpty() && regUid in idsUsuariosSede -> true
                            regUid in idsUsuariosOtraSede -> false
                            else -> true
                        }
                    }

                    val porGrado = registrosFecha
                        .groupBy { it.obtenerIdGradoReal() }
                        .mapValues { (_, items) -> items.maxByOrNull { it.obtenerIdReal() ?: 0 }!!.ninosPresentes }

                    val idsSecundariaBackend = if (gradosRes != null && gradosRes.isSuccessful && !gradosRes.body().isNullOrEmpty()) {
                        gradosRes.body()!!.filter { g ->
                            val nom = g.obtenerNombreReal().lowercase()
                            nom.contains("secund") || nom.contains("sexto") || nom.contains("séptimo") ||
                                nom.contains("septimo") || nom.contains("octavo") || nom.contains("noveno") ||
                                nom.contains("décimo") || nom.contains("decimo") || nom.contains("once") ||
                                Regex("\\b(6|7|8|9|10|11)\\b").containsMatchIn(nom)
                        }.mapNotNull { it.obtenerIdReal().takeIf { id -> id > 0 } }.toSet()
                    } else emptySet()
                    val idsSecundaria = idsSecundariaBackend.ifEmpty { setOf(11, 21, 22, 23, 24, 25) }
                    var totalPrimaria = 0
                    var totalSecundaria = 0
                    for ((gid, cant) in porGrado) {
                        if (gid in idsSecundaria) totalSecundaria += cant else totalPrimaria += cant
                    }
                    val totalEstudiantes = totalPrimaria + totalSecundaria

                    if (totalEstudiantes > 0) {
                        AsistenciaManager.sincronizarFechaDesdeBackend(this@MainActivity, fechaHoy, porGrado)
                        withContext(Dispatchers.Main) {
                            actualizarVistaAsistencia(
                                primaria = totalPrimaria,
                                secundaria = totalSecundaria,
                                total = totalEstudiantes,
                                hayRegistro = true
                            )
                        }
                    } else {
                        if (idsUsuariosSede.isNotEmpty()) {
                            AsistenciaManager.limpiarFecha(this@MainActivity, fechaHoy)
                        }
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

        data class HistItem(val servicio: String, val plato: String, val fechaCorta: String, val fechaIso: String)
        val reales = mutableListOf<HistItem>()

        for (diasAtras in 1..7) {
            if (reales.size >= 3) break
            val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -diasAtras) }
            val fIso = fmtIso.format(cal.time)
            val fCorta = fmtCorto.format(cal.time)
            for (serv in listOf("Desayuno", "Almuerzo", "Merienda")) {
                if (reales.size >= 3) break
                val p = sessionMgr.getPlatoDiaServicio(this, fIso, serv)?.takeIf { it.isNotBlank() } ?: continue
                reales.add(HistItem(serv, p, fCorta, fIso))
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
                card.setOnClickListener {
                    mostrarDetalleMenuAnteriorDialog(item.servicio, item.plato, item.fechaCorta, item.fechaIso)
                }
            } else {
                card.visibility = View.GONE
            }
        }
    }

    private fun mostrarDetalleMenuAnteriorDialog(servicio: String, plato: String, fechaCorta: String, fechaIso: String) {
        val density = resources.displayMetrics.density
        val card = com.google.android.material.card.MaterialCardView(this).apply {
            radius = 22 * density
            cardElevation = 6 * density
            setCardBackgroundColor(Color.WHITE)
            strokeColor = Color.parseColor("#FEF3C7")
            strokeWidth = (1.5f * density).toInt()
        }
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (20 * density).toInt(), (20 * density).toInt(), (18 * density).toInt())
        }
        val tvServicio = android.widget.TextView(this).apply {
            text = servicio.uppercase()
            setTextColor(Color.parseColor("#2B5424"))
            textSize = 11f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val headerRow = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).also {
                it.topMargin = (4 * density).toInt()
                it.bottomMargin = (12 * density).toInt()
            }
        }
        val tvTitle = android.widget.TextView(this).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .also { it.marginEnd = (8 * density).toInt() }
            text = formatearNombrePlato(plato)
            setTextColor(Color.parseColor("#1B3317"))
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val tvFechaPill = android.widget.TextView(this).apply {
            text = fechaCorta
            setTextColor(Color.WHITE)
            textSize = 11f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding((10 * density).toInt(), (4 * density).toInt(), (10 * density).toInt(), (4 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#FEF3C7"))
                cornerRadius = 12 * density
            }
        }
        headerRow.addView(tvTitle)
        headerRow.addView(tvFechaPill)

        val tvSub = android.widget.TextView(this).apply {
            text = "Componentes y manipuladoras asignadas"
            setTextColor(Color.parseColor("#64748B"))
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, (10 * density).toInt())
        }
        root.addView(tvServicio)
        root.addView(headerRow)
        root.addView(tvSub)

        val asigPrefs = getSharedPreferences("ASIGNACIONES_PAE", MODE_PRIVATE)
        val prefijoFecha = "asig_${fechaIso}_${servicio}_"
        val asignacionesMenu = mutableMapOf<String, String>()
        for ((k, v) in asigPrefs.all) {
            if (k.startsWith(prefijoFecha) && v is String && v.isNotBlank()) {
                val comp = k.removePrefix(prefijoFecha)
                asignacionesMenu[comp] = v
            }
        }

        val componentesCatalogo = com.example.movilmanupuladora.data.model.MenuPaeCatalog
            .obtenerComponentesPorNombre(plato)

        if (asignacionesMenu.isNotEmpty() || componentesCatalogo.isNotEmpty()) {
            val todosComponentes = linkedSetOf<String>().apply {
                addAll(componentesCatalogo)
                addAll(asignacionesMenu.keys)
            }
            for (comp in todosComponentes) {
                val resp = asignacionesMenu.entries.firstOrNull {
                    it.key.equals(comp, true)
                }?.value ?: "Sin manipuladora registrada"

                val itemCard = com.google.android.material.card.MaterialCardView(this).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                    ).also { it.bottomMargin = (8 * density).toInt() }
                    radius = 12 * density
                    cardElevation = 0f
                    setCardBackgroundColor(Color.parseColor("#F8FAFC"))
                    strokeColor = Color.parseColor("#E2E8F0")
                    strokeWidth = (1 * density).toInt()
                }
                val itemRow = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setPadding((12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
                }
                val tvComp = android.widget.TextView(this).apply {
                    text = comp
                    setTextColor(Color.parseColor("#1B3317"))
                    textSize = 13.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
                val tvResp = android.widget.TextView(this).apply {
                    text = resp
                    setTextColor(Color.parseColor("#64748B"))
                    textSize = 12f
                    setPadding(0, (2 * density).toInt(), 0, 0)
                }
                itemRow.addView(tvComp)
                itemRow.addView(tvResp)
                itemCard.addView(itemRow)
                root.addView(itemCard)
            }
        } else {
            val fila = android.widget.TextView(this).apply {
                text = "Sin detalle de componentes registrado para esta fecha."
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12.5f
            }
            root.addView(fila)
        }

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(card)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val btnCerrar = com.google.android.material.button.MaterialButton(this).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (46 * density).toInt()
            ).also { it.topMargin = (12 * density).toInt() }
            text = "Cerrar"
            isAllCaps = false
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FEF3C7"))
            cornerRadius = (12 * density).toInt()
            elevation = 0f
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(btnCerrar)
        card.addView(root)
        dialog.show()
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
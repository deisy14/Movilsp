
package com.example.movilmanupuladora.ui.manipuladora_Jefe

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.MenuPaeCatalog
import com.example.movilmanupuladora.databinding.ActivityInicioJefaBinding
import com.example.movilmanupuladora.utils.NavigationHelperJefa
import com.example.movilmanupuladora.utils.PreparacionSyncManager
import com.example.movilmanupuladora.utils.SedeContratoManager
import com.example.movilmanupuladora.utils.SessionManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class InicioJefaActivity : AppCompatActivity() {

    private lateinit var binding: ActivityInicioJefaBinding
    private lateinit var sessionManager: SessionManager

    private var diaSeleccionado: Calendar = Calendar.getInstance()
    private val diasSemanaActual = mutableListOf<Calendar>()

    data class Plato(
        val id: Int,
        val nombre: String,
        val componente: String,
        val imagen: Int,
        val imagenUrl: String? = null
    )

    companion object {
        val imagenesPlatos = listOf(
            R.drawable.plato1,
            R.drawable.plato2,
            R.drawable.plato3,
            R.drawable.plato4,
            R.drawable.plato5,
            R.drawable.plato6,
            R.drawable.plato7,
            R.drawable.plato8,
            R.drawable.plato9,
            R.drawable.plato10,
            R.drawable.plato11,
            R.drawable.plato14,
            R.drawable.plato15
        )

        fun obtenerImagenPlato(id: Int? = null, index: Int = 0): Int {
            if (id != null && id in 1..20) {
                return MenuPaeCatalog.obtenerMenuPorId(id).imagenRes
            }
            val semilla = Math.abs(id ?: index)
            return imagenesPlatos[semilla % imagenesPlatos.size]
        }

        fun obtenerImagenPlatoPorNombre(nombre: String?): Int {
            return MenuPaeCatalog.obtenerImagenPorNombre(nombre)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Edge-to-Edge: el fondo amarillo se dibuja detrás de la barra de estado como en el login
        WindowCompat.setDecorFitsSystemWindows(window, false)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true

        binding = ActivityInicioJefaBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.franjaSuperiorAmarilla) { view, insets ->
            val statusBarHeight = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top
            view.setPadding(
                view.paddingLeft,
                statusBarHeight + (10 * resources.displayMetrics.density).toInt(),
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }

        sessionManager = SessionManager(this)

        configurarHeaderJefa()
        configurarSemanaActual()
        configurarEventos()
        configurarNavegacionInferior()
        configurarSwipeRefresh()
    }

    private var ultimaFechaVista: String = ""
    private var jobPollingJefa: Job? = null

    override fun onResume() {
        super.onResume()
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        val hoyStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        if (ultimaFechaVista.isNotBlank() && ultimaFechaVista != hoyStr) {
            diaSeleccionado = Calendar.getInstance()
            configurarSemanaActual()
        }
        ultimaFechaVista = hoyStr
        // 1. Pintar de inmediato desde caché local (menús ya seleccionados o animación si no hay)
        actualizarResumen()
        actualizarPlatosVisuales()
        actualizarBadgeNotificaciones()
        iniciarPollingJefa()

        lifecycleScope.launch {
            val idSede = SedeContratoManager.resolverIdSedeEfectivo(sessionManager)
                .takeIf { it > 0 } ?: sessionManager.getSedeId().takeIf { it > 0 }
            val sedeNombre = sessionManager.getSedeNombre()

            // 2. PRIORIDAD 1: Traer menús y secciones del contrato respetando TTL de caché
            val menusJob = launch {
                try {
                    PreparacionSyncManager.sincronizarMenusPorFechaDesdeBackend(this@InicioJefaActivity, forzar = false)
                    actualizarPlatosVisuales()
                } catch (_: Exception) { }
            }
            val contratoJob = launch {
                try {
                    SedeContratoManager.sincronizarSeccionesContrato(this@InicioJefaActivity, idSede ?: 0)
                    actualizarResumen()
                    actualizarPlatosVisuales()
                } catch (_: Exception) { }
            }

            // Esperar primero a que carguen los menús antes de lanzar el resto en segundo plano
            menusJob.join()
            contratoJob.join()

            // 3. PRIORIDAD 2 (por debajo): sincronizar asistencia, equipo, estados y notificaciones sin frenar los menús
            cargarAsistenciaDelBackend()
            launch {
                try {
                    PreparacionSyncManager.sincronizarDesdeBackend(this@InicioJefaActivity, forzar = false)
                    actualizarPlatosVisuales()
                } catch (_: Exception) { }
            }
            launch {
                try {
                    ManipuladorasManager.cargarDesdeBackend(this@InicioJefaActivity, idSede, sedeNombre)
                    actualizarResumen()
                } catch (_: Exception) { }
            }
            launch {
                try {
                    NotificacionesJefaManager.sincronizarNotificacionesDelBackend(this@InicioJefaActivity)
                    actualizarBadgeNotificaciones()
                } catch (_: Exception) { }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        jobPollingJefa?.cancel()
        jobPollingJefa = null
    }

    override fun onStop() {
        super.onStop()
        jobPollingJefa?.cancel()
        jobPollingJefa = null
    }

    private fun iniciarPollingJefa() {
        jobPollingJefa?.cancel()
        // Monitoreo periódico en segundo plano mientras la pantalla está activa, respetando TTL de caché
        jobPollingJefa = lifecycleScope.launch {
            while (isActive) {
                delay(15000)
                try {
                    PreparacionSyncManager.sincronizarDesdeBackend(this@InicioJefaActivity, forzar = false)
                    NotificacionesJefaManager.sincronizarNotificacionesDelBackend(this@InicioJefaActivity)
                    actualizarPlatosVisuales()
                    actualizarBadgeNotificaciones()
                } catch (_: Exception) { }
            }
        }
    }

    private fun configurarSwipeRefresh() {
        binding.swipeRefreshJefa.setColorSchemeColors(
            Color.parseColor("#2B5424"),
            Color.parseColor("#F4B41F")
        )
        binding.swipeRefreshJefa.setOnRefreshListener {
            lifecycleScope.launch {
                try {
                    val idSede = SedeContratoManager.resolverIdSedeEfectivo(sessionManager)
                        .takeIf { it > 0 } ?: sessionManager.getSedeId().takeIf { it > 0 }
                    val sedeNombre = sessionManager.getSedeNombre()
                    PreparacionSyncManager.sincronizarMenusPorFechaDesdeBackend(this@InicioJefaActivity, forzar = true)
                    SedeContratoManager.sincronizarSeccionesContrato(this@InicioJefaActivity, idSede ?: 0, forzar = true)
                    PreparacionSyncManager.sincronizarDesdeBackend(this@InicioJefaActivity, forzar = true)
                    ManipuladorasManager.cargarDesdeBackend(this@InicioJefaActivity, idSede, sedeNombre, forzar = true)
                    NotificacionesJefaManager.sincronizarNotificacionesDelBackend(this@InicioJefaActivity, forzar = true)
                    cargarAsistenciaDelBackend()
                    actualizarPlatosVisuales()
                    actualizarResumen()
                    actualizarBadgeNotificaciones()
                } catch (_: Exception) {
                } finally {
                    binding.swipeRefreshJefa.isRefreshing = false
                }
            }
        }
    }

    // =========================================================
    // CONFIGURACIÓN DINÁMICA DE LA SEMANA (DOM - SÁB)
    // =========================================================

    private fun configurarSemanaActual() {
        diasSemanaActual.clear()

        // Calcular el domingo de la semana actual
        val calSemana = Calendar.getInstance().apply {
            firstDayOfWeek = Calendar.SUNDAY
            set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        for (i in 0 until 7) {
            diasSemanaActual.add(calSemana.clone() as Calendar)
            calSemana.add(Calendar.DAY_OF_MONTH, 1)
        }

        // Subtítulo con rango de semana: e.g. "Menús programados · 22 – 28 de noviembre"
        val primerDia = diasSemanaActual.first()
        val ultimoDia = diasSemanaActual.last()
        val mesNombre = SimpleDateFormat("MMMM", Locale.forLanguageTag("es-CO")).format(primerDia.time)
        val rangoTexto = "Menús programados · ${primerDia.get(Calendar.DAY_OF_MONTH)} – ${ultimoDia.get(Calendar.DAY_OF_MONTH)} de $mesNombre"
        binding.txtRangoSemana.text = rangoTexto

        // Asignar los números de cada día (Dom - Sáb)
        binding.txtNumDiaDom.text = diasSemanaActual[0].get(Calendar.DAY_OF_MONTH).toString()
        binding.txtNumDiaLun.text = diasSemanaActual[1].get(Calendar.DAY_OF_MONTH).toString()
        binding.txtNumDiaMar.text = diasSemanaActual[2].get(Calendar.DAY_OF_MONTH).toString()
        binding.txtNumDiaMie.text = diasSemanaActual[3].get(Calendar.DAY_OF_MONTH).toString()
        binding.txtNumDiaJue.text = diasSemanaActual[4].get(Calendar.DAY_OF_MONTH).toString()
        binding.txtNumDiaVie.text = diasSemanaActual[5].get(Calendar.DAY_OF_MONTH).toString()
        binding.txtNumDiaSab.text = diasSemanaActual[6].get(Calendar.DAY_OF_MONTH).toString()

        // Por defecto seleccionar el día de hoy si está dentro de la semana
        val hoy = Calendar.getInstance()
        val indiceHoy = diasSemanaActual.indexOfFirst { esMismoDia(it, hoy) }
        val diaInicial = if (indiceHoy != -1) diasSemanaActual[indiceHoy] else diasSemanaActual.first()

        seleccionarDia(diaInicial)
    }

    private fun seleccionarDia(cal: Calendar) {
        diaSeleccionado = cal.clone() as Calendar

        // Actualizar visual de los 7 botones (Dom - Sáb)
        actualizarBotonDia(binding.btnDiaDom, binding.txtNomDiaDom, binding.txtNumDiaDom, esMismoDia(diasSemanaActual[0], diaSeleccionado))
        actualizarBotonDia(binding.btnDiaLun, binding.txtNomDiaLun, binding.txtNumDiaLun, esMismoDia(diasSemanaActual[1], diaSeleccionado))
        actualizarBotonDia(binding.btnDiaMar, binding.txtNomDiaMar, binding.txtNumDiaMar, esMismoDia(diasSemanaActual[2], diaSeleccionado))
        actualizarBotonDia(binding.btnDiaMie, binding.txtNomDiaMie, binding.txtNumDiaMie, esMismoDia(diasSemanaActual[3], diaSeleccionado))
        actualizarBotonDia(binding.btnDiaJue, binding.txtNomDiaJue, binding.txtNumDiaJue, esMismoDia(diasSemanaActual[4], diaSeleccionado))
        actualizarBotonDia(binding.btnDiaVie, binding.txtNomDiaVie, binding.txtNumDiaVie, esMismoDia(diasSemanaActual[5], diaSeleccionado))
        actualizarBotonDia(binding.btnDiaSab, binding.txtNomDiaSab, binding.txtNumDiaSab, esMismoDia(diasSemanaActual[6], diaSeleccionado))

        // Formatear texto de fecha: "Lun, 26 de octubre"
        val formato = SimpleDateFormat("EEE, d 'de' MMMM", Locale.forLanguageTag("es-CO"))
        val textoFecha = formato.format(diaSeleccionado.time).replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }

        binding.txtFechaSeleccionadaBanner.text = "Programar menú"
        binding.txtFechaResumenDia.text = textoFecha

        actualizarPlatosVisuales()
        actualizarResumen()
    }

    private fun actualizarBotonDia(
        container: LinearLayout,
        txtNombre: TextView,
        txtNumero: TextView,
        activo: Boolean
    ) {
        if (activo) {
            container.setBackgroundResource(R.drawable.bg_inicio_amarillo_suave)
            container.elevation = 2f * resources.displayMetrics.density
            txtNombre.setTextColor(Color.parseColor("#92400E"))
            txtNumero.setTextColor(Color.parseColor("#92400E"))
        } else {
            container.setBackgroundResource(R.drawable.bg_dia_semana_inactivo)
            container.elevation = 0f
            txtNombre.setTextColor(Color.parseColor("#64748B"))
            txtNumero.setTextColor(Color.parseColor("#1E293B"))
        }
    }

    private fun esMismoDia(c1: Calendar, c2: Calendar): Boolean {
        return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
                c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
    }

    // =========================================================
    // ACTUALIZACIÓN DE PLATOS DEL DÍA SELECCIONADO
    // =========================================================

    private fun actualizarTarjetaServicio(
        fechaClave: String,
        servicio: String,
        badge: TextView,
        img: android.widget.ImageView,
        txtNombre: TextView,
        lblComponente: TextView,
        txtComponente: TextView
    ) {
        val nombre = sessionManager.getPlatoDiaServicio(this, fechaClave, servicio)
        val estadoMenu = sessionManager.getEstadoMenuDiaServicio(this, fechaClave, servicio)
        val estaRechazado = estadoMenu.contains("rechaz", ignoreCase = true)

        if (!nombre.isNullOrBlank() && !estaRechazado) {
            val misDelServ = com.example.movilmanupuladora.utils.PreparacionSyncManager
                .obtenerMisAsignaciones(this)
                .filter { it.servicio.equals(servicio, ignoreCase = true) }
            val servFinalizado = misDelServ.isNotEmpty() && misDelServ.all {
                it.estado.contains("final", ignoreCase = true) ||
                    it.estado.contains("complet", ignoreCase = true)
            }
            badge.text = if (servFinalizado) "$servicio · Finalizado ✓" else servicio
            badge.setBackgroundResource(R.drawable.bg_chip_seleccionado)
            badge.setTextColor(Color.parseColor("#15803D"))
            img.visibility = View.VISIBLE
            val urlCache = sessionManager.getPlatoImagenUrlCache(this, nombre)
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                img,
                urlCache,
                obtenerImagenPlatoPorNombre(nombre)
            )
            txtNombre.text = nombre
            lblComponente.visibility = View.VISIBLE
            val compCatalog = MenuPaeCatalog.obtenerComponentesPorNombre(nombre).joinToString(", ")
            val compCache = sessionManager.getPlatoComponentesCache(this, nombre)
            txtComponente.text = compCache?.takeIf { it.isNotBlank() } ?: compCatalog
        } else if (!nombre.isNullOrBlank()) {
            badge.text = "Pendientes"
            badge.setBackgroundResource(R.drawable.bg_chip_pendiente)
            badge.setTextColor(Color.parseColor("#92400E"))
            img.visibility = View.GONE
            txtNombre.text = "Platos no aprobados"
            lblComponente.visibility = View.GONE
            txtComponente.text = "Los platos de esta semana aún no han sido aprobados por el supervisor"
        } else {
            badge.text = "Pendientes"
            badge.setBackgroundResource(R.drawable.bg_chip_pendiente)
            badge.setTextColor(Color.parseColor("#92400E"))
            img.visibility = View.GONE
            txtNombre.text = "Sin plato seleccionado"
            lblComponente.visibility = View.GONE
            txtComponente.text = "La manipuladora jefe aún no ha seleccionado el plato para esta jornada"
        }
    }

    private fun abrirBottomSheetMiPreparacion() {
        val misAsignaciones = com.example.movilmanupuladora.utils.PreparacionSyncManager.obtenerMisAsignaciones(this)
        if (misAsignaciones.isEmpty()) {
            android.widget.Toast.makeText(
                this,
                "Sin preparación",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }

        val miNombre = sessionManager.getUserName() ?: "Manipuladora"
        val miCorreo = sessionManager.getUserEmail() ?: ""
        val pendientes = misAsignaciones.filter {
            val estLocal = PreparacionEstadoManager.obtenerEstado(this, miNombre, it.componente, miCorreo)
            val finSync = it.estado.contains("final", ignoreCase = true) ||
                it.estado.contains("complet", ignoreCase = true)
            val finLocal = estLocal.contains("final", ignoreCase = true) ||
                estLocal.contains("complet", ignoreCase = true)
            !finSync && !finLocal
        }.sortedBy {
            when {
                it.servicio.contains("desayun", ignoreCase = true) -> 0
                it.servicio.contains("almuerz", ignoreCase = true) -> 1
                it.servicio.contains("meriend", ignoreCase = true) -> 2
                else -> 3
            }
        }

        if (pendientes.isEmpty()) {
            android.widget.Toast.makeText(
                this,
                "Ya finalizaste todos tus componentes asignados",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }

        val item = pendientes.first()
        val fechaClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(diaSeleccionado.time)
        MiPreparacionBottomSheetHelper.mostrar(
            activity = this,
            servicio = item.servicio,
            fechaClave = fechaClave,
            platoNombre = item.plato,
            componente = item.componente,
            yaFinalizado = false,
            onFinalizado = {
                actualizarPlatosVisuales()
                actualizarResumen()
            }
        )
    }

    private fun esDiaFinDeSemana(cal: Calendar): Boolean {
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        return dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
    }

    private fun obtenerUltimoDiaConPlatos(calReferencia: Calendar): Pair<String, String> {
        val fmtClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val probe = calReferencia.clone() as Calendar
        for (i in 1..7) {
            probe.add(Calendar.DAY_OF_MONTH, -1)
            val dow = probe.get(Calendar.DAY_OF_WEEK)
            if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) continue
            val clave = fmtClave.format(probe.time)
            val tienePlato = listOf("Desayuno", "Almuerzo", "Merienda").any { serv ->
                !sessionManager.getPlatoDiaServicio(this, clave, serv).isNullOrBlank()
            }
            if (tienePlato) {
                val nombreDia = when (dow) {
                    Calendar.MONDAY -> "Lunes"
                    Calendar.TUESDAY -> "Martes"
                    Calendar.WEDNESDAY -> "Miércoles"
                    Calendar.THURSDAY -> "Jueves"
                    Calendar.FRIDAY -> "Viernes"
                    else -> "Último día"
                }
                return Pair(clave, nombreDia)
            }
        }
        // Respaldo: viernes inmediato anterior
        val fallback = calReferencia.clone() as Calendar
        val dow = fallback.get(Calendar.DAY_OF_WEEK)
        if (dow == Calendar.SATURDAY) fallback.add(Calendar.DAY_OF_MONTH, -1)
        else if (dow == Calendar.SUNDAY) fallback.add(Calendar.DAY_OF_MONTH, -2)
        return Pair(fmtClave.format(fallback.time), "Viernes")
    }

    private fun aplicarEstiloFinDeSemana(esFinDeSemana: Boolean, etiquetaDia: String) {
        val tarjetas = listOf(binding.cardDesayuno, binding.cardAlmuerzo, binding.cardMerienda)
        val badges = listOf(binding.badgeEstadoDesayuno, binding.badgeEstadoAlmuerzo, binding.badgeEstadoMerienda)

        if (esFinDeSemana) {
            tarjetas.forEach {
                it.alpha = 0.6f
            }
            badges.forEach { badge ->
                badge.text = etiquetaDia
                badge.setTextColor(Color.parseColor("#64748B"))
            }
        } else {
            tarjetas.forEach {
                it.alpha = 1.0f
            }
        }
    }

    private fun actualizarPlatosVisuales() {
        val esFinDeSemana = esDiaFinDeSemana(diaSeleccionado)
        val (fechaClave, etiquetaUltimoDia) = if (esFinDeSemana) {
            obtenerUltimoDiaConPlatos(diaSeleccionado)
        } else {
            Pair(SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(diaSeleccionado.time), "")
        }

        actualizarTarjetaServicio(
            fechaClave, "Desayuno",
            binding.badgeEstadoDesayuno, binding.imgDesayuno,
            binding.txtNombreDesayuno, binding.lblComponenteDesayuno, binding.txtComponenteDesayuno
        )
        actualizarTarjetaServicio(
            fechaClave, "Almuerzo",
            binding.badgeEstadoAlmuerzo, binding.imgAlmuerzo,
            binding.txtNombreAlmuerzo, binding.lblComponenteAlmuerzo, binding.txtComponenteAlmuerzo
        )
        actualizarTarjetaServicio(
            fechaClave, "Merienda",
            binding.badgeEstadoMerienda, binding.imgMerienda,
            binding.txtNombreMerienda, binding.lblComponenteMerienda, binding.txtComponenteMerienda
        )

        val seccionesActivas = SedeContratoManager.obtenerSeccionesActivas(this)
        val serviciosEvaluar = if (seccionesActivas.isNotEmpty()) seccionesActivas else setOf("Desayuno", "Almuerzo", "Merienda")
        val hayAlgunMenuProgramado = serviciosEvaluar.any { serv ->
            val p = sessionManager.getPlatoDiaServicio(this, fechaClave, serv)
            val est = sessionManager.getEstadoMenuDiaServicio(this, fechaClave, serv)
            !p.isNullOrBlank() && !est.contains("rechaz", ignoreCase = true)
        }

        if (!hayAlgunMenuProgramado) {
            binding.scrollMenusAsignados.visibility = View.GONE
            binding.layoutSinMenuPaila.visibility = View.VISIBLE
        } else {
            binding.layoutSinMenuPaila.visibility = View.GONE
            binding.scrollMenusAsignados.visibility = View.VISIBLE
            acomodarTarjetasSegunSecciones(seccionesActivas)
            aplicarEstiloFinDeSemana(esFinDeSemana, etiquetaUltimoDia)
        }
    }

    /**
     * Acomoda visualmente las tarjetas de menús seleccionados según el contrato de la sede:
     * - Si la sede solo maneja 1 sección (ej: solo Desayuno), la tarjeta se centra como Hero Card destacada (260dp de ancho).
     * - Si maneja 2 secciones (ej: Desayuno y Almuerzo), ambas se disponen lado a lado centradas en pantalla (165dp c/u).
     * - Si maneja 3 secciones (Desayuno, Almuerzo y Merienda), se activan las 3 con el carrusel de desplazamiento horizontal.
     */
    private fun acomodarTarjetasSegunSecciones(seccionesActivas: Set<String>) {
        val density = resources.displayMetrics.density

        val tieneDesayuno = seccionesActivas.contains("Desayuno")
        val tieneAlmuerzo = seccionesActivas.contains("Almuerzo")
        val tieneMerienda = seccionesActivas.contains("Merienda")

        binding.cardDesayuno.visibility = if (tieneDesayuno) View.VISIBLE else View.GONE
        binding.cardAlmuerzo.visibility = if (tieneAlmuerzo) View.VISIBLE else View.GONE
        binding.cardMerienda.visibility = if (tieneMerienda) View.VISIBLE else View.GONE

        val visibles = listOf(
            Pair(binding.cardDesayuno, tieneDesayuno),
            Pair(binding.cardAlmuerzo, tieneAlmuerzo),
            Pair(binding.cardMerienda, tieneMerienda)
        ).filter { it.second }.map { it.first }

        val count = visibles.size

        when (count) {
            1 -> {
                // Solo 1 sección (ej: solo Desayuno) -> Centrada en la pantalla
                binding.layoutContenedorCardsComida.gravity = Gravity.CENTER
                binding.layoutContenedorCardsComida.setPadding((16 * density).toInt(), 0, (16 * density).toInt(), 0)

                val cardUnica = visibles.first()
                val params = cardUnica.layoutParams as ViewGroup.MarginLayoutParams
                params.width = (260 * density).toInt()
                params.setMargins(0, 0, 0, 0)
                cardUnica.layoutParams = params

                cardUnica.scaleX = 1.0f
                cardUnica.scaleY = 1.0f
                cardUnica.alpha = 1.0f
                cardUnica.elevation = 4f * density
            }
            2 -> {
                // 2 secciones (ej: Desayuno y Almuerzo) -> Ajustadas al ancho de pantalla sin recorte lateral
                val horizontalPad = (16 * density).toInt()
                val gap = (12 * density).toInt()
                val screenWidth = resources.displayMetrics.widthPixels
                val cardWidth = ((screenWidth - horizontalPad * 2 - gap) / 2)
                    .coerceAtMost((175 * density).toInt())

                binding.layoutContenedorCardsComida.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                binding.layoutContenedorCardsComida.setPadding(horizontalPad, 0, horizontalPad, 0)

                visibles.forEachIndexed { index, card ->
                    val params = card.layoutParams as ViewGroup.MarginLayoutParams
                    params.width = cardWidth
                    val marginEnd = if (index == 0) gap else 0
                    params.setMargins(0, 0, marginEnd, 0)
                    card.layoutParams = params

                    card.scaleX = 1.0f
                    card.scaleY = 1.0f
                    card.alpha = 1.0f
                    card.elevation = 3f * density
                }
                binding.scrollMenusAsignados.post {
                    binding.scrollMenusAsignados.scrollTo(0, 0)
                }
            }
            else -> {
                // 3 o más secciones -> Carrusel horizontal dinámico
                binding.layoutContenedorCardsComida.gravity = Gravity.CENTER_VERTICAL
                val relleno = (16 * density).toInt()
                binding.layoutContenedorCardsComida.setPadding(relleno, 0, relleno, 0)

                visibles.forEachIndexed { index, card ->
                    val params = card.layoutParams as ViewGroup.MarginLayoutParams
                    params.width = (180 * density).toInt()
                    val marginEnd = if (index < visibles.size - 1) (16 * density).toInt() else 0
                    params.setMargins(0, 0, marginEnd, 0)
                    card.layoutParams = params
                }
                actualizarEscalaCarrusel()
            }
        }
    }

    // =========================================================
    // EVENTOS Y ACCIONES
    // =========================================================

    private fun configurarEventos() {
        // Clic en los días de la semana (Dom - Sáb)
        binding.btnDiaDom.setOnClickListener { if (diasSemanaActual.isNotEmpty()) seleccionarDia(diasSemanaActual[0]) }
        binding.btnDiaLun.setOnClickListener { if (diasSemanaActual.size > 1) seleccionarDia(diasSemanaActual[1]) }
        binding.btnDiaMar.setOnClickListener { if (diasSemanaActual.size > 2) seleccionarDia(diasSemanaActual[2]) }
        binding.btnDiaMie.setOnClickListener { if (diasSemanaActual.size > 3) seleccionarDia(diasSemanaActual[3]) }
        binding.btnDiaJue.setOnClickListener { if (diasSemanaActual.size > 4) seleccionarDia(diasSemanaActual[4]) }
        binding.btnDiaVie.setOnClickListener { if (diasSemanaActual.size > 5) seleccionarDia(diasSemanaActual[5]) }
        binding.btnDiaSab.setOnClickListener { if (diasSemanaActual.size > 6) seleccionarDia(diasSemanaActual[6]) }

        // Clic en "Historial ->" -> Abre MenuDelDiaMesActivity (pantalla de Historial mensual)
        binding.btnHistorialMenus.setOnClickListener {
            val intent = Intent(this, MenuDelDiaMesActivity::class.java).apply {
                putExtra("fecha_milisegundos", diaSeleccionado.timeInMillis)
            }
            startActivity(intent)
        }

        // Clic en "Mi preparación" -> Abre BottomSheet con el componente pendiente asignado a la usuaria
        binding.bannerMiPreparacion.setOnClickListener {
            abrirBottomSheetMiPreparacion()
        }

        // Clic en "Programar menú" -> Abre PlanificacionSemanalJefaActivity en la semana actual sin animación
        binding.bannerCalendarioMes.setOnClickListener {
            val intent = Intent(this, PlanificacionSemanalJefaActivity::class.java).apply {
                putExtra("semana_offset", 0)
            }
            startActivity(intent)
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }

        // Clic en "Registra la asistencia" -> Abre AsistenciaJefaActivity
        binding.bannerRegistraAsistencia.setOnClickListener {
            val intent = Intent(this, AsistenciaJefaActivity::class.java)
            startActivity(intent)
        }

        // "Resumen del día" es solo informativo (sin navegación al tocar)

        // Clic en tarjetas de comida -> Abre AsignarComponentesActivity para el servicio correspondiente
        binding.cardDesayuno.setOnClickListener {
            val fechaClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(diaSeleccionado.time)
            val intent = Intent(this, AsignarComponentesActivity::class.java).apply {
                putExtra("fecha_seleccionada", fechaClave)
                putExtra("servicio", "Desayuno")
            }
            startActivity(intent)
        }

        binding.cardAlmuerzo.setOnClickListener {
            val fechaClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(diaSeleccionado.time)
            val intent = Intent(this, AsignarComponentesActivity::class.java).apply {
                putExtra("fecha_seleccionada", fechaClave)
                putExtra("servicio", "Almuerzo")
            }
            startActivity(intent)
        }

        binding.cardMerienda.setOnClickListener {
            val fechaClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(diaSeleccionado.time)
            val intent = Intent(this, AsignarComponentesActivity::class.java).apply {
                putExtra("fecha_seleccionada", fechaClave)
                putExtra("servicio", "Merienda")
            }
            startActivity(intent)
        }

        // Efecto carrusel: la tarjeta activa se ve más grande de forma suave y continua
        binding.scrollMenusAsignados.setOnScrollChangeListener { _, _, _, _, _ ->
            actualizarEscalaCarrusel()
            scrollCheckRunnable?.let { binding.scrollMenusAsignados.removeCallbacks(it) }
            scrollCheckRunnable = Runnable { ajustarTarjetaAlCentro() }
            binding.scrollMenusAsignados.postDelayed(scrollCheckRunnable, 140)
        }

        // Estado inicial: Desayuno seleccionado al inicio
        binding.scrollMenusAsignados.post {
            prepararCarrusel()
            binding.scrollMenusAsignados.post { centrarTarjeta(0, suave = false) }
        }
    }

    private var servicioComidaSeleccionado = 0
    private var scrollCheckRunnable: Runnable? = null

    private val tarjetasComida: List<View>
        get() = listOf(binding.cardDesayuno, binding.cardAlmuerzo, binding.cardMerienda)

    /** Relleno lateral moderado (16dp) para que las tarjetas no queden pegadas pero sin dejar espacio vacío excesivo */
    private fun prepararCarrusel() {
        val density = resources.displayMetrics.density
        val relleno = (16 * density).toInt()
        binding.layoutContenedorCardsComida.setPadding(relleno, 0, relleno, 0)
        tarjetasComida.forEach {
            it.pivotX = it.width / 2f
            it.pivotY = it.height / 2f
        }
    }

    /** Escala cada tarjeta de forma continua según el desplazamiento en el scroll */
    private fun actualizarEscalaCarrusel() {
        val scroll = binding.scrollMenusAsignados
        val contenedor = binding.layoutContenedorCardsComida
        val density = resources.displayMetrics.density

        val esFinDeSemana = esDiaFinDeSemana(diaSeleccionado)
        val visibles = tarjetasComida.filter { it.visibility == View.VISIBLE }
        if (visibles.size <= 2) {
            visibles.forEach { card ->
                card.scaleX = 1f
                card.scaleY = 1f
                card.alpha = if (esFinDeSemana) 0.6f else 1f
                card.elevation = 3f * density
            }
            return
        }

        val maxScroll = (contenedor.width - scroll.width).coerceAtLeast(1)
        val progreso = (scroll.scrollX.toFloat() / maxScroll).coerceIn(0f, 1f)
        val idxFloat = progreso * 2f // 0 = Desayuno, 1 = Almuerzo, 2 = Merienda

        tarjetasComida.forEachIndexed { i, card ->
            if (card.visibility != View.VISIBLE) return@forEachIndexed
            val dist = kotlin.math.abs(i - idxFloat)
            val cercania = (1f - dist).coerceIn(0f, 1f)

            val escala = 0.88f + 0.12f * cercania
            card.pivotX = card.width / 2f
            card.pivotY = card.height / 2f
            card.scaleX = escala
            card.scaleY = escala
            val alphaBase = 0.78f + 0.22f * cercania
            card.alpha = if (esFinDeSemana) alphaBase * 0.6f else alphaBase
            card.elevation = (1f + 5f * cercania) * density
        }

        servicioComidaSeleccionado = kotlin.math.round(idxFloat).toInt().coerceIn(0, 2)
    }

    /** Al soltar el dedo, acomoda suavemente la tarjeta más cercana en su posición natural */
    private fun ajustarTarjetaAlCentro() {
        val visibles = tarjetasComida.filter { it.visibility == View.VISIBLE }
        if (visibles.size <= 2) return

        val scroll = binding.scrollMenusAsignados
        val contenedor = binding.layoutContenedorCardsComida
        val maxScroll = (contenedor.width - scroll.width).coerceAtLeast(1)
        val destinoX = (servicioComidaSeleccionado * maxScroll / 2.0).toInt()
        if (kotlin.math.abs(destinoX - scroll.scrollX) > 4) {
            scroll.smoothScrollTo(destinoX, 0)
        }
    }

    private fun centrarTarjeta(index: Int, suave: Boolean = true) {
        val scroll = binding.scrollMenusAsignados
        val contenedor = binding.layoutContenedorCardsComida
        val visibles = tarjetasComida.filter { it.visibility == View.VISIBLE }
        if (visibles.size <= 2) {
            actualizarEscalaCarrusel()
            return
        }
        scroll.post {
            val maxScroll = (contenedor.width - scroll.width).coerceAtLeast(1)
            val destinoX = (index * maxScroll / 2.0).toInt()
            if (suave) scroll.smoothScrollTo(destinoX, 0) else scroll.scrollTo(destinoX, 0)
            servicioComidaSeleccionado = index
            actualizarEscalaCarrusel()
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun aplicarEfectoSeleccionComida(index: Int, animar: Boolean = true, scroll: Boolean = true) {
        centrarTarjeta(index, suave = animar)
    }

    private fun configurarHeaderJefa() {
        val nombreUser = sessionManager.getUserName() ?: "Jefa de Cocina"
        binding.txtSaludoJefa.text = "Hola, $nombreUser"
        val sedeNombre = sessionManager.getUbicacionCompleta()
        binding.txtInstitucionHeaderJefa.text = sedeNombre

        val iniciales = nombreUser.split(" ")
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifEmpty { "JF" }
        binding.txtInicialesJefa.text = iniciales

        binding.btnPerfilHeader.setOnClickListener {
            val intent = Intent(this, PerfilJefaActivity::class.java)
            startActivity(intent)
        }

        binding.btnNotificacionesJefa.setOnClickListener {
            val intent = Intent(this, HistorialNotificacionesJefaActivity::class.java)
            startActivity(intent)
        }
    }

    private var asistenciasBackend: List<com.example.movilmanupuladora.data.model.AsistenciaDiaria> = emptyList()
    private var asistenciaBackendCargada = false

    private fun actualizarResumen() {
        val fechaSel = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(diaSeleccionado.time)
        val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val dow = diaSeleccionado.get(Calendar.DAY_OF_WEEK)
        val esFinDeSemana = dow == Calendar.SATURDAY || dow == Calendar.SUNDAY

        var primariaDia = 0
        var secundariaDia = 0

        var mananaDia = 0
        var tardeDia = 0

        if (!esFinDeSemana) {
            val mananaLocal = AsistenciaManager.obtenerPrimariaFechaJornada(this, fechaSel, "MANANA") +
                AsistenciaManager.obtenerSecundariaFechaJornada(this, fechaSel, "MANANA")
            val tardeLocal = AsistenciaManager.obtenerPrimariaFechaJornada(this, fechaSel, "TARDE") +
                AsistenciaManager.obtenerSecundariaFechaJornada(this, fechaSel, "TARDE")

            val userIdActual = sessionManager.getUserId()
            val regsFecha = asistenciasBackend.filter {
                it.fecha.trim().startsWith(fechaSel) &&
                    (userIdActual > 0 && (it.idUsuarioManipuladora ?: it.usuarioManipuladora) == userIdActual)
            }
            if (regsFecha.isNotEmpty()) {
                val porGrado = regsFecha
                    .groupBy { it.obtenerIdGradoReal() }
                    .mapValues { (_, items) -> items.maxByOrNull { it.obtenerIdReal() ?: 0 }!! }
                val totalBackend = porGrado.values.sumOf { it.ninosPresentes }
                if ((mananaLocal + tardeLocal) == totalBackend && (mananaLocal > 0 || tardeLocal > 0)) {
                    mananaDia = mananaLocal
                    tardeDia = tardeLocal
                } else {
                    mananaDia = totalBackend
                    tardeDia = 0
                }
            } else if (asistenciaBackendCargada) {
                mananaDia = 0
                tardeDia = 0
            } else {
                mananaDia = mananaLocal
                tardeDia = tardeLocal
                if (mananaDia == 0 && tardeDia == 0 && fechaSel == fechaHoy && AsistenciaManager.esAsistenciaDeHoy(this)) {
                    mananaDia = AsistenciaManager.obtenerManana(this)
                    tardeDia = AsistenciaManager.obtenerTarde(this)
                }
            }
        }

        val totalAsistenciaDia = mananaDia + tardeDia
        val cuposTotales = SedeContratoManager.obtenerCuposSede(this)

        binding.txtRacionesTotales.text = mananaDia.toString()
        binding.txtMenusActivos.text = tardeDia.toString()
        binding.txtCantManipuladoras.text = cuposTotales.toString()

        if (cuposTotales > 0 && totalAsistenciaDia > cuposTotales) {
            binding.txtAlertaExcesoCupos.visibility = View.VISIBLE
            binding.txtAlertaExcesoCupos.text = "⚠️ Excede el total de cupos ($totalAsistenciaDia / $cuposTotales)"
            binding.txtCantManipuladoras.setTextColor(Color.parseColor("#DC2626"))
        } else {
            binding.txtAlertaExcesoCupos.visibility = View.GONE
            binding.txtCantManipuladoras.setTextColor(Color.parseColor("#1E293B"))
        }
        actualizarBadgeNotificaciones()
    }

    private fun actualizarBadgeNotificaciones() {
        try {
            val conteo = NotificacionesJefaManager.obtenerCantidadNoLeidas(this)
            if (conteo > 0) {
                binding.badgeNotificacionesJefa.visibility = View.VISIBLE
                binding.badgeNotificacionesJefa.bringToFront()
                binding.badgeNotificacionesJefa.text = if (conteo > 99) "99+" else conteo.toString()
            } else {
                binding.badgeNotificacionesJefa.visibility = View.GONE
            }
        } catch (_: Exception) {
            try {
                binding.badgeNotificacionesJefa.visibility = View.GONE
            } catch (_: Exception) { }
        }
    }

    private fun cargarAsistenciaDelBackend() {
        lifecycleScope.launch {
            try {
                sessionManager.fetchAuthToken()
                val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

                // Consultar asistencia diaria del backend en paralelo (sin bloquearse detrás de Turnos)
                val asistenciasRes = RetrofitClient.apiService.obtenerAsistenciaDiaria()
                if (asistenciasRes.isSuccessful && asistenciasRes.body() != null) {
                    val userIdActual = sessionManager.getUserId()
                    val lista = asistenciasRes.body()!!.filter {
                        userIdActual > 0 && (it.idUsuarioManipuladora ?: it.usuarioManipuladora) == userIdActual
                    }
                    asistenciasBackend = lista
                    asistenciaBackendCargada = true
                    val asistenciasHoy = lista.filter { it.fecha.trim().startsWith(fechaHoy) }

                    if (asistenciasHoy.isNotEmpty()) {
                        val porGrado = asistenciasHoy
                            .groupBy { it.obtenerIdGradoReal() }
                            .mapValues { (_, items) -> items.maxByOrNull { it.obtenerIdReal() ?: 0 }!!.ninosPresentes }
                        AsistenciaManager.sincronizarFechaDesdeBackend(
                            this@InicioJefaActivity,
                            fechaHoy,
                            porGrado
                        )
                    } else {
                        AsistenciaManager.limpiarFecha(this@InicioJefaActivity, fechaHoy)
                    }

                    actualizarResumen()
                }
            } catch (_: Exception) { }
        }
    }

    private fun configurarNavegacionInferior() {
        NavigationHelperJefa.setupBarraNavegacionJefa(
            this,
            binding.barraNavegacionJefa,
            NavigationHelperJefa.TabJefa.INICIO
        )
    }
}

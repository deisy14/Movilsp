package com.example.movilmanupuladora.ui.manipuladora_Jefe

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.MenuPaeCatalog
import com.example.movilmanupuladora.data.model.PlatoResponse
import com.example.movilmanupuladora.data.repository.MenuRepository
import com.example.movilmanupuladora.databinding.ActivityMenuDelDiaMesBinding
import com.example.movilmanupuladora.databinding.DialogDetallePlatoBinding
import com.example.movilmanupuladora.databinding.ItemPlatoCatalogoBinding
import com.example.movilmanupuladora.utils.PreparacionSyncManager
import com.example.movilmanupuladora.utils.SedeContratoManager
import com.example.movilmanupuladora.utils.SessionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class MenuDelDiaMesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMenuDelDiaMesBinding

    private var mesActual: Calendar = Calendar.getInstance()
    private var diaSeleccionado: Calendar = Calendar.getInstance()

    data class DetallePlatoDia(
        val nombre: String,
        val seccion: String,
        val componente: String,
        val porciones: String,
        val imagen: Int
    )

    data class PlatoOpcion(
        val id: Int,
        val nombre: String,
        val componente: String,
        val imagenRes: Int,
        val imagenUrl: String? = null
    )

    private var platoActualDesayuno: DetallePlatoDia? = null
    private var platoActualAlmuerzo: DetallePlatoDia? = null
    private var platoActualMerienda: DetallePlatoDia? = null
    private val sessionManager by lazy { SessionManager(this) }
    private val menuRepository = MenuRepository(RetrofitClient.apiService)
    private val platosCatalogoPae = mutableListOf<PlatoResponse>()
    private var primeraCargaEnCurso = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMenuDelDiaMesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        // Obtener fecha inicial pasada por Intent si existe
        val milis = intent.getLongExtra("fecha_milisegundos", System.currentTimeMillis())
        diaSeleccionado.timeInMillis = milis
        mesActual.timeInMillis = milis

        configurarEventos()
        generarGridMes()
        actualizarDetallePlatos()
        primeraCargaEnCurso = true
        sincronizarDatosHistorial(forzarMenus = false)
    }

    override fun onResume() {
        super.onResume()
        if (primeraCargaEnCurso) {
            primeraCargaEnCurso = false
            return
        }
        actualizarDetallePlatos()
        generarGridMes()
        sincronizarDatosHistorial(forzarMenus = false)
    }

    private fun sincronizarDatosHistorial(forzarMenus: Boolean) {
        cargarPlatosBackend()
        cargarAsistenciasDelBackend()
        val idSedeSincronizar = SedeContratoManager.resolverIdSedeEfectivo(sessionManager)
        lifecycleScope.launch {
            try {
                kotlinx.coroutines.coroutineScope {
                    launch {
                        runCatching {
                            SedeContratoManager.sincronizarSeccionesContrato(
                                this@MenuDelDiaMesActivity,
                                idSedeSincronizar
                            )
                        }
                    }
                    launch {
                        runCatching {
                            PreparacionSyncManager.sincronizarMenusPorFechaDesdeBackend(
                                this@MenuDelDiaMesActivity,
                                forzar = forzarMenus
                            )
                        }
                    }
                }
                generarGridMes()
                actualizarDetallePlatos()
            } catch (_: Exception) { }
        }
    }

    private var asistenciasBackend: List<com.example.movilmanupuladora.data.model.AsistenciaDiaria> = emptyList()

    private fun cargarAsistenciasDelBackend() {
        lifecycleScope.launch {
            try {
                val res = RetrofitClient.apiService.obtenerAsistenciaDiaria()
                if (res.isSuccessful && res.body() != null) {
                    asistenciasBackend = res.body()!!
                    actualizarDetallePlatos()
                }
            } catch (_: Exception) { }
        }
    }

    private fun cargarPlatosBackend() {
        lifecycleScope.launch {
            try {
                val platos = PreparacionSyncManager.obtenerPlatosConCache(this@MenuDelDiaMesActivity)
                if (platos.isNotEmpty()) {
                    platosCatalogoPae.clear()
                    platosCatalogoPae.addAll(platos)
                }
            } catch (_: Exception) { }
        }
    }

    private fun obtenerPlatosPaeDisponibles(): List<PlatoOpcion> {
        val lista = mutableListOf<PlatoOpcion>()
        val mapa = mutableSetOf<String>()

        // 1. Platos oficiales registrados y supervisados en el backend PAE
        for (p in platosCatalogoPae) {
            val nom = p.nombrePlato?.trim()
            if (!nom.isNullOrBlank() && mapa.add(nom.lowercase())) {
                val img = if (p.idPlato in 1..20) {
                    MenuPaeCatalog.obtenerMenuPorId(p.idPlato).imagenRes
                } else {
                    MenuPaeCatalog.obtenerImagenPorNombre(nom)
                }
                lista.add(
                    PlatoOpcion(
                        id = p.idPlato,
                        nombre = nom,
                        componente = p.componente ?: "Sopas, Sazón y Proteína estipulada PAE",
                        imagenRes = img,
                        imagenUrl = p.imagenUrl
                    )
                )
            }
        }

        // 2. Platos oficiales de los 20 menús del ciclo PAE
        for (m in MenuPaeCatalog.menus) {
            if (mapa.add(m.nombre.lowercase())) {
                lista.add(
                    PlatoOpcion(
                        id = m.id,
                        nombre = m.nombre,
                        componente = m.componente,
                        imagenRes = m.imagenRes
                    )
                )
            }
        }

        return lista
    }

    private fun configurarEventos() {
        binding.btnVolver.setOnClickListener {
            finish()
        }

        binding.btnMesAnterior.setOnClickListener {
            mesActual.add(Calendar.MONTH, -1)
            generarGridMes()
        }

        binding.btnMesSiguiente.setOnClickListener {
            mesActual.add(Calendar.MONTH, 1)
            generarGridMes()
        }

        // Clic en Desayuno/Almuerzo/Merienda abre la información del menú (Imagen 1)
        binding.cardDetalleDesayuno.setOnClickListener {
            platoActualDesayuno?.let { mostrarModalMenuHistorial(it) }
                ?: Toast.makeText(this, "No hay menú registrado para Desayuno en esta fecha", Toast.LENGTH_SHORT).show()
        }
        binding.cardDetalleAlmuerzo.setOnClickListener {
            platoActualAlmuerzo?.let { mostrarModalMenuHistorial(it) }
                ?: Toast.makeText(this, "No hay menú registrado para Almuerzo en esta fecha", Toast.LENGTH_SHORT).show()
        }
        binding.cardDetalleMerienda.setOnClickListener {
            platoActualMerienda?.let { mostrarModalMenuHistorial(it) }
                ?: Toast.makeText(this, "No hay menú registrado para Merienda en esta fecha", Toast.LENGTH_SHORT).show()
        }

        // Clic en la asistencia del día abre el desglose por grados (Imagen 2)
        binding.cardAsistenciaDia.setOnClickListener {
            val fechaClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(diaSeleccionado.time)
            mostrarModalAsistenciaPorGrados(fechaClave)
        }
    }

    // =========================================================
    // GENERAR CUADRÍCULA DE DÍAS DEL MES (7 COLUMNAS)
    // =========================================================

    private fun generarGridMes() {
        binding.contenedorGridCalendario.removeAllViews()

        // Actualizar título del mes (ej. "Octubre 2026")
        val formatoMes = SimpleDateFormat("MMMM yyyy", Locale.forLanguageTag("es-CO"))
        val mesAnioTexto = formatoMes.format(mesActual.time).replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
        binding.txtMesAnio.text = mesAnioTexto

        val calGrid = mesActual.clone() as Calendar
        calGrid.set(Calendar.DAY_OF_MONTH, 1)

        // Encontrar el día de inicio respecto al Domingo (0 = Dom, 1 = Lun, ..., 6 = Sáb)
        val primerDiaSemana = calGrid.get(Calendar.DAY_OF_WEEK)
        val offsetDomingo = when (primerDiaSemana) {
            Calendar.SUNDAY -> 0
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            else -> 0
        }

        val diasEnMes = calGrid.getActualMaximum(Calendar.DAY_OF_MONTH)

        // Días del mes anterior para rellenar
        val calMesAnterior = calGrid.clone() as Calendar
        calMesAnterior.add(Calendar.MONTH, -1)
        val maxDiasMesAnterior = calMesAnterior.getActualMaximum(Calendar.DAY_OF_MONTH)

        var diaMesActual = 1
        var diaMesSiguiente = 1
        val totalSemanas = if (offsetDomingo + diasEnMes > 35) 6 else 5

        for (semana in 0 until totalSemanas) {
            val fila = LinearLayout(this).apply {
                layoutWidth(LinearLayout.LayoutParams.MATCH_PARENT)
                layoutHeight(LinearLayout.LayoutParams.WRAP_CONTENT)
                orientation = LinearLayout.HORIZONTAL
                weightSum = 7f
                setPadding(0, 4, 0, 4)
            }

            for (columna in 0 until 7) {
                val indiceTotal = semana * 7 + columna

                val cellContainer = FrameLayout(this).apply {
                    val p = LinearLayout.LayoutParams(0, (40 * resources.displayMetrics.density).toInt(), 1f)
                    layoutParams = p
                }

                val txtDia = TextView(this).apply {
                    val p = FrameLayout.LayoutParams(
                        (34 * resources.displayMetrics.density).toInt(),
                        (34 * resources.displayMetrics.density).toInt()
                    ).apply { gravity = Gravity.CENTER }
                    layoutParams = p
                    gravity = Gravity.CENTER
                    textSize = 13f
                }

                when {
                    indiceTotal < offsetDomingo -> {
                        // Días del mes anterior
                        val numDia = maxDiasMesAnterior - offsetDomingo + indiceTotal + 1
                        txtDia.text = numDia.toString()
                        txtDia.setTextColor(Color.parseColor("#CBD5E1"))
                    }
                    diaMesActual <= diasEnMes -> {
                        // Días del mes actual
                        val diaLoop = diaMesActual
                        txtDia.text = diaLoop.toString()

                        val calDiaActual = mesActual.clone() as Calendar
                        calDiaActual.set(Calendar.DAY_OF_MONTH, diaLoop)
                        calDiaActual.set(Calendar.HOUR_OF_DAY, 0)
                        calDiaActual.set(Calendar.MINUTE, 0)
                        calDiaActual.set(Calendar.SECOND, 0)
                        calDiaActual.set(Calendar.MILLISECOND, 0)

                        val hoyCero = Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }

                        val isToday = esMismoDia(calDiaActual, Calendar.getInstance())
                        val isPast = calDiaActual.before(hoyCero)
                        val isSelected = esMismoDia(calDiaActual, diaSeleccionado)
                        val dayOfWeek = calDiaActual.get(Calendar.DAY_OF_WEEK)
                        val esFinDeSemana = dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY

                        val fStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(calDiaActual.time)
                        val tieneMenu = !sessionManager.getPlatoDiaServicio(this, fStr, "Desayuno").isNullOrBlank() ||
                                        !sessionManager.getPlatoDiaServicio(this, fStr, "Almuerzo").isNullOrBlank() ||
                                        !sessionManager.getPlatoDiaServicio(this, fStr, "Merienda").isNullOrBlank()

                        when {
                            esFinDeSemana -> {
                                // Sábados y domingos no son días escolares PAE: sin bolita y no programables
                                txtDia.background = null
                                txtDia.setTextColor(Color.parseColor("#CBD5E1"))
                                txtDia.typeface = android.graphics.Typeface.DEFAULT
                            }
                            isSelected -> {
                                txtDia.setBackgroundResource(R.drawable.circulo_amarillo_badge)
                                txtDia.setTextColor(Color.parseColor("#1E293B"))
                                txtDia.typeface = android.graphics.Typeface.DEFAULT_BOLD
                            }
                            tieneMenu -> {
                                // Días que ya tienen menú seleccionado: bolita amarillo clarito
                                txtDia.setBackgroundResource(R.drawable.bg_dia_con_menu)
                                txtDia.setTextColor(Color.parseColor("#92400E"))
                                txtDia.typeface = android.graphics.Typeface.DEFAULT_BOLD
                            }
                            else -> {
                                // Días escolares sin menú seleccionado: circulitos grises
                                txtDia.setBackgroundResource(R.drawable.bg_pill_gray)
                                txtDia.setTextColor(Color.parseColor("#64748B"))
                                txtDia.typeface = android.graphics.Typeface.DEFAULT_BOLD
                            }
                        }

                        if (!esFinDeSemana) {
                            cellContainer.isClickable = true
                            cellContainer.isFocusable = true
                            cellContainer.setOnClickListener {
                                diaSeleccionado = calDiaActual
                                generarGridMes()
                                actualizarDetallePlatos()
                            }
                        } else {
                            cellContainer.isClickable = false
                            cellContainer.isFocusable = false
                        }

                        diaMesActual++
                    }
                    else -> {
                        // Días del mes siguiente
                        txtDia.text = diaMesSiguiente.toString()
                        txtDia.setTextColor(Color.parseColor("#CBD5E1"))
                        diaMesSiguiente++
                    }
                }

                cellContainer.addView(txtDia)
                val esDiaDelMesActual = indiceTotal >= offsetDomingo && (indiceTotal - offsetDomingo) < diasEnMes
                if (esDiaDelMesActual) {
                    val calDiaCheck = (mesActual.clone() as Calendar).apply {
                        set(Calendar.DAY_OF_MONTH, indiceTotal - offsetDomingo + 1)
                    }
                    val dow = calDiaCheck.get(Calendar.DAY_OF_WEEK)
                    val esFinSem = dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
                    val fCheck = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(calDiaCheck.time)
                    if (!esFinSem && sessionManager.estaDiaPendienteAprobacion(this, fCheck)) {
                        val colorDot = if (esMismoDia(calDiaCheck, diaSeleccionado)) {
                            Color.parseColor("#1E293B")
                        } else {
                            Color.parseColor("#92400E")
                        }
                        com.example.movilmanupuladora.utils.CalendarDotHelper.aplicarPuntitoPendiente(cellContainer, txtDia, colorDot)
                    }
                }
                fila.addView(cellContainer)
            }

            binding.contenedorGridCalendario.addView(fila)
        }
    }

    private fun actualizarAsistenciaDiaUI(fechaClave: String) {
        binding.cardAsistenciaDia.visibility = View.VISIBLE
        val userIdActual = sessionManager.getUserId()
        val registrosFechaTodos = asistenciasBackend.filter { it.fecha.trim().startsWith(fechaClave) }
        val registrosFecha = if (userIdActual > 0) {
            registrosFechaTodos.filter { (it.idUsuarioManipuladora ?: it.usuarioManipuladora) == userIdActual }
        } else {
            registrosFechaTodos
        }

        if (registrosFecha.isNotEmpty()) {
            val porGrado = registrosFecha
                .groupBy { it.obtenerIdGradoReal() }
                .mapValues { (_, items) -> items.maxByOrNull { it.obtenerIdReal() ?: 0 }!! }
            val idsPrimaria = setOf(20, 15, 9, 19, 16, 13)
            val idsSecundaria = setOf(11, 21, 22, 23, 24, 25)
            var prim = 0
            var sec = 0
            for ((gid, reg) in porGrado) {
                if (gid in idsSecundaria) sec += reg.ninosPresentes
                else if (gid in idsPrimaria) prim += reg.ninosPresentes
                else prim += reg.ninosPresentes
            }
            val total = prim + sec
            if (total > 0) {
                binding.txtDetalleGradosAsistenciaDia.text = "Total: $total niños"
            } else {
                binding.txtDetalleGradosAsistenciaDia.text = "Sin registro de asistencia"
            }
        } else {
            val pFecha = AsistenciaManager.obtenerPrimariaFecha(this, fechaClave)
            val sFecha = AsistenciaManager.obtenerSecundariaFecha(this, fechaClave)
            val totFecha = AsistenciaManager.obtenerTotalFecha(this, fechaClave)
            val p = if (totFecha > 0) pFecha else 0
            val s = if (totFecha > 0) sFecha else 0
            val tot = p + s
            if (tot > 0) {
                binding.txtDetalleGradosAsistenciaDia.text = "Total: $tot niños"
            } else {
                val fechaHoy = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(java.util.Date())
                val ninosMenu = if (fechaClave < fechaHoy) {
                    sessionManager.getNinosPresentesMenuDia(this, fechaClave)
                } else 0
                if (ninosMenu > 0) {
                    binding.txtDetalleGradosAsistenciaDia.text = "Total: $ninosMenu niños"
                } else {
                    binding.txtDetalleGradosAsistenciaDia.text = "Sin registro de asistencia"
                }
            }
        }
    }

    private fun esMismoDia(c1: Calendar, c2: Calendar): Boolean {
        return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
                c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
    }

    private fun esDiaCompletoProgramado(cal: Calendar): Boolean {
        val fStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(cal.time)
        val secciones = SedeContratoManager.obtenerSeccionesActivas(this)
        if (secciones.isEmpty()) {
            val des = sessionManager.getPlatoDiaServicio(this, fStr, "Desayuno")
            return !des.isNullOrBlank()
        }
        return secciones.all { serv ->
            !sessionManager.getPlatoDiaServicio(this, fStr, serv).isNullOrBlank()
        }
    }

    // =========================================================
    // ACTUALIZAR DETALLE DE PLATOS (DESAYUNO, ALMUERZO, MERIENDA)
    // =========================================================

    private fun actualizarDetallePlatos() {
        val fechaClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(diaSeleccionado.time)
        val customDes = sessionManager.getPlatoDiaServicio(this, fechaClave, "Desayuno")
        val customAlm = sessionManager.getPlatoDiaServicio(this, fechaClave, "Almuerzo")
        val customMer = sessionManager.getPlatoDiaServicio(this, fechaClave, "Merienda")

        val hoyCero = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val calDiaSelCero = (diaSeleccionado.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val esPasado = calDiaSelCero.before(hoyCero)
        val menuDia = MenuPaeCatalog.obtenerMenuDiaCompleto(diaSeleccionado)

        // 0. ASISTENCIA DEL DÍA (botón amarillo interactivo para ver o editar asistencia de esa fecha)
        actualizarAsistenciaDiaUI(fechaClave)

        // 1. DESAYUNO
        if (!customDes.isNullOrBlank()) {
            val imgDes = MenuPaeCatalog.obtenerImagenPorNombre(customDes)
            platoActualDesayuno = DetallePlatoDia(
                nombre = customDes,
                seccion = "Desayuno",
                componente = menuDia.desayuno.componente,
                porciones = "42",
                imagen = imgDes
            )
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgDetalleDesayuno,
                sessionManager.getPlatoImagenUrlCache(this, customDes),
                imgDes
            )
            binding.txtDetalleNombreDesayuno.text = customDes
            binding.txtDetalleNombreDesayuno.setTextColor(Color.parseColor("#1E293B"))
            binding.badgeEstadoDesayuno.text = "✓ Programado"
            binding.badgeEstadoDesayuno.setBackgroundResource(R.drawable.bg_chip_pendiente)
            binding.badgeEstadoDesayuno.setTextColor(Color.parseColor("#92400E"))
        } else if (esPasado) {
            val nomDes = menuDia.desayuno.nombre
            val imgDes = MenuPaeCatalog.obtenerImagenPorNombre(nomDes)
            platoActualDesayuno = DetallePlatoDia(
                nombre = nomDes,
                seccion = "Desayuno",
                componente = menuDia.desayuno.componente,
                porciones = "42",
                imagen = imgDes
            )
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgDetalleDesayuno,
                sessionManager.getPlatoImagenUrlCache(this, nomDes),
                imgDes
            )
            binding.txtDetalleNombreDesayuno.text = nomDes
            binding.txtDetalleNombreDesayuno.setTextColor(Color.parseColor("#1E293B"))
            binding.badgeEstadoDesayuno.text = "Sugerido PAE"
            binding.badgeEstadoDesayuno.setBackgroundResource(R.drawable.bg_date_selected)
            binding.badgeEstadoDesayuno.setTextColor(Color.parseColor("#854D0E"))
        } else {
            platoActualDesayuno = null
            binding.imgDetalleDesayuno.setImageResource(R.drawable.plato1)
            binding.txtDetalleNombreDesayuno.text = "⚠️ Pendiente por programar"
            binding.txtDetalleNombreDesayuno.setTextColor(Color.parseColor("#64748B"))
            binding.badgeEstadoDesayuno.text = "Por programar"
            binding.badgeEstadoDesayuno.setBackgroundResource(R.drawable.bg_date_selected)
            binding.badgeEstadoDesayuno.setTextColor(Color.parseColor("#64748B"))
        }

        // 2. ALMUERZO
        if (!customAlm.isNullOrBlank()) {
            val imgAlm = MenuPaeCatalog.obtenerImagenPorNombre(customAlm)
            platoActualAlmuerzo = DetallePlatoDia(
                nombre = customAlm,
                seccion = "Almuerzo",
                componente = menuDia.almuerzo.componente,
                porciones = "60",
                imagen = imgAlm
            )
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgDetalleAlmuerzo,
                sessionManager.getPlatoImagenUrlCache(this, customAlm),
                imgAlm
            )
            binding.txtDetalleNombreAlmuerzo.text = customAlm
            binding.txtDetalleNombreAlmuerzo.setTextColor(Color.parseColor("#1E293B"))
            binding.badgeEstadoAlmuerzo.text = "✓ Programado"
            binding.badgeEstadoAlmuerzo.setBackgroundResource(R.drawable.bg_chip_pendiente)
            binding.badgeEstadoAlmuerzo.setTextColor(Color.parseColor("#92400E"))
        } else if (esPasado) {
            val nomAlm = menuDia.almuerzo.nombre
            val imgAlm = MenuPaeCatalog.obtenerImagenPorNombre(nomAlm)
            platoActualAlmuerzo = DetallePlatoDia(
                nombre = nomAlm,
                seccion = "Almuerzo",
                componente = menuDia.almuerzo.componente,
                porciones = "60",
                imagen = imgAlm
            )
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgDetalleAlmuerzo,
                sessionManager.getPlatoImagenUrlCache(this, nomAlm),
                imgAlm
            )
            binding.txtDetalleNombreAlmuerzo.text = nomAlm
            binding.txtDetalleNombreAlmuerzo.setTextColor(Color.parseColor("#1E293B"))
            binding.badgeEstadoAlmuerzo.text = "Sugerido PAE"
            binding.badgeEstadoAlmuerzo.setBackgroundResource(R.drawable.bg_date_selected)
            binding.badgeEstadoAlmuerzo.setTextColor(Color.parseColor("#854D0E"))
        } else {
            platoActualAlmuerzo = null
            binding.imgDetalleAlmuerzo.setImageResource(R.drawable.plato2)
            binding.txtDetalleNombreAlmuerzo.text = "⚠️ Pendiente por programar"
            binding.txtDetalleNombreAlmuerzo.setTextColor(Color.parseColor("#64748B"))
            binding.badgeEstadoAlmuerzo.text = "Por programar"
            binding.badgeEstadoAlmuerzo.setBackgroundResource(R.drawable.bg_date_selected)
            binding.badgeEstadoAlmuerzo.setTextColor(Color.parseColor("#64748B"))
        }

        // 3. MERIENDA
        if (!customMer.isNullOrBlank()) {
            val imgMer = MenuPaeCatalog.obtenerImagenPorNombre(customMer)
            platoActualMerienda = DetallePlatoDia(
                nombre = customMer,
                seccion = "Merienda",
                componente = menuDia.merienda.componente,
                porciones = "30",
                imagen = imgMer
            )
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgDetalleMerienda,
                sessionManager.getPlatoImagenUrlCache(this, customMer),
                imgMer
            )
            binding.txtDetalleNombreMerienda.text = customMer
            binding.txtDetalleNombreMerienda.setTextColor(Color.parseColor("#1E293B"))
            binding.badgeEstadoMerienda.text = "✓ Programado"
            binding.badgeEstadoMerienda.setBackgroundResource(R.drawable.bg_chip_pendiente)
            binding.badgeEstadoMerienda.setTextColor(Color.parseColor("#92400E"))
        } else if (esPasado) {
            val nomMer = menuDia.merienda.nombre
            val imgMer = MenuPaeCatalog.obtenerImagenPorNombre(nomMer)
            platoActualMerienda = DetallePlatoDia(
                nombre = nomMer,
                seccion = "Merienda",
                componente = menuDia.merienda.componente,
                porciones = "30",
                imagen = imgMer
            )
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                binding.imgDetalleMerienda,
                sessionManager.getPlatoImagenUrlCache(this, nomMer),
                imgMer
            )
            binding.txtDetalleNombreMerienda.text = nomMer
            binding.txtDetalleNombreMerienda.setTextColor(Color.parseColor("#1E293B"))
            binding.badgeEstadoMerienda.text = "Sugerido PAE"
            binding.badgeEstadoMerienda.setBackgroundResource(R.drawable.bg_date_selected)
            binding.badgeEstadoMerienda.setTextColor(Color.parseColor("#854D0E"))
        } else {
            platoActualMerienda = null
            binding.imgDetalleMerienda.setImageResource(R.drawable.plato3)
            binding.txtDetalleNombreMerienda.text = "⚠️ Pendiente por programar"
            binding.txtDetalleNombreMerienda.setTextColor(Color.parseColor("#64748B"))
            binding.badgeEstadoMerienda.text = "Por programar"
            binding.badgeEstadoMerienda.setBackgroundResource(R.drawable.bg_date_selected)
            binding.badgeEstadoMerienda.setTextColor(Color.parseColor("#64748B"))
        }

        val secciones = SedeContratoManager.obtenerSeccionesActivas(this)
        binding.cardDetalleDesayuno.visibility = if (secciones.isEmpty() || secciones.contains("Desayuno")) View.VISIBLE else View.GONE
        binding.cardDetalleAlmuerzo.visibility = if (secciones.contains("Almuerzo")) View.VISIBLE else View.GONE
        binding.cardDetalleMerienda.visibility = if (secciones.contains("Merienda")) View.VISIBLE else View.GONE
    }

    private fun confirmarYEnviarAlSupervisor() {
        val sdfClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val calLunes = (diaSeleccionado.clone() as Calendar).apply {
            firstDayOfWeek = Calendar.MONDAY
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val diasSemanaHabiles = (0..4).map { offset ->
            (calLunes.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, offset) }
        }

        // Buscar qué días tienen al menos un plato registrado
        val diasConMenu = diasSemanaHabiles.filter { calDia ->
            val f = sdfClave.format(calDia.time)
            !sessionManager.getPlatoDiaServicio(this, f, "Desayuno").isNullOrBlank() ||
            !sessionManager.getPlatoDiaServicio(this, f, "Almuerzo").isNullOrBlank() ||
            !sessionManager.getPlatoDiaServicio(this, f, "Merienda").isNullOrBlank()
        }.toMutableList()

        val fSel = sdfClave.format(diaSeleccionado.time)
        val selTiene = !sessionManager.getPlatoDiaServicio(this, fSel, "Desayuno").isNullOrBlank() ||
                       !sessionManager.getPlatoDiaServicio(this, fSel, "Almuerzo").isNullOrBlank() ||
                       !sessionManager.getPlatoDiaServicio(this, fSel, "Merienda").isNullOrBlank()

        if (selTiene && diasConMenu.none { esMismoDia(it, diaSeleccionado) }) {
            diasConMenu.add(diaSeleccionado)
        }

        if (diasConMenu.isEmpty()) {
            Toast.makeText(this, "Primero programa al menos un menú antes de enviar al supervisor", Toast.LENGTH_SHORT).show()
            return
        }

        val sedeNombre = sessionManager.getSedeNombre() ?: "asignada"
        val cantDias = diasConMenu.size
        val resumenDias = diasConMenu.joinToString(", ") { SimpleDateFormat("d 'de' MMMM", Locale.forLanguageTag("es-CO")).format(it.time) }

        MaterialAlertDialogBuilder(this)
            .setTitle("¿Enviar Programación al Supervisor?")
            .setMessage("Has seleccionado menús para $cantDias día(s) ($resumenDias) de la sede $sedeNombre.\n\nAl enviar, estos menús se registrarán en la plataforma para que le aparezcan al Supervisor PAE en su minuta oficial y pueda dar el visto bueno.\n\n¿Deseas enviar la programación ahora?")
            .setPositiveButton("Sí, Enviar") { _, _ ->
                enviarProgramacionAlSupervisor(diasConMenu)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun enviarProgramacionAlSupervisor(dias: List<Calendar>) {
        val sdfClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val sedeNombre = sessionManager.getSedeNombre() ?: "asignada"
        val jefaNombre = sessionManager.getUserName() ?: "Jefa de Cocina"
        val idSede = sessionManager.getSedeId().takeIf { it > 0 } ?: 1

        lifecycleScope.launch {
            try {
                data class EnvioMenuMes(
                    val fClave: String,
                    val numMenu: Int,
                    val serv: String,
                    val plato: String,
                    val idPlato: Int,
                    val idSeccion: Int,
                    val idJornada: Int
                )
                val envios = mutableListOf<EnvioMenuMes>()
                for (d in dias) {
                    val fClave = sdfClave.format(d.time)
                    val semanaDelAnio = d.get(Calendar.WEEK_OF_YEAR)
                    val indiceSemana = Math.abs(semanaDelAnio - 1) % 4
                    val diaSemana = d.get(Calendar.DAY_OF_WEEK)
                    val diaIndice = when (diaSemana) {
                        Calendar.MONDAY -> 0
                        Calendar.TUESDAY -> 1
                        Calendar.WEDNESDAY -> 2
                        Calendar.THURSDAY -> 3
                        Calendar.FRIDAY -> 4
                        else -> 0
                    }
                    val numMenu = (indiceSemana * 5) + diaIndice + 1

                    val seccionesActivas = SedeContratoManager.obtenerSeccionesActivas(this@MenuDelDiaMesActivity)
                    listOf(
                        Triple("Desayuno", 1, 1),
                        Triple("Almuerzo", 2, 5),
                        Triple("Merienda", 3, 5)
                    ).filter { (serv, _, _) ->
                        seccionesActivas.isEmpty() || seccionesActivas.contains(serv)
                    }.forEach { (serv, idSec, idJor) ->
                        val plato = sessionManager.getPlatoDiaServicio(this@MenuDelDiaMesActivity, fClave, serv)
                        val idPlato = sessionManager.getPlatoDiaServicioId(this@MenuDelDiaMesActivity, fClave, serv)
                        if (!plato.isNullOrBlank()) {
                            envios.add(EnvioMenuMes(fClave, numMenu, serv, plato, idPlato, idSec, idJor))
                        }
                    }
                }

                var totalPlatosEnviados = 0
                for (lote in envios.chunked(4)) {
                    val exitos = coroutineScope {
                        lote.map { item ->
                            async {
                                val ok = PreparacionSyncManager.guardarPlatoServicio(
                                    this@MenuDelDiaMesActivity,
                                    item.serv,
                                    item.plato,
                                    item.idPlato,
                                    item.fClave,
                                    estadoMenu = "Pendiente"
                                )
                                if (ok) 1 else 0
                            }
                        }.awaitAll()
                    }
                    totalPlatosEnviados += exitos.sum()
                }

                // Notificación al Supervisor
                try {
                    val titBody = "Programación de Menús Enviada por Jefa".toRequestBody("text/plain".toMediaTypeOrNull())
                    val msgBody = "La Jefa de Cocina ($jefaNombre) ha enviado la programación de menús para la sede $sedeNombre. Ya están registrados en el sistema y disponibles en la minuta oficial para su aprobación."
                        .toRequestBody("text/plain".toMediaTypeOrNull())
                    RetrofitClient.apiService.enviarNotificacion(titBody, msgBody, null)
                } catch (eNotif: Exception) {
                    Log.w("MenuDelDia", "Aviso push al supervisor: ${eNotif.message}")
                }

                MaterialAlertDialogBuilder(this@MenuDelDiaMesActivity)
                    .setTitle("¡Programación Enviada con Éxito!")
                    .setMessage("Los menús programados ($totalPlatosEnviados platos) han sido enviados al Supervisor PAE. Ya se reflejan en la minuta oficial de la sede para dar el visto bueno.")
                    .setPositiveButton("Aceptar") { _, _ ->
                        generarGridMes()
                        actualizarDetallePlatos()
                    }
                    .show()

            } catch (e: Exception) {
                Toast.makeText(this@MenuDelDiaMesActivity, "Error al enviar programación: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // =========================================================
    // MODAL DE SELECCIÓN DE PLATOS DEL PAE PARA LA JORNADA
    // =========================================================

    private fun mostrarDialogoSeleccionarPlato(servicio: String) {
        val secciones = SedeContratoManager.obtenerSeccionesActivas(this)
        if (secciones.isNotEmpty() && !secciones.any { it.equals(servicio, ignoreCase = true) }) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Servicio no autorizado")
                .setMessage("Esta sede no tiene asignado el servicio de $servicio en su contrato.")
                .setPositiveButton("Entendido", null)
                .show()
            return
        }

        val fechaClave = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(diaSeleccionado.time)
        val fechaFormato = SimpleDateFormat("EEEE, d 'de' MMMM", Locale.forLanguageTag("es-CO")).format(diaSeleccionado.time)
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }

        // Calcular platos servidos el día inmediatamente anterior (Regla de Rotación PAE)
        val calAyer = (diaSeleccionado.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -1) }
        val fechaAyer = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(calAyer.time)
        val platosAyer = listOfNotNull(
            sessionManager.getPlatoDiaServicio(this, fechaAyer, "Desayuno"),
            sessionManager.getPlatoDiaServicio(this, fechaAyer, "Almuerzo"),
            sessionManager.getPlatoDiaServicio(this, fechaAyer, "Merienda")
        ).toSet()

        val platoAsignadoActual = sessionManager.getPlatoDiaServicio(this, fechaClave, servicio)
        val listaPlatosOpciones = obtenerPlatosPaeDisponibles()

        // Contenedor principal con ScrollView
        val scroll = androidx.core.widget.NestedScrollView(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (20 * resources.displayMetrics.density).toInt(),
                (14 * resources.displayMetrics.density).toInt(),
                (20 * resources.displayMetrics.density).toInt(),
                (20 * resources.displayMetrics.density).toInt()
            )
        }
        scroll.addView(layout)

        // Subtítulo explicativo
        val tvSub = TextView(this).apply {
            text = "📅 $fechaFormato\nSelecciona el plato estipulado del PAE para la jornada:"
            textSize = 13f
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, 0, 0, (14 * resources.displayMetrics.density).toInt())
        }
        layout.addView(tvSub)

        var dialogRef: androidx.appcompat.app.AlertDialog? = null

        for (plato in listaPlatosOpciones) {
            val esDeAyer = platosAyer.contains(plato.nombre)
            val esActual = platoAsignadoActual != null && platoAsignadoActual.equals(plato.nombre, ignoreCase = true)

            val itemBinding = ItemPlatoCatalogoBinding.inflate(layoutInflater, layout, false)
            itemBinding.tvNombrePlatoCatalogo.text = plato.nombre
            itemBinding.tvComponenteCatalogo.text = plato.componente
            com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                itemBinding.imgPlatoCatalogo,
                plato.imagenUrl,
                plato.imagenRes
            )

            when {
                esActual -> {
                    itemBinding.root.strokeColor = Color.parseColor("#15803D")
                    itemBinding.root.strokeWidth = (2 * resources.displayMetrics.density).toInt()
                    itemBinding.tvComponenteCatalogo.text = "✓ Actualmente seleccionado para $servicio"
                    itemBinding.tvComponenteCatalogo.setTextColor(Color.parseColor("#15803D"))
                }
                esDeAyer -> {
                    itemBinding.root.alpha = 0.5f
                    itemBinding.tvComponenteCatalogo.text = "⛔ No disponible: servido el día anterior (rotación PAE)"
                    itemBinding.tvComponenteCatalogo.setTextColor(Color.parseColor("#BE123C"))
                }
                else -> {
                    itemBinding.root.strokeColor = Color.parseColor("#E2E8F0")
                    itemBinding.root.strokeWidth = (1 * resources.displayMetrics.density).toInt()
                }
            }

            itemBinding.root.setOnClickListener {
                if (esDeAyer) {
                    val diaAyerTexto = SimpleDateFormat("EEEE d", Locale.forLanguageTag("es-CO")).format(calAyer.time)
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Plato no disponible por rotación")
                        .setMessage("El plato \"${plato.nombre}\" ya fue seleccionado para el día anterior ($diaAyerTexto).\n\nPor lineamiento PAE de variedad nutricional, no se puede repetir en días consecutivos.")
                        .setPositiveButton("Entendido", null)
                        .show()
                    return@setOnClickListener
                }

                // Guardar plato en sesión local y sincronizar con backend
                sessionManager.savePlatoDiaServicio(this@MenuDelDiaMesActivity, fechaClave, servicio, plato.nombre, plato.id)
                lifecycleScope.launch {
                    PreparacionSyncManager.guardarPlatoServicio(
                        this@MenuDelDiaMesActivity,
                        servicio,
                        plato.nombre,
                        plato.id,
                        fechaClave
                    )
                }

                Toast.makeText(this@MenuDelDiaMesActivity, "$servicio programado: ${plato.nombre}", Toast.LENGTH_SHORT).show()
                actualizarDetallePlatos()
                generarGridMes()
                dialogRef?.dismiss()
            }

            layout.addView(itemBinding.root)
        }

        dialogRef = MaterialAlertDialogBuilder(this)
            .setTitle("Programar $servicio")
            .setView(scroll)
            .setNegativeButton("Cerrar", null)
            .create()

        dialogRef.show()
    }

    private fun mostrarModalDetalle(detalle: DetallePlatoDia) {
        val dialogBinding = DialogDetallePlatoBinding.inflate(layoutInflater)
        dialogBinding.tvTituloPlatoModal.text = detalle.nombre
        dialogBinding.tvSeccionModal.text = detalle.seccion
        dialogBinding.tvComponenteModal.text = "Componente: ${detalle.componente}"
        dialogBinding.tvPorcionModal.text = "100g aprox. por ración"
        dialogBinding.tvTotalPrepararModal.text = "${detalle.porciones} porciones"
        dialogBinding.tvBadgeEstadoModal.text = "Programado"
        dialogBinding.imgPlatoModal.setImageResource(detalle.imagen)

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.btnCerrarModal.setOnClickListener {
            dialog.dismiss()
        }

        dialogBinding.btnVerComponentesModal.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, IniciarPreparacionActivity::class.java).apply {
                putExtra("nombre_menu", detalle.nombre)
                putExtra("jornada", detalle.seccion)
            }
            startActivity(intent)
        }

        dialogBinding.btnOtroAleatorioModal.text = "Cambiar plato"
        dialogBinding.btnOtroAleatorioModal.setOnClickListener {
            dialog.dismiss()
            mostrarDialogoSeleccionarPlato(detalle.seccion)
        }

        dialog.show()
    }

    private fun mostrarModalMenuHistorial(detalle: DetallePlatoDia) {
        val dialogBinding = com.example.movilmanupuladora.databinding.DialogHistorialMenuDetalleBinding.inflate(layoutInflater)

        dialogBinding.txtNombrePlatoHistorialModal.text = detalle.nombre
        com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
            dialogBinding.imgPlatoHistorialModal,
            sessionManager.getPlatoImagenUrlCache(this, detalle.nombre),
            detalle.imagen
        )

        val platoApi = platosCatalogoPae.firstOrNull {
            it.nombrePlato?.trim().equals(detalle.nombre.trim(), ignoreCase = true)
        }
        val componentesTexto = platoApi?.componente?.takeIf { it.isNotBlank() } ?: detalle.componente
        dialogBinding.txtComponentesHistorialModal.text = componentesTexto

        val pasosTexto = construirPasosPreparacionHistorial(detalle.nombre, componentesTexto)
        dialogBinding.txtPasosHistorialModal.text = pasosTexto

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.btnCerrarMenuHistorialModal.setOnClickListener {
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun construirPasosPreparacionHistorial(nombrePlato: String, componentes: String): String {
        val partes = componentes
            .split(",", " y ", "\n", "•")
            .map { it.trim().replaceFirstChar { c -> c.uppercase() } }
            .filter { it.isNotBlank() }
        if (partes.isEmpty()) {
            return "1. $nombrePlato: Preparar y porcionar según gramaje PAE e inocuidad alimentaria."
        }
        return partes.mapIndexed { idx, parte ->
            "${idx + 1}. $parte: Preparar y porcionar según gramaje PAE e inocuidad alimentaria."
        }.joinToString("\n")
    }

    private fun mostrarModalAsistenciaPorGrados(fechaClave: String) {
        val dialogBinding = com.example.movilmanupuladora.databinding.DialogHistorialAsistenciaGradosBinding.inflate(layoutInflater)

        val detalleMapa = AsistenciaManager.obtenerDetalleGradosFecha(this, fechaClave).toMutableMap()

        // Complementar con registros del backend (/api/asistencia-diaria/) para esta fecha
        val userIdActual = sessionManager.getUserId()
        val registrosFecha = asistenciasBackend
            .filter { it.fecha.trim().startsWith(fechaClave) }
            .let { lista ->
                if (userIdActual > 0) {
                    val propios = lista.filter { (it.idUsuarioManipuladora ?: it.usuarioManipuladora) == userIdActual }
                    propios.ifEmpty { lista }
                } else lista
            }

        val idGradoAKey = mapOf(
            20 to "jar", 15 to "p1", 9 to "p2", 19 to "p3", 16 to "p4", 13 to "p5",
            11 to "s6", 21 to "s7", 22 to "s8", 23 to "s9", 24 to "s10", 25 to "s11"
        )
        for (reg in registrosFecha) {
            val key = idGradoAKey[reg.obtenerIdGradoReal()] ?: continue
            val actual = detalleMapa[key]?.toIntOrNull() ?: 0
            if (actual == 0 && reg.ninosPresentes > 0) {
                detalleMapa[key] = reg.ninosPresentes.toString()
            }
        }

        val gradosLista = listOf(
            Triple("jar", "Jar", "Preescolar"),
            Triple("p1", "1°", "Primero"),
            Triple("p2", "2°", "Segundo"),
            Triple("p3", "3°", "Tercero"),
            Triple("p4", "4°", "Cuarto"),
            Triple("p5", "5°", "Quinto"),
            Triple("s6", "6°", "Sexto"),
            Triple("s7", "7°", "Séptimo"),
            Triple("s8", "8°", "Octavo"),
            Triple("s9", "9°", "Noveno"),
            Triple("s10", "10°", "Décimo"),
            Triple("s11", "11°", "Once")
        )

        val filasActivas = gradosLista.mapNotNull { (clave, badge, nombre) ->
            val cant = detalleMapa[clave]?.toIntOrNull() ?: 0
            if (cant > 0) Triple(badge, nombre, cant) else null
        }

        val totalCalculado = filasActivas.sumOf { it.third }
        val totalMostrar = if (totalCalculado > 0) {
            totalCalculado
        } else {
            AsistenciaManager.obtenerTotalFecha(this, fechaClave)
        }

        dialogBinding.txtTotalAsistenciaHistorialModal.text = totalMostrar.toString()
        dialogBinding.contenedorGradosHistorialModal.removeAllViews()

        if (filasActivas.isEmpty()) {
            dialogBinding.txtSinAsistenciaHistorialModal.visibility = View.VISIBLE
        } else {
            dialogBinding.txtSinAsistenciaHistorialModal.visibility = View.GONE
            val density = resources.displayMetrics.density
            filasActivas.forEachIndexed { index, (badge, nombre, cant) ->
                val fila = LinearLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
                }

                val tvBadge = TextView(this).apply {
                    val w = (32 * density).toInt()
                    val h = (26 * density).toInt()
                    layoutParams = LinearLayout.LayoutParams(w, h)
                    gravity = Gravity.CENTER
                    text = badge
                    textSize = 11.5f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor("#92400E"))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = 8 * density
                        setColor(Color.parseColor("#FEF3C7"))
                    }
                }

                val tvNombre = TextView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = (12 * density).toInt()
                    }
                    text = nombre
                    textSize = 13.5f
                    setTextColor(Color.parseColor("#1E293B"))
                }

                val tvCant = TextView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    text = cant.toString()
                    textSize = 13.5f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor("#1E293B"))
                }

                fila.addView(tvBadge)
                fila.addView(tvNombre)
                fila.addView(tvCant)
                dialogBinding.contenedorGradosHistorialModal.addView(fila)

                if (index < filasActivas.lastIndex) {
                    val divisor = View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            (1 * density).toInt().coerceAtLeast(1)
                        )
                        setBackgroundColor(Color.parseColor("#F1F5F9"))
                    }
                    dialogBinding.contenedorGradosHistorialModal.addView(divisor)
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.btnCerrarAsistenciaHistorialModal.setOnClickListener {
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun LinearLayout.layoutWidth(width: Int) {
        val p = layoutParams ?: LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT)
        p.width = width
        layoutParams = p
    }

    private fun LinearLayout.layoutHeight(height: Int) {
        val p = layoutParams ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height)
        p.height = height
        layoutParams = p
    }
}

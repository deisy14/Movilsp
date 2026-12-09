package com.example.movilmanupuladora.ui.manipuladora_Jefe

import com.example.movilmanupuladora.utils.PailaLoaderHelper

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.data.model.MenuPaeCatalog
import com.example.movilmanupuladora.databinding.ActivityAsignarComponentesBinding
import com.example.movilmanupuladora.ui.manipuladora_Jefe.ManipuladorasManager
import com.example.movilmanupuladora.ui.manipuladora_Jefe.AsistenciaManager
import com.example.movilmanupuladora.utils.NavigationHelperJefa
import com.example.movilmanupuladora.utils.PreparacionSyncManager
import com.example.movilmanupuladora.utils.SedeContratoManager
import com.example.movilmanupuladora.utils.SessionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class AsignarComponentesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAsignarComponentesBinding
    private lateinit var sessionManager: SessionManager

    private var fechaSeleccionada: String = ""
    private var servicioActual: String = "Desayuno"

    // Mapa de asignaciones por servicio: servicio -> (componente -> Manipuladora)
    private val asignacionesPorServicio = mutableMapOf<String, MutableMap<String, ManipuladorasManager.Manipuladora>>()

    private var recetaPlegada: Boolean = false
    private var guardandoAsignacion: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Edge-to-Edge: fondo se dibuja detrás de la barra de estado
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        @Suppress("DEPRECATION")
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true

        binding = ActivityAsignarComponentesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        HeaderJefaHelper.configurar(
            activity = this,
            headerRoot = binding.headerComponentes.root,
            titulo = "Asignar componentes",
            subtitulo = "Elige quién preparará cada componente"
        )

        sessionManager = SessionManager(this)

        // Cargar fecha pasada por Intent o usar fecha actual
        fechaSeleccionada = intent.getStringExtra("fecha_seleccionada") ?: run {
            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        }

        servicioActual = intent.getStringExtra("servicio") ?: "Desayuno"

        configurarFechaVisual()
        configurarEventos()

        NavigationHelperJefa.setupBarraNavegacionJefaView(
            this,
            binding.barraNavegacionJefa.root,
            NavigationHelperJefa.TabJefa.PREPARACIONES
        )

        // 1. Renderizar de inmediato con los datos y caché locales (0 ms de espera)
        ManipuladorasManager.cargarDesdeCache(this)
        aplicarSeccionesPermitidasContrato()
        cargarAsignacionesGuardadas()
        cambiarServicio(servicioActual)

        // 2. Sincronizar en paralelo en segundo plano y refrescar al terminar (mostrar loader solo si no hay caché)
        val hayCacheInicial = ManipuladorasManager.obtenerManipuladoras().isNotEmpty() ||
                !sessionManager.getPlatoDiaServicio(this, fechaSeleccionada, servicioActual).isNullOrBlank()
        if (!hayCacheInicial) {
            PailaLoaderHelper.mostrar(this, "Cargando componentes...")
        }
        lifecycleScope.launch {
            try {
                val idSede = SedeContratoManager.resolverIdSedeEfectivo(sessionManager)
                    .takeIf { it > 0 } ?: sessionManager.getSedeId().takeIf { it > 0 }
                val sedeNombre = sessionManager.getSedeNombre()
                coroutineScope {
                    val t1 = async { runCatching { SedeContratoManager.sincronizarSeccionesContrato(this@AsignarComponentesActivity, idSede ?: 0) } }
                    val t2 = async { runCatching { PreparacionSyncManager.sincronizarDesdeBackend(this@AsignarComponentesActivity, forzar = true) } }
                    val t3 = async { runCatching { ManipuladorasManager.cargarDesdeBackend(this@AsignarComponentesActivity, idSede, sedeNombre) } }
                    awaitAll(t1, t2, t3)
                }
            } catch (_: Exception) { } finally {
                PailaLoaderHelper.ocultar(this@AsignarComponentesActivity)
            }
            aplicarSeccionesPermitidasContrato()
            cargarAsignacionesGuardadas()
            cambiarServicio(servicioActual)
        }
    }

    override fun onResume() {
        super.onResume()
        HeaderJefaHelper.actualizarBadge(this, binding.headerComponentes.root)
        aplicarSeccionesPermitidasContrato()
        cambiarServicio(servicioActual)
        lifecycleScope.launch {
            runCatching {
                PreparacionSyncManager.sincronizarDesdeBackend(this@AsignarComponentesActivity, forzar = true)
            }
            if (!isFinishing && !isDestroyed) {
                cargarAsignacionesGuardadas()
                actualizarVistaServicio()
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        fechaSeleccionada = intent.getStringExtra("fecha_seleccionada") ?: run {
            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        }
        servicioActual = intent.getStringExtra("servicio") ?: servicioActual
        configurarFechaVisual()
        aplicarSeccionesPermitidasContrato()
        cargarAsignacionesGuardadas()
        cambiarServicio(servicioActual)
    }

    private fun aplicarSeccionesPermitidasContrato() {
        val permitidas = SedeContratoManager.obtenerSeccionesActivas(this).ifEmpty { setOf("Desayuno") }
        binding.btnTabDesayuno.visibility = if (permitidas.contains("Desayuno")) View.VISIBLE else View.GONE
        binding.btnTabAlmuerzo.visibility = if (permitidas.contains("Almuerzo")) View.VISIBLE else View.GONE
        binding.btnTabMerienda.visibility = if (permitidas.contains("Merienda")) View.VISIBLE else View.GONE
        if (!permitidas.any { it.equals(servicioActual, ignoreCase = true) }) {
            servicioActual = permitidas.first()
        }
    }

    private fun configurarFechaVisual() {
        val sdfEntrada = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val fechaDate = try { sdfEntrada.parse(fechaSeleccionada) } catch (_: Exception) { Date() } ?: Date()

        val sdfSalida = SimpleDateFormat("EEEE, d 'de' MMMM", Locale.forLanguageTag("es-CO"))
        val textoFecha = sdfSalida.format(fechaDate).replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
        binding.txtFechaSeleccionada.text = textoFecha
    }

    private fun configurarEventos() {
        binding.btnTabDesayuno.setOnClickListener {
            cambiarServicio("Desayuno")
        }

        binding.btnTabAlmuerzo.setOnClickListener {
            cambiarServicio("Almuerzo")
        }

        binding.btnTabMerienda.setOnClickListener {
            cambiarServicio("Merienda")
        }

        binding.cardReceta.setOnClickListener {
            recetaPlegada = !recetaPlegada
            binding.txtInstruccionesReceta.visibility = if (recetaPlegada) View.GONE else View.VISIBLE
            binding.txtToggleReceta.text = if (recetaPlegada) "▼" else "▲"
        }

        binding.btnGuardarAsignacion.setOnClickListener {
            guardarAsignacionActual()
        }
    }

    private fun obtenerPlatoDesdeCache(nombrePlato: String): com.example.movilmanupuladora.data.model.PlatoResponse? {
        return try {
            val prefs = getSharedPreferences("CACHE_PLATOS_PAE", Context.MODE_PRIVATE)
            val json = prefs.getString("platos_json", null) ?: return null
            val type = object : com.google.gson.reflect.TypeToken<List<com.example.movilmanupuladora.data.model.PlatoResponse>>() {}.type
            val lista: List<com.example.movilmanupuladora.data.model.PlatoResponse>? = com.google.gson.Gson().fromJson(json, type)
            val busq = SessionManager.limpiarPrefijoMenu(nombrePlato).trim().lowercase()
            lista?.firstOrNull {
                val pn = SessionManager.limpiarPrefijoMenu(it.nombrePlato.orEmpty()).trim().lowercase()
                pn == busq || (pn.length > 4 && (pn.contains(busq) || busq.contains(pn)))
            }
        } catch (_: Exception) { null }
    }

    private fun obtenerUrlPlatoDesdeCache(nombrePlato: String): String? {
        return sessionManager.getPlatoImagenUrlCache(this, nombrePlato)?.takeIf { it.isNotBlank() }
            ?: obtenerPlatoDesdeCache(nombrePlato)?.imagenUrl
    }

    private fun formatearPasosPlato(pasos: List<com.example.movilmanupuladora.data.model.PlatoResponse.PasoPreparacionItem>): String {
        val ordenados = pasos
            .filter { !it.descripcionPaso.isNullOrBlank() }
            .sortedBy { it.numeroPaso?.trim()?.toIntOrNull() ?: 999 }
        if (ordenados.isEmpty()) return ""

        val regexComp = Regex("^\\[([^\\]]+)\\]\\s*(.+)$")
        val agrupados = LinkedHashMap<String, MutableList<String>>()
        for (paso in ordenados) {
            val raw = paso.descripcionPaso.orEmpty().trim()
            val match = regexComp.find(raw)
            val comp = paso.componente?.trim()?.takeIf { it.isNotEmpty() }
                ?: match?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val desc = (match?.groupValues?.getOrNull(2) ?: raw).trim()
            agrupados.getOrPut(comp) { mutableListOf() }.add(desc)
        }

        val sb = StringBuilder()
        val tieneComponentes = agrupados.keys.any { it.isNotEmpty() }
        if (tieneComponentes) {
            var idxGrupo = 0
            for ((comp, listaDesc) in agrupados) {
                if (idxGrupo > 0) sb.append("\n\n")
                if (comp.isNotEmpty()) {
                    sb.append("• ").append(comp).append("\n")
                }
                listaDesc.forEachIndexed { i, texto ->
                    sb.append("  ${i + 1}. $texto")
                    if (i < listaDesc.lastIndex) sb.append("\n")
                }
                idxGrupo++
            }
        } else {
            ordenados.forEachIndexed { i, paso ->
                val texto = paso.descripcionPaso.orEmpty().trim()
                sb.append("${i + 1}. $texto")
                if (i < ordenados.lastIndex) sb.append("\n")
            }
        }
        return sb.toString()
    }

    private fun cargarPreparacionPasoAPaso(platoNombre: String) {
        val pasosCache = obtenerPlatoDesdeCache(platoNombre)?.pasosPreparacion.orEmpty()
        val textoCache = formatearPasosPlato(pasosCache)
        if (textoCache.isNotBlank()) {
            binding.txtInstruccionesReceta.text = textoCache
            return
        }

        binding.txtInstruccionesReceta.text = "Cargando pasos de preparación..."
        lifecycleScope.launch {
            try {
                val res = com.example.movilmanupuladora.data.api.RetrofitClient.apiService.obtenerPlatos()
                if (res.isSuccessful && !res.body().isNullOrEmpty()) {
                    val lista = res.body()!!
                    val busq = SessionManager.limpiarPrefijoMenu(platoNombre).trim().lowercase()
                    val plato = lista.firstOrNull {
                        val pn = SessionManager.limpiarPrefijoMenu(it.nombrePlato.orEmpty()).trim().lowercase()
                        pn == busq || (pn.length > 4 && (pn.contains(busq) || busq.contains(pn)))
                    }
                    val textoBackend = formatearPasosPlato(plato?.pasosPreparacion.orEmpty())
                    if (textoBackend.isNotBlank()) {
                        binding.txtInstruccionesReceta.text = textoBackend
                        return@launch
                    }
                }
            } catch (_: Exception) { }
            binding.txtInstruccionesReceta.text = obtenerRecetaPorPlato(platoNombre)
        }
    }

    private fun cambiarServicio(nuevoServicio: String) {
        servicioActual = nuevoServicio

        // Actualizar visual de pestañas
        val colorActivo = Color.parseColor("#F4B41F")
        val colorInactivo = Color.parseColor("#FFFFFF")
        val textoActivo = Color.parseColor("#1B3317")
        val textoInactivo = Color.parseColor("#64748B")
        val strokeActivo = Color.parseColor("#D97706")
        val strokeInactivo = Color.parseColor("#CBD5E1")

        val esDes = nuevoServicio.equals("Desayuno", ignoreCase = true)
        binding.btnTabDesayuno.backgroundTintList = ColorStateList.valueOf(if (esDes) colorActivo else colorInactivo)
        binding.btnTabDesayuno.setTextColor(if (esDes) textoActivo else textoInactivo)
        binding.btnTabDesayuno.strokeColor = ColorStateList.valueOf(if (esDes) strokeActivo else strokeInactivo)
        binding.btnTabDesayuno.strokeWidth = if (esDes) 4 else 2

        val esAlm = nuevoServicio.equals("Almuerzo", ignoreCase = true)
        binding.btnTabAlmuerzo.backgroundTintList = ColorStateList.valueOf(if (esAlm) colorActivo else colorInactivo)
        binding.btnTabAlmuerzo.setTextColor(if (esAlm) textoActivo else textoInactivo)
        binding.btnTabAlmuerzo.strokeColor = ColorStateList.valueOf(if (esAlm) strokeActivo else strokeInactivo)
        binding.btnTabAlmuerzo.strokeWidth = if (esAlm) 4 else 2

        val esMer = nuevoServicio.equals("Merienda", ignoreCase = true)
        binding.btnTabMerienda.backgroundTintList = ColorStateList.valueOf(if (esMer) colorActivo else colorInactivo)
        binding.btnTabMerienda.setTextColor(if (esMer) textoActivo else textoInactivo)
        binding.btnTabMerienda.strokeColor = ColorStateList.valueOf(if (esMer) strokeActivo else strokeInactivo)
        binding.btnTabMerienda.strokeWidth = if (esMer) 4 else 2

        actualizarVistaServicio()
    }

    private fun actualizarVistaServicio() {
        // 1. Obtener plato asignado para el día y servicio (sin requerir aprobación de supervisor)
        val platoNombre = sessionManager.getPlatoDiaServicio(this, fechaSeleccionada, servicioActual)
            ?.takeIf { it.isNotBlank() }

        binding.txtCategoriaPlato.text = "${servicioActual.uppercase()} DEL DÍA"
        if (platoNombre == null) {
            binding.txtNombrePlato.text = "Sin plato asignado"
            binding.txtDescripcionPlato.text = "Aún no hay un plato asignado para este día y servicio."
            binding.imgPlato.setImageResource(R.drawable.ic_food)
            binding.txtTituloAsistencia.text = "Asistencia - $servicioActual"
            binding.txtSubtituloAsistencia.text = "Sin plato programado para asignar"
            binding.txtNumeroAsistencia.text = "0"
            binding.txtEtiquetaAsistencia.text = "estudiantes"
            binding.txtTituloComponentes.text = "Componentes del ${servicioActual.lowercase()}"
            binding.btnGuardarAsignacion.isEnabled = false
            binding.btnGuardarAsignacion.alpha = 0.5f
            renderizarComponentes(emptyList(), 0)
            return
        }

        binding.btnGuardarAsignacion.isEnabled = true
        binding.btnGuardarAsignacion.alpha = 1.0f
        binding.txtNombrePlato.text = platoNombre
        binding.txtDescripcionPlato.text = obtenerDescripcionPorPlato(platoNombre, servicioActual)

        val imgRes = MenuPaeCatalog.obtenerImagenPorNombre(platoNombre)
        val urlPlato = obtenerUrlPlatoDesdeCache(platoNombre)
        com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(binding.imgPlato, urlPlato, imgRes)

        // 2. Tarjeta de Asistencia
        val prim = AsistenciaManager.obtenerPrimaria(this)
        val sec = AsistenciaManager.obtenerSecundaria(this)

        val (tituloAsist, porciones, etiquetaUnidad) = when (servicioActual) {
            "Desayuno" -> Triple("Asistencia - Primaria", prim, "niños")
            "Almuerzo" -> Triple("Asistencia - Secundaria", sec, "estudiantes")
            else -> Triple("Asistencia - Merienda", (prim + sec), "estudiantes")
        }

        binding.txtTituloAsistencia.text = tituloAsist
        if (porciones > 0) {
            binding.txtSubtituloAsistencia.text = "$porciones porciones para el ${servicioActual.lowercase()}"
            binding.txtNumeroAsistencia.text = porciones.toString()
            binding.txtEtiquetaAsistencia.text = etiquetaUnidad
        } else {
            binding.txtSubtituloAsistencia.text = "Sin registro de asistencia para hoy"
            binding.txtNumeroAsistencia.text = "0"
            binding.txtEtiquetaAsistencia.text = "estudiantes"
        }

        // 3. Preparación paso a paso del plato completo
        cargarPreparacionPasoAPaso(platoNombre)

        // 4. Componentes
        val compCache = sessionManager.getPlatoComponentesCache(this, platoNombre)
            ?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
        val componentes = MenuPaeCatalog.obtenerComponentesPorNombre(platoNombre)
            .ifEmpty { compCache }
        binding.txtTituloComponentes.text = "Componentes del ${servicioActual.lowercase()}"

        renderizarComponentes(componentes, porciones)
    }

    private fun renderizarComponentes(componentes: List<String>, porciones: Int) {
        binding.layoutListaComponentes.removeAllViews()

        val mapaServicio = asignacionesPorServicio.getOrPut(servicioActual) { mutableMapOf<String, ManipuladorasManager.Manipuladora>() }
        val inflater = LayoutInflater.from(this)

        var asignadosCount = 0

        for (comp in componentes) {
            val itemView = inflater.inflate(R.layout.item_componente_asignar, binding.layoutListaComponentes, false)

            val txtNombre = itemView.findViewById<TextView>(R.id.txtNombreComponente)
            val txtPorciones = itemView.findViewById<TextView>(R.id.txtPorcionesComponente)
            val btnSelector = itemView.findViewById<View>(R.id.btnSelectorCocinera)
            val txtCocinera = itemView.findViewById<TextView>(R.id.txtCocineraAsignada)
            val imgIcono = itemView.findViewById<ImageView>(R.id.imgIconoComponente)

            txtNombre.text = comp

            // Unidades o porciones según el ingrediente
            val sufijo = if (comp.lowercase().contains("pan") || comp.lowercase().contains("fruta") || comp.lowercase().contains("arepa")) {
                "unidades"
            } else {
                "porciones"
            }
            txtPorciones.text = if (porciones > 0) "$porciones $sufijo" else "Pendiente de asistencia"

            // Icono contextual
            val compLower = comp.lowercase()
            when {
                compLower.contains("huevo") -> imgIcono.setImageResource(R.drawable.ic_food)
                compLower.contains("pan") -> imgIcono.setImageResource(R.drawable.ic_food)
                compLower.contains("fruta") || compLower.contains("papaya") || compLower.contains("mango") -> imgIcono.setImageResource(R.drawable.ic_food)
                compLower.contains("arroz") || compLower.contains("pasta") -> imgIcono.setImageResource(R.drawable.ic_food)
                compLower.contains("pollo") || compLower.contains("carne") -> imgIcono.setImageResource(R.drawable.ic_food)
                else -> imgIcono.setImageResource(R.drawable.ic_food)
            }

            val cocineraAsignada = mapaServicio[comp]
            val estadoCompLocal = if (cocineraAsignada != null) {
                PreparacionEstadoManager.obtenerEstado(this, cocineraAsignada.nombre, comp, cocineraAsignada.correo)
            } else ""
            val estadoCompEquipo = PreparacionSyncManager.obtenerEstadoComponenteEnEquipo(servicioActual, comp).orEmpty()
            val componenteFinalizado =
                estadoCompLocal.contains("final", true) || estadoCompLocal.contains("complet", true) ||
                estadoCompEquipo.contains("final", true) || estadoCompEquipo.contains("complet", true)

            if (cocineraAsignada != null) {
                asignadosCount++
                if (componenteFinalizado) {
                    txtCocinera.text = "✓ Finalizado"
                    txtCocinera.setTextColor(Color.parseColor("#15803D"))
                    val density = resources.displayMetrics.density
                    btnSelector.background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = 10f * density
                        setColor(Color.parseColor("#DCFCE7"))
                        setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#86EFAC"))
                    }
                } else {
                    btnSelector.setBackgroundResource(R.drawable.bg_selector_cocinera)
                    txtCocinera.text = "${cocineraAsignada.nombre} ▾"
                    txtCocinera.setTextColor(Color.parseColor("#1E293B"))
                }
            } else {
                btnSelector.setBackgroundResource(R.drawable.bg_selector_cocinera)
                txtCocinera.text = "Asignar ▾"
                txtCocinera.setTextColor(Color.parseColor("#64748B"))
            }

            // Resaltar en verde claro si este componente está asignado a la usuaria actual
            val esMio = esCocineraActual(cocineraAsignada)
            if (esMio) {
                val card = itemView as? com.google.android.material.card.MaterialCardView
                card?.setCardBackgroundColor(Color.parseColor("#ECFDF5"))
                card?.strokeColor = Color.parseColor("#86EFAC")
                card?.strokeWidth = (1.5f * resources.displayMetrics.density).toInt()
                val platoActual = binding.txtNombrePlato.text?.toString().orEmpty()
                itemView.setOnClickListener {
                    MiPreparacionBottomSheetHelper.mostrar(
                        activity = this,
                        servicio = servicioActual,
                        fechaClave = fechaSeleccionada,
                        platoNombre = platoActual,
                        componente = comp,
                        yaFinalizado = componenteFinalizado,
                        onFinalizado = { actualizarVistaServicio() }
                    )
                }
            }

            btnSelector.setOnClickListener {
                if (componenteFinalizado && cocineraAsignada != null) {
                    Toast.makeText(
                        this,
                        "Componente finalizado por ${cocineraAsignada.nombre}",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    mostrarDialogoSeleccionarCocinera(comp, cocineraAsignada)
                }
            }

            binding.layoutListaComponentes.addView(itemView)
        }

        binding.txtBadgeProgreso.text = "✓ $asignadosCount de ${componentes.size}"
    }

    private fun esCocineraActual(cocinera: ManipuladorasManager.Manipuladora?): Boolean {
        if (cocinera == null) return false
        val miNombre = sessionManager.getUserName().orEmpty().trim().lowercase()
        val miCorreo = sessionManager.getUserEmail().orEmpty().trim().lowercase()
        val nomCoc = cocinera.nombre.trim().lowercase()
        val corCoc = cocinera.correo.trim().lowercase()
        if (miCorreo.isNotEmpty() && corCoc.isNotEmpty() && miCorreo == corCoc) return true
        if (miNombre.isNotEmpty() && nomCoc.isNotEmpty()) {
            return nomCoc == miNombre || nomCoc.contains(miNombre) || miNombre.contains(nomCoc)
        }
        return false
    }

    private fun mostrarDialogoSeleccionarCocinera(
        componente: String,
        cocineraActual: ManipuladorasManager.Manipuladora?
    ) {
        val cocinerasActivas = ManipuladorasManager.obtenerManipuladorasSede(context = this)
            .filter { it.activa }
        if (cocinerasActivas.isEmpty()) {
            Toast.makeText(this, "No hay cocineras activas disponibles", Toast.LENGTH_SHORT).show()
            return
        }

        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_seleccionar_manipuladora, null)
        val txtTitulo = dialogView.findViewById<TextView>(R.id.txtTituloDialogoManipuladora)
        val contenedorOpciones = dialogView.findViewById<android.widget.LinearLayout>(R.id.contenedorOpciones)
        val btnAceptar = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnAceptarDialogo)
        val btnCancelar = dialogView.findViewById<TextView>(R.id.btnCancelarDialogo)

        txtTitulo.visibility = View.VISIBLE
        txtTitulo.text = "Asignar componente $componente"

        val dialog = android.app.AlertDialog.Builder(this)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        data class OpcionCocinera(val id: Int, val nombre: String, val manipuladora: ManipuladorasManager.Manipuladora?)
        val items = mutableListOf<OpcionCocinera>()
        cocinerasActivas.forEach { m -> items.add(OpcionCocinera(m.id, m.nombre, m)) }
        if (cocineraActual != null) {
            items.add(OpcionCocinera(-99, "Quitar asignación", null))
        }

        var idSeleccionadoTemp = cocineraActual?.id ?: cocinerasActivas.first().id
        val vistasOpciones = mutableListOf<View>()

        fun refrescarVistas() {
            val density = resources.displayMetrics.density
            val strokeWidthPx = (1.5f * density).toInt()
            items.forEachIndexed { index, item ->
                val itemView = vistasOpciones.getOrNull(index) ?: return@forEachIndexed
                val card = itemView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardOpcion)
                val text = itemView.findViewById<TextView>(R.id.txtNombreOpcion)
                val radio = itemView.findViewById<ImageView>(R.id.imgRadioOpcion)

                val esSeleccionado = (item.id == idSeleccionadoTemp)
                if (esSeleccionado) {
                    card.setCardBackgroundColor(Color.parseColor("#FFFDF0"))
                    card.strokeColor = Color.parseColor("#F4B41F")
                    card.strokeWidth = strokeWidthPx
                    text.setTextColor(if (item.id == -99) Color.parseColor("#DC2626") else Color.parseColor("#1E293B"))
                    text.typeface = android.graphics.Typeface.DEFAULT_BOLD
                    radio.setImageResource(R.drawable.ic_radio_selected)
                } else {
                    card.setCardBackgroundColor(Color.parseColor("#FFFFFF"))
                    card.strokeWidth = 0
                    text.setTextColor(if (item.id == -99) Color.parseColor("#DC2626") else Color.parseColor("#1E293B"))
                    text.typeface = android.graphics.Typeface.DEFAULT
                    radio.setImageResource(R.drawable.ic_radio_unselected)
                }
            }
        }

        items.forEach { item ->
            val itemView = LayoutInflater.from(this).inflate(R.layout.item_dialog_manipuladora, contenedorOpciones, false)
            val text = itemView.findViewById<TextView>(R.id.txtNombreOpcion)
            val card = itemView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardOpcion)

            text.text = item.nombre
            card.setOnClickListener {
                idSeleccionadoTemp = item.id
                refrescarVistas()
            }

            vistasOpciones.add(itemView)
            contenedorOpciones.addView(itemView)
        }

        refrescarVistas()

        btnAceptar.setOnClickListener {
            val elegido = items.firstOrNull { it.id == idSeleccionadoTemp }
            if (elegido != null) {
                val mapaServicio = asignacionesPorServicio.getOrPut(servicioActual) { mutableMapOf<String, ManipuladorasManager.Manipuladora>() }
                if (elegido.id == -99 || elegido.manipuladora == null) {
                    mapaServicio.remove(componente)
                } else {
                    mapaServicio[componente] = elegido.manipuladora
                }
                actualizarVistaServicio()
            }
            dialog.dismiss()
        }

        btnCancelar.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun guardarAsignacionActual() {
        if (guardandoAsignacion) return
        guardandoAsignacion = true
        binding.btnGuardarAsignacion.isEnabled = false
        binding.btnGuardarAsignacion.alpha = 0.75f
        binding.btnGuardarAsignacion.text = "Guardando..."
        binding.progressGuardando.visibility = View.GONE

        val mapaServicio = asignacionesPorServicio[servicioActual] ?: mutableMapOf<String, ManipuladorasManager.Manipuladora>()
        val platoNombre = binding.txtNombrePlato.text.toString()

        val prefs = getSharedPreferences("ASIGNACIONES_PAE", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        val jefaPrefs = getSharedPreferences("ManipuladoraJefe", Context.MODE_PRIVATE)
        val jEditor = jefaPrefs.edit()

        val asignacionesList = mutableListOf<PreparacionSyncManager.AsignacionItem>()

        for (entry in mapaServicio) {
            val comp = entry.key
            val cocinera = entry.value
            val correoNorm = cocinera.correo.lowercase().trim().replace("@", "_").replace(".", "_")
            val nombreNorm = cocinera.nombre.lowercase().trim().replace(" ", "_")
            val primerNombre = cocinera.nombre.trim().split(" ").firstOrNull()?.lowercase() ?: ""

            editor.putString("asig_${fechaSeleccionada}_${servicioActual}_$comp", cocinera.nombre)
            editor.putString("asig_correo_${fechaSeleccionada}_${servicioActual}_$comp", cocinera.correo)
            editor.putInt("asig_uid_${fechaSeleccionada}_${servicioActual}_$comp", cocinera.idUsuario)

            if (correoNorm.isNotBlank()) {
                editor.putString("comp_correo_$correoNorm", comp)
                editor.putString("comp_correo_${servicioActual}_$correoNorm", comp)
                jEditor.putString("comp_correo_$correoNorm", comp)
                jEditor.putString("comp_correo_${servicioActual}_$correoNorm", comp)
            }
            if (cocinera.idUsuario > 0) {
                editor.putString("comp_uid_${cocinera.idUsuario}", comp)
                editor.putString("comp_uid_${servicioActual}_${cocinera.idUsuario}", comp)
                jEditor.putString("comp_uid_${cocinera.idUsuario}", comp)
                jEditor.putString("comp_uid_${servicioActual}_${cocinera.idUsuario}", comp)
            }
            if (nombreNorm.isNotBlank()) {
                editor.putString("comp_nombre_$nombreNorm", comp)
                jEditor.putString("comp_$nombreNorm", comp)
            }
            if (primerNombre.isNotBlank()) {
                editor.putString("comp_nombre_$primerNombre", comp)
                jEditor.putString("comp_$primerNombre", comp)
            }

            val estLocal = PreparacionEstadoManager.obtenerEstado(this, cocinera.nombre, comp, cocinera.correo)
            val estEquipo = PreparacionSyncManager.obtenerEstadoComponenteEnEquipo(servicioActual, comp).orEmpty()
            val estExistente = when {
                estEquipo.contains("final", true) || estEquipo.contains("complet", true) -> estEquipo
                estLocal.contains("final", true) || estLocal.contains("complet", true) -> estLocal
                estEquipo.contains("proceso", true) -> estEquipo
                estLocal.contains("proceso", true) -> estLocal
                else -> "Asignada"
            }

            asignacionesList.add(
                PreparacionSyncManager.AsignacionItem(
                    idUsuario = cocinera.idUsuario,
                    nombre = cocinera.nombre,
                    correo = cocinera.correo,
                    componente = comp,
                    estado = estExistente
                )
            )
        }
        editor.apply()
        jEditor.apply()

        val appCtx = applicationContext
        val idPlatoActual = sessionManager.getPlatoDiaServicioId(this, fechaSeleccionada, servicioActual)
        val jornadaNombre = servicioActual
        lifecycleScope.launch {
            val exitoSync = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    PreparacionSyncManager.guardarPlatoYAsignacionesCompleto(
                        context = appCtx,
                        nombreMenu = platoNombre,
                        idPlato = idPlatoActual,
                        jornada = jornadaNombre,
                        asignaciones = asignacionesList
                    )
                } catch (_: Exception) {
                    false
                }
            }
            guardandoAsignacion = false
            binding.btnGuardarAsignacion.isEnabled = true
            binding.btnGuardarAsignacion.alpha = 1f
            binding.btnGuardarAsignacion.text = "Guardar asignación"
            binding.progressGuardando.visibility = View.GONE
            if (exitoSync) {
                mostrarAlertaExito("Asignación de $servicioActual guardada correctamente")
            } else {
                android.widget.Toast.makeText(
                    this@AsignarComponentesActivity,
                    "Guardado local, pero no se pudo sincronizar con el servidor. Revisa tu conexión e intenta de nuevo.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun mostrarAlertaExito(mensaje: String) {
        binding.txtMensajeAlertaExito.text = mensaje
        binding.cardAlertaExito.alpha = 0f
        binding.cardAlertaExito.visibility = View.VISIBLE
        binding.cardAlertaExito.animate().alpha(1f).setDuration(200).start()
        binding.btnCerrarAlertaExito.setOnClickListener {
            binding.cardAlertaExito.visibility = View.GONE
        }
        binding.cardAlertaExito.postDelayed({
            if (!isFinishing && !isDestroyed) {
                binding.cardAlertaExito.animate().alpha(0f).setDuration(250).withEndAction {
                    binding.cardAlertaExito.visibility = View.GONE
                }.start()
            }
        }, 3500)
    }

    private fun cargarAsignacionesGuardadas() {
        val prefs = getSharedPreferences("ASIGNACIONES_PAE", Context.MODE_PRIVATE)
        val cocineras = ManipuladorasManager.obtenerManipuladorasSede(context = this)

        for (serv in listOf("Desayuno", "Almuerzo", "Merienda")) {
            val platoNombre = sessionManager.getPlatoDiaServicio(this, fechaSeleccionada, serv) ?: continue
            val compCache = sessionManager.getPlatoComponentesCache(this, platoNombre)
                ?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
            val componentes = MenuPaeCatalog.obtenerComponentesPorNombre(platoNombre).ifEmpty { compCache }
            val mapa = asignacionesPorServicio.getOrPut(serv) { mutableMapOf<String, ManipuladorasManager.Manipuladora>() }

            for (comp in componentes) {
                val prefKey = "asig_${fechaSeleccionada}_${serv}_"
                var guardado = prefs.getString("$prefKey$comp", null)
                var uidGuardado = prefs.getInt("asig_uid_${fechaSeleccionada}_${serv}_$comp", -1)
                var correoGuardado = prefs.getString("asig_correo_${fechaSeleccionada}_${serv}_$comp", null)

                if (guardado.isNullOrBlank() && uidGuardado <= 0 && correoGuardado.isNullOrBlank()) {
                    // Respaldo si el backend truncó el nombre del componente a 50 caracteres en Turno.nombre_turno
                    val claveCoincidente = prefs.all.keys.firstOrNull { k ->
                        if (!k.startsWith(prefKey)) return@firstOrNull false
                        val compGuardado = k.removePrefix(prefKey)
                        comp.startsWith(compGuardado, ignoreCase = true) || compGuardado.startsWith(comp, ignoreCase = true)
                    }
                    if (claveCoincidente != null) {
                        val compReal = claveCoincidente.removePrefix(prefKey)
                        guardado = prefs.getString(claveCoincidente, null)
                        uidGuardado = prefs.getInt("asig_uid_${fechaSeleccionada}_${serv}_$compReal", -1)
                        correoGuardado = prefs.getString("asig_correo_${fechaSeleccionada}_${serv}_$compReal", null)
                    }
                }

                if (!guardado.isNullOrBlank() || uidGuardado > 0 || !correoGuardado.isNullOrBlank()) {
                    val c = cocineras.firstOrNull {
                        (uidGuardado > 0 && it.idUsuario == uidGuardado) ||
                        (!correoGuardado.isNullOrBlank() && it.correo.equals(correoGuardado, ignoreCase = true)) ||
                        (!guardado.isNullOrBlank() && it.nombre.equals(guardado, ignoreCase = true)) ||
                        (!guardado.isNullOrBlank() && (it.nombre.contains(guardado, ignoreCase = true) || guardado.contains(it.nombre, ignoreCase = true)))
                    } ?: ManipuladorasManager.Manipuladora(
                        id = if (uidGuardado > 0) uidGuardado else 0,
                        nombre = guardado ?: "Manipuladora de alimentos",
                        funcion = "Preparación de alimentos",
                        jornada = serv,
                        activa = true,
                        correo = correoGuardado ?: "",
                        idUsuario = uidGuardado
                    )
                    mapa[comp] = c
                }
            }
        }
    }

    private fun obtenerDescripcionPorPlato(nombre: String?, servicio: String): String {
        val n = nombre?.lowercase() ?: ""
        return when {
            n.contains("huevos revueltos") || n.contains("revueltos") ->
                "Un inicio de día nutritivo para nuestros estudiantes."
            n.contains("pericos") ->
                "Desayuno tradicional alto en proteína para iniciar la jornada escolar."
            servicio == "Desayuno" ->
                "Desayuno escolar balanceado con aporte calórico y vitamínico según normas PAE."
            servicio == "Almuerzo" ->
                "Almuerzo completo con proteína, carbohidrato y nutrientes para el almuerzo escolar."
            else ->
                "Merienda saludable para el refuerzo nutricional de la jornada de la tarde."
        }
    }

    private fun obtenerRecetaPorPlato(nombre: String?): String {
        val n = nombre?.lowercase() ?: ""
        return when {
            n.contains("huevos revueltos") || n.contains("revueltos") ->
                "Cocinar los huevos batidos a fuego suave hasta que estén bien cocidos. Servir con pan integral y papaya lavada, pelada y cortada en cubos."
            n.contains("pericos") ->
                "Picar tomate y cebolla finamente, sofreír a fuego medio, añadir los huevos batidos y revolver suavemente hasta cuajar. Acompañar con arroz blanco y refresco de avena."
            n.contains("pollo") ->
                "Sellar las presas de pollo con cebolla, pimentón y ajo. Cocinar a fuego medio en caldo de verduras durante 30 minutos. Servir con arroz y ensalada fresca."
            n.contains("carne") || n.contains("res") ->
                "Guisar la carne de res con tomate, cebolla, zanahoria y especias a fuego lento durante 45 minutos. Servir con arroz blanco y porción de fruta."
            n.contains("lenteja") || n.contains("lentejas") ->
                "Cocinar las lentejas previamente remojadas con guiso casero y zanahoria picada. Servir caliente con arroz y tajadas de plátano."
            n.contains("frijol") || n.contains("frijoles") ->
                "Cocinar los frijoles con hogao casero hasta que queden tiernos y con buena textura. Servir con arroz blanco y ensalada."
            n.contains("pasta") || n.contains("salsa") ->
                "Cocinar la pasta al dente. Preparar salsa blanca suave a base de leche y mantequilla, mezclar uniformemente y servir caliente."
            n.contains("chocolate") || n.contains("hojaldra") ->
                "Calentar la leche con pastilla de chocolate hasta hervir batiendo para formar espuma. Hornear las hojaldras y servir con fruta fresca."
            else ->
                "Preparar los ingredientes frescos bajo las normas de inocuidad del PAE. Cocinar a fuego controlado y distribuir las porciones balanceadas según la minuta."
        }
    }
}

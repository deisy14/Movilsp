package com.example.movilmanupuladora.ui.manipuladora

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.pasos_preparacion
import com.example.movilmanupuladora.databinding.ActivityPreparacionBinding
import com.example.movilmanupuladora.ui.manipuladora_Jefe.PreparacionEstadoManager
import com.example.movilmanupuladora.utils.NavigationHelper
import com.example.movilmanupuladora.utils.SessionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

class PreparacionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPreparacionBinding
    private var nombrePlatoActual: String = "Menú por asignar"
    private var componenteAsignado: String? = null
    private var idPlatoLocal: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityPreparacionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnVolver.setOnClickListener { finish() }

        val sessionMgr = SessionManager(this)
        componenteAsignado = intent.getStringExtra("componente_seleccionado")
            ?: sessionMgr.getComponenteAsignado(this)

        val platoIntent = intent.getStringExtra("nombre_plato")
        val platoJefa = sessionMgr.getPlatoJefa(this).takeIf { it.isNotBlank() }
        val platoResolver = (platoIntent ?: platoJefa)?.takeIf { it.isNotBlank() }
        idPlatoLocal = intent.getIntExtra("id_plato", -1)

        if (platoResolver.isNullOrBlank()) {
            nombrePlatoActual = "Menú no seleccionado"
            binding.tvMenuPreparacionSub.text = "La jefa aún no ha seleccionado el menú de hoy"
        } else {
            nombrePlatoActual = platoResolver.trim()
                .replace(Regex("(?i)^men[uú]\\s*(?:n[°o.]?\\s*)?\\d*\\s*:\\s*"), "")
                .trim()
                .ifBlank { platoResolver.trim() }
            val nombreFormateado = nombrePlatoActual.split(" ").joinToString(" ") { palabra ->
                palabra.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
            binding.tvMenuPreparacionSub.text = "Menú: $nombreFormateado"
        }

        if (!componenteAsignado.isNullOrBlank()) {
            binding.tvNombrePlatoPreparacion.text = componenteAsignado
        } else {
            binding.tvNombrePlatoPreparacion.text = nombrePlatoActual
        }

        val miNombre = sessionMgr.getUserName() ?: "Manipuladora"
        val miCorreo = sessionMgr.getUserEmail() ?: ""

        val servicioSel = intent.getStringExtra("servicio_seleccionado")?.takeIf { it.isNotBlank() }
        if (!servicioSel.isNullOrBlank()) {
            binding.tvServicioPreparacion.text = "${servicioSel.uppercase()} · PREPARACIÓN"
            binding.tvHorarioPreparacion.text = when {
                servicioSel.contains("almuerzo", ignoreCase = true) -> "11:30 – 13:30"
                servicioSel.contains("merienda", ignoreCase = true) -> "15:00 – 16:00"
                else -> "07:00 – 08:15"
            }
        } else {
            binding.tvHorarioPreparacion.text = "—"
        }

        if (!componenteAsignado.isNullOrBlank()) {
            val estadoActual = PreparacionEstadoManager.obtenerEstado(
                this,
                miNombre,
                componenteAsignado,
                miCorreo
            )
            actualizarVistaEstado(estadoActual)
            binding.tvComponentePreparacion.text = "Componente: $componenteAsignado"
            binding.btnMarcarPreparado.visibility = View.VISIBLE
        } else {
            binding.badgeTurnoPreparacion.text = "Estado: Sin asignación"
            binding.badgeTurnoPreparacion.setBackgroundResource(R.drawable.bg_tag_plato)
            binding.badgeTurnoPreparacion.setTextColor(0xFF64748B.toInt())
            binding.tvComponentePreparacion.text = "Sin componente asignado"
            binding.btnMarcarPreparado.visibility = View.GONE
        }

        binding.btnVerIngredientesPrep.setOnClickListener {
            val intent = Intent(this, IngredientesActivity::class.java).apply {
                putExtra("id_plato", idPlatoLocal)
                putExtra("nombre_plato", nombrePlatoActual)
                putExtra("componente_seleccionado", componenteAsignado)
            }
            startActivity(intent)
        }

        binding.btnMarcarPreparado.setOnClickListener {
            val miNombreClick = sessionMgr.getUserName() ?: "Manipuladora"
            val miCorreoClick = sessionMgr.getUserEmail() ?: ""
            val comp = componenteAsignado ?: "Preparación general"
            val estadoActual = PreparacionEstadoManager.obtenerEstado(this, miNombreClick, comp, miCorreoClick)
            if (estadoActual == PreparacionEstadoManager.ESTADO_FINALIZADA) return@setOnClickListener

            mostrarConfirmacionFinalizarPlato(comp)
        }

        val imgIntent = intent.getIntExtra("id_imagen", -1)
        val imgRes = if (imgIntent > 0) imgIntent else com.example.movilmanupuladora.ui.manipuladora_Jefe.InicioJefaActivity.obtenerImagenPlatoPorNombre(nombrePlatoActual)
        com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
            binding.imgPlatoPreparacion,
            sessionMgr.getPlatoImagenUrlCache(this, nombrePlatoActual),
            imgRes
        )

        cargarPasosDesdeBackend()
    }

    private fun mostrarConfirmacionFinalizarPlato(componente: String) {
        val density = resources.displayMetrics.density
        val card = com.google.android.material.card.MaterialCardView(this).apply {
            radius = 22 * density
            cardElevation = 6 * density
            setCardBackgroundColor(Color.WHITE)
            strokeColor = Color.parseColor("#2B5424")
            strokeWidth = (1.5f * density).toInt()
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (20 * density).toInt(), (20 * density).toInt(), (18 * density).toInt())
        }
        val tvBadge = TextView(this).apply {
            text = "CONFIRMAR PREPARACIÓN"
            setTextColor(Color.parseColor("#2B5424"))
            textSize = 11f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val tvTitle = TextView(this).apply {
            text = "¿Dar por finalizado el plato?"
            setTextColor(Color.parseColor("#1B3317"))
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, (4 * density).toInt(), 0, (8 * density).toInt())
        }
        val tvMsg = TextView(this).apply {
            text = "¿Confirmas que ya terminaste de preparar \"$componente\" ($nombrePlatoActual)? Se guardará en tu historial de preparaciones."
            setTextColor(Color.parseColor("#475569"))
            textSize = 13.5f
            setPadding(0, 0, 0, (18 * density).toInt())
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.END
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(card)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val btnCancelar = com.google.android.material.button.MaterialButton(
            this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, (44 * density).toInt(), 1f).also {
                it.marginEnd = (8 * density).toInt()
            }
            text = "Cancelar"
            isAllCaps = false
            textSize = 13.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#2B5424"))
            strokeColor = android.content.res.ColorStateList.valueOf(Color.parseColor("#2B5424"))
            strokeWidth = (1.5f * density).toInt()
            cornerRadius = (12 * density).toInt()
            setOnClickListener { dialog.dismiss() }
        }
        val btnConfirmar = com.google.android.material.button.MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, (44 * density).toInt(), 1f)
            text = "Sí, finalizar"
            isAllCaps = false
            textSize = 13.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#2B5424"))
            cornerRadius = (12 * density).toInt()
            elevation = 0f
            setOnClickListener {
                dialog.dismiss()
                guardarYActualizarEstado(PreparacionEstadoManager.ESTADO_FINALIZADA)
            }
        }

        btnRow.addView(btnCancelar)
        btnRow.addView(btnConfirmar)
        root.addView(tvBadge)
        root.addView(tvTitle)
        root.addView(tvMsg)
        root.addView(btnRow)
        card.addView(root)
        dialog.show()
    }

    private fun actualizarVistaEstado(estado: String) {
        if (estado == PreparacionEstadoManager.ESTADO_FINALIZADA) {
            binding.badgeTurnoPreparacion.text = "Estado: Finalizada"
            binding.badgeTurnoPreparacion.setBackgroundResource(R.drawable.bg_pill_green)
            binding.badgeTurnoPreparacion.setTextColor(Color.WHITE)
            binding.btnMarcarPreparado.isEnabled = false
            binding.btnMarcarPreparado.isClickable = false
            binding.btnMarcarPreparado.text = "Finalizado ✓"
            binding.btnMarcarPreparado.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E6EDE2"))
            binding.btnMarcarPreparado.setTextColor(Color.parseColor("#2B5424"))
        } else {
            val textoBadge = if (estado == PreparacionEstadoManager.ESTADO_EN_PROCESO) {
                "Estado: En preparación"
            } else {
                "Estado: Pendiente"
            }
            binding.badgeTurnoPreparacion.text = textoBadge
            binding.badgeTurnoPreparacion.setBackgroundResource(R.drawable.bg_pill_yellow)
            binding.badgeTurnoPreparacion.setTextColor(Color.parseColor("#7A5500"))
            binding.btnMarcarPreparado.isEnabled = true
            binding.btnMarcarPreparado.isClickable = true
            binding.btnMarcarPreparado.text = "Finalizar"
            binding.btnMarcarPreparado.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#2B5424"))
            binding.btnMarcarPreparado.setTextColor(Color.WHITE)
        }
    }

    private fun cargarPasosDesdeBackend() {
        binding.layoutCargandoPasos.visibility = View.VISIBLE
        binding.contenedorPasos.visibility = View.GONE
        lifecycleScope.launch {
            try {
                val (resPlatos, response) = coroutineScope {
                    val pDef = if (nombrePlatoActual.isNotBlank()) {
                        async { runCatching { RetrofitClient.apiService.obtenerPlatos() }.getOrNull() }
                    } else null
                    val sDef = async { runCatching { RetrofitClient.apiService.obtenerPasosPreparacion() }.getOrNull() }
                    Pair(pDef?.await(), sDef.await())
                }

                val buscado = normalizarTexto(SessionManager.limpiarPrefijoMenu(nombrePlatoActual))
                val platoMatch = if (resPlatos != null && resPlatos.isSuccessful && !resPlatos.body().isNullOrEmpty()) {
                    resPlatos.body()!!.firstOrNull { p ->
                        val nom = normalizarTexto(SessionManager.limpiarPrefijoMenu(p.nombrePlato.orEmpty()))
                        (idPlatoLocal > 0 && p.idPlato == idPlatoLocal) ||
                            (buscado.isNotBlank() && nom.isNotBlank() && (nom == buscado || nom.contains(buscado) || buscado.contains(nom)))
                    }
                } else null

                if (idPlatoLocal <= 0 && platoMatch != null) {
                    idPlatoLocal = platoMatch.idPlato
                }

                var pasosPlato: List<pasos_preparacion> = if (response != null && response.isSuccessful && !response.body().isNullOrEmpty() && idPlatoLocal > 0) {
                    response.body()!!
                        .filter { it.idPlato == idPlatoLocal }
                        .sortedBy { it.numeroPaso.trim().toIntOrNull() ?: 999 }
                } else {
                    emptyList()
                }

                // Respaldo 1: pasos embebidos en PlatoResponse
                if (pasosPlato.isEmpty() && platoMatch != null && !platoMatch.pasosPreparacion.isNullOrEmpty()) {
                    pasosPlato = platoMatch.pasosPreparacion
                        .filter { !it.descripcionPaso.isNullOrBlank() }
                        .sortedBy { it.numeroPaso?.trim()?.toIntOrNull() ?: 999 }
                        .mapIndexed { idx, p ->
                            pasos_preparacion(
                                idPlato = platoMatch.idPlato,
                                componente = p.componente,
                                numeroPaso = p.numeroPaso ?: (idx + 1).toString(),
                                descripcionPaso = p.descripcionPaso.orEmpty()
                            )
                        }
                }

                // Respaldo 2: receta sugerida por la IA (/api/sugerencias-recetas/)
                if (pasosPlato.isEmpty() && buscado.isNotBlank()) {
                    val sm = SessionManager(this@PreparacionActivity)
                    val idSede = com.example.movilmanupuladora.utils.SedeContratoManager
                        .resolverIdSedeEfectivo(sm)
                        .takeIf { it > 0 } ?: sm.getSedeId().takeIf { it > 0 } ?: 1
                    val fechaHoy = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                        .format(java.util.Date())
                    val ninosReales = com.example.movilmanupuladora.ui.manipuladora_Jefe.AsistenciaManager
                        .obtenerTotalFecha(this@PreparacionActivity, fechaHoy)
                        .takeIf { it > 0 } ?: 1
                    val seccionesAProbar = listOf(1, 2, 3)
                    for (sec in seccionesAProbar) {
                        val sugRes = runCatching {
                            RetrofitClient.apiService.sugerirRecetas(
                                com.example.movilmanupuladora.data.model.SugerenciasRecetasRequest(
                                    idSede = idSede,
                                    ninosPresentes = ninosReales,
                                    idSeccion = sec
                                )
                            )
                        }.getOrNull()
                        val sugerencias = sugRes?.body()?.sugerenciasIaEstructuradas.orEmpty()
                        val sugMatch = sugerencias.firstOrNull { s ->
                            val sNom = normalizarTexto(SessionManager.limpiarPrefijoMenu(s.nombrePlato))
                            sNom.isNotBlank() && (sNom == buscado || sNom.contains(buscado) || buscado.contains(sNom))
                        }
                        val pasosIA = sugMatch?.pasos.orEmpty().filter { it.isNotBlank() }
                        if (pasosIA.isNotEmpty()) {
                            pasosPlato = pasosIA.mapIndexed { idx, txt ->
                                pasos_preparacion(
                                    idPlato = idPlatoLocal.coerceAtLeast(0),
                                    componente = componenteAsignado,
                                    numeroPaso = (idx + 1).toString(),
                                    descripcionPaso = txt.trim()
                                )
                            }
                            break
                        }
                    }
                }

                val compBuscado = normalizarTexto(componenteAsignado.orEmpty())
                val pasosFiltrados = if (compBuscado.isNotEmpty()) {
                    val coincidentes = pasosPlato.filter { paso ->
                        val compPaso = normalizarTexto(extraerComponenteDePaso(paso).orEmpty())
                        compPaso.isNotEmpty() && (compPaso == compBuscado || compPaso.contains(compBuscado) || compBuscado.contains(compPaso))
                    }
                    coincidentes.ifEmpty { pasosPlato }
                } else {
                    pasosPlato
                }
                mostrarPasos(pasosFiltrados)
            } catch (e: Exception) {
                mostrarPasos(emptyList())
            } finally {
                binding.layoutCargandoPasos.visibility = View.GONE
                binding.contenedorPasos.visibility = View.VISIBLE
            }
        }
    }

    private fun extraerComponenteDePaso(paso: pasos_preparacion): String? {
        paso.componente?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val match = Regex("^\\[([^\\]]+)\\]").find(paso.descripcionPaso.trim())
        return match?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun normalizarTexto(texto: String): String {
        val sinTildes = java.text.Normalizer.normalize(texto, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return sinTildes.lowercase().trim()
    }

    private fun mostrarPasos(pasos: List<pasos_preparacion>) {
        binding.tvCantidadPasos.text = if (pasos.size == 1) "1 paso" else "${pasos.size} pasos"
        binding.contenedorPasos.removeAllViews()
        if (pasos.isEmpty()) {
            val tvVacio = android.widget.TextView(this).apply {
                text = "Sin pasos de preparación registrados en el servidor para este plato."
                setTextColor(android.graphics.Color.parseColor("#64748B"))
                textSize = 13.5f
                setPadding(16, 24, 16, 24)
            }
            binding.contenedorPasos.addView(tvVacio)
            return
        }

        for ((index, paso) in pasos.withIndex()) {
            val itemBinding = com.example.movilmanupuladora.databinding.ItemPasoCocinaBinding.inflate(
                layoutInflater,
                binding.contenedorPasos,
                false
            )

            itemBinding.tvNumeroPaso.text = "${index + 1}"

            val descOriginal = paso.descripcionPaso.replaceFirst(Regex("^\\[[^\\]]+\\]\\s*"), "")
            val partes = descOriginal.split(":", limit = 2)
            if (partes.size > 1) {
                itemBinding.tvTituloPaso.text = partes[0].trim()
                itemBinding.tvDescripcionPaso.text = partes[1].trim()
            } else {
                itemBinding.tvTituloPaso.text = "Paso ${index + 1} de cocción"
                itemBinding.tvDescripcionPaso.text = descOriginal
            }

            val tiempoMatch = Regex("(\\d+\\s*(?:min|minutos?|h|horas?|seg))", RegexOption.IGNORE_CASE).find(descOriginal)
            if (tiempoMatch != null) {
                itemBinding.tvTiempoPaso.visibility = View.VISIBLE
                itemBinding.tvTiempoPaso.text = tiempoMatch.value
            } else {
                itemBinding.tvTiempoPaso.visibility = View.GONE
            }

            binding.contenedorPasos.addView(itemBinding.root)
        }
    }

    private fun mostrarDialogoEstadoPreparacion() {
        val opciones = listOf(
            Triple("Por hacer / Pendiente", Color.parseColor("#FEF3C7"), Color.parseColor("#D97706")),
            Triple("En proceso / En preparación ⏳", Color.parseColor("#DBEAFE"), Color.parseColor("#2563EB")),
            Triple("Finalizada / Completada ✓", Color.parseColor("#DCFCE7"), Color.parseColor("#16A34A"))
        )

        val dialogBinding = com.example.movilmanupuladora.databinding.DialogOpcionesJefaBinding.inflate(layoutInflater)
        dialogBinding.txtTituloOpciones.text = "Seleccionar Estado de Preparación"
        dialogBinding.contenedorBotonesOpciones.removeAllViews()

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        for ((index, item) in opciones.withIndex()) {
            val (opcion, bgHex, strokeHex) = item
            val btn = com.google.android.material.button.MaterialButton(this).apply {
                text = opcion
                isAllCaps = false
                setTextColor(strokeHex)
                textSize = 14f
                backgroundTintList = android.content.res.ColorStateList.valueOf(bgHex)
                strokeColor = android.content.res.ColorStateList.valueOf(strokeHex)
                strokeWidth = (1.5 * resources.displayMetrics.density).toInt()
                cornerRadius = (14 * resources.displayMetrics.density).toInt()
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                setPadding((16 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt())

                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (10 * resources.displayMetrics.density).toInt()
                }

                setOnClickListener {
                    dialog.dismiss()
                    ejecutarCambioEstadoPreparacion(index)
                }
            }
            dialogBinding.contenedorBotonesOpciones.addView(btn)
        }

        dialogBinding.btnCancelarOpciones.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90).toInt(),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun ejecutarCambioEstadoPreparacion(index: Int) {
        val nuevoEstado = when (index) {
            0 -> PreparacionEstadoManager.ESTADO_POR_HACER
            1 -> PreparacionEstadoManager.ESTADO_EN_PROCESO
            2 -> PreparacionEstadoManager.ESTADO_FINALIZADA
            else -> PreparacionEstadoManager.ESTADO_POR_HACER
        }
        guardarYActualizarEstado(nuevoEstado)
    }

    private fun ejecutarCambioEstadoDirecto(nuevoEstado: String) {
        val sessionMgr = SessionManager(this)
        val miNombre = sessionMgr.getUserName() ?: "Manipuladora"
        val miCorreo = sessionMgr.getUserEmail() ?: ""
        val comp = componenteAsignado ?: "Preparación general"
        val estadoPrevio = PreparacionEstadoManager.obtenerEstado(this, miNombre, comp, miCorreo)
        if (estadoPrevio == PreparacionEstadoManager.ESTADO_FINALIZADA) return
        guardarYActualizarEstado(nuevoEstado)
    }

    private fun guardarYActualizarEstado(nuevoEstado: String) {
        val sessionMgr = SessionManager(this)
        val miNombre = sessionMgr.getUserName() ?: "Manipuladora"
        val miCorreo = sessionMgr.getUserEmail() ?: ""
        val comp = componenteAsignado ?: "Preparación general"

        PreparacionEstadoManager.guardarEstado(
            context = this,
            persona = miNombre,
            componente = comp,
            estado = nuevoEstado,
            correo = miCorreo
        )

        if (nuevoEstado == PreparacionEstadoManager.ESTADO_FINALIZADA) {
            val servicio = intent.getStringExtra("servicio_seleccionado") ?: ""
            PreparacionEstadoManager.registrarFinalizacionEnHistorial(
                context = this,
                correo = miCorreo,
                persona = miNombre,
                componente = comp,
                plato = nombrePlatoActual,
                servicio = servicio
            )
        }

        actualizarVistaEstado(nuevoEstado)
        if (nuevoEstado == PreparacionEstadoManager.ESTADO_FINALIZADA) {
            lifecycleScope.launch {
                com.example.movilmanupuladora.utils.PreparacionSyncManager.actualizarEstadoEnBackend(
                    this@PreparacionActivity,
                    nuevoEstado,
                    comp
                )
                // El inventario NO se descuenta por componente individual:
                // solo intentamos cerrar el plato completo en el backend (que valida que todos los componentes estén finalizados).
                val idSede = com.example.movilmanupuladora.utils.SedeContratoManager
                    .resolverIdSedeEfectivo(sessionMgr)
                if (idPlatoLocal > 0 && idSede > 0) {
                    val fechaHoy = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                        .format(java.util.Date())
                    val subsPrefs = getSharedPreferences("SUSTITUCIONES_PLATO", MODE_PRIVATE)
                    val prefPrefix = "sub_${fechaHoy}_${idPlatoLocal}_"
                    val sustituciones = mutableMapOf<String, Int>()
                    for ((k, v) in subsPrefs.all) {
                        if (k.startsWith(prefPrefix) && v is Int && v > 0) {
                            sustituciones[k.removePrefix(prefPrefix)] = v
                        }
                    }
                    runCatching {
                        RetrofitClient.apiService.finalizarPlatoCompleto(
                            com.example.movilmanupuladora.data.model.FinalizarPlatoRequest(
                                idPlato = idPlatoLocal,
                                idSede = idSede,
                                fecha = fechaHoy,
                                sustituciones = sustituciones.takeIf { it.isNotEmpty() },
                                forzar = false
                            )
                        )
                    }
                }
            }
        }
        Toast.makeText(this, "Estado actualizado a: $nuevoEstado", Toast.LENGTH_SHORT).show()
    }
}

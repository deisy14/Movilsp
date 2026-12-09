package com.example.movilmanupuladora.ui.manipuladora_Jefe

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.PlatoResponse
import com.example.movilmanupuladora.databinding.BottomSheetMiPreparacionBinding
import com.example.movilmanupuladora.utils.PreparacionSyncManager
import com.example.movilmanupuladora.utils.SessionManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.launch
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Locale

object MiPreparacionBottomSheetHelper {

    fun mostrar(
        activity: AppCompatActivity,
        servicio: String,
        fechaClave: String,
        platoNombre: String,
        componente: String,
        yaFinalizado: Boolean = false,
        onFinalizado: (() -> Unit)? = null
    ) {
        val dialog = BottomSheetDialog(activity)
        val binding = BottomSheetMiPreparacionBinding.inflate(activity.layoutInflater)
        dialog.setContentView(binding.root)

        binding.txtTituloComponenteSheet.text = componente
        binding.txtSubtituloFechaServicioSheet.text = "$servicio, ${formatearFechaBonita(fechaClave)}"

        var marcadoFinalizado = yaFinalizado
        fun aplicarEstadoBoton() {
            if (marcadoFinalizado) {
                binding.btnFinalizarComponenteSheet.setCardBackgroundColor(Color.parseColor("#ECFDF5"))
                binding.txtEstadoFinalizarSheet.text = "¡Se finalizó el componente!"
                binding.txtEstadoFinalizarSheet.setTextColor(Color.parseColor("#15803D"))
            } else {
                binding.btnFinalizarComponenteSheet.setCardBackgroundColor(Color.parseColor("#E2E8F0"))
                binding.txtEstadoFinalizarSheet.text = "Finalizar componente"
                binding.txtEstadoFinalizarSheet.setTextColor(Color.parseColor("#334155"))
            }
        }
        aplicarEstadoBoton()

        binding.btnFinalizarComponenteSheet.setOnClickListener {
            if (!marcadoFinalizado) {
                marcadoFinalizado = true
                aplicarEstadoBoton()
            }
        }

        binding.btnCancelarSheet.setOnClickListener {
            dialog.dismiss()
        }

        binding.btnAceptarSheet.setOnClickListener {
            if (marcadoFinalizado && !yaFinalizado) {
                val sessionMgr = SessionManager(activity)
                val miNombre = sessionMgr.getUserName() ?: "Manipuladora"
                val miCorreo = sessionMgr.getUserEmail() ?: ""
                PreparacionEstadoManager.guardarEstado(
                    context = activity,
                    persona = miNombre,
                    componente = componente,
                    estado = PreparacionEstadoManager.ESTADO_FINALIZADA,
                    correo = miCorreo
                )
                activity.lifecycleScope.launch {
                    PreparacionSyncManager.actualizarEstadoEnBackend(
                        context = activity,
                        componente = componente,
                        nuevoEstado = PreparacionEstadoManager.ESTADO_FINALIZADA
                    )
                    if (platoNombre.isNotBlank()) {
                        PreparacionSyncManager.intentarCerrarPlatoCompleto(activity, platoNombre)
                        PreparacionSyncManager.descontarInventarioPorFinalizacion(
                            context = activity,
                            nombrePlato = platoNombre,
                            componente = componente
                        )
                    }
                    PreparacionSyncManager.sincronizarDesdeBackend(activity, forzar = true)
                    onFinalizado?.invoke()
                }
                Toast.makeText(activity, "Componente finalizado", Toast.LENGTH_SHORT).show()
                onFinalizado?.invoke()
            }
            dialog.dismiss()
        }

        dialog.setOnShowListener {
            val sheet = dialog.findViewById<android.view.View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                val behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            }
        }

        cargarPasosEnSheet(activity, binding, platoNombre, componente)
        dialog.show()
    }

    private fun cargarPasosEnSheet(
        activity: AppCompatActivity,
        binding: BottomSheetMiPreparacionBinding,
        platoNombre: String,
        componente: String
    ) {
        val pasosCache = obtenerPasosDesdeCache(activity, platoNombre, componente)
        if (pasosCache.isNotEmpty()) {
            renderizarPasos(activity, binding.layoutPasosBottomSheet, pasosCache)
            return
        }

        renderizarMensaje(activity, binding.layoutPasosBottomSheet, "Cargando pasos de preparación...")
        activity.lifecycleScope.launch {
            try {
                val res = RetrofitClient.apiService.obtenerPlatos()
                if (res.isSuccessful && !res.body().isNullOrEmpty()) {
                    val busq = SessionManager.limpiarPrefijoMenu(platoNombre).trim().lowercase()
                    val plato = res.body()!!.firstOrNull {
                        val pn = SessionManager.limpiarPrefijoMenu(it.nombrePlato.orEmpty()).trim().lowercase()
                        pn == busq || (pn.length > 4 && (pn.contains(busq) || busq.contains(pn)))
                    }
                    val pasosFiltrados = filtrarPasosComponente(plato?.pasosPreparacion.orEmpty(), componente)
                    if (pasosFiltrados.isNotEmpty()) {
                        renderizarPasos(activity, binding.layoutPasosBottomSheet, pasosFiltrados)
                        return@launch
                    }
                }
            } catch (_: Exception) { }

            renderizarMensaje(
                activity,
                binding.layoutPasosBottomSheet,
                "Preparar $componente siguiendo las normas de inocuidad y las porciones de la minuta PAE."
            )
        }
    }

    private fun obtenerPasosDesdeCache(
        context: Context,
        platoNombre: String,
        componente: String
    ): List<String> {
        return try {
            val prefs = context.getSharedPreferences("CACHE_PLATOS_PAE", Context.MODE_PRIVATE)
            val json = prefs.getString("platos_json", null) ?: return emptyList()
            val type = object : TypeToken<List<PlatoResponse>>() {}.type
            val lista: List<PlatoResponse>? = Gson().fromJson(json, type)
            val busq = SessionManager.limpiarPrefijoMenu(platoNombre).trim().lowercase()
            val plato = lista?.firstOrNull {
                val pn = SessionManager.limpiarPrefijoMenu(it.nombrePlato.orEmpty()).trim().lowercase()
                pn == busq || (pn.length > 4 && (pn.contains(busq) || busq.contains(pn)))
            } ?: return emptyList()
            filtrarPasosComponente(plato.pasosPreparacion.orEmpty(), componente)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun filtrarPasosComponente(
        pasos: List<PlatoResponse.PasoPreparacionItem>,
        componente: String
    ): List<String> {
        val ordenados = pasos
            .filter { !it.descripcionPaso.isNullOrBlank() }
            .sortedBy { it.numeroPaso?.trim()?.toIntOrNull() ?: 999 }
        if (ordenados.isEmpty()) return emptyList()

        val regexComp = Regex("^\\[([^\\]]+)\\]\\s*(.+)$")
        val compBuscado = normalizar(componente)

        val coincidentes = ordenados.mapNotNull { paso ->
            val raw = paso.descripcionPaso.orEmpty().trim()
            val match = regexComp.find(raw)
            val compPaso = normalizar(
                paso.componente?.trim()?.takeIf { it.isNotEmpty() }
                    ?: match?.groupValues?.getOrNull(1).orEmpty()
            )
            val textoLimpio = (match?.groupValues?.getOrNull(2) ?: raw).trim()
            if (compBuscado.isNotEmpty() && compPaso.isNotEmpty() &&
                (compPaso == compBuscado || compPaso.contains(compBuscado) || compBuscado.contains(compPaso))
            ) {
                textoLimpio
            } else {
                null
            }
        }

        if (coincidentes.isNotEmpty()) return coincidentes

        return ordenados.map { paso ->
            val raw = paso.descripcionPaso.orEmpty().trim()
            raw.replaceFirst(Regex("^\\[[^\\]]+\\]\\s*"), "").trim()
        }
    }

    private fun renderizarPasos(context: Context, container: LinearLayout, pasos: List<String>) {
        container.removeAllViews()
        val density = context.resources.displayMetrics.density

        pasos.forEachIndexed { index, texto ->
            val fila = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
                gravity = Gravity.TOP
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = (12 * density).toInt()
                layoutParams = lp
            }

            val badgeBg = GradientDrawable().apply {
                setColor(Color.parseColor("#FEF3C7"))
                cornerRadius = 8f * density
            }

            val tvNum = TextView(context).apply {
                text = "${index + 1}"
                setTextColor(Color.parseColor("#B45309"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = badgeBg
                val size = (26 * density).toInt()
                val lp = LinearLayout.LayoutParams(size, size)
                lp.marginEnd = (12 * density).toInt()
                lp.topMargin = (2 * density).toInt()
                layoutParams = lp
            }

            val tvTexto = TextView(context).apply {
                text = texto
                setTextColor(Color.parseColor("#334155"))
                textSize = 14f
                setLineSpacing(4f * density, 1f)
                includeFontPadding = true
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                    hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                    breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
                }
                setPadding(0, 0, 0, (2 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            }

            fila.addView(tvNum)
            fila.addView(tvTexto)
            container.addView(fila)
        }
    }

    private fun renderizarMensaje(context: Context, container: LinearLayout, msg: String) {
        container.removeAllViews()
        val tv = TextView(context).apply {
            text = msg
            setTextColor(Color.parseColor("#64748B"))
            textSize = 13.5f
        }
        container.addView(tv)
    }

    private fun normalizar(texto: String): String {
        val sinTildes = Normalizer.normalize(texto, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return sinTildes.lowercase().trim()
    }

    private fun formatearFechaBonita(fechaClave: String): String {
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
            val date = sdf.parse(fechaClave) ?: return fechaClave
            val out = SimpleDateFormat("EEEE, d 'de' MMMM", Locale("es", "CO"))
            out.format(date).replaceFirstChar { it.uppercase() }
        } catch (_: Exception) {
            fechaClave
        }
    }
}

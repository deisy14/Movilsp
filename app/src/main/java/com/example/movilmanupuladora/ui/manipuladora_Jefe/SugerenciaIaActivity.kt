package com.example.movilmanupuladora.ui.manipuladora_Jefe

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.DescontarInventarioRequest
import com.example.movilmanupuladora.data.model.IngredienteCalculadoIA
import com.example.movilmanupuladora.data.model.SugerenciaIAItem
import com.example.movilmanupuladora.data.model.SugerenciasRecetasRequest
import com.example.movilmanupuladora.databinding.ActivityAiRecetaBinding
import com.example.movilmanupuladora.utils.SessionManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

class SugerenciaIaActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAiRecetaBinding
    private lateinit var sessionManager: SessionManager

    private var seccionSeleccionadaId: Int = 1 // 1: Desayuno, 2: Almuerzo, 3: Merienda
    private var sugerenciaActual: SugerenciaIAItem? = null
    private var sugerenciasDisponibles: List<SugerenciaIAItem> = emptyList()
    private var indiceSugerenciaActual: Int = 0
    private var ultimaSeccionConsultada: Int = -1
    private var ultimosNinosConsultados: Int = -1
    private var idSedeUsuario: Int = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityAiRecetaBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sessionManager = SessionManager(this)
        idSedeUsuario = sessionManager.getSedeId().takeIf { it > 0 } ?: 1

        val asistenciaHoy = AsistenciaManager.obtenerTotal(this)
        if (asistenciaHoy > 0) {
            binding.etNinosPresentes.setText(asistenciaHoy.toString())
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        configurarSelectorMomentos()
        configurarEventos()

        // Consultar automáticamente la sugerencia inicial con IA
        consultarSugerenciasConIA()
    }

    private fun configurarSelectorMomentos() {
        val secciones = com.example.movilmanupuladora.utils.SedeContratoManager.obtenerSeccionesActivas(this)
        val visDes = secciones.isEmpty() || secciones.contains("Desayuno")
        val visAlm = secciones.contains("Almuerzo")
        val visMer = secciones.contains("Merienda")

        binding.btnMomentoDesayuno.visibility = if (visDes) View.VISIBLE else View.GONE
        binding.btnMomentoAlmuerzo.visibility = if (visAlm) View.VISIBLE else View.GONE
        binding.btnMomentoMerienda.visibility = if (visMer) View.VISIBLE else View.GONE

        if ((seccionSeleccionadaId == 1 && !visDes) ||
            (seccionSeleccionadaId == 2 && !visAlm) ||
            (seccionSeleccionadaId == 3 && !visMer)
        ) {
            seccionSeleccionadaId = when {
                visDes -> 1
                visAlm -> 2
                else -> 3
            }
        }

        actualizarEstiloBotonMomento(binding.btnMomentoDesayuno, seccionSeleccionadaId == 1)
        actualizarEstiloBotonMomento(binding.btnMomentoAlmuerzo, seccionSeleccionadaId == 2)
        actualizarEstiloBotonMomento(binding.btnMomentoMerienda, seccionSeleccionadaId == 3)

        binding.btnMomentoDesayuno.setOnClickListener {
            seccionSeleccionadaId = 1
            actualizarEstilosMomentos()
            consultarSugerenciasConIA()
        }

        binding.btnMomentoAlmuerzo.setOnClickListener {
            seccionSeleccionadaId = 2
            actualizarEstilosMomentos()
            consultarSugerenciasConIA()
        }

        binding.btnMomentoMerienda.setOnClickListener {
            seccionSeleccionadaId = 3
            actualizarEstilosMomentos()
            consultarSugerenciasConIA()
        }
    }

    private fun actualizarEstilosMomentos() {
        actualizarEstiloBotonMomento(binding.btnMomentoDesayuno, seccionSeleccionadaId == 1)
        actualizarEstiloBotonMomento(binding.btnMomentoAlmuerzo, seccionSeleccionadaId == 2)
        actualizarEstiloBotonMomento(binding.btnMomentoMerienda, seccionSeleccionadaId == 3)
    }

    private fun actualizarEstiloBotonMomento(btn: MaterialButton, activo: Boolean) {
        if (activo) {
            btn.setBackgroundColor(Color.parseColor("#F4B41F"))
            btn.setTextColor(Color.parseColor("#1E293B"))
            btn.strokeWidth = 0
        } else {
            btn.setBackgroundColor(Color.TRANSPARENT)
            btn.setTextColor(Color.parseColor("#64748B"))
            btn.strokeColor = android.content.res.ColorStateList.valueOf(Color.parseColor("#CBD5E1"))
            btn.strokeWidth = 2
        }
    }

    private fun configurarEventos() {
        binding.btnVolver.setOnClickListener {
            finish()
        }

        binding.btnGenerarIA.setOnClickListener {
            val ninosActual = binding.etNinosPresentes.text.toString().trim().toIntOrNull() ?: 200
            if (sugerenciasDisponibles.size > 1 &&
                ultimaSeccionConsultada == seccionSeleccionadaId &&
                ultimosNinosConsultados == ninosActual
            ) {
                indiceSugerenciaActual = (indiceSugerenciaActual + 1) % sugerenciasDisponibles.size
                mostrarSugerenciaEnPantalla(
                    sugerenciasDisponibles[indiceSugerenciaActual],
                    ninosActual,
                    indiceSugerenciaActual + 1,
                    sugerenciasDisponibles.size
                )
            } else {
                consultarSugerenciasConIA()
            }
        }

        binding.btnConfirmarDescuento.setOnClickListener {
            confirmarYDescontarDeInventario()
        }

        binding.btnIrARedactar.setOnClickListener {
            try {
                val intent = Intent(this, RedactarRecetaActivity::class.java)
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Redacción manual de recetas", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun consultarSugerenciasConIA() {
        val ninosTexto = binding.etNinosPresentes.text.toString().trim()
        val ninos = ninosTexto.toIntOrNull() ?: 200

        binding.layoutCargandoIA.visibility = View.VISIBLE
        binding.layoutResultadoIA.visibility = View.GONE
        binding.btnGenerarIA.isEnabled = false

        lifecycleScope.launch {
            try {
                val request = SugerenciasRecetasRequest(
                    idSede = idSedeUsuario,
                    ninosPresentes = ninos,
                    idSeccion = seccionSeleccionadaId,
                    preferencia = ""
                )

                val response = RetrofitClient.apiService.sugerirRecetas(request)

                binding.layoutCargandoIA.visibility = View.GONE
                binding.btnGenerarIA.isEnabled = true

                if (response.isSuccessful && response.body() != null) {
                    val body = response.body()!!
                    val sugerencias = body.sugerenciasIaEstructuradas.orEmpty()
                    val pae = body.platosEstipuladosPae.orEmpty()
                    val listaFinal = if (sugerencias.isNotEmpty()) sugerencias else pae

                    if (listaFinal.isNotEmpty()) {
                        sugerenciasDisponibles = listaFinal
                        indiceSugerenciaActual = 0
                        ultimaSeccionConsultada = seccionSeleccionadaId
                        ultimosNinosConsultados = ninos
                        mostrarSugerenciaEnPantalla(
                            listaFinal[0],
                            ninos,
                            1,
                            listaFinal.size
                        )
                    } else {
                        Toast.makeText(
                            this@SugerenciaIaActivity,
                            "No se recibieron propuestas para este momento.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    Toast.makeText(
                        this@SugerenciaIaActivity,
                        "Error del servidor al consultar IA: ${response.code()}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                binding.layoutCargandoIA.visibility = View.GONE
                binding.btnGenerarIA.isEnabled = true
                Toast.makeText(
                    this@SugerenciaIaActivity,
                    "Error de conexión con IA: ${e.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun mostrarSugerenciaEnPantalla(
        sug: SugerenciaIAItem,
        ninos: Int,
        posicion: Int = 1,
        totalPropuestas: Int = 1
    ) {
        sugerenciaActual = sug
        binding.layoutResultadoIA.visibility = View.VISIBLE

        binding.tvNombrePlatoIA.text = sug.nombrePlato
        binding.tvComponentesIA.text = sug.componente

        val momentoBase = when (seccionSeleccionadaId) {
            1 -> "Desayuno"
            3 -> "Merienda"
            else -> "Almuerzo"
        }
        binding.tvChipMomento.text = if (totalPropuestas > 1) {
            "$momentoBase • Propuesta IA $posicion/$totalPropuestas"
        } else {
            "$momentoBase • Coherencia PAE"
        }

        if (sug.viableConInventario) {
            binding.tvBadgeStock.text = "✓ Stock Disponible"
            binding.tvBadgeStock.setTextColor(Color.parseColor("#15803D"))
        } else {
            binding.tvBadgeStock.text = "⚠️ Stock Limitado"
            binding.tvBadgeStock.setTextColor(Color.parseColor("#D97706"))
        }

        binding.tvTituloIngredientes.text = "Ingredientes & Disminución de Inventario ($ninos Niños)"

        // Llenar lista dinámica de ingredientes
        binding.layoutListaIngredientes.removeAllViews()

        for (ing in sug.ingredientes.orEmpty()) {
            val itemLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 10, 0, 10)
            }

            // Fila 1: Nombre y Estado
            val fila1 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val tvNombre = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = ing.nombreIngrediente
                setTextColor(Color.parseColor("#1E293B"))
                textSize = 13f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }

            val tvEstado = TextView(this).apply {
                text = if (ing.alcanza) "✓ Alcanza" else "⚠️ Insuficiente"
                setTextColor(if (ing.alcanza) Color.parseColor("#15803D") else Color.parseColor("#E11D48"))
                textSize = 11f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }

            fila1.addView(tvNombre)
            fila1.addView(tvEstado)
            itemLayout.addView(fila1)

            // Fila 2: Porción por niño y Total para N niños
            if (ing.cantidadPorNino.isNotBlank() || ing.cantidadTotal.isNotBlank()) {
                val tvPorcion = TextView(this).apply {
                    text = "Porción niño: ${ing.cantidadPorNino} | Total para $ninos niños: ${ing.cantidadTotal}"
                    setTextColor(Color.parseColor("#475569"))
                    textSize = 11f
                }
                itemLayout.addView(tvPorcion)

                // Fila 3: Disminución de inventario (Stock actual vs restante proyectado)
                val tvStock = TextView(this).apply {
                    text = "Stock bodega: ${ing.stockActual} ${ing.unidad}  ➔  Quedarán: ${ing.stockRestanteProyectado} ${ing.unidad} (-${ing.cantidadTotalValor} ${ing.unidad})"
                    setTextColor(Color.parseColor("#0369A1"))
                    textSize = 11f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                itemLayout.addView(tvStock)
            }

            // Separador tenue
            val separador = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    1
                ).apply { setMargins(0, 8, 0, 0) }
                setBackgroundColor(Color.parseColor("#F1F5F9"))
            }
            itemLayout.addView(separador)

            binding.layoutListaIngredientes.addView(itemLayout)
        }

        // Llenar pasos de preparación / receta sugerida por la IA
        val pasos = sug.pasos.orEmpty().filter { it.isNotBlank() }
        binding.layoutListaPasosIA.removeAllViews()
        if (pasos.isNotEmpty()) {
            binding.cardPasosRecetaIA.visibility = View.VISIBLE
            pasos.forEachIndexed { index, paso ->
                val pasoRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 8, 0, 8)
                }

                val tvNumero = TextView(this).apply {
                    text = "${index + 1}."
                    setTextColor(Color.parseColor("#B45309"))
                    textSize = 13f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = 12 }
                }

                val tvPaso = TextView(this).apply {
                    text = paso
                    setTextColor(Color.parseColor("#334155"))
                    textSize = 13f
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                }

                pasoRow.addView(tvNumero)
                pasoRow.addView(tvPaso)
                binding.layoutListaPasosIA.addView(pasoRow)
            }
        } else {
            binding.cardPasosRecetaIA.visibility = View.GONE
        }
    }

    private fun confirmarYDescontarDeInventario() {
        val sug = sugerenciaActual ?: return
        val ninosTexto = binding.etNinosPresentes.text.toString().trim()
        val ninos = ninosTexto.toIntOrNull() ?: 200

        AlertDialog.Builder(this)
            .setTitle("Confirmar Preparación")
            .setMessage("¿Deseas registrar este menú para $ninos niños y descontar automáticamente los ingredientes de la bodega?")
            .setPositiveButton("Sí, Descontar") { _, _ ->
                ejecutarDescuentoEnBackend(sug, ninos)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun ejecutarDescuentoEnBackend(sug: SugerenciaIAItem, ninos: Int) {
        binding.btnConfirmarDescuento.isEnabled = false
        binding.btnConfirmarDescuento.text = "Descontando de bodega..."

        lifecycleScope.launch {
            val animJob = com.example.movilmanupuladora.utils.ButtonLoadingHelper.iniciarAnimacionPuntos(
                this, binding.btnConfirmarDescuento, "Descontando de bodega..."
            )
            try {
                val req = DescontarInventarioRequest(
                    idSede = idSedeUsuario,
                    idPlato = sug.idPlato,
                    nombrePlato = sug.nombrePlato,
                    ninosPresentes = ninos,
                    ingredientes = sug.ingredientes
                )

                val res = RetrofitClient.apiService.descontarInventario(req)

                animJob.cancel()
                binding.btnConfirmarDescuento.isEnabled = true
                binding.btnConfirmarDescuento.text = "✓ Confirmar Menú y Descontar de Bodega"

                if (res.isSuccessful && res.body() != null) {
                    val body = res.body()!!
                    val detalle = body.descuentos.joinToString("\n") { d ->
                        "• ${d.ingrediente}: se descontaron ${d.cantidadDescontada} ${d.unidad} (Quedan: ${d.stockRestante} ${d.unidad})"
                    }

                    AlertDialog.Builder(this@SugerenciaIaActivity)
                        .setTitle("¡Inventario Descontado con Éxito!")
                        .setMessage("${body.mensaje}\n\n$detalle")
                        .setPositiveButton("Aceptar") { _, _ ->
                            setResult(RESULT_OK)
                            finish()
                        }
                        .show()
                } else {
                    Toast.makeText(
                        this@SugerenciaIaActivity,
                        "Error al descontar inventario: ${res.code()}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                animJob.cancel()
                binding.btnConfirmarDescuento.isEnabled = true
                binding.btnConfirmarDescuento.text = "✓ Confirmar Menú y Descontar de Bodega"
                Toast.makeText(
                    this@SugerenciaIaActivity,
                    "Error de conexión: ${e.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}

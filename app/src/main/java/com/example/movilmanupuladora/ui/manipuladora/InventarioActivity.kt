package com.example.movilmanupuladora.ui.manipuladora

import android.graphics.Color
import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.databinding.ActivityInventarioBinding
import com.example.movilmanupuladora.ui.manipuladora_Jefe.ProductoAdmin
import com.example.movilmanupuladora.utils.NavigationHelper
import com.example.movilmanupuladora.utils.SessionManager
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class InventarioActivity : AppCompatActivity() {

    private lateinit var binding: ActivityInventarioBinding
    private lateinit var adapter: ProductoManipuladoraAdapter

    private val listaProductosAdmin = mutableListOf<ProductoAdmin>()
    private var categoriaFiltroActiva: String? = null
    private var ultimaCargaMs: Long = 0L
    @Volatile
    private var cargandoEnCurso: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityInventarioBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { vista, insets ->
            val barras = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            vista.setPadding(barras.left, barras.top, barras.right, 0)
            insets
        }

        NavigationHelper.setupStickyTopBar(this, binding.main, lifecycleScope)

        configurarRecyclerView()
        configurarBotonesCategorias()
        configurarFiltrosResumen()
        configurarBarraNavegacion()

        cargarDatosDesdeServidor()
    }

    override fun onResume() {
        super.onResume()
        if (System.currentTimeMillis() - ultimaCargaMs > 60_000L) {
            cargarDatosDesdeServidor()
        }
    }

    private fun configurarRecyclerView() {
        adapter = ProductoManipuladoraAdapter(listaProductosAdmin)
        binding.rvProductosAdmin.layoutManager = LinearLayoutManager(this)
        binding.rvProductosAdmin.adapter = adapter
        actualizarResumenYBotones()
        actualizarTextoConteo()
    }

    private fun actualizarResumenYBotones() {
        val total = listaProductosAdmin.size
        val disponibles = listaProductosAdmin.count { it.cantidad > 0.0 }
        val agotados = total - disponibles

        binding.txtTotalInventario?.text = total.toString()
        binding.txtDisponiblesInventario?.text = disponibles.toString()
        binding.txtAgotadosInventario?.text = agotados.toString()

        binding.txtInsumosRegistrados?.text = "$total insumos registrados por administración"
        binding.txtConteoProductos?.text = "$total registrados"
        renderizarCategoriasAmarillas()
    }

    private fun configurarBotonesCategorias() {
        renderizarCategoriasAmarillas()
    }

    private fun renderizarCategoriasAmarillas() {
        val contenedor = binding.contenedorCategoriasAmarillas
        contenedor.removeAllViews()

        val categoriasReales = listaProductosAdmin
            .groupBy { it.categoria.ifBlank { "Otros" } }
            .entries
            .sortedByDescending { it.value.size }
            .map { it.key to it.value.size }

        val chips = mutableListOf<Pair<String?, Int>>()
        chips.add(null to listaProductosAdmin.size)
        chips.addAll(categoriasReales)

        for ((catNombre, _) in chips) {
            val esActiva = (catNombre == categoriaFiltroActiva)
            val card = MaterialCardView(this).apply {
                radius = dpToPx(14f).toFloat()
                cardElevation = dpToPx(1f).toFloat()
                strokeWidth = dpToPx(1.5f)
                strokeColor = Color.parseColor(if (esActiva) "#D97706" else "#F5B81F")
                setCardBackgroundColor(Color.parseColor(if (esActiva) "#F5B81F" else "#FFFFFF"))
                isClickable = true
                isFocusable = true
                val lp = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.marginEnd = dpToPx(8f)
                layoutParams = lp
            }

            val fila = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dpToPx(14f), dpToPx(8f), dpToPx(14f), dpToPx(8f))
            }

            val tvNombre = android.widget.TextView(this).apply {
                text = catNombre ?: "Todas"
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor(if (esActiva) "#FFFFFF" else "#1E293B"))
            }

            fila.addView(tvNombre)
            card.addView(fila)

            card.setOnClickListener {
                if (catNombre == null || categoriaFiltroActiva == catNombre) {
                    categoriaFiltroActiva = null
                    adapter.filtrarPorCategoria(null)
                    binding.txtTituloSeccionProductos.text = "Insumos en Bodega"
                } else {
                    categoriaFiltroActiva = catNombre
                    adapter.filtrarPorCategoria(catNombre)
                    binding.txtTituloSeccionProductos.text = "Categoría: $catNombre"
                }
                renderizarCategoriasAmarillas()
                actualizarTextoConteo()
            }

            contenedor.addView(card)
        }
    }

    private fun configurarFiltrosResumen() {
        findViewById<View>(R.id.cardTotalInventario)?.setOnClickListener {
            categoriaFiltroActiva = null
            renderizarCategoriasAmarillas()
            adapter.actualizarLista(listaProductosAdmin)
            binding.txtTituloSeccionProductos.text = "Insumos en Bodega"
            actualizarTextoConteo()
        }
        findViewById<View>(R.id.cardDisponiblesInventario)?.setOnClickListener {
            categoriaFiltroActiva = null
            renderizarCategoriasAmarillas()
            val disponibles = listaProductosAdmin.filter { it.cantidad > 0.0 }
            adapter.actualizarLista(disponibles)
            binding.txtTituloSeccionProductos.text = "Insumos Disponibles"
            actualizarTextoConteo()
        }
        findViewById<View>(R.id.cardAgotadosInventario)?.setOnClickListener {
            categoriaFiltroActiva = null
            renderizarCategoriasAmarillas()
            val agotados = listaProductosAdmin.filter { it.cantidad <= 0.0 }
            adapter.actualizarLista(agotados)
            binding.txtTituloSeccionProductos.text = "Insumos Agotados"
            actualizarTextoConteo()
        }
    }

    private fun actualizarTextoConteo() {
        val total = adapter.itemCount
        binding.txtConteoProductos.text = "$total registrados"
    }

    private fun configurarBarraNavegacion() {
        NavigationHelper.setupBarraNavegacion(
            this,
            binding.barraNavegacion,
            NavigationHelper.Tab.INVENTARIO
        )
    }

    private fun cargarDatosDesdeServidor() {
        if (cargandoEnCurso) return
        cargandoEnCurso = true
        ultimaCargaMs = System.currentTimeMillis()
        if (listaProductosAdmin.isEmpty()) {
            binding.layoutCargandoInventario.visibility = View.VISIBLE
            binding.rvProductosAdmin.visibility = View.GONE
        }
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                SessionManager.getToken(this@InventarioActivity)
                val idSedeActual = SessionManager(this@InventarioActivity).getSedeId().takeIf { it > 0 }

                val ingDef = async { runCatching { RetrofitClient.apiService.obtenerIngredientes() }.getOrNull() }
                val invDef = async { runCatching { RetrofitClient.apiService.obtenerInventario(idSede = idSedeActual) }.getOrNull() }
                val catDef = async { runCatching { RetrofitClient.apiService.obtenerCategoriasInventario() }.getOrNull() }
                val uniDef = async { runCatching { RetrofitClient.apiService.obtenerUnidadesMedida() }.getOrNull() }

                val ingRes = ingDef.await()
                val invRes = invDef.await()
                val catRes = catDef.await()
                val uniRes = uniDef.await()

                val mapIngredientes = if (ingRes != null && ingRes.isSuccessful && !ingRes.body().isNullOrEmpty()) {
                    ingRes.body()!!.associateBy { it.obtenerIdReal() }
                } else {
                    emptyMap()
                }

                val mapCategorias = if (catRes != null && catRes.isSuccessful && !catRes.body().isNullOrEmpty()) {
                    catRes.body()!!.associate { it.idCategoriaInventario to it.nombreCategoria.trim() }
                } else {
                    emptyMap()
                }

                val mapUnidades = if (uniRes != null && uniRes.isSuccessful && !uniRes.body().isNullOrEmpty()) {
                    uniRes.body()!!.associate {
                        it.idUnidadMedida to (it.abreviatura?.takeIf { a -> a.isNotBlank() } ?: it.nombreUnidad)
                    }
                } else {
                    emptyMap()
                }

                val listaServidor = mutableListOf<ProductoAdmin>()
                if (invRes != null && invRes.isSuccessful && !invRes.body().isNullOrEmpty()) {
                    val sedeIdActual = SessionManager(this@InventarioActivity).getSedeId().takeIf { it > 0 }
                    val haySedeEnItems = invRes.body()!!.any { (it.idSede ?: it.sede) != null }
                    val itemsFiltrados = invRes.body()!!.filter { inv ->
                        val invSedeId = inv.idSede ?: inv.sede
                        sedeIdActual == null || !haySedeEnItems || invSedeId == sedeIdActual
                    }
                    for (inv in itemsFiltrados) {
                        val stockServidor = inv.cantidadActual?.toDoubleOrNull()
                            ?: inv.cantidad
                            ?: 0.0

                        val idReal = inv.obtenerIdReal()
                        val idIng = inv.obtenerIdIngredienteReal()
                        val ing = idIng?.let { mapIngredientes[it] }

                        val nombre = ing?.obtenerNombreReal()
                            ?.takeIf { it.isNotBlank() }
                            ?: inv.nombreIngrediente?.takeIf { it.isNotBlank() }
                            ?: inv.nombre?.takeIf { it.isNotBlank() }
                            ?: "Insumo #${idIng ?: idReal}"

                        val catId = ing?.obtenerCategoriaReal()
                        val catNombre = (catId?.let { mapCategorias[it] })
                            ?: when (catId) {
                                2, 7 -> "Lácteos"
                                4 -> "Granos"
                                5 -> "Verduras"
                                else -> "Otros"
                            }

                        val unidId = inv.obtenerIdUnidadReal() ?: ing?.obtenerUnidadReal()
                        val unidadStr = (unidId?.let { mapUnidades[it] })
                            ?: when (unidId) {
                                1 -> "kg"
                                2, 8 -> "L"
                                3 -> "u"
                                else -> "kg"
                            }

                        listaServidor.add(
                            ProductoAdmin(
                                id = idReal,
                                idInventario = idReal,
                                idIngrediente = idIng,
                                nombre = nombre,
                                cantidad = stockServidor,
                                unidadMedida = unidadStr,
                                categoria = catNombre,
                                descripcion = ing?.descripcion ?: "",
                                imagenRes = R.drawable.ic_food,
                                imagenUrl = ing?.imagenIngrediente?.takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }

                withContext(Dispatchers.Main) {
                    listaProductosAdmin.clear()
                    listaProductosAdmin.addAll(listaServidor)
                    actualizarResumenYBotones()
                    adapter.actualizarLista(listaProductosAdmin)
                    if (categoriaFiltroActiva != null) {
                        adapter.filtrarPorCategoria(categoriaFiltroActiva)
                    }
                    actualizarTextoConteo()
                    binding.layoutCargandoInventario.visibility = View.GONE
                    binding.rvProductosAdmin.visibility = View.VISIBLE
                }

            } catch (e: Exception) {
                android.util.Log.e("INVENTARIO_SYNC_MANI", "Error al sincronizar inventario: ${e.message}")
                withContext(Dispatchers.Main) {
                    binding.layoutCargandoInventario.visibility = View.GONE
                    binding.rvProductosAdmin.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun dpToPx(dp: Float): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}

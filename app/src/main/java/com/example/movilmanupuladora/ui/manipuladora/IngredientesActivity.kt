package com.example.movilmanupuladora.ui.manipuladora

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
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
import com.example.movilmanupuladora.data.model.Ingrediente
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody

class IngredientesActivity : AppCompatActivity() {

    private data class IngredienteUiItem(
        val idIngrediente: Int,
        val nombre: String,
        val cantidadTexto: String,
        val imagenUrl: String? = null,
        val grupoSustitucion: String? = null
    )

    private var listaIngredientesGlobal = listOf<IngredienteUiItem>()
    private var catalogoIngredientesBackend = listOf<Ingrediente>()
    private var idPlatoActual: Int = -1
    private var nombrePlatoActual: String = "Menú por asignar"
    private var componenteActual: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        setContentView(R.layout.activity_ingredientes)

        // Barras del sistema
        val main = findViewById<View>(R.id.main)
        main?.let { vMain ->
            ViewCompat.setOnApplyWindowInsetsListener(vMain) { v, insets ->
                val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
                insets
            }
        }

        // Botón volver
        findViewById<View>(R.id.btnVolver)?.setOnClickListener {
            finish()
        }

        // Mostrar nombre del plato y componente si viene del intent o sesión
        val sessionMgr = com.example.movilmanupuladora.utils.SessionManager(this)
        nombrePlatoActual = intent.getStringExtra("nombre_plato")?.takeIf { it.isNotBlank() }
            ?: sessionMgr.getPlatoJefa(this).takeIf { it.isNotBlank() }
            ?: "Menú por asignar"
        val nombrePlato = nombrePlatoActual
        idPlatoActual = intent.getIntExtra("id_plato", sessionMgr.getPlatoJefaId(this))
        componenteActual = intent.getStringExtra("componente_seleccionado")?.takeIf { it.isNotBlank() }
            ?: sessionMgr.getComponenteAsignado(this)
        val componenteSeleccionado = componenteActual

        val prim = com.example.movilmanupuladora.ui.manipuladora_Jefe.AsistenciaManager.obtenerPrimaria(this)
        val sec = com.example.movilmanupuladora.ui.manipuladora_Jefe.AsistenciaManager.obtenerSecundaria(this)
        val tot = com.example.movilmanupuladora.ui.manipuladora_Jefe.AsistenciaManager.obtenerManana(this)
            .takeIf { it > 0 } ?: (prim + sec)
        findViewById<TextView>(R.id.tvRacionesIngredientes)?.text =
            if (tot > 0) "$tot raciones" else "— raciones"
        findViewById<TextView>(R.id.tvDesgloseIngredientes)?.text =
            if (prim > 0 || sec > 0) "Prim: $prim · Sec: $sec" else "Prim: — · Sec: —"

        val tvNombrePlato = findViewById<TextView>(R.id.tvNombrePlatoIngredientes)
        val nombreFormateado = nombrePlato.split(" ").joinToString(" ") { palabra ->
            palabra.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        tvNombrePlato?.text = nombreFormateado

        val tvComponenteSubtitulo = findViewById<TextView>(R.id.tvComponenteSubtitulo)
        if (!componenteSeleccionado.isNullOrBlank()) {
            val compFormateado = componenteSeleccionado.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase() else it.toString()
            }
            tvComponenteSubtitulo?.text = "Componente: $compFormateado • Insumos y sazón"
            tvComponenteSubtitulo?.visibility = View.VISIBLE
        } else {
            tvComponenteSubtitulo?.visibility = View.GONE
        }

        // Asignar imagen adecuada según el plato
        val imgPlato = findViewById<android.widget.ImageView>(R.id.imgPlatoIngredientes)
        val imgRes = when {
            nombrePlato.contains("bandeja", ignoreCase = true) -> R.drawable.plato1
            nombrePlato.contains("frijol", ignoreCase = true) -> R.drawable.plato2
            nombrePlato.contains("chocolate", ignoreCase = true) -> R.drawable.plato3
            nombrePlato.contains("huevo", ignoreCase = true) -> R.drawable.plato4
            nombrePlato.contains("pollo", ignoreCase = true) -> R.drawable.plato5
            nombrePlato.contains("arroz", ignoreCase = true) -> R.drawable.plato6
            else -> R.drawable.plato7
        }
        imgPlato?.setImageResource(imgRes)

        // Botón continuar a preparación
        val btnContinuarPreparacion = findViewById<Button>(R.id.btnContinuarPreparacion)
        btnContinuarPreparacion?.setOnClickListener {
            val intent = Intent(this, PreparacionActivity::class.java).apply {
                putExtra("nombre_plato", nombrePlato)
                putExtra("id_plato", intent.getIntExtra("id_plato", -1))
                putExtra("componente_seleccionado", componenteSeleccionado)
            }
            startActivity(intent)
        }

        // Cargar ingredientes desde el backend
        cargarIngredientes()
    }

    private fun cargarIngredientes() {
        val layoutCargando = findViewById<View>(R.id.layoutCargandoIngredientes)
        val layoutContenido = findViewById<View>(R.id.layoutContenidoIngredientes)
        layoutCargando?.visibility = View.VISIBLE
        layoutContenido?.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val sessionMgr = com.example.movilmanupuladora.utils.SessionManager(this@IngredientesActivity)
                com.example.movilmanupuladora.utils.SessionManager.getToken(this@IngredientesActivity)

                if (idPlatoActual <= 0 && nombrePlatoActual.isNotBlank()) {
                    val resPlatos = runCatching { RetrofitClient.apiService.obtenerPlatos() }.getOrNull()
                    if (resPlatos != null && resPlatos.isSuccessful && !resPlatos.body().isNullOrEmpty()) {
                        val buscado = com.example.movilmanupuladora.utils.SessionManager
                            .limpiarPrefijoMenu(nombrePlatoActual).lowercase().trim()
                        idPlatoActual = resPlatos.body()!!.firstOrNull { p ->
                            val pn = com.example.movilmanupuladora.utils.SessionManager
                                .limpiarPrefijoMenu(p.nombrePlato ?: "").lowercase().trim()
                            pn == buscado || (pn.length > 4 && (pn.contains(buscado) || buscado.contains(pn)))
                        }?.idPlato ?: -1
                    }
                }

                val idSede = com.example.movilmanupuladora.utils.SedeContratoManager.resolverIdSedeEfectivo(sessionMgr)
                    .takeIf { it > 0 }
                val fechaHoy = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                    .format(java.util.Date())

                val allIngRes = runCatching { RetrofitClient.apiService.obtenerIngredientes() }.getOrNull()
                catalogoIngredientesBackend = allIngRes?.body().orEmpty()
                val imgsPorId = catalogoIngredientesBackend
                    .associate { it.obtenerIdReal() to it.imagenIngrediente?.takeIf { u -> u.isNotBlank() } }

                if (idPlatoActual > 0) {
                    val calcRes = runCatching {
                        RetrofitClient.apiService.calcularIngredientesPlato(
                            idPlato = idPlatoActual,
                            idSede = idSede,
                            fecha = fechaHoy,
                            componente = componenteActual
                        )
                    }.getOrNull()

                    val body = calcRes?.body()
                    if (calcRes != null && calcRes.isSuccessful && body != null && body.ingredientes.isNotEmpty()) {
                        if (body.totalNinos > 0) {
                            findViewById<TextView>(R.id.tvRacionesIngredientes)?.text = "${body.totalNinos} raciones"
                        }
                        listaIngredientesGlobal = body.ingredientes.map { item ->
                            val cant = item.cantidadDescontar?.takeIf { it.isNotBlank() && it != "0.00" }
                            val unidad = item.unidadInventario?.trim().orEmpty()
                            val textoCant = when {
                                cant != null && unidad.isNotBlank() -> "$cant $unidad"
                                cant != null -> cant
                                else -> "Según receta"
                            }
                            IngredienteUiItem(
                                idIngrediente = item.idIngrediente,
                                nombre = item.nombreIngrediente.ifBlank { "Ingrediente" },
                                cantidadTexto = textoCant,
                                imagenUrl = item.imagenIngrediente?.takeIf { it.isNotBlank() }
                                    ?: imgsPorId[item.idIngrediente],
                                grupoSustitucion = item.grupoSustitucion?.takeIf { it.isNotBlank() }
                            )
                        }
                        mostrarIngredientes(listaIngredientesGlobal)
                        return@launch
                    }
                }

                if (allIngRes != null && allIngRes.isSuccessful && !allIngRes.body().isNullOrEmpty()) {
                    listaIngredientesGlobal = allIngRes.body()!!.map { ing ->
                        IngredienteUiItem(
                            idIngrediente = ing.obtenerIdReal(),
                            nombre = ing.obtenerNombreReal().ifBlank { "Ingrediente" },
                            cantidadTexto = "Según gramaje",
                            imagenUrl = ing.imagenIngrediente?.takeIf { it.isNotBlank() }
                        )
                    }
                    mostrarIngredientes(listaIngredientesGlobal)
                } else {
                    listaIngredientesGlobal = emptyList()
                    mostrarIngredientes(emptyList())
                }
            } catch (_: Exception) {
                listaIngredientesGlobal = emptyList()
                mostrarIngredientes(emptyList())
            } finally {
                layoutCargando?.visibility = View.GONE
                layoutContenido?.visibility = View.VISIBLE
            }
        }
    }

    private fun mostrarIngredientes(ingredientes: List<IngredienteUiItem>) {
        val contenedor = findViewById<LinearLayout>(R.id.contenedorIngredientes) ?: return
        contenedor.removeAllViews()

        if (ingredientes.isEmpty()) {
            val tvVacio = TextView(this).apply {
                text = "Sin ingredientes registrados en el servidor para este plato."
                setTextColor(android.graphics.Color.parseColor("#64748B"))
                textSize = 13f
                setPadding(16, 24, 16, 24)
            }
            contenedor.addView(tvVacio)
            return
        }

        val density = resources.displayMetrics.density
        val subsPrefs = getSharedPreferences("SUSTITUCIONES_PLATO", MODE_PRIVATE)
        val fechaHoy = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
        val filas = ingredientes.chunked(4)

        for (fila in filas) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = 4f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).also { it.bottomMargin = (10 * density).toInt() }
            }

            for (i in 0 until 4) {
                val ing = fila.getOrNull(i)
                if (ing == null) {
                    val spacer = View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).also {
                            if (i < 3) it.marginEnd = (6 * density).toInt()
                        }
                    }
                    rowLayout.addView(spacer)
                    continue
                }

                val nombreIng = ing.nombre.trim().ifBlank { "Ingrediente" }

                val colCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = android.view.Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).also {
                        if (i < 3) it.marginEnd = (6 * density).toInt()
                    }
                }

                val squareCard = com.google.android.material.card.MaterialCardView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (70 * density).toInt()
                    )
                    radius = 14 * density
                    cardElevation = 1 * density
                    strokeWidth = (1.5f * density).toInt()
                    isClickable = true
                    isFocusable = true
                }

                val boxContent = android.widget.FrameLayout(this).apply {
                    layoutParams = android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }

                val subsPrefs = getSharedPreferences("SUSTITUCIONES_PLATO", MODE_PRIVATE)
                val fechaHoy = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
                val keyReemplazo = "reemp_${fechaHoy}_${idPlatoActual}_${ing.idIngrediente}"
                val idReemplazo = subsPrefs.getInt(keyReemplazo, -1)
                val ingReemplazo = if (idReemplazo > 0) {
                    catalogoIngredientesBackend.firstOrNull { it.obtenerIdReal() == idReemplazo }
                } else null

                val nombreMostrado = ingReemplazo?.obtenerNombreReal()?.takeIf { it.isNotBlank() } ?: nombreIng
                val imagenMostrada = ingReemplazo?.imagenIngrediente?.takeIf { it.isNotBlank() } ?: ing.imagenUrl

                val tvEmoji = TextView(this).apply {
                    text = obtenerIconoIngrediente(nombreMostrado)
                    textSize = 28f
                    gravity = android.view.Gravity.CENTER
                    layoutParams = android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }

                if (!imagenMostrada.isNullOrBlank()) {
                    val imgView = android.widget.ImageView(this).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        layoutParams = android.widget.FrameLayout.LayoutParams(
                            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                            android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    }
                    com.example.movilmanupuladora.utils.ImageLoaderUtil.cargarImagen(
                        imgView,
                        imagenMostrada,
                        R.drawable.plato1
                    )
                    boxContent.addView(imgView)
                } else {
                    boxContent.addView(tvEmoji)
                }

                val tvNombre = TextView(this).apply {
                    text = nombreMostrado
                    setTextColor(android.graphics.Color.parseColor("#1E293B"))
                    textSize = 11.5f
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = android.view.Gravity.CENTER
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding((4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt(), 0)
                }

                val tvCant = TextView(this).apply {
                    text = if (ingReemplazo != null) "Reemplazo · ${ing.cantidadTexto}" else ing.cantidadTexto
                    setTextColor(
                        android.graphics.Color.parseColor(
                            if (ingReemplazo != null) "#D97706" else "#2B5424"
                        )
                    )
                    textSize = 10f
                    gravity = android.view.Gravity.CENTER
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }

                squareCard.setCardBackgroundColor(
                    android.graphics.Color.parseColor(if (ingReemplazo != null) "#FEF7E0" else "#FFFFFF")
                )
                squareCard.strokeColor = android.graphics.Color.parseColor(
                    if (ingReemplazo != null) "#FEF3C7" else "#E2E8F0"
                )

                squareCard.setOnClickListener {
                    mostrarDialogoReemplazarIngrediente(ing, nombreMostrado, ingredientes)
                }

                squareCard.addView(boxContent)
                colCard.addView(squareCard)
                colCard.addView(tvNombre)
                colCard.addView(tvCant)
                rowLayout.addView(colCard)
            }
            contenedor.addView(rowLayout)
        }
    }

    private fun mostrarDialogoReemplazarIngrediente(
        ing: IngredienteUiItem,
        nombreActual: String,
        listaActual: List<IngredienteUiItem>
    ) {
        val opciones = catalogoIngredientesBackend.filter {
            it.obtenerIdReal() > 0 && it.obtenerIdReal() != ing.idIngrediente && it.obtenerNombreReal().isNotBlank()
        }
        if (opciones.isEmpty()) {
            Toast.makeText(this, "No hay otros ingredientes disponibles para reemplazar.", Toast.LENGTH_SHORT).show()
            return
        }

        val density = resources.displayMetrics.density
        val subsPrefs = getSharedPreferences("SUSTITUCIONES_PLATO", MODE_PRIVATE)
        val fechaHoy = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
        val keyReemplazo = "reemp_${fechaHoy}_${idPlatoActual}_${ing.idIngrediente}"

        val card = com.google.android.material.card.MaterialCardView(this).apply {
            radius = 22 * density
            cardElevation = 6 * density
            setCardBackgroundColor(android.graphics.Color.WHITE)
            strokeColor = android.graphics.Color.parseColor("#FEF3C7")
            strokeWidth = (1.5f * density).toInt()
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (18 * density).toInt(), (20 * density).toInt(), (18 * density).toInt())
        }
        val tvSub = TextView(this).apply {
            text = "REEMPLAZAR INGREDIENTE"
            setTextColor(android.graphics.Color.parseColor("#D97706"))
            textSize = 11f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val tvTit = TextView(this).apply {
            text = "Sustituir $nombreActual"
            setTextColor(android.graphics.Color.parseColor("#1B3317"))
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, (4 * density).toInt(), 0, (10 * density).toInt())
        }
        root.addView(tvSub)
        root.addView(tvTit)

        val scroll = android.widget.ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (260 * density).toInt()
            )
        }
        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setView(card)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        for (opt in opciones) {
            val optCard = com.google.android.material.card.MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).also { it.bottomMargin = (6 * density).toInt() }
                radius = 12 * density
                cardElevation = 0f
                setCardBackgroundColor(android.graphics.Color.parseColor("#F8FAFC"))
                strokeColor = android.graphics.Color.parseColor("#E2E8F0")
                strokeWidth = (1 * density).toInt()
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    subsPrefs.edit().putInt(keyReemplazo, opt.obtenerIdReal()).apply()
                    ing.grupoSustitucion?.let { grupo ->
                        subsPrefs.edit().putInt("sub_${fechaHoy}_${idPlatoActual}_$grupo", opt.obtenerIdReal()).apply()
                    }
                    notificarJefaCambioIngrediente(nombreActual, opt.obtenerNombreReal())
                    dialog.dismiss()
                    Toast.makeText(this@IngredientesActivity, "Reemplazado por ${opt.obtenerNombreReal()}", Toast.LENGTH_SHORT).show()
                    mostrarIngredientes(listaActual)
                }
            }
            val tvOpt = TextView(this).apply {
                text = opt.obtenerNombreReal()
                setTextColor(android.graphics.Color.parseColor("#1E293B"))
                textSize = 13.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding((14 * density).toInt(), (10 * density).toInt(), (14 * density).toInt(), (10 * density).toInt())
            }
            optCard.addView(tvOpt)
            listCol.addView(optCard)
        }
        scroll.addView(listCol)
        root.addView(scroll)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { it.topMargin = (12 * density).toInt() }
        }
        val btnOriginal = com.google.android.material.button.MaterialButton(
            this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, (42 * density).toInt(), 1f).also {
                it.marginEnd = (6 * density).toInt()
            }
            text = "Original"
            isAllCaps = false
            textSize = 12.5f
            setTextColor(android.graphics.Color.parseColor("#2B5424"))
            strokeColor = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#2B5424"))
            cornerRadius = (12 * density).toInt()
            setOnClickListener {
                subsPrefs.edit().remove(keyReemplazo).apply()
                dialog.dismiss()
                mostrarIngredientes(listaActual)
            }
        }
        val btnCancelar = com.google.android.material.button.MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, (42 * density).toInt(), 1f)
            text = "Cancelar"
            isAllCaps = false
            textSize = 12.5f
            setTextColor(android.graphics.Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#FEF3C7"))
            cornerRadius = (12 * density).toInt()
            elevation = 0f
            setOnClickListener { dialog.dismiss() }
        }
        btnRow.addView(btnOriginal)
        btnRow.addView(btnCancelar)
        root.addView(btnRow)
        card.addView(root)
        dialog.show()
    }

    private fun notificarJefaCambioIngrediente(original: String, reemplazo: String) {
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val session = com.example.movilmanupuladora.utils.SessionManager(this@IngredientesActivity)
                com.example.movilmanupuladora.utils.SessionManager.getToken(this@IngredientesActivity)
                val compTxt = componenteActual?.takeIf { it.isNotBlank() } ?: nombrePlatoActual
                val manipuladora = session.getUserName()?.takeIf { it.isNotBlank() } ?: "Manipuladora"
                val tituloTxt = "Cambio de ingrediente en $compTxt"
                val mensajeTxt = "$manipuladora reemplazó $original por $reemplazo en la preparación de $nombrePlatoActual."
                val mediaType = "text/plain".toMediaTypeOrNull()
                val tituloPart = tituloTxt.toRequestBody(mediaType)
                val mensajePart = mensajeTxt.toRequestBody(mediaType)
                RetrofitClient.apiService.enviarNotificacion(tituloPart, mensajePart, null)
            }
        }
    }

    private fun obtenerIconoIngrediente(nombre: String): String {
        val n = nombre.lowercase().trim()
        return when {
            n.contains("huevo") -> "🥚"
            n.contains("arroz") -> "🍚"
            n.contains("pollo") -> "🍗"
            n.contains("carne") || n.contains("res") || n.contains("cerdo") -> "🥩"
            n.contains("leche") || n.contains("yogurt") -> "🥛"
            n.contains("queso") || n.contains("cuajada") -> "🧀"
            n.contains("tomate") -> "🍅"
            n.contains("cebolla") -> "🧅"
            n.contains("ajo") -> "🧄"
            n.contains("papa") -> "🥔"
            n.contains("zanahoria") -> "🥕"
            n.contains("aceite") || n.contains("mantequilla") -> "🫒"
            n.contains("sal") || n.contains("azucar") || n.contains("azúcar") -> "🧂"
            n.contains("oregano") || n.contains("orégano") || n.contains("cilantro") || n.contains("espinaca") || n.contains("lechuga") -> "🌿"
            n.contains("frijol") || n.contains("fríjol") || n.contains("lenteja") -> "🫘"
            n.contains("manzana") || n.contains("banano") || n.contains("fruta") -> "🍎"
            n.contains("pan") || n.contains("harina") || n.contains("torta") || n.contains("pasta") -> "🌾"
            n.contains("aji") || n.contains("ají") || n.contains("pimenton") || n.contains("pimentón") -> "🫑"
            else -> "🥣"
        }
    }

    private fun obtenerDescripcionSabor(nombre: String): String {
        val n = nombre.lowercase().trim()
        return when {
            n.contains("sal") -> "Sazón base y realce del sabor tradicional en cocciones y marinados"
            n.contains("oregano") || n.contains("orégano") -> "Especia aromática para sazonar carnes, guisos y dar fragancia"
            n.contains("ajo") -> "Aromatizante y condimento base indispensable para el sofrito criollo"
            n.contains("comino") -> "Condimento aromático tradicional para dar profundidad al sabor de granos y carnes"
            n.contains("color") || n.contains("triguisar") || n.contains("achiote") -> "Aporte de color apetitoso y sabor tradicional para guisos"
            n.contains("pimienta") -> "Toque especiado suave para marinar y despertar los sabores del adobo"
            n.contains("aceite") -> "Materia grasa vegetal para sofreír, dorar y amalgamar sabores"
            n.contains("cebolla") || n.contains("tomate") -> "Base de hortalizas frescas para hogao y sazón de guisos"
            n.contains("canela") -> "Especia dulce aromática para postres y bebidas calientes"
            n.contains("azucar") || n.contains("azúcar") -> "Endulzante medido para balance de sabor"
            n.contains("leche") -> "Lácteo cremoso base para bebidas y preparaciones suaves"
            n.contains("arroz") -> "Cereal de grano entero cocido con toque de ajo y sal"
            n.contains("frijol") || n.contains("fríjol") -> "Leguminosa rica en proteína cocida con hogao criollo"
            n.contains("carne") || n.contains("pollo") -> "Proteína magra marinada con sal, especias y hierbas"
            else -> "Insumo certificado para preparación y sazón con estándar de calidad"
        }
    }
}

package com.example.movilmanupuladora.data.model

import com.google.gson.annotations.SerializedName

data class PlatoResponse(
    @SerializedName("id_plato")
    val idPlato: Int,

    @SerializedName("id_seccion")
    val idSeccion: Int? = null,

    @SerializedName("nombre_seccion", alternate = ["seccion", "seccion_nombre"])
    val nombreSeccion: String? = null,

    @SerializedName("nombre_plato")
    val nombrePlato: String? = null,

    @SerializedName("componente")
    val componente: String? = null,

    @SerializedName("imagen_url")
    val imagenUrl: String? = null,

    @SerializedName("receta_componentes")
    val recetaComponentes: List<RecetaComponenteItem>? = null,

    @SerializedName("pasos_preparacion")
    val pasosPreparacion: List<PasoPreparacionItem>? = null
) {
    data class RecetaComponenteItem(
        @SerializedName("id_receta_componente")
        val idRecetaComponente: Int? = null,
        @SerializedName("id_ingrediente")
        val idIngrediente: Int? = null,
        @SerializedName("nombre_ingrediente", alternate = ["ingrediente_nombre"])
        val nombreIngrediente: String? = null,
        @SerializedName("cantidad")
        val cantidad: Double? = null,
        @SerializedName("base_cantidad")
        val baseCantidad: String? = null,
        @SerializedName("componente")
        val componente: String? = null,
        @SerializedName("grupo_sustitucion")
        val grupoSustitucion: String? = null
    )

    data class PasoPreparacionItem(
        @SerializedName("id")
        val id: Int? = null,
        @SerializedName("componente")
        val componente: String? = null,
        @SerializedName("numero_paso")
        val numeroPaso: String? = null,
        @SerializedName("descripcion_paso", alternate = ["descripcion"])
        val descripcionPaso: String? = null
    )

    // Propiedades de acceso para compatibilidad con código existente
    val nombre: String?
        get() = nombrePlato

    val componentes: String?
        get() = componente
}

data class CalcularIngredientesResponse(
    @SerializedName("id_plato")
    val idPlato: Int = 0,
    @SerializedName("nombre_plato")
    val nombrePlato: String? = null,
    @SerializedName("id_sede")
    val idSede: Int? = null,
    @SerializedName("fecha")
    val fecha: String? = null,
    @SerializedName("total_ninos")
    val totalNinos: Int = 0,
    @SerializedName("ingredientes")
    val ingredientes: List<IngredienteCalculadoBackend> = emptyList()
)

data class IngredienteCalculadoBackend(
    @SerializedName("id_ingrediente")
    val idIngrediente: Int = 0,
    @SerializedName("nombre_ingrediente")
    val nombreIngrediente: String = "",
    @SerializedName("imagen_ingrediente")
    val imagenIngrediente: String? = null,
    @SerializedName("componente")
    val componente: String? = null,
    @SerializedName("grupo_sustitucion")
    val grupoSustitucion: String? = null,
    @SerializedName("id_inventario")
    val idInventario: Int? = null,
    @SerializedName("unidad_inventario")
    val unidadInventario: String? = null,
    @SerializedName("cantidad_descontar")
    val cantidadDescontar: String? = null,
    @SerializedName("cantidad_base")
    val cantidadBase: String? = null
)

data class FinalizarPlatoRequest(
    @SerializedName("id_plato")
    val idPlato: Int,
    @SerializedName("id_sede")
    val idSede: Int,
    @SerializedName("fecha")
    val fecha: String,
    @SerializedName("sustituciones")
    val sustituciones: Map<String, Int>? = null,
    @SerializedName("forzar")
    val forzar: Boolean = false
)

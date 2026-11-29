package com.example.movilmanupuladora.data.model
import com.google.gson.annotations.SerializedName

data class gramaje(
    @SerializedName("id_gramaje") val idGramaje: Int = 0,
    @SerializedName("id_ingrediente") val idIngrediente: Int = 0,
    @SerializedName("id_grado") val idGrado: Int = 0,
    @SerializedName("id_unidad_medida") val idUnidadMedida: Int = 0,
    @SerializedName("cantidad_gramaje") val cantidadGramaje: Double = 0.0,
    @SerializedName("descripcion") val descripcion: String? = null,
    @SerializedName("abreviatura_unidad_medida") val abreviaturaUnidadMedida: String? = null,
    @SerializedName("estado") val estado: String? = null
)

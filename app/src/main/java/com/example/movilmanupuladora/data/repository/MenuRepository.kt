package com.example.movilmanupuladora.data.repository

import com.example.movilmanupuladora.data.api.ApiService
import com.example.movilmanupuladora.data.model.DetallePlato
import com.example.movilmanupuladora.data.model.PlatoResponse
import com.example.movilmanupuladora.data.model.SeccionMenu
import retrofit2.Response

class MenuRepository(private val apiService: ApiService) {

    // Secciones de Menú (ej: Desayuno, Almuerzo, Refrigerio)
    suspend fun obtenerSeccionesMenu(): Response<List<SeccionMenu>> {
        return apiService.obtenerSeccionesMenu()
    }

    suspend fun obtenerSeccionMenuPorId(id: Int): Response<SeccionMenu> {
        return apiService.obtenerSeccionMenuPorId(id)
    }

    // Platos (con su componente: Proteína, Principio, Acompañamiento, etc.)
    suspend fun obtenerPlatos(): Response<List<PlatoResponse>> {
        val prefs = try {
            com.example.movilmanupuladora.SiraeApp.instance
                .getSharedPreferences("CACHE_PLATOS_PAE", android.content.Context.MODE_PRIVATE)
        } catch (_: Exception) { null }
        val gson = com.google.gson.Gson()
        val type = object : com.google.gson.reflect.TypeToken<List<PlatoResponse>>() {}.type

        return try {
            val res = apiService.obtenerPlatosRaw()
            if (res.isSuccessful && res.body() != null) {
                val root = res.body()!!
                val arr = when {
                    root.isJsonArray -> root.asJsonArray
                    root.isJsonObject && root.asJsonObject.has("results") -> root.asJsonObject.getAsJsonArray("results")
                    root.isJsonObject && root.asJsonObject.has("data") -> root.asJsonObject.getAsJsonArray("data")
                    else -> null
                }
                val lista: List<PlatoResponse> = if (arr != null) {
                    gson.fromJson(arr, type) ?: emptyList()
                } else emptyList()

                if (lista.isNotEmpty()) {
                    runCatching {
                        prefs?.edit()?.putString("platos_json", gson.toJson(lista))?.apply()
                        com.example.movilmanupuladora.utils.ImageLoaderUtil.precargarUrls(
                            com.example.movilmanupuladora.SiraeApp.instance,
                            lista.mapNotNull { it.imagenUrl }
                        )
                    }
                }
                Response.success(lista, res.raw())
            } else {
                val cached = leerPlatosCache(prefs, gson, type)
                if (cached != null) Response.success(cached)
                else Response.error(res.code(), res.errorBody() ?: okhttp3.ResponseBody.create(null, ""))
            }
        } catch (_: Exception) {
            val cached = leerPlatosCache(prefs, gson, type)
            if (cached != null) Response.success(cached)
            else Response.error(503, okhttp3.ResponseBody.create(null, ""))
        }
    }

    private fun leerPlatosCache(
        prefs: android.content.SharedPreferences?,
        gson: com.google.gson.Gson,
        type: java.lang.reflect.Type
    ): List<PlatoResponse>? {
        val json = prefs?.getString("platos_json", null) ?: return null
        return try {
            val lista: List<PlatoResponse>? = gson.fromJson(json, type)
            lista?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) { null }
    }

    suspend fun obtenerPlatoPorId(id: Int): Response<PlatoResponse> {
        return apiService.obtenerPlatoPorId(id)
    }

    // Detalle de Platos (porciones, cantidades totales y estado)
    suspend fun obtenerDetallePlatos(): Response<List<DetallePlato>> {
        return apiService.obtenerDetallePlatos()
    }

    suspend fun obtenerDetallePlatoPorId(id: Int): Response<DetallePlato> {
        return apiService.obtenerDetallePlatoPorId(id)
    }

    suspend fun obtenerMenus(): Response<List<com.example.movilmanupuladora.data.model.menus>> {
        return apiService.obtenerMenus()
    }
}

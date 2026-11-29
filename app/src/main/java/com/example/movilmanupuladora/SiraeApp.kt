package com.example.movilmanupuladora

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import com.example.movilmanupuladora.data.api.RetrofitClient
import com.example.movilmanupuladora.data.model.PlatoResponse
import com.example.movilmanupuladora.data.repository.MenuRepository
import com.example.movilmanupuladora.utils.ImageLoaderUtil
import com.example.movilmanupuladora.utils.SessionManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SiraeApp : Application() {

    companion object {
        lateinit var instance: SiraeApp
            private set
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Desactiva el modo oscuro en toda la app para que siempre
        // se mantengan los colores originales y el diseño diseñado
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)

        // Asegurar que el token JWT esté cargado en RetrofitClient desde el arranque
        val token = SessionManager.getToken(this)

        // Precargar en segundo plano el catálogo de platos y sus imágenes desde caché/servidor
        if (!token.isNullOrBlank()) {
            appScope.launch {
                try {
                    val prefs = getSharedPreferences("CACHE_PLATOS_PAE", Context.MODE_PRIVATE)
                    val cachedJson = prefs.getString("platos_json", null)
                    if (!cachedJson.isNullOrBlank()) {
                        val type = object : TypeToken<List<PlatoResponse>>() {}.type
                        val cachedList: List<PlatoResponse>? = Gson().fromJson(cachedJson, type)
                        val urls = cachedList?.mapNotNull { it.imagenUrl }.orEmpty()
                        if (urls.isNotEmpty()) ImageLoaderUtil.precargarUrls(this@SiraeApp, urls)
                    }
                    com.example.movilmanupuladora.ui.manipuladora_Jefe.ManipuladorasManager.cargarDesdeCache(this@SiraeApp)
                    MenuRepository(RetrofitClient.apiService).obtenerPlatos()
                    val sm = SessionManager(this@SiraeApp)
                    com.example.movilmanupuladora.utils.PreparacionSyncManager.sincronizarDesdeBackend(this@SiraeApp)
                    com.example.movilmanupuladora.ui.manipuladora_Jefe.ManipuladorasManager.cargarDesdeBackend(
                        this@SiraeApp,
                        sm.getSedeId().takeIf { it > 0 },
                        sm.getSedeNombre()
                    )
                } catch (_: Exception) { }
            }
        }
    }
}

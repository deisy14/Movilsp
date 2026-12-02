package com.example.movilmanupuladora.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView
import androidx.collection.LruCache
import com.example.movilmanupuladora.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object ImageLoaderUtil {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val maxMemory = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val cacheSize = maxMemory / 8
    private val memoryCache = object : LruCache<String, Bitmap>(cacheSize) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int {
            return bitmap.byteCount / 1024
        }
    }

    private const val MAX_DIMENSION_PX = 480

    fun cargarImagen(imageView: ImageView, url: String?, fallbackRes: Int = 0) {
        val placeholder = if (fallbackRes != 0) fallbackRes else R.drawable.bg_placeholder_plato_ia

        if (url.isNullOrBlank()) {
            imageView.tag = null
            imageView.setImageResource(placeholder)
            return
        }

        val urlOptimizada = optimizarUrlCloudinary(url.trim())

        // 1. Caché L1 en memoria (instantáneo, 0 ms)
        val cached = memoryCache.get(urlOptimizada)
        if (cached != null && !cached.isRecycled) {
            imageView.tag = urlOptimizada
            imageView.setImageBitmap(cached)
            return
        }

        imageView.setImageResource(placeholder)
        imageView.tag = urlOptimizada
        val appContext = imageView.context.applicationContext

        scope.launch {
            try {
                // 2. Caché L2 en disco (sin red, sobrevive cierres de app)
                val cacheFile = obtenerArchivoCache(appContext, urlOptimizada)
                var bitmap = if (cacheFile.exists() && cacheFile.length() > 0L) {
                    decodificarArchivoReducido(cacheFile, MAX_DIMENSION_PX)
                } else null

                // 3. Descarga de red (L3) solo si no estaba en disco
                if (bitmap == null) {
                    val bytes = descargarBytes(urlOptimizada, maxRedirecciones = 3)
                    if (bytes != null && bytes.isNotEmpty()) {
                        bitmap = decodificarBytesReducido(bytes, MAX_DIMENSION_PX)
                        if (bitmap != null) {
                            runCatching { cacheFile.writeBytes(bytes) }
                        }
                    }
                }

                if (bitmap != null) {
                    memoryCache.put(urlOptimizada, bitmap)
                    withContext(Dispatchers.Main) {
                        if (imageView.tag == urlOptimizada) {
                            imageView.setImageBitmap(bitmap)
                        }
                    }
                }
            } catch (_: Exception) { }
        }
    }

    /**
     * Precarga en segundo plano (en lotes de 4) una lista de URLs hacia la caché en disco y memoria
     * para que al entrar a cualquier pantalla las imágenes ya aparezcan instantáneamente.
     */
    fun precargarUrls(context: Context, urls: List<String>) {
        val appContext = context.applicationContext
        val limpias = urls.mapNotNull { it.trim().takeIf { u -> u.isNotEmpty() } }
            .map { optimizarUrlCloudinary(it) }
            .distinct()
        if (limpias.isEmpty()) return

        scope.launch {
            try {
                coroutineScope {
                    for (lote in limpias.chunked(4)) {
                        lote.map { urlOpt ->
                            async {
                                try {
                                    if (memoryCache.get(urlOpt) != null) return@async
                                    val cacheFile = obtenerArchivoCache(appContext, urlOpt)
                                    if (cacheFile.exists() && cacheFile.length() > 0L) {
                                        decodificarArchivoReducido(cacheFile, MAX_DIMENSION_PX)?.let {
                                            memoryCache.put(urlOpt, it)
                                        }
                                        return@async
                                    }
                                    val bytes = descargarBytes(urlOpt, maxRedirecciones = 3)
                                    if (bytes != null && bytes.isNotEmpty()) {
                                        val bmp = decodificarBytesReducido(bytes, MAX_DIMENSION_PX)
                                        if (bmp != null) {
                                            runCatching { cacheFile.writeBytes(bytes) }
                                            memoryCache.put(urlOpt, bmp)
                                        }
                                    }
                                } catch (_: Exception) { }
                            }
                        }.awaitAll()
                    }
                }
            } catch (_: Exception) { }
        }
    }

    private fun optimizarUrlCloudinary(url: String): String {
        if (!url.contains("res.cloudinary.com", ignoreCase = true)) return url
        val idx = url.indexOf("/upload/")
        if (idx == -1) return url
        val despues = url.substring(idx + "/upload/".length)
        // Si ya tiene transformaciones (ej. w_400 o q_auto), respetarlas
        if (despues.startsWith("w_") || despues.startsWith("c_") || despues.startsWith("f_") || despues.startsWith("q_")) {
            return url
        }
        return url.substring(0, idx + "/upload/".length) + "w_400,h_400,c_limit,f_auto,q_auto/" + despues
    }

    private fun obtenerArchivoCache(context: Context, key: String): File {
        val dir = File(context.cacheDir, "sirae_img_cache")
        if (!dir.exists()) dir.mkdirs()
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.img")
    }

    private fun decodificarArchivoReducido(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calcularInSampleSize(bounds, maxDim, maxDim)
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun decodificarBytesReducido(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calcularInSampleSize(bounds, maxDim, maxDim)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun calcularInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun descargarBytes(urlStr: String, maxRedirecciones: Int): ByteArray? {
        var urlActual = urlStr
        var redirecciones = 0

        while (redirecciones < maxRedirecciones) {
            val url = URL(urlActual)
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
            conn.setRequestProperty("Accept", "image/webp,image/apng,image/*,*/*;q=0.8")
            conn.doInput = true
            conn.connect()

            val status = conn.responseCode
            if (status in 300..399) {
                val redirectUrl = conn.getHeaderField("Location")
                conn.disconnect()
                if (redirectUrl.isNullOrBlank()) return null
                urlActual = redirectUrl
                redirecciones++
                continue
            }

            if (status == HttpURLConnection.HTTP_OK) {
                val input: InputStream = conn.inputStream
                val buffer = ByteArrayOutputStream()
                input.copyTo(buffer)
                input.close()
                conn.disconnect()
                return buffer.toByteArray()
            } else {
                conn.disconnect()
                return null
            }
        }
        return null
    }
}

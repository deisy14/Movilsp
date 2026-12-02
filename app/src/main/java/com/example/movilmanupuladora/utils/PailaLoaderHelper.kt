package com.example.movilmanupuladora.utils

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.movilmanupuladora.ui.manipuladora.PailaSazonandoView

/**
 * Muestra u oculta un loader de pantalla completa con la animación de la paila/sartén
 * mientras una Activity carga datos por primera vez o sincroniza sin datos previos.
 */
object PailaLoaderHelper {

    private const val TAG_OVERLAY = "paila_loader_overlay"

    fun mostrar(activity: Activity, mensaje: String = "Cargando...") {
        if (activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return

        val existente = content.findViewWithTag<View>(TAG_OVERLAY)
        if (existente != null) {
            existente.findViewWithTag<TextView>("paila_loader_msg")?.text = mensaje
            existente.alpha = 1f
            existente.visibility = View.VISIBLE
            return
        }

        val density = activity.resources.displayMetrics.density
        val overlay = FrameLayout(activity).apply {
            tag = TAG_OVERLAY
            setBackgroundColor(Color.parseColor("#F8FAFC"))
            isClickable = true
            isFocusable = true
        }

        val contenedor = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

        val paila = PailaSazonandoView(activity).apply {
            layoutParams = LinearLayout.LayoutParams((132 * density).toInt(), (118 * density).toInt())
        }

        val txt = TextView(activity).apply {
            tag = "paila_loader_msg"
            text = mensaje
            setTextColor(Color.parseColor("#2B5424"))
            textSize = 14.5f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (10 * density).toInt()
            }
        }

        contenedor.addView(paila)
        contenedor.addView(txt)

        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        overlay.addView(contenedor, params)
        content.addView(
            overlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
    }

    fun ocultar(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val overlay = content.findViewWithTag<View>(TAG_OVERLAY) ?: return
        if (overlay.visibility == View.VISIBLE) {
            overlay.animate()
                .alpha(0f)
                .setDuration(150L)
                .withEndAction { overlay.visibility = View.GONE }
                .start()
        }
    }
}

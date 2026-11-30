package com.example.movilmanupuladora.ui.manipuladora_Jefe

import android.app.Activity
import android.content.Intent
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.utils.SessionManager

object HeaderJefaHelper {

    fun configurar(
        activity: Activity,
        headerRoot: View,
        titulo: String,
        subtitulo: String = "Coordinación y Gestión PAE",
        mostrarVolver: Boolean = false
    ) {
        val sessionManager = SessionManager(activity)
        val density = activity.resources.displayMetrics.density

        ViewCompat.setOnApplyWindowInsetsListener(headerRoot) { view, insets ->
            val statusBarHeight = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top
            view.setPadding(
                view.paddingLeft,
                statusBarHeight + (12 * density).toInt(),
                view.paddingRight,
                (24 * density).toInt()
            )
            insets
        }

        headerRoot.findViewById<TextView>(R.id.txtTituloHeaderJefa)?.text = titulo
        headerRoot.findViewById<TextView>(R.id.txtSubtituloHeaderJefa)?.text = subtitulo
        headerRoot.findViewById<TextView>(R.id.txtSedeHeaderJefa)?.text =
            sessionManager.getUbicacionCompleta()

        val nombreUser = sessionManager.getUserName() ?: "Jefa de Cocina"
        val iniciales = nombreUser.split(" ")
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifEmpty { "JF" }
        headerRoot.findViewById<TextView>(R.id.txtInicialesHeaderJefa)?.text = iniciales

        val btnVolver = headerRoot.findViewById<ImageButton>(R.id.btnVolverHeaderJefa)
        if (mostrarVolver) {
            btnVolver?.visibility = View.VISIBLE
            btnVolver?.setOnClickListener { activity.finish() }
        } else {
            btnVolver?.visibility = View.GONE
        }

        headerRoot.findViewById<View>(R.id.btnNotificacionesHeaderJefa)?.setOnClickListener {
            activity.startActivity(Intent(activity, HistorialNotificacionesJefaActivity::class.java))
        }
        headerRoot.findViewById<View>(R.id.btnPerfilHeaderJefa)?.setOnClickListener {
            activity.startActivity(Intent(activity, PerfilJefaActivity::class.java))
        }

        actualizarBadge(activity, headerRoot)
    }

    fun actualizarBadge(activity: Activity, headerRoot: View) {
        val badge = headerRoot.findViewById<TextView>(R.id.badgeNotificacionesHeaderJefa) ?: return
        val conteo = NotificacionesJefaManager.obtenerCantidadNoLeidas(activity)
        if (conteo > 0) {
            badge.visibility = View.VISIBLE
            badge.bringToFront()
            badge.text = if (conteo > 99) "99+" else conteo.toString()
        } else {
            badge.visibility = View.GONE
        }
    }
}

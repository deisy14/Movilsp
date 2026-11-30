package com.example.movilmanupuladora.ui.manipuladora_Jefe

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.movilmanupuladora.databinding.DialogCalendarioTurnosBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

object CalendarioHistorialDialogHelper {

    fun mostrar(
        activity: Activity,
        titulo: String,
        fechaInicial: Calendar,
        fechaMinima: Calendar? = null,
        onFechaSeleccionada: (Calendar) -> Unit
    ) {
        val dialog = Dialog(activity)
        val binding = DialogCalendarioTurnosBinding.inflate(activity.layoutInflater)
        dialog.setContentView(binding.root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.92).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        binding.txtTituloCalendarioTurnos.text = titulo

        val mesVisible = (fechaInicial.clone() as Calendar).apply {
            set(Calendar.DAY_OF_MONTH, 1)
            limpiarHoras(this)
        }
        val fechaSel = (fechaInicial.clone() as Calendar).apply { limpiarHoras(this) }
        val minCal = fechaMinima?.let { (it.clone() as Calendar).apply { limpiarHoras(this) } }
        val hoyCal = Calendar.getInstance().apply { limpiarHoras(this) }

        fun renderizarMes() {
            val fmtMes = SimpleDateFormat("MMMM yyyy", Locale("es", "CO"))
            val nomMes = fmtMes.format(mesVisible.time)
            binding.txtMesAnioDialog.text = nomMes.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
            }

            binding.layoutDiasCalendarioDialog.removeAllViews()
            val density = activity.resources.displayMetrics.density

            val calMes = (mesVisible.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
            val primerDiaSemana = calMes.get(Calendar.DAY_OF_WEEK)
            val offsetDomingo = primerDiaSemana - Calendar.SUNDAY
            val diasEnMes = calMes.getActualMaximum(Calendar.DAY_OF_MONTH)

            val calMesAnterior = (calMes.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
            val maxDiasMesAnterior = calMesAnterior.getActualMaximum(Calendar.DAY_OF_MONTH)

            var diaMesActual = 1
            var diaMesSiguiente = 1
            val totalSemanas = if (offsetDomingo + diasEnMes > 35) 6 else 5

            for (semana in 0 until totalSemanas) {
                val fila = LinearLayout(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    orientation = LinearLayout.HORIZONTAL
                    weightSum = 7f
                    setPadding(0, (3 * density).toInt(), 0, (3 * density).toInt())
                }

                for (col in 0 until 7) {
                    val idx = semana * 7 + col
                    val cell = FrameLayout(activity).apply {
                        layoutParams = LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f)
                    }

                    val txtDia = TextView(activity).apply {
                        val size = (34 * density).toInt()
                        layoutParams = FrameLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER }
                        gravity = Gravity.CENTER
                        textSize = 13f
                    }

                    when {
                        idx < offsetDomingo -> {
                            txtDia.text = (maxDiasMesAnterior - offsetDomingo + idx + 1).toString()
                            txtDia.setTextColor(Color.parseColor("#CBD5E1"))
                        }
                        diaMesActual <= diasEnMes -> {
                            val diaLoop = diaMesActual++
                            txtDia.text = diaLoop.toString()

                            val calDia = (mesVisible.clone() as Calendar).apply {
                                set(Calendar.DAY_OF_MONTH, diaLoop)
                                limpiarHoras(this)
                            }
                            val bloqueado = minCal != null && calDia.before(minCal)
                            val seleccionado = esMismoDia(calDia, fechaSel)
                            val esHoy = esMismoDia(calDia, hoyCal)

                            when {
                                bloqueado -> {
                                    txtDia.setTextColor(Color.parseColor("#CBD5E1"))
                                }
                                seleccionado -> {
                                    txtDia.background = GradientDrawable().apply {
                                        shape = GradientDrawable.OVAL
                                        setColor(Color.parseColor("#F4B41F"))
                                    }
                                    txtDia.setTextColor(Color.WHITE)
                                    txtDia.setTypeface(null, Typeface.BOLD)
                                }
                                esHoy -> {
                                    txtDia.background = GradientDrawable().apply {
                                        shape = GradientDrawable.OVAL
                                        setColor(Color.parseColor("#FEF3C7"))
                                    }
                                    txtDia.setTextColor(Color.parseColor("#92400E"))
                                    txtDia.setTypeface(null, Typeface.BOLD)
                                }
                                else -> {
                                    txtDia.setTextColor(Color.parseColor("#1E293B"))
                                }
                            }

                            if (!bloqueado) {
                                cell.setOnClickListener {
                                    dialog.dismiss()
                                    onFechaSeleccionada(calDia)
                                }
                            }
                        }
                        else -> {
                            txtDia.text = (diaMesSiguiente++).toString()
                            txtDia.setTextColor(Color.parseColor("#CBD5E1"))
                        }
                    }

                    cell.addView(txtDia)
                    fila.addView(cell)
                }
                binding.layoutDiasCalendarioDialog.addView(fila)
            }
        }

        binding.btnMesAnteriorDialog.setOnClickListener {
            mesVisible.add(Calendar.MONTH, -1)
            renderizarMes()
        }
        binding.btnMesSiguienteDialog.setOnClickListener {
            mesVisible.add(Calendar.MONTH, 1)
            renderizarMes()
        }
        binding.btnCerrarCalendarioDialog.setOnClickListener {
            dialog.dismiss()
        }

        renderizarMes()
        dialog.show()
    }

    private fun limpiarHoras(cal: Calendar) {
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
    }

    private fun esMismoDia(a: Calendar, b: Calendar): Boolean {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }
}

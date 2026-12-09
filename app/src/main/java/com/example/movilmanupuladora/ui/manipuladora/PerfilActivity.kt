package com.example.movilmanupuladora.ui.manipuladora

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.movilmanupuladora.R
import com.example.movilmanupuladora.databinding.DialogEditarPerfilBinding
import com.example.movilmanupuladora.ui.auth.LoginActivity
import com.example.movilmanupuladora.utils.NavigationHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView
import kotlinx.coroutines.launch

class PerfilActivity : AppCompatActivity() {

    private val sessionManager by lazy { com.example.movilmanupuladora.utils.SessionManager(this) }

    private val selectorFotoPerfil =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                val imgFoto = findViewById<ShapeableImageView>(R.id.imgFotoPerfil)
                imgFoto?.setImageURI(uri)
                imgFoto?.setPadding(0, 0, 0, 0)
                Toast.makeText(this, "Foto de perfil actualizada correctamente", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContentView(R.layout.activity_perfil)

        // ==========================================
        // INSETS DE LA PANTALLA
        // ==========================================

        val main = findViewById<View>(R.id.main)
        if (main != null) {
            ViewCompat.setOnApplyWindowInsetsListener(main) { v, insets ->
                val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
                insets
            }
        }

        NavigationHelper.setupStickyTopBar(this, main ?: window.decorView.rootView, lifecycleScope)

        // ==========================================
        // CARGAR DATOS DEL USUARIO LOGUEADO
        // ==========================================

        cargarDatosUsuario()
        cargarTurnoAsignadoDesdeBackend()

        lifecycleScope.launch {
            try {
                com.example.movilmanupuladora.utils.SedeContratoManager.sincronizarSeccionesContrato(
                    this@PerfilActivity,
                    sessionManager.getSedeId()
                )
                val contrato = com.example.movilmanupuladora.utils.SedeContratoManager.obtenerNumeroContrato(this@PerfilActivity)
                findViewById<android.widget.TextView>(R.id.txtContratoPerfil)?.text =
                    "Contrato: ${contrato ?: "Sin asignar"}"
            } catch (_: Exception) { }
        }

        // ==========================================
        // BOTONES Y ACCIONES DEL PERFIL
        // ==========================================

        val btnCambiarFoto = findViewById<View>(R.id.btnCambiarFotoPerfil)
        val btnEditarPerfil = findViewById<View>(R.id.btnEditarPerfilCard) ?: findViewById<View>(R.id.btnEditarPerfil)
        val btnNotificaciones = findViewById<View>(R.id.btnNotificacionesCard) ?: findViewById<View>(R.id.btnNotificaciones)
        val btnAyuda = findViewById<View>(R.id.btnAyuda)
        val btnCerrarSesion = findViewById<View>(R.id.btnCerrarSesion)

        // CAMBIAR FOTO DE PERFIL
        btnCambiarFoto?.setOnClickListener {
            selectorFotoPerfil.launch("image/*")
        }

        // EDITAR PERFIL (VENTANA EMERGENTE)
        btnEditarPerfil?.setOnClickListener {
            mostrarVentanaEmergenteEditarPerfil()
        }

        // AVISOS Y NOTIFICACIONES
        btnNotificaciones?.setOnClickListener {
            startActivity(Intent(this, AvisosActivity::class.java))
        }

        // NOTIFICACIONES DESDE LA BARRA STICKY SUPERIOR
        findViewById<View>(R.id.btnNotificaciones)?.setOnClickListener {
            startActivity(Intent(this, AvisosActivity::class.java))
        }

        // RECONOCIMIENTO FACIAL
        val btnBiometriaFacialCard = findViewById<View>(R.id.btnBiometriaFacialCard)
        btnBiometriaFacialCard?.setOnClickListener {
            val intent = Intent(this, com.example.movilmanupuladora.ui.auth.ReconocimientoFacialActivity::class.java).apply {
                putExtra(
                    com.example.movilmanupuladora.ui.auth.ReconocimientoFacialActivity.EXTRA_MODO,
                    com.example.movilmanupuladora.ui.auth.ReconocimientoFacialActivity.MODO_REGISTRO
                )
                putExtra(
                    com.example.movilmanupuladora.ui.auth.ReconocimientoFacialActivity.EXTRA_CORREO,
                    sessionManager.getUserEmail()
                )
            }
            startActivity(intent)
        }

        // AYUDA Y SOPORTE INSTITUCIONAL
        btnAyuda?.setOnClickListener {
            startActivity(Intent(this, AyudaActivity::class.java))
        }

        // CERRAR SESIÓN CON CONFIRMACIÓN ESTILIZADA
        btnCerrarSesion?.setOnClickListener {
            val dialogView = layoutInflater.inflate(R.layout.dialog_confirmar_cerrar_sesion, null)
            val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setView(dialogView)
                .create()
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            dialogView.findViewById<View>(R.id.btnCancelarLogout)?.setOnClickListener {
                dialog.dismiss()
            }
            dialogView.findViewById<View>(R.id.btnConfirmarLogout)?.setOnClickListener {
                dialog.dismiss()
                sessionManager.clearSession()
                val intent = Intent(this, LoginActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                startActivity(intent)
                finish()
            }
            dialog.show()
        }

        // ==========================================
        // BARRA DE NAVEGACIÓN INFERIOR
        // ==========================================

        val barraView = findViewById<View>(R.id.barraNavegacion) ?: findViewById<View>(R.id.barra_navegacion)
        if (barraView != null) {
            val barraBinding = com.example.movilmanupuladora.databinding.ActivityBarraNavegacionBinding.bind(barraView)
            com.example.movilmanupuladora.utils.NavigationHelper.setupBarraNavegacion(
                this,
                barraBinding,
                com.example.movilmanupuladora.utils.NavigationHelper.Tab.PERFIL,
            )
        }
    }

    private fun cargarDatosUsuario() {
        val nombre = sessionManager.getUserName() ?: "Manipuladora"
        val cargo = sessionManager.getUserRole() ?: "Manipuladora de Alimentos"
        val contrato = com.example.movilmanupuladora.utils.SedeContratoManager.obtenerNumeroContrato(this)
        findViewById<android.widget.TextView>(R.id.txtContratoPerfil)?.text =
            "Contrato: ${contrato ?: "Sin asignar"}"
        val ubicacion = sessionManager.getUbicacionCompleta()

        findViewById<android.widget.TextView>(R.id.txtNombreUsuario)?.text = nombre
        findViewById<android.widget.TextView>(R.id.txtCargoUsuario)?.text = ubicacion
        findViewById<android.widget.TextView>(R.id.tvInstitucion)?.text = ubicacion

        val partes = nombre.trim().split("\\s+".toRegex())
        val iniciales = if (partes.size >= 2) {
            "${partes[0].firstOrNull()?.uppercaseChar() ?: ""}${partes[1].firstOrNull()?.uppercaseChar() ?: ""}"
        } else {
            partes.firstOrNull()?.take(2)?.uppercase() ?: "PAE"
        }
        findViewById<android.widget.TextView>(R.id.txtInicialesAvatar)?.text = iniciales
        val txtTurno = findViewById<android.widget.TextView>(R.id.txtHorarioTurno)
        txtTurno?.text = "Consultando turnos..."
    }

    override fun onResume() {
        super.onResume()
        cargarTurnoAsignadoDesdeBackend()
    }

    private fun cargarTurnoAsignadoDesdeBackend() {
        val txtTurno = findViewById<android.widget.TextView>(R.id.txtHorarioTurno) ?: return
        lifecycleScope.launch {
            try {
                sessionManager.fetchAuthToken()
                val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.example.movilmanupuladora.data.api.RetrofitClient.apiService.obtenerTurnos()
                }
                if (!res.isSuccessful || res.body() == null) {
                    txtTurno.text = "No tienes turno asignado"
                    return@launch
                }

                val miUserId = sessionManager.getUserId()
                val miSedeId = sessionManager.getSedeId()
                val turnos = res.body()!!
                    .filter { (it.nombreTurno ?: it.nombre ?: "").startsWith("PAE_TURNO:") }

                var turnoEncontrado: com.example.movilmanupuladora.data.model.Turno? = null
                for (t in turnos.sortedByDescending { it.obtenerIdReal() ?: 0 }) {
                    val obs = t.observaciones.orEmpty()
                    val uid = Regex("UID:(-?\\d+)").find(obs)?.groupValues?.get(1)?.toIntOrNull()
                    val sedeT = Regex("SEDE:(-?\\d+)").find(obs)?.groupValues?.get(1)?.toIntOrNull() ?: -1

                    val coincideUsuario = (miUserId > 0 && uid == miUserId)
                    val coincideSedeGlobal = (uid == -1 && (miSedeId <= 0 || sedeT <= 0 || sedeT == miSedeId))
                    if (coincideUsuario || coincideSedeGlobal) {
                        turnoEncontrado = t
                        break
                    }
                }

                if (turnoEncontrado == null) {
                    txtTurno.text = "No tienes turno asignado"
                    return@launch
                }

                val obs = turnoEncontrado.observaciones.orEmpty()
                val fechasRaw = Regex("FECHAS:([^|]+)").find(obs)?.groupValues?.get(1)?.trim().orEmpty()
                val horasRaw = Regex("HORAS:([^|]+)").find(obs)?.groupValues?.get(1)?.trim().orEmpty()
                val jornada = Regex("JORNADA:([^|]+)").find(obs)?.groupValues?.get(1)?.trim().orEmpty()

                val partesFecha = fechasRaw.split("/")
                val fIni = formatearFechaCortaTurno(partesFecha.getOrNull(0).orEmpty())
                val fFin = formatearFechaCortaTurno(partesFecha.getOrNull(1).orEmpty())

                val partesHora = horasRaw.split("/")
                val hIni = (partesHora.getOrNull(0)?.takeIf { it.isNotBlank() } ?: turnoEncontrado.horaInicio.orEmpty()).take(5)
                val hFin = (partesHora.getOrNull(1)?.takeIf { it.isNotBlank() } ?: turnoEncontrado.horaFin.orEmpty()).take(5)

                val lineaFecha = if (fIni.isNotBlank() && fFin.isNotBlank()) {
                    "Del $fIni al $fFin"
                } else {
                    "Fecha por confirmar"
                }
                val lineaHora = if (hIni.isNotBlank() && hFin.isNotBlank()) {
                    "De $hIni a $hFin"
                } else {
                    "Horario por confirmar"
                }
                val extraJornada = if (jornada.isNotBlank()) " · Jornada $jornada" else ""

                txtTurno.text = "$lineaFecha\n$lineaHora$extraJornada"
            } catch (_: Exception) {
                txtTurno.text = "No tienes turno asignado"
            }
        }
    }

    private fun formatearFechaCortaTurno(iso: String): String {
        val limpia = iso.trim().take(10)
        if (limpia.isBlank()) return ""
        return try {
            val inFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
            val outFmt = java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale.forLanguageTag("es-CO"))
            val d = inFmt.parse(limpia) ?: return limpia
            outFmt.format(d)
        } catch (_: Exception) {
            limpia
        }
    }

    private fun mostrarVentanaEmergenteEditarPerfil() {
        try {
            val dialogBinding = DialogEditarPerfilBinding.inflate(layoutInflater)

            val nombreGuardado = sessionManager.getUserName() ?: "Manipuladora"
            val correoGuardado = sessionManager.getUserEmail() ?: ""
            val telefonoGuardado = sessionManager.getUserPhone() ?: ""

            dialogBinding.edtNombre.setText(nombreGuardado)
            dialogBinding.edtCorreo.setText(correoGuardado)
            dialogBinding.edtTelefono.setText(telefonoGuardado)

            val dialog = MaterialAlertDialogBuilder(this)
                .setView(dialogBinding.root)
                .create()

            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

            dialogBinding.btnGuardarCambios.setOnClickListener {
                val passNueva = dialogBinding.edtPasswordNueva.text.toString().trim()
                val passConfirmar = dialogBinding.edtPasswordConfirmar.text.toString().trim()
                val telefono = dialogBinding.edtTelefono.text.toString().trim()

                if (passNueva.isNotEmpty() || passConfirmar.isNotEmpty()) {
                    if (passNueva.length < 6) {
                        dialogBinding.edtPasswordNueva.error = "La contraseña debe tener al menos 6 caracteres"
                        dialogBinding.edtPasswordNueva.requestFocus()
                        return@setOnClickListener
                    }

                    if (passNueva != passConfirmar) {
                        dialogBinding.edtPasswordConfirmar.error = "Las contraseñas no coinciden"
                        dialogBinding.edtPasswordConfirmar.requestFocus()
                        return@setOnClickListener
                    }

                    val correoUsuario = sessionManager.getUserEmail() ?: correoGuardado
                    if (correoUsuario.isNotBlank()) {
                        val localAuth = getSharedPreferences("SIRAE_LOCAL_AUTH", MODE_PRIVATE)
                        localAuth.edit().putString("pwd_${correoUsuario.lowercase().trim()}", passNueva).apply()
                    }
                }

                if (telefono.isNotEmpty()) {
                    sessionManager.saveUserPhone(telefono)
                }

                Toast.makeText(
                    this,
                    "Contraseña y datos de perfil actualizados correctamente",
                    Toast.LENGTH_LONG
                ).show()

                cargarDatosUsuario()
        cargarTurnoAsignadoDesdeBackend()
                dialog.dismiss()
            }

            dialogBinding.btnCancelar.setOnClickListener {
                dialog.dismiss()
            }

            dialog.show()

            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.90).toInt(),
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        } catch (e: Exception) {
            e.printStackTrace()
            startActivity(Intent(this, EditarPerfilActivity::class.java))
        }
    }
}

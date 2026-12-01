package com.chema.carrorc

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.chema.carrorc.ui.PantallaControl
import com.chema.carrorc.ui.TemaCarro

class MainActivity : ComponentActivity() {

    private val ble: CarBle by lazy { (application as App).ble }
    private val prefs by lazy { getSharedPreferences("ajustes", MODE_PRIVATE) }

    /** Lo que se quería hacer antes de pedir permisos o encender el Bluetooth. */
    private var accionPendiente: (() -> Unit)? = null

    private val pedirPermisos =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { resultado ->
            val accion = accionPendiente
            if (resultado.values.all { it } && accion != null) {
                listoParaBluetooth(accion)
            } else if (!resultado.values.all { it }) {
                avisar("Sin el permiso de Bluetooth no puedo conectar con el carro")
            }
        }

    private val pedirBluetooth =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val accion = accionPendiente
            if (ble.bluetoothEncendido() && accion != null) listoParaBluetooth(accion)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)   // pantalla siempre prendida
        pantallaCompleta()

        val potenciaGuardada = prefs.getInt("potencia", 80)
        val giroGuardado = prefs.getInt("giro", 100)

        setContent {
            val info by ble.info.collectAsState()
            val carro by ble.carroGuardado.collectAsState()
            val seleccion by ble.seleccion.collectAsState()
            TemaCarro {
                PantallaControl(
                    info = info,
                    carro = carro,
                    seleccion = seleccion,
                    potenciaInicial = potenciaGuardada,
                    giroInicial = giroGuardado,
                    onConectar = { listoParaBluetooth { ble.conectar() } },
                    onDesconectar = { ble.desconectar() },
                    onCambiarCarro = { listoParaBluetooth { ble.buscarCarros() } },
                    onElegirCarro = { ble.elegirCarro(it) },
                    onCerrarSeleccion = { ble.cerrarSeleccion() },
                    onControl = { acel, dir, freno -> ble.control(acel, dir, freno) },
                    onGuardarAjustes = { potencia, giro ->
                        prefs.edit().putInt("potencia", potencia).putInt("giro", giro).apply()
                    },
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) pantallaCompleta()
    }

    override fun onPause() {
        super.onPause()
        ble.parar()   // si sales de la app, el carro se detiene
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) ble.desconectar()
    }

    /** Revisa permisos, Bluetooth y ubicación (Android 11-) y luego hace [accion]. */
    @SuppressLint("MissingPermission")
    private fun listoParaBluetooth(accion: () -> Unit) {
        accionPendiente = accion
        val faltan = permisosNecesarios().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (faltan.isNotEmpty()) {
            pedirPermisos.launch(faltan.toTypedArray())
            return
        }
        if (!ble.tieneBluetooth()) {
            avisar("Este teléfono no tiene Bluetooth")
            return
        }
        if (!ble.bluetoothEncendido()) {
            pedirBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        if (Build.VERSION.SDK_INT < 31) {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            if (!LocationManagerCompat.isLocationEnabled(lm)) {
                avisar("Activa la Ubicación: Android 11 o anterior la necesita para buscar Bluetooth")
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                return
            }
        }
        accionPendiente = null
        accion()
    }

    private fun permisosNecesarios(): List<String> =
        if (Build.VERSION.SDK_INT >= 31) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun pantallaCompleta() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun avisar(texto: String) {
        Toast.makeText(this, texto, Toast.LENGTH_LONG).show()
    }
}

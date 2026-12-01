package com.chema.carrorc

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

enum class Estado { DESCONECTADO, BUSCANDO, CONECTANDO, CONECTADO }

data class InfoConexion(
    val estado: Estado = Estado.DESCONECTADO,
    val nombre: String? = null,
    val latenciaMs: Int? = null,
    val mensaje: String = "Prende el carro y toca Conectar",
)

/** Un carro visto al buscar (nombre = NOMBRE_BLE del firmware). */
data class CarroEncontrado(val direccion: String, val nombre: String, val rssi: Int)

/** Lista para elegir carro. null = la lista está cerrada. */
data class Seleccion(val carros: List<CarroEncontrado> = emptyList(), val buscando: Boolean = true)

/** El carro que elegiste; se guarda en el teléfono para conectarse solo a ese. */
data class CarroGuardado(val direccion: String, val nombre: String)

/**
 * Toda la comunicación BLE con el carro.
 *
 * Qué la hace rápida:
 *  - Escaneo en modo LOW_LATENCY filtrado por el UUID del servicio del carro.
 *  - connectGatt directo (autoConnect = false) y prioridad de conexión HIGH (7.5–15 ms).
 *  - Paquetes de 5 bytes con escritura SIN respuesta: no se espera confirmación.
 *  - Se envía en cuanto cambia el control (máx. cada 15 ms) y un "sigo aquí" cada 100 ms
 *    para que el failsafe del ESP32 (300 ms) no se active mientras estás conectado.
 *  - Si se cae la conexión, reconecta directo al mismo carro y, si no puede, vuelve a buscarlo.
 *
 * Varios carros: todos usan el mismo firmware (mismo UUID). La primera vez se muestra la lista
 * de carros cercanos con su nombre; el que elijas se guarda (por su dirección MAC) y desde
 * entonces la app solo se conecta a ese, aunque haya otros prendidos.
 *
 * La lógica de conexión corre en el hilo principal (sin carreras); el envío corre aparte.
 * Los permisos los pide MainActivity antes de llamar a conectar().
 */
@SuppressLint("MissingPermission", "UnspecifiedRegisterReceiverFlag")
class CarBle(context: Context) {

    private companion object {
        const val MIN_ENTRE_ENVIOS_MS = 15L     // ~ intervalo de conexión
        const val KEEPALIVE_MS = 100L           // el ESP32 apaga motores a los 300 ms sin datos
        const val PING_MS = 500L                // medición de latencia
        const val SIN_RESPUESTA_MS = 2_000L     // sin respuesta al ping -> latencia "—"
        const val TIMEOUT_ESCANEO_MS = 10_000L
        const val TIMEOUT_LISTA_MS = 15_000L
        const val TIMEOUT_CONEXION_MS = 8_000L
        const val TIMEOUT_PREPARAR_MS = 5_000L
        const val REINTENTOS_DIRECTOS = 3
        const val SIN_NOMBRE = "Carro sin nombre"
    }

    private val app = context.applicationContext
    private val adapter: BluetoothAdapter? =
        (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)?.adapter

    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val fondo = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Carro elegido (guardado en el teléfono)
    private val prefs = app.getSharedPreferences("carro", Context.MODE_PRIVATE)
    private val _guardado = MutableStateFlow(leerGuardado())
    val carroGuardado: StateFlow<CarroGuardado?> = _guardado.asStateFlow()

    // Lista para elegir carro
    private val _seleccion = MutableStateFlow<Seleccion?>(null)
    val seleccion: StateFlow<Seleccion?> = _seleccion.asStateFlow()
    private var modoLista = false
    private val vistos = HashMap<String, BluetoothDevice>()

    private val _info = MutableStateFlow(InfoConexion(mensaje = mensajeInicial()))
    val info: StateFlow<InfoConexion> = _info.asStateFlow()

    // Lo que pide la interfaz (lo escribe la UI, lo lee el hilo de envío)
    @Volatile private var acel = 0
    @Volatile private var dir = 0
    @Volatile private var freno = false

    // Estado de conexión (solo se toca desde el hilo principal)
    private var gatt: BluetoothGatt? = null
    private var dispositivo: BluetoothDevice? = null
    private var charComando: BluetoothGattCharacteristic? = null
    private var comandoPendiente: BluetoothGattCharacteristic? = null
    private var quiereConexion = false
    private var escaneando = false
    private var reintentosDirectos = 0
    private val iniciosEscaneo = ArrayDeque<Long>()
    private var tarea: Job? = null
    private var envio: Job? = null

    // Medición de latencia
    @Volatile private var pingSeq = -1
    @Volatile private var pingInicioNs = 0L
    @Volatile private var ultimaRespuestaMs = 0L
    @Volatile private var latenciaSuave = -1.0

    init {
        // Si apagan/prenden el Bluetooth, reaccionar solos
        val filtro = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        val receptor = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                when (intent?.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_OFF -> {
                        cancelarTarea()
                        detenerEscaneo()
                        cerrarGatt()
                        _seleccion.update { it?.copy(buscando = false) }
                        publicar(Estado.DESCONECTADO, "Bluetooth apagado")
                    }
                    BluetoothAdapter.STATE_ON -> if (quiereConexion) conectar()
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receptor, filtro, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(receptor, filtro)
        }
    }

    // ===================== API para la interfaz =====================

    fun tieneBluetooth(): Boolean = adapter != null

    fun bluetoothEncendido(): Boolean = adapter?.isEnabled == true

    /** Aceleración y dirección de -100 a 100; freno mientras sea true. */
    fun control(acel: Int, dir: Int, freno: Boolean) {
        this.acel = acel.coerceIn(-100, 100)
        this.dir = dir.coerceIn(-100, 100)
        this.freno = freno
    }

    fun parar() = control(0, 0, false)

    /** Conecta al carro guardado; si todavía no eliges uno, abre la lista. */
    fun conectar() {
        if (!bluetoothListo()) return
        val elegido = _guardado.value
        if (elegido == null) {
            buscarCarros()
            return
        }
        quiereConexion = true
        reintentosDirectos = 0
        val d = dispositivo
        if (d != null && d.address == elegido.direccion) {
            conectarGatt(d)
        } else {
            dispositivo = null
            iniciarEscaneo(lista = false)
        }
    }

    fun desconectar() {
        quiereConexion = false
        parar()
        cancelarTarea()
        detenerEscaneo()
        cerrarGatt()
        publicar(Estado.DESCONECTADO, mensajeInicial())
    }

    /** Abre la lista con todos los carros prendidos cerca (para elegir o cambiar de carro). */
    fun buscarCarros() {
        if (!bluetoothListo()) return
        quiereConexion = false
        parar()
        cancelarTarea()
        detenerEscaneo()
        cerrarGatt()
        vistos.clear()
        _seleccion.value = Seleccion(carros = emptyList(), buscando = true)
        publicar(Estado.DESCONECTADO, "Elige tu carro")
        iniciarEscaneo(lista = true)
    }

    /** Elige un carro de la lista: se guarda y se conecta de inmediato. */
    fun elegirCarro(carro: CarroEncontrado) {
        detenerEscaneo()
        cancelarTarea()
        _seleccion.value = null
        guardar(CarroGuardado(carro.direccion, carro.nombre))
        dispositivo = vistos[carro.direccion]
        conectar()
    }

    fun cerrarSeleccion() {
        if (modoLista) {
            detenerEscaneo()
            cancelarTarea()
        }
        _seleccion.value = null
        if (_info.value.estado == Estado.DESCONECTADO) publicar(Estado.DESCONECTADO, mensajeInicial())
    }

    // ===================== Escaneo =====================

    private fun bluetoothListo(): Boolean {
        val a = adapter
        if (a == null) {
            publicar(Estado.DESCONECTADO, "Este teléfono no tiene Bluetooth")
            return false
        }
        if (!a.isEnabled) {
            publicar(Estado.DESCONECTADO, "Activa el Bluetooth")
            return false
        }
        return true
    }

    /**
     * lista = true: junta todos los carros cercanos para mostrarlos en la lista.
     * lista = false: busca SOLO el carro guardado (filtro por su MAC) y se conecta.
     */
    private fun iniciarEscaneo(lista: Boolean) {
        if (escaneando) return
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            publicar(Estado.DESCONECTADO, "Activa el Bluetooth")
            return
        }
        val elegido = _guardado.value
        if (!lista && elegido == null) {
            buscarCarros()
            return
        }

        // Android bloquea a la app si inicia más de 5 escaneos en 30 s: dejamos margen.
        val ahora = SystemClock.elapsedRealtime()
        while (iniciosEscaneo.isNotEmpty() && ahora - iniciosEscaneo.first() > 30_000) {
            iniciosEscaneo.removeFirst()
        }
        if (iniciosEscaneo.size >= 4) {
            val espera = 30_000 - (ahora - iniciosEscaneo.first()) + 250
            if (!lista) publicar(Estado.BUSCANDO, "Buscando a ${elegido?.nombre}…")
            programar(espera) {
                if (if (lista) _seleccion.value != null else quiereConexion) iniciarEscaneo(lista)
            }
            return
        }
        iniciosEscaneo.addLast(ahora)

        val filtro = ScanFilter.Builder().setServiceUuid(ParcelUuid(Protocolo.SERVICIO))
        if (!lista && elegido != null && BluetoothAdapter.checkBluetoothAddress(elegido.direccion)) {
            filtro.setDeviceAddress(elegido.direccion)
        }
        val ajustes = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setReportDelay(0)
            .build()

        try {
            scanner.startScan(listOf(filtro.build()), ajustes, scanCallback)
        } catch (e: Exception) {
            publicar(Estado.DESCONECTADO, "No pude buscar: ${e.message}")
            _seleccion.update { it?.copy(buscando = false) }
            return
        }
        escaneando = true
        modoLista = lista

        if (lista) {
            programar(TIMEOUT_LISTA_MS) {
                if (escaneando && modoLista) {
                    detenerEscaneo()
                    _seleccion.update { it?.copy(buscando = false) }
                }
            }
        } else {
            publicar(Estado.BUSCANDO, "Buscando a ${elegido?.nombre}…")
            programar(TIMEOUT_ESCANEO_MS) {
                if (escaneando) {
                    detenerEscaneo()
                    if (quiereConexion) {
                        publicar(Estado.BUSCANDO, "No encuentro a ${elegido?.nombre}. ¿Está prendido? Reintentando…")
                        programar(2_000) { if (quiereConexion) iniciarEscaneo(lista = false) }
                    }
                }
            }
        }
    }

    private fun detenerEscaneo() {
        if (!escaneando) return
        escaneando = false
        try {
            adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
            // Bluetooth apagado: no hay nada que detener
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            ui.launch {
                if (!escaneando) return@launch
                if (modoLista) {
                    agregarALista(result)
                    return@launch
                }
                detenerEscaneo()
                dispositivo = result.device
                reintentosDirectos = 0
                actualizarNombreGuardado(nombreDe(result))
                conectarGatt(result.device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            ui.launch {
                escaneando = false
                _seleccion.update { it?.copy(buscando = false) }
                publicar(Estado.DESCONECTADO, "Error al buscar ($errorCode). Apaga y prende el Bluetooth.")
                if (quiereConexion) programar(3_000) { if (quiereConexion) iniciarEscaneo(lista = false) }
            }
        }
    }

    private fun nombreDe(r: ScanResult): String =
        r.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
            ?: r.device.name?.takeIf { it.isNotBlank() }
            ?: SIN_NOMBRE

    /** Agrega o actualiza un carro en la lista (ordenada por nombre para que no brinque). */
    private fun agregarALista(r: ScanResult) {
        val direccion = r.device.address
        vistos[direccion] = r.device
        val nuevo = CarroEncontrado(direccion, nombreDe(r), r.rssi)
        _seleccion.update { sel ->
            if (sel == null) return@update null
            val previo = sel.carros.firstOrNull { it.direccion == direccion }
            // Solo redibujar si es nuevo, cambió el nombre o la señal cambió bastante
            if (previo != null && previo.nombre == nuevo.nombre && abs(previo.rssi - nuevo.rssi) < 5) {
                return@update sel
            }
            val carros = (sel.carros.filterNot { it.direccion == direccion } + nuevo)
                .sortedWith(compareBy({ it.nombre.lowercase() }, { it.direccion }))
            sel.copy(carros = carros)
        }
    }

    // ===================== Conexión GATT =====================

    private fun conectarGatt(d: BluetoothDevice) {
        cancelarTarea()
        cerrarGatt()
        publicar(Estado.CONECTANDO, "Conectando…", nombre = _guardado.value?.nombre ?: d.name ?: "Carro")
        gatt = d.connectGatt(app, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        programar(TIMEOUT_CONEXION_MS) {
            if (_info.value.estado == Estado.CONECTANDO) {
                cerrarGatt()
                reintentar("Tardó demasiado. Reintentando…")
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            ui.launch {
                if (g != gatt) {           // callback de una conexión vieja
                    g.close()
                    return@launch
                }
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    cancelarTarea()
                    g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                    publicar(Estado.CONECTANDO, "Preparando…")
                    if (!g.discoverServices()) {
                        cerrarGatt()
                        reintentar("No pude leer el carro. Reintentando…")
                        return@launch
                    }
                    programar(TIMEOUT_PREPARAR_MS) {
                        if (charComando == null) {
                            cerrarGatt()
                            reintentar("El carro no respondió. Reintentando…")
                        }
                    }
                } else {
                    val estabaManejando = charComando != null
                    cerrarGatt()
                    if (quiereConexion) {
                        reintentar(
                            if (estabaManejando) "Se perdió la conexión. Reconectando…"
                            else "Falló la conexión ($status). Reintentando…"
                        )
                    } else {
                        publicar(Estado.DESCONECTADO, "Desconectado")
                    }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            ui.launch {
                if (g != gatt) return@launch
                val servicio = g.getService(Protocolo.SERVICIO)
                val comando = servicio?.getCharacteristic(Protocolo.COMANDO)
                if (status != BluetoothGatt.GATT_SUCCESS || servicio == null || comando == null) {
                    // No es el firmware del carro: no insistir, que elija otro
                    quiereConexion = false
                    cerrarGatt()
                    dispositivo = null
                    publicar(Estado.DESCONECTADO, "Ese dispositivo no tiene el firmware del carro. Toca Cambiar.")
                    return@launch
                }
                val telemetria = servicio.getCharacteristic(Protocolo.TELEMETRIA)
                if (telemetria != null && activarNotificaciones(g, telemetria)) {
                    comandoPendiente = comando   // sigue en onDescriptorWrite
                } else {
                    listo(g, comando)            // sin latencia, pero se puede manejar
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            ui.launch {
                if (g != gatt) return@launch
                val comando = comandoPendiente ?: return@launch
                comandoPendiente = null
                listo(g, comando)
            }
        }

        // Android 13 o más nuevo
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            recibir(characteristic.uuid, value)
        }

        // Android 12 o más viejo
        @Deprecated("Solo se usa en Android 12 o más viejo")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            recibir(characteristic.uuid, characteristic.value)
        }
    }

    @Suppress("DEPRECATION")
    private fun activarNotificaciones(g: BluetoothGatt, c: BluetoothGattCharacteristic): Boolean {
        if (!g.setCharacteristicNotification(c, true)) return false
        val cccd = c.getDescriptor(Protocolo.CCCD) ?: return false
        val valor = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(cccd, valor) == BluetoothStatusCodes.SUCCESS
        } else {
            cccd.value = valor
            g.writeDescriptor(cccd)
        }
    }

    private fun listo(g: BluetoothGatt, comando: BluetoothGattCharacteristic) {
        cancelarTarea()
        charComando = comando
        reintentosDirectos = 0
        latenciaSuave = -1.0
        pingSeq = -1
        ultimaRespuestaMs = SystemClock.elapsedRealtime()
        publicar(Estado.CONECTADO, "¡Listo para manejar!")
        iniciarEnvio(g, comando)
    }

    private fun reintentar(mensaje: String) {
        if (!quiereConexion) {
            publicar(Estado.DESCONECTADO, mensaje)
            return
        }
        if (!bluetoothListo()) return
        publicar(Estado.BUSCANDO, mensaje)
        val d = dispositivo
        if (d != null && reintentosDirectos < REINTENTOS_DIRECTOS) {
            // Lo más rápido: conectar directo al mismo carro, sin volver a buscar
            reintentosDirectos++
            programar(250L * reintentosDirectos) { if (quiereConexion) conectarGatt(d) }
        } else {
            reintentosDirectos = 0
            dispositivo = null
            programar(300) { if (quiereConexion) iniciarEscaneo(lista = false) }
        }
    }

    private fun cerrarGatt() {
        detenerEnvio()
        charComando = null
        comandoPendiente = null
        val g = gatt ?: return
        gatt = null
        try {
            g.disconnect()
        } catch (_: Exception) {
        }
        g.close()
    }

    // ===================== Envío de comandos =====================

    private fun iniciarEnvio(g: BluetoothGatt, comando: BluetoothGattCharacteristic) {
        detenerEnvio()
        envio = fondo.launch {
            var seq = 0
            var ultimoEnvio = 0L
            var ultimoPing = 0L
            var ultA = Int.MIN_VALUE
            var ultD = Int.MIN_VALUE
            var ultF = false
            var latenciaVisible = true

            while (isActive) {
                val ahora = SystemClock.elapsedRealtime()
                val a = acel
                val d = dir
                val f = freno

                val cambio = a != ultA || d != ultD || f != ultF
                val tocaPing = ahora - ultimoPing >= PING_MS
                val tocaKeepAlive = ahora - ultimoEnvio >= KEEPALIVE_MS

                if ((cambio && ahora - ultimoEnvio >= MIN_ENTRE_ENVIOS_MS) || tocaKeepAlive || tocaPing) {
                    var flags = if (f) Protocolo.FLAG_FRENO else 0
                    val s = seq and 0xFF
                    if (tocaPing) {
                        flags = flags or Protocolo.FLAG_PING
                        pingSeq = s
                        pingInicioNs = SystemClock.elapsedRealtimeNanos()
                    }
                    if (escribir(g, comando, Protocolo.paquete(a, d, flags, s))) {
                        ultimoEnvio = ahora
                        ultA = a
                        ultD = d
                        ultF = f
                        if (tocaPing) ultimoPing = ahora
                        seq++
                    } else if (tocaPing) {
                        pingSeq = -1     // la cola estaba llena; se reintenta en el siguiente ciclo
                    }
                }

                // Si el carro deja de responder los pings, ocultar la latencia
                val sinRespuesta = ahora - ultimaRespuestaMs > SIN_RESPUESTA_MS
                if (sinRespuesta && latenciaVisible) {
                    latenciaVisible = false
                    _info.update { if (it.estado == Estado.CONECTADO) it.copy(latenciaMs = null) else it }
                } else if (!sinRespuesta) {
                    latenciaVisible = true
                }

                delay(4)
            }
        }
    }

    private fun detenerEnvio() {
        envio?.cancel()
        envio = null
    }

    @Suppress("DEPRECATION")
    private fun escribir(g: BluetoothGatt, c: BluetoothGattCharacteristic, datos: ByteArray): Boolean =
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, datos, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                c.value = datos
                g.writeCharacteristic(c)
            }
        } catch (_: Exception) {
            false   // la conexión se cerró mientras escribíamos
        }

    private fun recibir(uuid: UUID, datos: ByteArray?) {
        if (uuid != Protocolo.TELEMETRIA) return
        val s = Protocolo.leerPing(datos) ?: return
        if (s != pingSeq) return
        pingSeq = -1
        val idaVuelta = (SystemClock.elapsedRealtimeNanos() - pingInicioNs) / 1_000_000.0
        ultimaRespuestaMs = SystemClock.elapsedRealtime()
        val previa = latenciaSuave
        val suave = if (previa < 0) idaVuelta else previa * 0.7 + idaVuelta * 0.3
        latenciaSuave = suave
        val ms = suave.roundToInt()
        _info.update { if (it.estado == Estado.CONECTADO) it.copy(latenciaMs = ms) else it }
    }

    // ===================== Utilidades =====================

    private fun leerGuardado(): CarroGuardado? {
        val direccion = prefs.getString("mac", null) ?: return null
        return CarroGuardado(direccion, prefs.getString("nombre", null) ?: "Carro")
    }

    private fun guardar(carro: CarroGuardado) {
        prefs.edit().putString("mac", carro.direccion).putString("nombre", carro.nombre).apply()
        _guardado.value = carro
    }

    /** Si le cambiaste el nombre en el firmware, la app lo actualiza sola. */
    private fun actualizarNombreGuardado(nombre: String) {
        val actual = _guardado.value ?: return
        if (nombre != SIN_NOMBRE && nombre != actual.nombre) guardar(actual.copy(nombre = nombre))
    }

    private fun mensajeInicial(): String =
        _guardado.value?.let { "Toca Conectar para usar ${it.nombre}" } ?: "Prende el carro y toca Conectar"

    private fun programar(ms: Long, accion: () -> Unit) {
        tarea?.cancel()
        tarea = ui.launch {
            delay(ms)
            accion()
        }
    }

    private fun cancelarTarea() {
        tarea?.cancel()
        tarea = null
    }

    private fun publicar(estado: Estado, mensaje: String, nombre: String? = _info.value.nombre) {
        _info.value = InfoConexion(
            estado = estado,
            nombre = nombre,
            latenciaMs = null,
            mensaje = mensaje,
        )
    }
}

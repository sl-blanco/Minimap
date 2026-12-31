package com.example.minimap

import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.Path
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread
import kotlin.math.cos

// mpp = metros por pixel, radio = metros a descargar, filtro = tipos de calle
class Nivel(val mpp: Double, val radio: Int, val filtro: String)

private const val TODAS = "[highway]"
private fun solo(tipos: String) = "[highway~\"^($tipos)$\"]"

val NIVELES = listOf(
    Nivel(1.5, 600, TODAS),
    Nivel(3.0, 600, TODAS),
    Nivel(6.0, 900, solo("motorway|trunk|primary|secondary|tertiary|residential|unclassified")),
    Nivel(12.0, 1700, solo("motorway|trunk|primary|secondary|tertiary")),
    Nivel(25.0, 3000, solo("motorway|trunk|primary|secondary")),
    Nivel(50.0, 5500, solo("motorway|trunk|primary")),
    Nivel(100.0, 10000, solo("motorway|trunk|primary")),
    Nivel(200.0, 19000, solo("motorway|trunk"))
)

private class Mapa(val centro: Location, val calles: List<List<Pair<Double, Double>>>)

@SuppressLint("MissingPermission")
class MinimapService : Service() {
    companion object {
        var activo = false
        var estado by mutableStateOf("Detenido")
        var gps by mutableStateOf("Sin ubicación")
        var mapa by mutableStateOf("Sin mapa")
        var escala by mutableStateOf("")
        var vista by mutableStateOf<Bitmap?>(null)
    }

    private val servicio = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    private val rxUuid = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    private val txUuid = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
    private val avisosUuid = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val handler = Handler(Looper.getMainLooper())
    private val cola = ArrayDeque<ByteArray>()
    private var enviando = false
    private var pendiente = false
    private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private var luz: PowerManager.WakeLock? = null

    private var posicion: Location? = null
    private var rumbo = 0f
    private var nivel = 1
    private val cache = HashMap<Int, Mapa>()
    private var descargando = false
    private var reintentarDesde = 0L

    private val scanner get() =
        getSystemService(BluetoothManager::class.java).adapter?.bluetoothLeScanner

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!activo) iniciar()
        val zoom = intent?.getIntExtra("zoom", 0) ?: 0
        if (zoom != 0) cambiarZoom(zoom)
        return START_NOT_STICKY
    }

    private fun iniciar() {
        activo = true
        val canal = NotificationChannel("minimap", "Minimap", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(canal)
        val aviso = Notification.Builder(this, "minimap")
            .setContentTitle("Minimap activo")
            .setContentText("Enviando el mapa al reloj")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .build()
        val tipo = if (Build.VERSION.SDK_INT >= 29)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        else 0
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, aviso, tipo)
        else startForeground(1, aviso)

        luz = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "minimap:activo")
            .apply { acquire(8 * 60 * 60 * 1000L) }

        mostrarEscala()
        iniciarUbicacion()
        buscar()
    }

    private fun cambiarZoom(paso: Int) {
        nivel = (nivel + paso).coerceIn(0, NIVELES.lastIndex)
        reintentarDesde = 0
        mostrarEscala()
        revisarMapa()
        dibujar()
    }

    private fun mostrarEscala() {
        val metros = (NIVELES[nivel].mpp * 128).toInt()
        escala = if (metros < 1000) "$metros m de ancho"
        else "%.1f km de ancho".format(metros / 1000.0)
    }

    // ---------- Ubicación ----------

    private val alMoverse = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            val actual = posicion
            if (actual != null && l.accuracy > actual.accuracy * 2 &&
                l.time - actual.time < 10000) return
            posicion = l
            if (l.hasBearing() && l.speed > 0.7f) rumbo = l.bearing
            gps = "%.5f, %.5f (±%.0f m)".format(l.latitude, l.longitude, l.accuracy)
            revisarMapa()
            dibujar()
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Requerido en Android antiguo")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private fun iniciarUbicacion() {
        val lm = getSystemService(LocationManager::class.java)
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (lm.allProviders.contains(p)) {
                lm.requestLocationUpdates(p, 2000L, 0f, alMoverse, Looper.getMainLooper())
            }
        }
        gps = "Buscando señal..."
    }

    // ---------- Mapa ----------

    private fun revisarMapa() {
        val p = posicion ?: return
        val n = nivel
        val v = NIVELES[n]
        val guardado = cache[n]
        // Descargar de nuevo cuando la pantalla se acerca al borde de lo descargado
        val margen = v.radio - 72 * v.mpp
        if (guardado != null && p.distanceTo(guardado.centro) < margen) {
            mapa = "${guardado.calles.size} calles"
            return
        }
        if (descargando || SystemClock.elapsedRealtime() < reintentarDesde) return
        descargando = true
        mapa = "Descargando..."
        thread {
            try {
                val calles = descargar(p.latitude, p.longitude, v)
                handler.post {
                    descargando = false
                    if (!activo) return@post
                    cache[n] = Mapa(p, calles)
                    mapa = "${calles.size} calles"
                    dibujar()
                    if (n != nivel) revisarMapa()
                }
            } catch (e: Throwable) {
                handler.post {
                    descargando = false
                    reintentarDesde = SystemClock.elapsedRealtime() + 30000
                    mapa = "Error: ${e.message}"
                }
            }
        }
    }

    private fun descargar(lat: Double, lon: Double, v: Nivel): List<List<Pair<Double, Double>>> {
        val consulta = "[out:json][timeout:60];" +
                "way(around:${v.radio},$lat,$lon)${v.filtro};out skel geom;"
        val c = URL("https://overpass-api.de/api/interpreter").openConnection()
                as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 15000
        c.readTimeout = 70000
        c.setRequestProperty("User-Agent", "Minimap/1.0 (proyecto personal)")
        c.outputStream.use {
            it.write(("data=" + URLEncoder.encode(consulta, "UTF-8")).toByteArray())
        }
        if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode}")
        val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val elementos = json.getJSONArray("elements")
        // Simplificar: descartar puntos separados menos de un pixel
        val minimo = v.mpp / 111000.0
        return (0 until elementos.length()).mapNotNull { i ->
            val g = elementos.getJSONObject(i).optJSONArray("geometry")
                ?: return@mapNotNull null
            val puntos = ArrayList<Pair<Double, Double>>()
            for (j in 0 until g.length()) {
                val o = g.getJSONObject(j)
                val a = o.getDouble("lat")
                val b = o.getDouble("lon")
                val ultimo = puntos.lastOrNull()
                if (ultimo == null || j == g.length() - 1 ||
                    Math.abs(a - ultimo.first) + Math.abs(b - ultimo.second) > minimo
                ) puntos.add(Pair(a, b))
            }
            puntos
        }
    }

    private fun dibujar() {
        val p = posicion ?: return
        if (rx == null) return
        if (enviando || cola.isNotEmpty()) {
            pendiente = true
            return
        }
        pendiente = false
        val bmp = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        val lienzo = Canvas(bmp)
        lienzo.drawColor(Color.BLACK)
        val pincel = Paint().apply {
            color = Color.WHITE
            strokeWidth = 1f
            style = Paint.Style.STROKE
            isAntiAlias = false
        }
        val mpp = NIVELES[nivel].mpp
        val escalaLon = 111320.0 * cos(Math.toRadians(p.latitude)) / mpp
        val escalaLat = 110540.0 / mpp
        // Oriente arriba: el norte queda a la izquierda
        fun x(lat: Double) = (64 - (lat - p.latitude) * escalaLat).toFloat()
        fun y(lon: Double) = (32 - (lon - p.longitude) * escalaLon).toFloat()

        for (calle in cache[nivel]?.calles.orEmpty()) {
            for (i in 1 until calle.size) {
                lienzo.drawLine(
                    x(calle[i - 1].first), y(calle[i - 1].second),
                    x(calle[i].first), y(calle[i].second), pincel
                )
            }
        }

        lienzo.save()
        lienzo.rotate(rumbo - 90f, 64f, 32f)
        val flecha = Path().apply {
            moveTo(64f, 25f)
            lineTo(69f, 37f)
            lineTo(64f, 34f)
            lineTo(59f, 37f)
            close()
        }
        pincel.style = Paint.Style.FILL
        lienzo.drawPath(flecha, pincel)
        pincel.style = Paint.Style.STROKE
        pincel.color = Color.BLACK
        lienzo.drawPath(flecha, pincel)
        lienzo.restore()

        vista = bmp
        val bytes = ByteArray(1024)
        for (fila in 0 until 64) for (col in 0 until 128) {
            if (Color.red(bmp.getPixel(col, fila)) > 127) {
                val i = fila * 16 + col / 8
                bytes[i] = (bytes[i].toInt() or (1 shl (col % 8))).toByte()
            }
        }
        for (b in 0 until 8) {
            cola.add(byteArrayOf('I'.code.toByte(), b.toByte()) +
                    bytes.copyOfRange(b * 128, (b + 1) * 128))
        }
        enviarSiguiente()
    }

    // ---------- Bluetooth ----------

    @Suppress("DEPRECATION")
    private fun enviarSiguiente() {
        if (enviando) return
        val c = rx ?: return
        val dato = cola.peek()
        if (dato == null) {
            if (pendiente) dibujar()
            return
        }
        c.value = dato
        if (gatt?.writeCharacteristic(c) == true) {
            enviando = true
            cola.poll()
        } else {
            handler.postDelayed(reintentarEnvio, 100)
        }
    }

    private val reintentarEnvio = Runnable { enviarSiguiente() }

    private val reintentarBusqueda = Runnable { buscar() }

    private fun buscar() {
        cerrar()
        val s = scanner
        if (s == null) {
            estado = "Activa el Bluetooth"
            handler.postDelayed(reintentarBusqueda, 7000)
            return
        }
        estado = "Buscando..."
        val filtro = ScanFilter.Builder().setServiceUuid(ParcelUuid(servicio)).build()
        s.startScan(listOf(filtro), ScanSettings.Builder().build(), alEncontrar)
    }

    private fun cerrar() {
        handler.removeCallbacks(enviarHora)
        handler.removeCallbacks(reintentarEnvio)
        gatt?.close()
        gatt = null
        rx = null
        cola.clear()
        enviando = false
        pendiente = false
    }

    private val alEncontrar = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            if (!activo || gatt != null) return
            scanner?.stopScan(this)
            estado = "Conectando..."
            gatt = result.device.connectGatt(
                this@MinimapService, false, alConectar, BluetoothDevice.TRANSPORT_LE
            )
        }
    }

    private val alConectar = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.requestMtu(517)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                handler.post {
                    if (!activo) return@post
                    cerrar()
                    estado = "Desconectado, reintentando"
                    handler.postDelayed(reintentarBusqueda, 7000)
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            // Borrar lo que Android tiene guardado del reloj
            try {
                g.javaClass.getMethod("refresh").invoke(g)
            } catch (e: Exception) { }
            handler.postDelayed({ g.discoverServices() }, 1000)
        }

        @Suppress("DEPRECATION")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            handler.post {
                // Pedir que el reloj avise cuando se use el boton
                val tx = g.getService(servicio)?.getCharacteristic(txUuid)
                val d = tx?.getDescriptor(avisosUuid)
                if (tx != null && d != null) {
                    g.setCharacteristicNotification(tx, true)
                    d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    g.writeDescriptor(d)
                } else {
                    empezar(g)
                    estado = "Conectado, sin botón (reinicia Bluetooth)"
                }
            }
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int
        ) {
            handler.post {
                empezar(g)
                if (status == BluetoothGatt.GATT_SUCCESS) estado = "Conectado, botón listo"
                else estado = "Conectado, botón falló ($status)"
            }
        }

        // Android 13 o superior
        override fun onCharacteristicChanged(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray
        ) {
            recibirOrden(value)
        }

        // Android 12 o anterior
        @Deprecated("Para versiones antiguas")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            g: BluetoothGatt, c: BluetoothGattCharacteristic
        ) {
            recibirOrden(c.value ?: return)
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int
        ) {
            handler.post {
                enviando = false
                enviarSiguiente()
            }
        }
    }

    private fun recibirOrden(datos: ByteArray) {
        val orden = datos.firstOrNull()?.toInt()?.toChar() ?: return
        handler.post {
            estado = "Conectado, botón: $orden"
            if (orden == '+') cambiarZoom(-1)
            if (orden == '-') cambiarZoom(1)
        }
    }

    private fun empezar(g: BluetoothGatt) {
        rx = g.getService(servicio)?.getCharacteristic(rxUuid)
        if (rx != null) {
            estado = "Conectado"
            handler.post(enviarHora)
            dibujar()
        }
    }

    private val enviarHora = object : Runnable {
        override fun run() {
            if (rx == null) return
            val hora = SimpleDateFormat("HH:mm", Locale.US).format(Date())
            cola.add("H$hora".toByteArray())
            enviarSiguiente()
            handler.postDelayed(this, 10000)
        }
    }

    override fun onDestroy() {
        activo = false
        handler.removeCallbacksAndMessages(null)
        scanner?.stopScan(alEncontrar)
        getSystemService(LocationManager::class.java).removeUpdates(alMoverse)
        cerrar()
        if (luz?.isHeld == true) luz?.release()
        estado = "Detenido"
        vista = null
        super.onDestroy()
    }
}
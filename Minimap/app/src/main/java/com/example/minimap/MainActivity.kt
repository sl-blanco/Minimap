package com.example.minimap

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {

    private val permisos = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // El permiso de notificaciones no es obligatorio
        val faltan = necesarios().any {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (faltan) MinimapService.estado = "Faltan permisos (ubicación precisa)"
        else startForegroundService(Intent(this, MinimapService::class.java))
    }

    private fun necesarios(): List<String> {
        val lista = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            lista += Manifest.permission.BLUETOOTH_SCAN
            lista += Manifest.permission.BLUETOOTH_CONNECT
        }
        return lista
    }

    private fun conectar() {
        val lista = necesarios().toMutableList()
        lista += Manifest.permission.ACCESS_COARSE_LOCATION
        if (Build.VERSION.SDK_INT >= 33) lista += Manifest.permission.POST_NOTIFICATIONS
        permisos.launch(lista.toTypedArray())
    }

    private fun zoom(paso: Int) {
        if (!MinimapService.activo) return
        startService(Intent(this, MinimapService::class.java).putExtra("zoom", paso))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fondo = Color(0xFF0E2A3B)
        val panel = Color(0xFF17394D)
        val texto = Color(0xFFE8EEF0)
        val amarillo = Color(0xFFF2B705)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = amarillo, onPrimary = fondo, background = fondo,
                    onBackground = texto, outline = texto
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = fondo) {
                    Column(
                        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("Minimap", fontSize = 34.sp, fontWeight = FontWeight.Bold)
                        Text(MinimapService.estado, color = amarillo)
                        Pantalla()
                        if (MinimapService.activo) {
                            Text(MinimapService.escala)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button({ zoom(-1) }, Modifier.weight(1f)) { Text("Acercar") }
                                Button({ zoom(1) }, Modifier.weight(1f)) { Text("Alejar") }
                            }
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(panel, RoundedCornerShape(12.dp))
                                    .padding(16.dp)
                            ) {
                                Text("Ubicación: ${MinimapService.gps}")
                                Text("Mapa: ${MinimapService.mapa}")
                            }
                            OutlinedButton({
                                stopService(
                                    Intent(this@MainActivity, MinimapService::class.java)
                                )
                            }, Modifier.fillMaxWidth()) { Text("Detener") }
                        } else {
                            Button({ conectar() }, Modifier.fillMaxWidth()) {
                                Text("Conectar")
                            }
                        }
                        Text("Datos del mapa: © OpenStreetMap", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    // Copia en vivo de lo que muestra el reloj
    @androidx.compose.runtime.Composable
    private fun Pantalla() {
        Box(
            Modifier.fillMaxWidth()
                .background(Color.Black, RoundedCornerShape(20.dp))
                .padding(12.dp)
                .aspectRatio(2f),
            contentAlignment = Alignment.Center
        ) {
            val v = MinimapService.vista
            if (v == null) Text("Conecta el reloj para ver el mapa", color = Color.White)
            else Image(
                v.asImageBitmap(), "Mapa del reloj", Modifier.fillMaxSize(),
                filterQuality = FilterQuality.None
            )
        }
    }
}
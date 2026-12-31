package com.example.minimap

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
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
        setContent {
            MaterialTheme {
                Column(Modifier.padding(32.dp, 64.dp)) {
                    Text("Reloj: ${MinimapService.estado}")
                    Text("GPS: ${MinimapService.gps}")
                    Text("Mapa: ${MinimapService.mapa}")
                    Text("Zoom: ${MinimapService.escala}")
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { conectar() }) { Text("Conectar") }
                    Button(onClick = { zoom(-1) }) { Text("Acercar") }
                    Button(onClick = { zoom(1) }) { Text("Alejar") }
                    Button(onClick = {
                        stopService(Intent(this@MainActivity, MinimapService::class.java))
                    }) { Text("Detener") }
                }
            }
        }
    }
}
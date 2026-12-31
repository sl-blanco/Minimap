# Minimap

Reloj casero con ESP32 y pantalla OLED que muestra el mapa de donde estás. El celular Android obtiene la ubicación, dibuja las calles y las envía por Bluetooth (BLE).

## Funciones

- Mapa en vivo con el oriente arriba y flecha de dirección.
- Ocho niveles de zoom; al alejar quedan solo las calles principales.
- Hora tomada del celular.
- Funciona con el celular bloqueado.
- Vista previa de la pantalla del reloj en la app.

## Materiales

- ESP32 DevKit
- OLED 128×64 I2C (SSD1306)
- Pulsador
- Batería LiPo con protección, cargador TP4056, elevador MT3608 e interruptor

## Conexiones

| Desde | Hacia |
|---|---|
| OLED VCC / GND | 3V3 / GND |
| OLED SDA / SCL | GPIO21 / GPIO22 |
| Botón | GPIO4 y GND |
| Batería | B+ / B− del TP4056 |
| OUT+ del TP4056 | interruptor → entrada + del elevador |
| OUT− del TP4056 | entrada − del elevador |
| Salida del elevador (5,0 V) | VIN / GND |

**Precaución:** ajusta el elevador a 5,0 V antes de conectarlo y no conectes el USB del ESP32 con el interruptor encendido.

## Instalación

**Reloj:** en Arduino IDE instala el soporte `esp32` y la librería `U8g2`, abre `Minimap.ino` y súbelo a `ESP32 Dev Module`.

**App:** abre el proyecto en Android Studio (Android 8 o superior) y pulsa Run.

## Uso

Enciende el reloj, activa Bluetooth, ubicación e internet, abre la app y toca **Conectar**.

| Botón del reloj | Acción |
|---|---|
| 1 toque | Alejar |
| 2 toques | Acercar |
| Mantener | Encender o apagar la pantalla |

## Pendiente

- Rutas e indicaciones
- Carcasa 3D y medición de autonomía

## Créditos

Datos del mapa © colaboradores de [OpenStreetMap](https://www.openstreetmap.org/copyright) (ODbL), consultados con Overpass API.

#include <BLEDevice.h>
#include <BLE2902.h>
#include <U8g2lib.h>

U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(U8G2_R0, U8X8_PIN_NONE);
#define SERVICIO "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
#define RX_UUID  "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
#define TX_UUID  "6e400003-b5a3-f393-e0a9-e50e24dcca9e"
const int BOTON = 4;

uint8_t mapa[1024];
char hora[6] = "--:--";
volatile bool conectado = false, cambio = true;
BLECharacteristic *tx;

bool encendida = true, estable = HIGH, lectura = HIGH, largo = false;
unsigned long tCambio = 0, tPulsado = 0, tSuelto = 0;
int toques = 0;

class AlEscribir : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *c) {
    uint8_t *d = c->getData();
    size_t n = c->getLength();
    if (n >= 6 && d[0] == 'H') {
      memcpy(hora, d + 1, 5);
    } else if (n > 2 && d[0] == 'I' && d[1] < 8) {
      memcpy(mapa + d[1] * 128, d + 2, min(n - 2, (size_t)128));
    }
    cambio = true;
  }
};

class Conexion : public BLEServerCallbacks {
  void onConnect(BLEServer *s) { conectado = true; cambio = true; }
  void onDisconnect(BLEServer *s) {
    conectado = false; cambio = true;
    BLEDevice::startAdvertising();
  }
};

void enviarOrden(const char *orden) {
  Serial.print("Toque: ");
  Serial.println(orden);
  if (!conectado) {
    Serial.println("No hay conexion");
    return;
  }
  tx->setValue((uint8_t *)orden, 1);
  tx->notify();
  Serial.println("Enviado");
}

void leerBoton() {
  unsigned long ahora = millis();
  bool actual = digitalRead(BOTON);
  if (actual != lectura) { lectura = actual; tCambio = ahora; }

  if (ahora - tCambio > 30 && actual != estable) {   // antirrebote
    estable = actual;
    if (estable == LOW) {
      tPulsado = ahora;
      largo = false;
    } else if (!largo) {
      toques++;
      tSuelto = ahora;
    }
  }

  // Mantener: pantalla encendida / apagada
  if (estable == LOW && !largo && ahora - tPulsado > 700) {
    largo = true;
    toques = 0;
    encendida = !encendida;
    oled.setPowerSave(!encendida);
  }

  // Un toque: alejar. Doble toque: acercar
  if (toques > 0 && estable == HIGH && ahora - tSuelto > 350) {
    if (encendida) enviarOrden(toques == 1 ? "-" : "+");
    toques = 0;
  }
}

void setup() {
  Serial.begin(115200);
  pinMode(BOTON, INPUT_PULLUP);
  oled.begin();
  BLEDevice::init("Minimap");
  BLEDevice::setMTU(517);
  BLEServer *server = BLEDevice::createServer();
  server->setCallbacks(new Conexion());
  BLEService *servicio = server->createService(SERVICIO);
  BLECharacteristic *rx = servicio->createCharacteristic(
      RX_UUID, BLECharacteristic::PROPERTY_WRITE);
  rx->setCallbacks(new AlEscribir());
  tx = servicio->createCharacteristic(
      TX_UUID, BLECharacteristic::PROPERTY_NOTIFY);
  tx->addDescriptor(new BLE2902());
  servicio->start();
  BLEDevice::getAdvertising()->addServiceUUID(SERVICIO);
  BLEDevice::startAdvertising();
}

void loop() {
  leerBoton();
  if (cambio) {
    cambio = false;
    oled.clearBuffer();
    oled.drawXBM(0, 0, 128, 64, mapa);
    oled.setFont(u8g2_font_6x10_tf);
    oled.drawStr(0, 9, hora);
    if (!conectado) oled.drawStr(0, 63, "Sin conexion");
    oled.sendBuffer();
  }
  delay(10);
}
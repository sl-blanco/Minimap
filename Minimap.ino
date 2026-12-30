#include <BLEDevice.h>
#include <U8g2lib.h>

U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(U8G2_R0, U8X8_PIN_NONE);
#define SERVICIO "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
#define RX_UUID  "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
const int BOTON = 4;

uint8_t mapa[1024];              // 128x64, 1 bit por pixel
char hora[6] = "--:--";
volatile bool conectado = false, cambio = true;
bool encendida = true, antes = HIGH;

class AlEscribir : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *c) {
    uint8_t *d = c->getData();
    size_t n = c->getLength();
    if (n >= 6 && d[0] == 'H') {             // H + "14:35"
      memcpy(hora, d + 1, 5);
    } else if (n > 2 && d[0] == 'I' && d[1] < 8) {  // I + bloque + datos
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

void setup() {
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
  servicio->start();
  BLEDevice::getAdvertising()->addServiceUUID(SERVICIO);
  BLEDevice::startAdvertising();
}

void loop() {
  bool ahora = digitalRead(BOTON);
  if (antes == HIGH && ahora == LOW) {
    encendida = !encendida;
    oled.setPowerSave(!encendida);
  }
  antes = ahora;

  if (cambio) {
    cambio = false;
    oled.clearBuffer();
    oled.drawXBM(0, 0, 128, 64, mapa);
    oled.setFont(u8g2_font_6x10_tf);
    oled.drawStr(0, 9, hora);
    if (!conectado) oled.drawStr(0, 63, "Sin conexion");
    oled.sendBuffer();
  }
  delay(50);
}
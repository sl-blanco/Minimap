#include <BLEDevice.h>
#include <U8g2lib.h>

U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(U8G2_R0, U8X8_PIN_NONE);
#define SERVICIO "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
#define RX_UUID  "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
const int BOTON = 4;

String mensaje = "Esperando...";
bool encendida = true, antes = HIGH;

class AlEscribir : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *c) { mensaje = c->getValue().c_str(); }
};

class Conexion : public BLEServerCallbacks {
  void onDisconnect(BLEServer *s) {
    mensaje = "Sin conexion";
    BLEDevice::startAdvertising();
  }
};

void setup() {
  pinMode(BOTON, INPUT_PULLUP);
  oled.begin();
  BLEDevice::init("Minimap");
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

  oled.clearBuffer();
  oled.setFont(u8g2_font_6x10_tf);
  oled.drawStr(0, 10, "Minimap");
  oled.drawHLine(0, 13, 128);
  oled.drawStr(0, 30, mensaje.c_str());
  oled.sendBuffer();
  delay(50);
}
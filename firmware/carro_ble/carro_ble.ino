/*
  Carro RC — ESP32 + L298N + Bluetooth BLE
  ------------------------------------------------------------
  Usa la librería BLE que YA TRAE el ESP32 (no instales nada extra).
  Se maneja con la app "Carro RC" de Android.

  Conexión rápida:
    - Anuncio cada 20–30 ms: el teléfono lo encuentra al instante.
    - Al conectar pide intervalo de 7.5–15 ms (el normal es 30–50 ms).
    - Recibe comandos "sin respuesta" (write without response): no hay espera.
    - Failsafe: si no llega nada en 300 ms, apaga los motores.
    - Si se desconecta, vuelve a anunciarse para reconectar solo.

  Protocolo (app -> carro), 5 bytes:
    [0] 0xA5            cabecera
    [1] aceleración     -100..100  (+ adelante, - atrás)
    [2] dirección       -100..100  (+ derecha, - izquierda)
    [3] banderas        bit0 = freno, bit1 = ping
    [4] secuencia       0..255
  Respuesta al ping (carro -> app, notificación), 2 bytes:
    [0] 0x5A  [1] secuencia recibida

  Monitor Serie (115200) para pruebas en banco:
    w/s = adelante/atrás   a/d = izq/der   x = centrar
    q = parar   b = frenar   p = prueba de motores

  Compatible con el core de ESP32 para Arduino 2.x y 3.x.
  Placa: "ESP32 Dev Module".
*/

#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>

// ---------------- PINES (los mismos de la prueba) ----------------
// Motor A: tracción (trasero) -> OUT1 / OUT2 del L298N
const int PIN_ENA = 25;
const int PIN_IN1 = 26;
const int PIN_IN2 = 27;
// Motor B: dirección (delantero) -> OUT3 / OUT4 del L298N
const int PIN_ENB = 32;
const int PIN_IN3 = 33;
const int PIN_IN4 = 13;
// LED azul de la placa: parpadea = esperando, fijo = conectado
const int PIN_LED = 2;

// ---------------- AJUSTES ----------------
// Nombre con el que aparece en la app. Ponle uno distinto a cada carro
// (máx. 20 letras, sin acentos ni ñ). La app recuerda el carro que elijas.
const char* NOMBRE_BLE = "CarroRC";

const bool INVERTIR_TRACCION  = true;   // true si "adelante" va hacia atrás
const bool INVERTIR_DIRECCION = false;   // true si "izquierda" gira a la derecha

// PWM mínimo con el que cada motor empieza a moverse (0-255).
// Con esto, un toque pequeño en la app ya mueve el carro.
const int PWM_MIN_TRACCION  = 70;
const int PWM_MIN_DIRECCION = 140;       // la dirección pelea contra un resorte

const uint32_t FAILSAFE_MS = 300;        // sin comandos por este tiempo -> parar
const bool PRUEBA_AL_ENCENDER = false;   // true = adelante/atrás/izq/der al prender

const int PWM_FREQ = 1000;
const int PWM_RES  = 8;
const int CANAL_A  = 0;                  // solo para core 2.x
const int CANAL_B  = 1;

// ---------------- BLE (deben coincidir con la app) ----------------
#define UUID_SERVICIO   "7a1c0001-5e3b-4b8e-9f2a-6c0d4e2b8a10"
#define UUID_COMANDO    "7a1c0002-5e3b-4b8e-9f2a-6c0d4e2b8a10"
#define UUID_TELEMETRIA "7a1c0003-5e3b-4b8e-9f2a-6c0d4e2b8a10"

const uint8_t MAGIC_CMD  = 0xA5;
const uint8_t MAGIC_TEL  = 0x5A;
const uint8_t FLAG_FRENO = 0x01;
const uint8_t FLAG_PING  = 0x02;

BLECharacteristic* charTelemetria = nullptr;

// Datos compartidos entre la tarea de Bluetooth y loop()
portMUX_TYPE mux = portMUX_INITIALIZER_UNLOCKED;
volatile int8_t   cmdAcel = 0;
volatile int8_t   cmdDir = 0;
volatile uint8_t  cmdFlags = 0;
volatile uint8_t  cmdSeq = 0;
volatile bool     hayComando = false;
volatile uint32_t ultimoComandoMs = 0;
volatile bool     conectado = false;
volatile bool     seDesconecto = false;

bool enFailsafe = true;

// ---------------- PWM (compatible core 2.x y 3.x) ----------------
void configurarPWM(int pin, int canal) {
#if ESP_ARDUINO_VERSION_MAJOR >= 3
  (void)canal;
  ledcAttach(pin, PWM_FREQ, PWM_RES);
#else
  ledcSetup(canal, PWM_FREQ, PWM_RES);
  ledcAttachPin(pin, canal);
#endif
}

void escribirPWM(int pin, int canal, int valor) {
#if ESP_ARDUINO_VERSION_MAJOR >= 3
  (void)canal;
  ledcWrite(pin, valor);
#else
  (void)pin;
  ledcWrite(canal, valor);
#endif
}

// ---------------- MOTORES ----------------
// valor: -255 ... 0 ... 255   (signo = sentido, magnitud = potencia)
void moverMotor(int in1, int in2, int en, int canal, int valor) {
  valor = constrain(valor, -255, 255);
  if (valor > 0) {
    digitalWrite(in1, HIGH);
    digitalWrite(in2, LOW);
  } else if (valor < 0) {
    digitalWrite(in1, LOW);
    digitalWrite(in2, HIGH);
  } else {
    digitalWrite(in1, LOW);   // ambos en LOW = motor libre
    digitalWrite(in2, LOW);
  }
  escribirPWM(en, canal, abs(valor));
}

void traccion(int pwm) {
  if (INVERTIR_TRACCION) pwm = -pwm;
  moverMotor(PIN_IN1, PIN_IN2, PIN_ENA, CANAL_A, pwm);
}

// positivo = derecha, negativo = izquierda, 0 = suelta (el resorte la centra)
void direccion(int pwm) {
  if (INVERTIR_DIRECCION) pwm = -pwm;
  moverMotor(PIN_IN3, PIN_IN4, PIN_ENB, CANAL_B, pwm);
}

// Freno activo: las dos entradas en HIGH frenan el motor en seco
void frenoActivo() {
  digitalWrite(PIN_IN1, HIGH);
  digitalWrite(PIN_IN2, HIGH);
  escribirPWM(PIN_ENA, CANAL_A, 255);
}

void pararTodo() {
  traccion(0);
  direccion(0);
}

// -100..100 de la app -> -255..255 de PWM, respetando el mínimo de arranque
int porcentajeAPwm(int p, int pwmMin) {
  p = constrain(p, -100, 100);
  if (abs(p) < 3) return 0;                       // zona muerta
  int mag = map(abs(p), 3, 100, pwmMin, 255);
  return p > 0 ? mag : -mag;
}

void aplicarComando(int8_t acel, int8_t dir, uint8_t flags) {
  if (flags & FLAG_FRENO) {
    frenoActivo();
  } else {
    traccion(porcentajeAPwm(acel, PWM_MIN_TRACCION));
  }
  direccion(porcentajeAPwm(dir, PWM_MIN_DIRECCION));
}

// ---------------- BLUETOOTH ----------------
class ServidorCB : public BLEServerCallbacks {
  void onConnect(BLEServer* servidor, esp_ble_gatts_cb_param_t* param) override {
    // Pedir conexión rápida: intervalo 7.5–15 ms (unidades de 1.25 ms),
    // latencia 0 y timeout de 1 s (unidades de 10 ms).
    // (updateConnParams funciona en todas las versiones del core; en las más
    //  nuevas está marcada como obsoleta, por eso se oculta ese aviso)
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"
    servidor->updateConnParams(param->connect.remote_bda, 6, 12, 0, 100);
#pragma GCC diagnostic pop
    ultimoComandoMs = millis();
    conectado = true;
  }
  void onDisconnect(BLEServer* servidor, esp_ble_gatts_cb_param_t* param) override {
    (void)servidor;
    (void)param;
    conectado = false;
    seDesconecto = true;
  }
};

class ComandoCB : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    size_t n = c->getLength();
    uint8_t* d = c->getData();
    if (d == nullptr || n < 5 || d[0] != MAGIC_CMD) return;

    portENTER_CRITICAL(&mux);
    cmdAcel  = (int8_t)d[1];
    cmdDir   = (int8_t)d[2];
    cmdFlags = d[3];
    cmdSeq   = d[4];
    hayComando = true;
    ultimoComandoMs = millis();
    portEXIT_CRITICAL(&mux);
  }
};

void iniciarBLE() {
  BLEDevice::init(NOMBRE_BLE);
  BLEDevice::setPower(ESP_PWR_LVL_P9);                        // máxima potencia
  BLEDevice::setPower(ESP_PWR_LVL_P9, ESP_BLE_PWR_TYPE_ADV);

  BLEServer* servidor = BLEDevice::createServer();
  servidor->setCallbacks(new ServidorCB());

  BLEService* servicio = servidor->createService(UUID_SERVICIO);

  BLECharacteristic* charComando = servicio->createCharacteristic(
      UUID_COMANDO,
      BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  charComando->setCallbacks(new ComandoCB());

  charTelemetria = servicio->createCharacteristic(
      UUID_TELEMETRIA, BLECharacteristic::PROPERTY_NOTIFY);
  charTelemetria->addDescriptor(new BLE2902());

  servicio->start();

  // Anuncio armado a mano para que el nombre llegue COMPLETO a la app:
  //   paquete principal  = banderas + UUID del servicio (la app filtra por él)
  //   respuesta al escaneo = solo el nombre (hasta 20 letras sin recortarse)
  BLEAdvertisementData datosAnuncio;
  datosAnuncio.setFlags(ESP_BLE_ADV_FLAG_GEN_DISC | ESP_BLE_ADV_FLAG_BREDR_NOT_SPT);
  datosAnuncio.setCompleteServices(BLEUUID(UUID_SERVICIO));
  BLEAdvertisementData datosRespuesta;
  datosRespuesta.setName(NOMBRE_BLE);

  BLEAdvertising* anuncio = BLEDevice::getAdvertising();
  anuncio->setAdvertisementData(datosAnuncio);
  anuncio->setScanResponseData(datosRespuesta);
  anuncio->setScanResponse(true);
  anuncio->setMinInterval(32);              // 20 ms (unidades de 0.625 ms)
  anuncio->setMaxInterval(48);              // 30 ms
  BLEDevice::startAdvertising();
}

void responderPing(uint8_t seq) {
  if (charTelemetria == nullptr) return;
  uint8_t r[2] = {MAGIC_TEL, seq};
  charTelemetria->setValue(r, 2);
  charTelemetria->notify();
}

// ---------------- LED DE ESTADO ----------------
void actualizarLed(uint32_t ahora) {
  bool encendido;
  if (!conectado)      encendido = (ahora / 500) % 2;   // parpadeo lento: esperando
  else if (enFailsafe) encendido = (ahora / 100) % 2;   // parpadeo rápido: sin señal
  else                 encendido = true;                // fijo: manejando
  digitalWrite(PIN_LED, encendido ? HIGH : LOW);
}

// ---------------- PRUEBA Y SERIAL ----------------
void paso(const char* nombre, int pwmTraccion, int pwmDireccion, int duracionMs) {
  Serial.printf("-> %s\n", nombre);
  traccion(pwmTraccion);
  direccion(pwmDireccion);
  delay(duracionMs);
  pararTodo();
  delay(800);
}

void pruebaMotores() {
  Serial.println("Prueba en 3 s... (llantas levantadas del suelo)");
  delay(3000);
  paso("Adelante",  170, 0, 1500);
  paso("Atras",    -170, 0, 1500);
  paso("Izquierda", 0, -230, 1000);
  paso("Derecha",   0,  230, 1000);
  Serial.println("Prueba terminada.");
}

void leerSerial() {
  if (!Serial.available()) return;
  switch (Serial.read()) {
    case 'w': traccion(170);   Serial.println("Adelante");  break;
    case 's': traccion(-170);  Serial.println("Atras");     break;
    case 'a': direccion(-230); Serial.println("Izquierda"); break;
    case 'd': direccion(230);  Serial.println("Derecha");   break;
    case 'x': direccion(0);    Serial.println("Centro");    break;
    case 'b': frenoActivo(); delay(300); traccion(0); Serial.println("Freno"); break;
    case 'q':
    case ' ': pararTodo();     Serial.println("Stop");      break;
    case 'p': pruebaMotores(); break;
  }
}

// ---------------- SETUP / LOOP ----------------
void setup() {
  Serial.begin(115200);

  pinMode(PIN_IN1, OUTPUT);
  pinMode(PIN_IN2, OUTPUT);
  pinMode(PIN_IN3, OUTPUT);
  pinMode(PIN_IN4, OUTPUT);
  pinMode(PIN_LED, OUTPUT);
  configurarPWM(PIN_ENA, CANAL_A);
  configurarPWM(PIN_ENB, CANAL_B);
  pararTodo();

  if (PRUEBA_AL_ENCENDER) pruebaMotores();

  iniciarBLE();
  Serial.printf("\nListo. Busca \"%s\" desde la app. MAC: %s\n",
                NOMBRE_BLE, BLEDevice::getAddress().toString().c_str());
}

void loop() {
  if (seDesconecto) {
    seDesconecto = false;
    pararTodo();
    enFailsafe = true;
    Serial.println("Desconectado: motores apagados, esperando reconexion...");
    delay(50);
    BLEDevice::startAdvertising();
  }

  bool nuevo;
  int8_t acel, dir;
  uint8_t flags, seq;
  uint32_t ultimo;
  portENTER_CRITICAL(&mux);
  nuevo  = hayComando;
  hayComando = false;
  acel   = cmdAcel;
  dir    = cmdDir;
  flags  = cmdFlags;
  seq    = cmdSeq;
  ultimo = ultimoComandoMs;
  portEXIT_CRITICAL(&mux);

  uint32_t ahora = millis();   // se lee DESPUÉS de "ultimo" para que la resta no se desborde

  if (nuevo) {
    if (enFailsafe) Serial.println("Conectado: recibiendo comandos");
    enFailsafe = false;
    aplicarComando(acel, dir, flags);
    if (flags & FLAG_PING) responderPing(seq);
  } else if (!enFailsafe && ahora - ultimo > FAILSAFE_MS) {
    pararTodo();
    enFailsafe = true;
    Serial.println("Failsafe: sin senal, motores apagados");
  }

  actualizarLed(ahora);
  leerSerial();
  delay(1);
}

/*
  Carrito RC — ESP32 + L298N
  ------------------------------------------------------------
  Al encender hace una prueba: adelante, atrás, izquierda, derecha.
  Después puedes manejarlo desde el Monitor Serie (115200 baud):
    w = adelante      s = atrás
    a = izquierda     d = derecha     x = enderezar (soltar dirección)
    q = parar todo    b = frenar      p = repetir la prueba
  Funciona con el core de ESP32 para Arduino 2.x y 3.x
*/

// ---------------- PINES ----------------
// Motor A: tracción (motor trasero) -> OUT1 / OUT2 del L298N
const int PIN_ENA = 25;   // PWM: velocidad
const int PIN_IN1 = 26;   // sentido
const int PIN_IN2 = 27;   // sentido

// Motor B: dirección (motor delantero) -> OUT3 / OUT4 del L298N
const int PIN_ENB = 32;   // PWM: fuerza del giro
const int PIN_IN3 = 33;   // sentido
const int PIN_IN4 = 13;   // sentido

// ---------------- AJUSTES ----------------
// Si en la prueba "Adelante" va para atrás, cambia a true (o voltea los cables del motor)
const bool INVERTIR_TRACCION  = false;
// Si "Izquierda" gira a la derecha, cambia a true
const bool INVERTIR_DIRECCION = false;

const int VEL_PRUEBA       = 170;  // 0-255 (~67 %). Súbelo para más velocidad
const int FUERZA_DIRECCION = 210;  // 0-255. Súbelo si las llantas no alcanzan a girar

const int PWM_FREQ = 1000;  // Hz
const int PWM_RES  = 8;     // bits -> rango 0-255
const int CANAL_A  = 0;     // solo se usan con el core 2.x
const int CANAL_B  = 1;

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

// Tracción: positivo = adelante, negativo = atrás, 0 = suelto
void traccion(int velocidad) {
  if (INVERTIR_TRACCION) velocidad = -velocidad;
  moverMotor(PIN_IN1, PIN_IN2, PIN_ENA, CANAL_A, velocidad);
}

// Dirección: positivo = derecha, negativo = izquierda, 0 = suelta (el resorte la centra)
void direccion(int fuerza) {
  if (INVERTIR_DIRECCION) fuerza = -fuerza;
  moverMotor(PIN_IN3, PIN_IN4, PIN_ENB, CANAL_B, fuerza);
}

// Freno activo del motor trasero (ambas entradas en HIGH con EN a tope)
void frenar() {
  digitalWrite(PIN_IN1, HIGH);
  digitalWrite(PIN_IN2, HIGH);
  escribirPWM(PIN_ENA, CANAL_A, 255);
  delay(300);
  traccion(0);
}

void pararTodo() {
  traccion(0);
  direccion(0);
}

// ---------------- PRUEBA ----------------
void paso(const char* nombre, int vTraccion, int fDireccion, int duracionMs) {
  Serial.printf("-> %s\n", nombre);
  traccion(vTraccion);
  direccion(fDireccion);
  delay(duracionMs);
  pararTodo();
  delay(800);  // pausa entre movimientos
}

void pruebaInicial() {
  Serial.println("\nPrueba en 3 s... (llantas levantadas del suelo)");
  delay(3000);
  paso("Adelante",   VEL_PRUEBA, 0, 1500);
  paso("Atras",     -VEL_PRUEBA, 0, 1500);
  paso("Izquierda",  0, -FUERZA_DIRECCION, 1000);
  paso("Derecha",    0,  FUERZA_DIRECCION, 1000);
  Serial.println("Prueba terminada.");
  Serial.println("Control: w/s = adelante/atras, a/d = giro, x = enderezar, q = parar, b = frenar, p = repetir prueba");
}

// ---------------- SETUP / LOOP ----------------
void setup() {
  Serial.begin(115200);

  pinMode(PIN_IN1, OUTPUT);
  pinMode(PIN_IN2, OUTPUT);
  pinMode(PIN_IN3, OUTPUT);
  pinMode(PIN_IN4, OUTPUT);
  configurarPWM(PIN_ENA, CANAL_A);
  configurarPWM(PIN_ENB, CANAL_B);
  pararTodo();

  pruebaInicial();
}

void loop() {
  if (!Serial.available()) return;

  char c = Serial.read();
  switch (c) {
    case 'w': traccion(VEL_PRUEBA);          Serial.println("Adelante");  break;
    case 's': traccion(-VEL_PRUEBA);         Serial.println("Atras");     break;
    case 'a': direccion(-FUERZA_DIRECCION);  Serial.println("Izquierda"); break;
    case 'd': direccion(FUERZA_DIRECCION);   Serial.println("Derecha");   break;
    case 'x': direccion(0);                  Serial.println("Centro");    break;
    case 'b': frenar();                      Serial.println("Freno");     break;
    case 'q':
    case ' ': pararTodo();                   Serial.println("Stop");      break;
    case 'p': pruebaInicial();                                            break;
  }
}

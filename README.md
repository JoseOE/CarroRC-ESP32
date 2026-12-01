# Carro RC con ESP32 y app Android por Bluetooth

Carro de radiocontrol rearmado con un **ESP32** y manejado desde una **app Android nativa** (Kotlin + Jetpack Compose) por **Bluetooth Low Energy**. Conexión de baja latencia (15–40 ms de ida y vuelta), failsafe que detiene el carro si se pierde la señal y una interfaz inspirada en el volante de un auto de carreras.

![Pantalla de manejo](docs/img/vista_manejando.png)

| Reversa | Frenando | Desconectado |
|---|---|---|
| ![Reversa](docs/img/vista_reversa.png) | ![Frenando](docs/img/vista_frenando.png) | ![Desconectado](docs/img/vista_desconectado.png) |

> Las imágenes son la maqueta del diseño; la app real se ve igual.

---

## Contenido

- [Características](#características)
- [Cómo funciona](#cómo-funciona)
- [Estructura del repositorio](#estructura-del-repositorio)
- [Hardware y conexiones](#hardware-y-conexiones)
- [Firmware del ESP32](#firmware-del-esp32)
- [App Android](#app-android)
- [Generar el APK](#generar-el-apk)
- [Cómo se maneja](#cómo-se-maneja)
- [Varios carros](#varios-carros)
- [Protocolo Bluetooth](#protocolo-bluetooth)
- [Por qué la conexión es rápida y segura](#por-qué-la-conexión-es-rápida-y-segura)
- [Arquitectura de la app](#arquitectura-de-la-app)
- [Diseño](#diseño)
- [Solución de problemas](#solución-de-problemas)
- [Créditos y licencias](#créditos-y-licencias)

---

## Características

- **Bluetooth LE con la librería que ya trae el ESP32**: no hay que instalar librerías extra ni emparejar el teléfono.
- **Baja latencia**: intervalo de conexión de 7.5–15 ms, escritura sin respuesta y envío inmediato al mover el dedo.
- **Failsafe**: si el ESP32 pasa 300 ms sin recibir datos, apaga los motores.
- **Reconexión automática** si se cae la señal.
- **Latencia en vivo** en la app (medida con pings).
- **Varios carros con el mismo código**: cada uno con su nombre; la app recuerda el tuyo por su MAC.
- **Controles para dos pulgares a la vez** (multitouch): acelerador, volante y freno.
- **Ajustes** de potencia máxima y fuerza de giro que se guardan en el teléfono.
- Pantalla horizontal, completa y siempre encendida.

---

## Cómo funciona

```mermaid
flowchart LR
    A["App Android<br/>Kotlin + Compose"] -- "BLE: paquetes de 5 bytes<br/>(al mover el dedo y cada 100 ms)" --> B["ESP32<br/>firmware Arduino"]
    B -- "notificación: respuesta al ping" --> A
    B -- "PWM + sentido" --> C["Driver L298N"]
    C --> D["Motor de tracción"]
    C --> E["Motor de dirección"]
    F["LiPo 2S 7.4 V"] --> C
    F -- "buck 5 V" --> B
```

1. La app busca carros que anuncien el **UUID del servicio** del proyecto y se conecta al que elegiste.
2. Cada vez que mueves un control manda un paquete con aceleración, dirección y freno.
3. El ESP32 convierte esos valores en PWM para el L298N, que mueve los motores.
4. Cada 500 ms un paquete lleva un ping; el ESP32 lo contesta y la app calcula la latencia.

---

## Estructura del repositorio

```
├── firmware/
│   ├── carro_ble/carro_ble.ino                    ← firmware principal (BLE)
│   └── carrito_prueba_l298n/carrito_prueba_l298n.ino  ← prueba de motores por Monitor Serie
├── app-android/CarroRC/                           ← proyecto de Android Studio
│   ├── app/src/main/java/com/chema/carrorc/
│   │   ├── Protocolo.kt          ← UUIDs y formato de paquetes
│   │   ├── CarBle.kt             ← toda la lógica Bluetooth
│   │   ├── App.kt                ← instancia única de CarBle
│   │   ├── MainActivity.kt       ← permisos, pantalla completa, une lógica e interfaz
│   │   └── ui/
│   │       ├── Tema.kt           ← colores, tipografías, formas, fibra de carbono
│   │       ├── Controles.kt      ← acelerador, volante, luces de cambio, ajustes, freno
│   │       └── PantallaControl.kt← acomodo, marcha, estado, lista de carros
│   ├── app/src/main/res/         ← fuentes, ícono, temas
│   └── licencias-fuentes/        ← licencias OFL de las tipografías
└── docs/img/                     ← capturas del diseño
```

---

## Hardware y conexiones

### Componentes

| Componente | Para qué | Notas |
|---|---|---|
| ESP32 DevKit (ESP32 clásico) | Cerebro y Bluetooth | En Arduino IDE: **ESP32 Dev Module** |
| Driver L298N | Mueve 2 motores DC en ambos sentidos | Pierde ~2 V; un TB6612FNG es más eficiente |
| Batería LiPo 2S (7.4 V) | Alimentación | Usar cargador balanceador |
| Convertidor buck a 5 V (LM2596 / MP1584) | Alimentar el ESP32 sin reinicios | Salida al pin VIN |
| Carro RC con 2 motores DC | Uno de tracción (atrás) y uno de dirección (adelante, con resorte) | |
| Teléfono Android 8.0 o más nuevo | Control | |

### Conexiones

| L298N | ESP32 | Función |
|---|---|---|
| ENA | GPIO 25 | Velocidad de tracción (PWM) |
| IN1 / IN2 | GPIO 26 / 27 | Sentido de tracción |
| ENB | GPIO 32 | Fuerza de la dirección (PWM) |
| IN3 / IN4 | GPIO 33 / 13 | Sentido de la dirección |
| GND | GND | **Tierra común (obligatoria)** |
| OUT1 / OUT2 | — | Motor de tracción |
| OUT3 / OUT4 | — | Motor de dirección |
| 12V / GND | — | Positivo y negativo de la LiPo |

**Importante**

- **Quita los jumpers de ENA y ENB** del L298N; si se quedan, los motores van siempre a tope. El jumper de 5V se deja.
- **Alimenta el ESP32 con el buck a 5 V** (pin VIN), no del 5 V del L298N: al acelerar cae el voltaje y el ESP32 se reinicia.
- Se evitan a propósito el **GPIO 12** (si queda en alto, el ESP32 no arranca), el **GPIO 14** (pulsos al encender) y los **GPIO 34–39** (solo son entradas).

---

## Firmware del ESP32

### Requisitos

1. **Arduino IDE 2** — [arduino.cc/en/software](https://www.arduino.cc/en/software)
2. En **Archivo → Preferencias → URLs adicionales del gestor de tarjetas** agrega:
   ```
   https://espressif.github.io/arduino-esp32/package_esp32_index.json
   ```
3. **Herramientas → Placa → Gestor de tarjetas** → instala **esp32 by Espressif Systems** (2.x o 3.x; el código funciona con ambas).
4. Si no aparece el puerto COM, instala el driver de tu placa (**CP210x** o **CH340**).

No se necesita ninguna librería extra: se usa la librería BLE incluida en el core del ESP32.

### Subirlo

1. Abre `firmware/carro_ble/carro_ble.ino`.
2. **Herramientas → Placa → esp32 → ESP32 Dev Module** y elige el puerto.
3. Sube el código. Si se queda en `Connecting…`, mantén presionado **BOOT**.
4. En el Monitor Serie (115200) debe aparecer: `Listo. Busca "<nombre>" desde la app.`

### Ajustes (al inicio del `.ino`)

| Constante | Valor | Para qué |
|---|---|---|
| `NOMBRE_BLE` | `"CarroRC"` | Nombre con el que aparece en la app. **Distinto en cada carro** (máx. 20 letras, sin acentos ni ñ) |
| `INVERTIR_TRACCION` | `true` | Cámbialo si "adelante" va hacia atrás |
| `INVERTIR_DIRECCION` | `false` | Cámbialo si "izquierda" gira a la derecha |
| `PWM_MIN_TRACCION` | `70` | PWM mínimo para que el carro arranque con poco acelerador |
| `PWM_MIN_DIRECCION` | `140` | PWM mínimo para vencer el resorte de la dirección |
| `FAILSAFE_MS` | `300` | Tiempo sin señal antes de apagar los motores |
| `PRUEBA_AL_ENCENDER` | `false` | `true` = adelante/atrás/izq/der al prender (llantas en el aire) |

### LED de la placa

| LED | Significa |
|---|---|
| Parpadeo lento | Esperando a la app |
| Fijo | Conectado y recibiendo comandos |
| Parpadeo rápido | Conectado pero sin comandos (failsafe activo) |

### Pruebas sin la app

Desde el Monitor Serie: `w`/`s` adelante/atrás, `a`/`d` izquierda/derecha, `x` centrar, `q` parar, `b` frenar, `p` prueba completa.

`firmware/carrito_prueba_l298n/` es un sketch más simple solo para probar el cableado de los motores (hace adelante, atrás, izquierda y derecha al encender).

---

## App Android

### Requisitos

- **Android Studio** (Ladybug 2024.2 o más nuevo) — [developer.android.com/studio](https://developer.android.com/studio)
- Teléfono con **Android 8.0+** y Bluetooth LE

Versiones del proyecto: AGP 8.7.3, Gradle 8.10.2, Kotlin 2.0.21, Compose BOM 2024.12.01, `compileSdk`/`targetSdk` 35, `minSdk` 26.

### Abrir y ejecutar

1. Android Studio → **File → Open** → carpeta `app-android/CarroRC` → **Trust Project**.
2. Espera el **Gradle Sync** (la primera vez descarga dependencias y tarda varios minutos). Si pide instalar el SDK 35, acepta.
3. En el teléfono activa **Opciones de desarrollador** (toca 7 veces "Número de compilación") y **Depuración USB**. En Xiaomi activa también **Instalar vía USB**.
4. Conecta el teléfono, elígelo arriba en Android Studio y presiona **▶ Run**.

---

## Generar el APK

### APK de prueba (debug)

1. Menú **☰ → Build → Generate App Bundles or APKs → Generate APKs**
   (en versiones anteriores: **Build → Build Bundle(s) / APK(s) → Build APK(s)**).
2. Clic en **locate** cuando termine. El archivo queda en
   `app-android/CarroRC/app/build/outputs/apk/debug/app-debug.apk`.

Desde la terminal:

```bash
cd app-android/CarroRC
./gradlew assembleDebug        # Windows: .\gradlew.bat assembleDebug
```

### Instalar en el teléfono

1. Pasa el APK al teléfono (cable, Drive, WhatsApp…) y ábrelo.
2. Permite **"Instalar apps desconocidas"** y toca **Instalar**.
3. Si Play Protect avisa, elige **Instalar de todas formas**.

### APK firmado para compartir (release)

1. **☰ → Build → Generate Signed App Bundle or APK… → APK**.
2. **Create new…** para crear tu llave (keystore). **Guárdala con sus contraseñas**: sin ella no podrás actualizar la app.
3. Variante **release** → **Create**. Queda en `app-android/CarroRC/app/release/app-release.apk`.

> Por comodidad, `app/build.gradle.kts` firma la variante release con la llave de debug, así que `./gradlew assembleRelease` también genera un APK instalable.

Para una versión nueva sube `versionCode` y `versionName` en `app/build.gradle.kts`. Si el APK se generó en otra computadora, desinstala la versión anterior antes de instalar.

---

## Cómo se maneja

1. Prende el carro (LED parpadeando lento) con las llantas en el aire para la primera prueba.
2. Abre la app → **Conectar** → acepta el permiso de **Dispositivos cercanos**.
3. La primera vez aparece **Elige tu carro**: toca el tuyo.
4. Las luces de cambio hacen un barrido y arriba aparece la latencia.

| Control | Cómo |
|---|---|
| **Acelerador** (pulgar izquierdo) | Pon el dedo donde sea y arrastra: arriba = adelante, abajo = reversa. Al soltar se detiene. |
| **Volante** (pulgar derecho) | Arrastra a izquierda o derecha. Al soltar, el resorte centra las llantas. |
| **Freno** | Mantén presionado para frenar el motor en seco. |
| **Potencia** | Bloques de 10 %: limita la velocidad máxima (30–100 %). |
| **Fuerza de giro** | Fuerza del motor de dirección (40–100 %). |
| **Marcha** | **D** adelante, **N** neutral, **R** reversa, junto a la potencia real que sale al motor. |
| **Luces de cambio** | Verde → rojo → azul según el acelerador; naranjas en reversa; rojas al frenar. |
| **ms** | Latencia de ida y vuelta: verde < 40, amarillo < 80, rojo > 80. |

---

## Varios carros

1. En el firmware de cada carro cambia solo `NOMBRE_BLE` y súbelo a su ESP32.
2. En la app toca **Conectar** (o **Cambiar** si ya habías elegido uno): aparece la lista de carros cercanos con nombre y señal.
3. El que toques se guarda por su **MAC** (única de cada ESP32). Desde entonces el teléfono **solo se conecta a ese**, aunque haya otros prendidos.

- Cada teléfono maneja su propio carro; pueden correr varios a la vez.
- Un ESP32 acepta **un teléfono a la vez**: si ya está conectado, no aparece en la lista.
- Si cambias el nombre de un carro, la app lo actualiza sola.
- Si dos carros tienen el mismo nombre, se distinguen por la "Placa" (últimos dígitos de la MAC).

---

## Protocolo Bluetooth

| Elemento | UUID |
|---|---|
| Servicio | `7a1c0001-5e3b-4b8e-9f2a-6c0d4e2b8a10` |
| COMANDO (app → carro, write / write without response) | `7a1c0002-5e3b-4b8e-9f2a-6c0d4e2b8a10` |
| TELEMETRÍA (carro → app, notify) | `7a1c0003-5e3b-4b8e-9f2a-6c0d4e2b8a10` |

**Paquete de comando (5 bytes)**

| Byte | Contenido | Rango |
|---|---|---|
| 0 | Cabecera | `0xA5` |
| 1 | Aceleración (+ adelante, − reversa) | −100 a 100 |
| 2 | Dirección (+ derecha, − izquierda) | −100 a 100 |
| 3 | Banderas: bit 0 = freno, bit 1 = ping | 0–3 |
| 4 | Secuencia | 0–255 |

**Respuesta al ping (2 bytes):** `[0x5A] [secuencia]`

| Tiempo | Valor |
|---|---|
| Anuncio del ESP32 | cada 20–30 ms |
| Intervalo de conexión pedido | 7.5–15 ms |
| Envío al mover un control | inmediato (máx. cada 15 ms) |
| Keepalive | cada 100 ms |
| Ping de latencia | cada 500 ms |
| Failsafe del ESP32 | 300 ms sin datos |

Si cambias el protocolo, cámbialo en `carro_ble.ino` **y** en `Protocolo.kt`.

---

## Por qué la conexión es rápida y segura

**ESP32**
- Se anuncia cada 20–30 ms: el teléfono lo encuentra casi al instante.
- Al conectar pide un intervalo de 7.5–15 ms (lo normal son 30–50 ms) y usa la máxima potencia de radio.
- Los comandos llegan sin confirmación (write without response).
- El callback de Bluetooth solo copia datos con una sección crítica; `loop()` aplica los motores. No hay choques entre tareas.
- Failsafe de 300 ms y apagado inmediato al desconectarse; vuelve a anunciarse solo.

**App**
- Escaneo `LOW_LATENCY` filtrado por UUID (y por MAC del carro elegido).
- `connectGatt` directo y `CONNECTION_PRIORITY_HIGH`.
- Los gestos llaman al envío directamente, sin esperar al siguiente cuadro de pantalla.
- Reconexión: primero directo al mismo carro (3 intentos) y luego por escaneo.
- Respeta el límite de Android de 5 escaneos cada 30 s.
- Al salir de la app el carro se detiene.

---

## Arquitectura de la app

| Archivo | Responsabilidad |
|---|---|
| `Protocolo.kt` | UUIDs, armado de paquetes y lectura del ping |
| `CarBle.kt` | Escaneo, conexión, envío, reconexión, latencia, lista de carros y carro guardado. Expone el estado con `StateFlow` |
| `App.kt` | Una sola instancia de `CarBle` que sobrevive si la pantalla se recrea |
| `MainActivity.kt` | Permisos (Android 12+ y anteriores), encender Bluetooth, pantalla completa y siempre encendida |
| `ui/Tema.kt` | Colores, tipografías, formas y fondo de fibra de carbono |
| `ui/Controles.kt` | Palancas flotantes multitouch, escalera de luces, volante, luces de cambio, barras de ajuste, freno |
| `ui/PantallaControl.kt` | Acomodo de la pantalla, marcha, estado, latencia y lista "Elige tu carro" |

La lógica Bluetooth (`CarBle`) no sabe nada de la interfaz: se puede rediseñar la pantalla sin tocar la conexión.

---

## Diseño

Concepto: **la app es el volante y el tablero de un auto de carreras**.

| Color | Hex | Uso |
|---|---|---|
| Carbón | `#121417` | Fondo con textura de fibra de carbono |
| Hueso | `#F2EDE4` | Texto principal y volante |
| Grafito | `#8B9099` | Etiquetas |
| Papaya | `#FF7A1A` | Color de marca, botón principal, reversa |
| Verde / Rojo / Azul LED | `#2BE04A` / `#FF2E2E` / `#2F7BFF` | Luces de cambio (secuencia de F1), estados |

- **Tipografías:** [Russo One](https://fonts.google.com/specimen/Russo+One) para números, marcha y freno; [Chakra Petch](https://fonts.google.com/specimen/Chakra+Petch) para textos.
- **Formas:** esquinas cortadas en diagonal (`CutCornerShape`), como piezas de carrocería.
- **Protagonistas:** las luces de cambio y la marcha gigante; el resto es discreto.
- **Movimiento:** un solo efecto especial, el barrido de luces al conectar, como un auto al encender.
- **Ícono:** volante de fondo plano con marca papaya (ícono adaptativo vectorial).

---

## Solución de problemas

| Problema | Solución |
|---|---|
| `This chip is ESP32, not ESP32-P4` | Elige la placa **ESP32 Dev Module** |
| Solo funciona un motor | Prueba el motor directo con pilas; cámbialo de canal; revisa pines 32/33/13 y que quitaste el jumper de ENB |
| El ESP32 se reinicia al acelerar | Aliméntalo con el buck a 5 V por VIN |
| La lista no muestra mi carro | El LED debe parpadear lento (si está fijo, otro teléfono ya está conectado). Toca **Buscar de nuevo** |
| La app se queda en "Buscando…" | Reinicia el ESP32 y revisa el Monitor Serie |
| Android 11 o menos no encuentra nada | Enciende la **Ubicación** del teléfono |
| `Falló la conexión (133)` | Apaga y prende el Bluetooth del teléfono |
| `INSTALL_FAILED_USER_RESTRICTED` (Xiaomi) | Opciones de desarrollador → **Instalar vía USB** |
| `Unsupported class file major version` | Settings → Build Tools → Gradle → **Gradle JDK** = 17 o 21 |
| Android Studio pide actualizar AGP | Opcional; el proyecto funciona como está |
| El sketch no cabe | Herramientas → Partition Scheme → **Huge APP** |

---

## Créditos y licencias

Desarrollado por **José María Ortiz Escamilla** ([@JoseOE](https://github.com/JoseOE)) — Ingeniería en TIC, ITSOEH.

Tipografías **Russo One** y **Chakra Petch** bajo [SIL Open Font License 1.1](app-android/CarroRC/licencias-fuentes/).

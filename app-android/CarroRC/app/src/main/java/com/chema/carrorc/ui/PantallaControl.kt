package com.chema.carrorc.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chema.carrorc.CarroEncontrado
import com.chema.carrorc.CarroGuardado
import com.chema.carrorc.Estado
import com.chema.carrorc.InfoConexion
import com.chema.carrorc.Seleccion
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pantalla de manejo (horizontal), inspirada en el volante de un auto de carreras:
 *  - Arriba: estado, luces de cambio, latencia y conexión.
 *  - Pulgar izquierdo: acelerador (escalera de luces).
 *  - Centro: marcha (D / N / R), potencia de salida, ajustes y freno.
 *  - Pulgar derecho: volante.
 */
@Composable
fun PantallaControl(
    info: InfoConexion,
    carro: CarroGuardado?,
    seleccion: Seleccion?,
    potenciaInicial: Int,
    giroInicial: Int,
    onConectar: () -> Unit,
    onDesconectar: () -> Unit,
    onCambiarCarro: () -> Unit,
    onElegirCarro: (CarroEncontrado) -> Unit,
    onCerrarSeleccion: () -> Unit,
    onControl: (acel: Int, dir: Int, freno: Boolean) -> Unit,
    onGuardarAjustes: (potencia: Int, giro: Int) -> Unit,
) {
    var vAcel by remember { mutableFloatStateOf(0f) }
    var vDir by remember { mutableFloatStateOf(0f) }
    var frenando by remember { mutableStateOf(false) }
    var potencia by remember { mutableFloatStateOf(potenciaInicial.coerceIn(30, 100) / 100f) }
    var giro by remember { mutableFloatStateOf(giroInicial.coerceIn(40, 100) / 100f) }
    val onControlActual by rememberUpdatedState(onControl)

    // Se llama directo desde los gestos (sin esperar al siguiente cuadro) para no sumar latencia
    fun enviar() {
        onControlActual(
            (vAcel * potencia * 100).roundToInt(),
            (vDir * giro * 100).roundToInt(),
            frenando,
        )
    }

    fun guardar() = onGuardarAjustes((potencia * 100).roundToInt(), (giro * 100).roundToInt())

    val conectado = info.estado == Estado.CONECTADO
    val acelSalida = (vAcel * potencia * 100).roundToInt()

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .fibraDeCarbono()
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        // ---------- Barra superior ----------
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IndicadorEstado(info, Modifier.weight(1f))
            LucesCambio(
                nivel = abs(acelSalida) / 100f,
                reversa = acelSalida < 0,
                frenando = frenando,
                conectado = conectado,
                modifier = Modifier
                    .weight(1.25f)
                    .height(18.dp),
            )
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (conectado) {
                    Latencia(info.latenciaMs)
                    Spacer(Modifier.width(12.dp))
                }
                if (info.estado == Estado.DESCONECTADO && carro != null) {
                    BotonCorte("Cambiar", primario = false, onClick = onCambiarCarro)
                    Spacer(Modifier.width(8.dp))
                }
                BotonConexion(info.estado, onConectar, onDesconectar)
            }
        }

        Spacer(Modifier.height(10.dp))

        // ---------- Controles ----------
        Row(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PadAcelerador(
                valor = vAcel,
                onValor = {
                    vAcel = it
                    enviar()
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )

            Column(
                Modifier
                    .weight(1.15f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Tablero(
                    acelSalida = acelSalida,
                    frenando = frenando,
                    conectado = conectado,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BarraAjuste(
                        titulo = "Potencia",
                        valor = potencia,
                        rango = 0.3f..1f,
                        color = Colores.Papaya,
                        onValor = {
                            potencia = it
                            enviar()
                        },
                        onTerminar = { guardar() },
                        modifier = Modifier.weight(1f),
                    )
                    BarraAjuste(
                        titulo = "Fuerza de giro",
                        valor = giro,
                        rango = 0.4f..1f,
                        color = Colores.Hueso.copy(alpha = 0.75f),
                        onValor = {
                            giro = it
                            enviar()
                        },
                        onTerminar = { guardar() },
                        modifier = Modifier.weight(1f),
                    )
                }
                BotonFreno(
                    onFreno = {
                        frenando = it
                        enviar()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                )
            }

            PadDireccion(
                valor = vDir,
                onValor = {
                    vDir = it
                    enviar()
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }
    }

    // ---------- Lista para elegir carro (encima de todo) ----------
    if (seleccion != null) {
        SelectorCarro(
            seleccion = seleccion,
            direccionActual = carro?.direccion,
            onElegir = onElegirCarro,
            onBuscarDeNuevo = onCambiarCarro,
            onCerrar = onCerrarSeleccion,
        )
    }
    }
}

/**
 * Lista de carros prendidos cerca. Cada uno aparece con el NOMBRE_BLE de su firmware.
 * El que toques se guarda y la app se conecta solo a ese.
 */
@Composable
private fun SelectorCarro(
    seleccion: Seleccion,
    direccionActual: String?,
    onElegir: (CarroEncontrado) -> Unit,
    onBuscarDeNuevo: () -> Unit,
    onCerrar: () -> Unit,
) {
    // Fondo oscuro que bloquea los controles de atrás; tocarlo cierra la lista
    Box(
        Modifier
            .fillMaxSize()
            .background(Colores.Carbon.copy(alpha = 0.92f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onCerrar,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(440.dp)
                .fillMaxHeight(0.88f)
                .clip(Formas.Panel)
                .background(Colores.CarbonTejido)
                .border(1.dp, Colores.Borde, Formas.Panel)
                // Absorbe los toques dentro del panel para que no lo cierren
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Elige tu carro",
                    style = TextStyle(fontFamily = Fuentes.Display, fontSize = 22.sp, color = Colores.Hueso),
                    modifier = Modifier.weight(1f),
                )
                if (seleccion.buscando) {
                    PuntoEstado(Colores.LedAmarillo, pulsando = true)
                    Spacer(Modifier.width(8.dp))
                    Text("Buscando", style = Estilos.Etiqueta)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text("Aparecen con el nombre que les pusiste en el firmware.", style = Estilos.Etiqueta)
            Spacer(Modifier.height(14.dp))

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (seleccion.carros.isEmpty()) {
                    Text(
                        text = if (seleccion.buscando) {
                            "Prende el carro; aparecerá aquí en un segundo."
                        } else {
                            "No encontré ningún carro. Revisa que esté prendido y busca de nuevo."
                        },
                        style = Estilos.Etiqueta.copy(color = Colores.Hueso),
                    )
                }
                seleccion.carros.forEach { carro ->
                    FilaCarro(
                        carro = carro,
                        esElActual = carro.direccion == direccionActual,
                        onClick = { onElegir(carro) },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BotonCorte("Cancelar", primario = false, onClick = onCerrar)
                if (!seleccion.buscando) {
                    Spacer(Modifier.width(10.dp))
                    BotonCorte("Buscar de nuevo", primario = true, onClick = onBuscarDeNuevo)
                }
            }
        }
    }
}

@Composable
private fun FilaCarro(carro: CarroEncontrado, esElActual: Boolean, onClick: () -> Unit) {
    val barras = when {
        carro.rssi >= -60 -> 3
        carro.rssi >= -75 -> 2
        else -> 1
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(Formas.Boton)
            .background(Colores.Panel)
            .border(1.dp, if (esElActual) Colores.Papaya else Colores.Borde, Formas.Boton)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(carro.nombre, style = Estilos.Titulo, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = if (esElActual) "El último que usaste" else "Placa ${carro.direccion.takeLast(5)}",
                style = Estilos.Etiqueta,
            )
        }
        BarrasSenal(barras = barras, color = Colores.LedVerde)
    }
}

/** Marcha grande (D adelante, N neutral, R reversa) y potencia que de verdad sale al motor. */
@Composable
private fun Tablero(acelSalida: Int, frenando: Boolean, conectado: Boolean, modifier: Modifier = Modifier) {
    val marcha = when {
        acelSalida > 0 -> "D"
        acelSalida < 0 -> "R"
        else -> "N"
    }
    val colorMarcha = when {
        frenando -> Colores.Carbon
        !conectado -> Colores.Grafito
        acelSalida > 0 -> Colores.LedVerde
        acelSalida < 0 -> Colores.Papaya
        else -> Colores.Hueso
    }
    Row(
        modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 92.dp, height = 108.dp)
                .clip(Formas.Marcha)
                .background(if (frenando) Colores.LedRojo else Colores.Panel)
                .border(1.dp, if (frenando) Colores.LedRojo else Colores.Borde, Formas.Marcha),
            contentAlignment = Alignment.Center,
        ) {
            Text(marcha, style = TextStyle(fontFamily = Fuentes.Display, fontSize = 78.sp, color = colorMarcha))
        }
        Spacer(Modifier.width(18.dp))
        Column(Modifier.width(132.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "${abs(acelSalida)}",
                    style = TextStyle(
                        fontFamily = Fuentes.Display,
                        fontSize = 64.sp,
                        color = if (conectado) Colores.Hueso else Colores.Grafito,
                    ),
                )
                Text(
                    text = "%",
                    style = TextStyle(fontFamily = Fuentes.Display, fontSize = 24.sp, color = Colores.Grafito),
                    modifier = Modifier.padding(start = 4.dp, bottom = 10.dp),
                )
            }
            Text(if (frenando) "Frenando" else "Potencia de salida", style = Estilos.Etiqueta)
        }
    }
}

@Composable
private fun IndicadorEstado(info: InfoConexion, modifier: Modifier = Modifier) {
    val (color, titulo) = when (info.estado) {
        Estado.CONECTADO -> Colores.LedVerde to "Conectado"
        Estado.CONECTANDO -> Colores.LedAmarillo to "Conectando"
        Estado.BUSCANDO -> Colores.LedAmarillo to "Buscando"
        Estado.DESCONECTADO -> Colores.Grafito to "Desconectado"
    }
    val esperando = info.estado == Estado.BUSCANDO || info.estado == Estado.CONECTANDO
    val subtitulo = if (info.estado == Estado.CONECTADO) info.nombre ?: info.mensaje else info.mensaje

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        PuntoEstado(color, pulsando = esperando)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(titulo, style = Estilos.Titulo, maxLines = 1)
            Text(subtitulo, style = Estilos.Etiqueta, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Punto de color; parpadea mientras busca o conecta. */
@Composable
private fun PuntoEstado(color: Color, pulsando: Boolean) {
    val pulso = rememberInfiniteTransition(label = "pulso")
    val alfa by pulso.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 650), RepeatMode.Reverse),
        label = "alfa",
    )
    Box(
        Modifier
            .size(10.dp)
            .graphicsLayer { alpha = if (pulsando) alfa else 1f }
            .clip(CircleShape)
            .background(color),
    )
}

/** Tres barritas de señal (0 a 3 encendidas). */
@Composable
private fun BarrasSenal(barras: Int, color: Color) {
    Canvas(Modifier.size(width = 16.dp, height = 14.dp)) {
        val ancho = 4.dp.toPx()
        val hueco = 2.dp.toPx()
        listOf(0.4f, 0.7f, 1f).forEachIndexed { i, alto ->
            val h = size.height * alto
            drawRect(
                color = if (i < barras) color else Colores.LedApagado,
                topLeft = Offset(i * (ancho + hueco), size.height - h),
                size = Size(ancho, h),
            )
        }
    }
}

/** Latencia de ida y vuelta medida con pings: verde < 40 ms, amarillo < 80 ms, rojo más. */
@Composable
private fun Latencia(ms: Int?) {
    val (color, barras) = when {
        ms == null -> Colores.Grafito to 0
        ms < 40 -> Colores.LedVerde to 3
        ms < 80 -> Colores.LedAmarillo to 2
        else -> Colores.LedRojo to 1
    }
    Row(verticalAlignment = Alignment.Bottom) {
        BarrasSenal(barras = barras, color = color)
        Spacer(Modifier.width(4.dp))
        Text(if (ms == null) "— ms" else "$ms ms", style = Estilos.Valor.copy(color = color))
    }
}

/** Botón con esquinas cortadas: papaya si es la acción principal, gris si es secundaria. */
@Composable
private fun BotonCorte(texto: String, primario: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(36.dp)
            .clip(Formas.Boton)
            .background(if (primario) Colores.Papaya else Colores.Borde)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(texto, style = Estilos.Boton.copy(color = if (primario) Colores.Carbon else Colores.Hueso))
    }
}

@Composable
private fun BotonConexion(estado: Estado, onConectar: () -> Unit, onDesconectar: () -> Unit) {
    val desconectado = estado == Estado.DESCONECTADO
    BotonCorte(
        texto = when (estado) {
            Estado.DESCONECTADO -> "Conectar"
            Estado.CONECTADO -> "Desconectar"
            else -> "Cancelar"
        },
        primario = desconectado,
        onClick = if (desconectado) onConectar else onDesconectar,
    )
}

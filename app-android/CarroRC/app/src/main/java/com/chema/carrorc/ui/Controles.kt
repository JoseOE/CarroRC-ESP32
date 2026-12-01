package com.chema.carrorc.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/** Recorrido del dedo para llegar al 100 %. */
private val RECORRIDO = 90.dp

/** Ignora movimientos muy pequeños del dedo (6 %) y reescala el resto a 0..1. */
private fun zonaMuerta(v: Float): Float {
    val zona = 0.06f
    return if (abs(v) < zona) 0f else sign(v) * (abs(v) - zona) / (1f - zona)
}

/** Colores de las luces de cambio: verde, rojo y azul, como en un volante de carreras. */
private fun colorLuz(fraccion: Float): Color = when {
    fraccion <= 1f / 3f -> Colores.LedVerde
    fraccion <= 2f / 3f -> Colores.LedRojo
    else -> Colores.LedAzul
}

private fun Modifier.panel(): Modifier = this
    .clip(Formas.Panel)
    .background(Colores.Panel)
    .border(1.dp, Colores.Borde, Formas.Panel)

// =====================================================================
// Palanca flotante: donde pones el pulgar es el cero; arrastrar RECORRIDO = 100 %.
// Cada zona atiende a su propio dedo, así que las dos se usan a la vez.
// =====================================================================
@Composable
private fun ZonaPalanca(
    vertical: Boolean,
    onValor: (Float) -> Unit,
    modifier: Modifier = Modifier,
    contenido: @Composable BoxScope.(toque: Offset?) -> Unit,
) {
    val onValorActual by rememberUpdatedState(onValor)
    val haptico = LocalHapticFeedback.current
    val recorridoPx = with(LocalDensity.current) { RECORRIDO.toPx() }
    var toque by remember { mutableStateOf<Offset?>(null) }

    Box(
        modifier.pointerInput(vertical, recorridoPx) {
            awaitEachGesture {
                val inicio = awaitFirstDown(requireUnconsumed = false)
                inicio.consume()
                toque = inicio.position
                haptico.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                try {
                    while (true) {
                        val evento = awaitPointerEvent()
                        val cambio = evento.changes.firstOrNull { it.id == inicio.id } ?: break
                        if (!cambio.pressed) break
                        val delta = cambio.position - inicio.position
                        val bruto = if (vertical) -delta.y / recorridoPx else delta.x / recorridoPx
                        onValorActual(zonaMuerta(bruto.coerceIn(-1f, 1f)))
                        cambio.consume()
                    }
                } finally {
                    // Al soltar (o si Android cancela el toque) siempre vuelve a cero
                    toque = null
                    onValorActual(0f)
                }
            }
        },
    ) {
        contenido(this, toque)
    }
}

// =====================================================================
// Acelerador: escalera de luces. Arriba = adelante (verde → rojo → azul),
// abajo = reversa (papaya).
// =====================================================================
@Composable
fun PadAcelerador(valor: Float, onValor: (Float) -> Unit, modifier: Modifier = Modifier) {
    ZonaPalanca(vertical = true, onValor = onValor, modifier = modifier.panel()) { toque ->
        Canvas(Modifier.fillMaxSize()) {
            val peldanos = 12
            val cx = size.width / 2f
            val cy = size.height / 2f
            val paso = size.height * 0.40f / peldanos
            val anchoMax = size.width * 0.46f
            val grosor = paso * 0.55f

            drawLine(
                color = Colores.Borde,
                start = Offset(size.width * 0.2f, cy),
                end = Offset(size.width * 0.8f, cy),
                strokeWidth = 2.dp.toPx(),
            )
            for (i in 1..peldanos) {
                val f = i / peldanos.toFloat()
                val ancho = anchoMax * (0.45f + 0.55f * f)
                val yAdelante = cy - i * paso + paso / 2f
                val yReversa = cy + i * paso - paso / 2f
                val adelanteEncendido = valor > 0f && f <= valor + 0.0001f
                val reversaEncendida = valor < 0f && f <= -valor + 0.0001f
                drawLine(
                    color = if (adelanteEncendido) colorLuz(f) else Colores.LedApagado,
                    start = Offset(cx - ancho / 2f, yAdelante),
                    end = Offset(cx + ancho / 2f, yAdelante),
                    strokeWidth = grosor,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (reversaEncendida) Colores.Papaya else Colores.LedApagado,
                    start = Offset(cx - ancho / 2f, yReversa),
                    end = Offset(cx + ancho / 2f, yReversa),
                    strokeWidth = grosor,
                    cap = StrokeCap.Round,
                )
            }
            if (toque != null) {
                drawCircle(
                    color = Colores.Hueso.copy(alpha = 0.18f),
                    radius = 40.dp.toPx(),
                    center = toque,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }
        Text("Adelante", style = Estilos.Etiqueta, modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp))
        Text("Reversa", style = Estilos.Etiqueta, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp))
    }
}

// =====================================================================
// Dirección: volante de fondo plano que gira con tu pulgar.
// =====================================================================
@Composable
fun PadDireccion(valor: Float, onValor: (Float) -> Unit, modifier: Modifier = Modifier) {
    // Solo suaviza el dibujo; el valor se envía al carro sin esperar la animación
    val giroVisual by animateFloatAsState(
        targetValue = valor,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "volante",
    )
    ZonaPalanca(vertical = false, onValor = onValor, modifier = modifier.panel()) { toque ->
        Canvas(Modifier.fillMaxSize()) {
            val radio = min(size.width, size.height) * 0.30f
            val c = Offset(size.width / 2f, size.height / 2f - 14.dp.toPx())
            val grosor = radio * 0.16f
            fun punto(grados: Float): Offset {
                val rad = Math.toRadians(grados.toDouble())
                return Offset(c.x + radio * cos(rad).toFloat(), c.y + radio * sin(rad).toFloat())
            }

            rotate(degrees = giroVisual * 90f, pivot = c) {
                // Rayos
                drawLine(Colores.Grafito, Offset(c.x - radio, c.y), Offset(c.x + radio, c.y), strokeWidth = grosor * 0.7f)
                drawLine(Colores.Grafito, c, Offset(c.x, c.y + radio * 0.866f), strokeWidth = grosor * 0.7f)
                // Aro con fondo plano
                drawArc(
                    color = Colores.Hueso,
                    startAngle = 120f,
                    sweepAngle = 300f,
                    useCenter = false,
                    topLeft = Offset(c.x - radio, c.y - radio),
                    size = Size(radio * 2f, radio * 2f),
                    style = Stroke(width = grosor, cap = StrokeCap.Round),
                )
                drawLine(Colores.Hueso, punto(60f), punto(120f), strokeWidth = grosor, cap = StrokeCap.Round)
                // Marca de centro (arriba), como en los volantes de carreras
                drawArc(
                    color = Colores.Papaya,
                    startAngle = 262f,
                    sweepAngle = 16f,
                    useCenter = false,
                    topLeft = Offset(c.x - radio, c.y - radio),
                    size = Size(radio * 2f, radio * 2f),
                    style = Stroke(width = grosor * 1.05f),
                )
                // Centro
                drawCircle(Colores.Borde, radius = radio * 0.28f, center = c)
                drawCircle(Colores.Hueso, radius = radio * 0.28f, center = c, style = Stroke(width = 2.dp.toPx()))
            }

            // Riel con el valor exacto
            val yRiel = c.y + radio + 34.dp.toPx()
            val mitad = radio * 1.2f
            val gruesoRiel = 6.dp.toPx()
            drawLine(Colores.LedApagado, Offset(c.x - mitad, yRiel), Offset(c.x + mitad, yRiel), strokeWidth = gruesoRiel, cap = StrokeCap.Round)
            drawLine(Colores.Hueso, Offset(c.x, yRiel), Offset(c.x + mitad * valor, yRiel), strokeWidth = gruesoRiel, cap = StrokeCap.Round)
            drawLine(Colores.Grafito, Offset(c.x, yRiel - 9.dp.toPx()), Offset(c.x, yRiel + 9.dp.toPx()), strokeWidth = 2.dp.toPx())

            if (toque != null) {
                drawCircle(
                    color = Colores.Hueso.copy(alpha = 0.18f),
                    radius = 40.dp.toPx(),
                    center = toque,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }
        Text("Izquierda", style = Estilos.Etiqueta, modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 10.dp))
        Text("Derecha", style = Estilos.Etiqueta, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 10.dp))
    }
}

// =====================================================================
// Luces de cambio: 5 verdes, 5 rojas y 5 azules. Al conectar hacen un barrido
// de prueba, como el tablero de un auto al encender.
// =====================================================================
@Composable
fun LucesCambio(
    nivel: Float,
    reversa: Boolean,
    frenando: Boolean,
    conectado: Boolean,
    modifier: Modifier = Modifier,
) {
    val barrido = remember { Animatable(0f) }
    LaunchedEffect(conectado) {
        barrido.snapTo(0f)
        if (conectado) {
            barrido.animateTo(1f, tween(durationMillis = 650, easing = LinearEasing))
            barrido.animateTo(0f, tween(durationMillis = 450, easing = LinearEasing))
        }
    }

    Canvas(modifier) {
        val total = 15
        val diametro = min(size.height, size.width / (total * 1.6f))
        val hueco = diametro * 0.6f
        val anchoTotal = diametro * total + hueco * (total - 1)
        val x0 = (size.width - anchoTotal) / 2f
        val cy = size.height / 2f
        val enBarrido = barrido.value > 0f
        val encendidas = when {
            frenando && conectado -> total
            !conectado && !enBarrido -> 0
            else -> ceil(max(nivel, barrido.value) * total).toInt()
        }

        for (i in 0 until total) {
            val centro = Offset(x0 + i * (diametro + hueco) + diametro / 2f, cy)
            val color = when {
                frenando && conectado -> Colores.LedRojo
                reversa && !enBarrido -> Colores.Papaya
                else -> colorLuz((i + 1) / total.toFloat())
            }
            if (i < encendidas) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(color.copy(alpha = 0.45f), Color.Transparent),
                        center = centro,
                        radius = diametro * 1.1f,
                    ),
                    radius = diametro * 1.1f,
                    center = centro,
                )
                drawCircle(color, radius = diametro / 2f, center = centro)
            } else {
                drawCircle(Colores.LedApagado, radius = diametro / 2f, center = centro)
            }
        }
    }
}

// =====================================================================
// Ajuste en bloques (cada bloque = 10 %). Toca o arrastra para cambiarlo.
// =====================================================================
@Composable
fun BarraAjuste(
    titulo: String,
    valor: Float,
    rango: ClosedFloatingPointRange<Float>,
    color: Color,
    onValor: (Float) -> Unit,
    onTerminar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val onValorActual by rememberUpdatedState(onValor)
    val onTerminarActual by rememberUpdatedState(onTerminar)

    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(titulo, style = Estilos.Etiqueta)
            Text("${(valor * 100).roundToInt()} %", style = Estilos.Valor)
        }
        Spacer(Modifier.height(6.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(26.dp)   // zona táctil; los bloques se dibujan más delgados
                .pointerInput(rango) {
                    awaitEachGesture {
                        val inicio = awaitFirstDown(requireUnconsumed = false)
                        val ancho = size.width.toFloat()
                        fun aplicar(x: Float) {
                            val v = (x / ancho).coerceIn(0f, 1f)
                            onValorActual(v.coerceIn(rango.start, rango.endInclusive))
                        }
                        aplicar(inicio.position.x)
                        inicio.consume()
                        while (true) {
                            val evento = awaitPointerEvent()
                            val cambio = evento.changes.firstOrNull { it.id == inicio.id } ?: break
                            if (!cambio.pressed) break
                            aplicar(cambio.position.x)
                            cambio.consume()
                        }
                        onTerminarActual()
                    }
                },
        ) {
            val bloques = 10
            val hueco = 3.dp.toPx()
            val alto = 12.dp.toPx()
            val ancho = (size.width - hueco * (bloques - 1)) / bloques
            val y = (size.height - alto) / 2f
            for (i in 0 until bloques) {
                val encendido = (i + 1) / bloques.toFloat() <= valor + 0.001f
                drawRect(
                    color = if (encendido) color else Colores.LedApagado,
                    topLeft = Offset(i * (ancho + hueco), y),
                    size = Size(ancho, alto),
                )
            }
        }
    }
}

// =====================================================================
// Freno con franjas de advertencia. Frena mientras lo mantienes presionado.
// =====================================================================
@Composable
fun BotonFreno(onFreno: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val onFrenoActual by rememberUpdatedState(onFreno)
    val haptico = LocalHapticFeedback.current
    var presionado by remember { mutableStateOf(false) }

    Box(
        modifier
            .clip(Formas.Freno)
            .drawBehind {
                if (presionado) {
                    drawRect(Colores.LedRojo)
                } else {
                    drawRect(Colores.CarbonTejido)
                    val franja = 14.dp.toPx()
                    var x = -size.height
                    while (x < size.width) {
                        drawLine(
                            color = Colores.LedRojo.copy(alpha = 0.85f),
                            start = Offset(x, size.height),
                            end = Offset(x + size.height, 0f),
                            strokeWidth = franja,
                        )
                        x += franja * 2.6f
                    }
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    presionado = true
                    onFrenoActual(true)
                    haptico.performHapticFeedback(HapticFeedbackType.LongPress)
                    try {
                        waitForUpOrCancellation()?.consume()
                    } finally {
                        presionado = false
                        onFrenoActual(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Freno",
            style = TextStyle(
                fontFamily = Fuentes.Display,
                fontSize = 26.sp,
                color = if (presionado) Colores.Carbon else Colores.Hueso,
            ),
            modifier = Modifier
                .background(if (presionado) Color.Transparent else Colores.Carbon, Formas.Placa)
                .padding(horizontal = 14.dp, vertical = 2.dp),
        )
    }
}

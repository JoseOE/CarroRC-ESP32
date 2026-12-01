package com.chema.carrorc.ui

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chema.carrorc.R

/**
 * Identidad visual: volante y tablero de auto de carreras.
 * Fibra de carbono, luces de cambio (verde → rojo → azul), naranja papaya como color de marca.
 */
object Colores {
    val Carbon = Color(0xFF121417)
    val CarbonTejido = Color(0xFF17191D)
    val Panel = Color(0xE016191D)
    val Borde = Color(0xFF262A30)
    val Hueso = Color(0xFFF2EDE4)
    val Grafito = Color(0xFF8B9099)
    val Papaya = Color(0xFFFF7A1A)
    val LedVerde = Color(0xFF2BE04A)
    val LedAmarillo = Color(0xFFFFD21F)
    val LedRojo = Color(0xFFFF2E2E)
    val LedAzul = Color(0xFF2F7BFF)
    val LedApagado = Color(0xFF23272D)
}

object Fuentes {
    /** Russo One: números, marcha y freno. */
    val Display = FontFamily(Font(R.font.russo_one, FontWeight.Normal))

    /** Chakra Petch: textos de la interfaz. */
    val Texto = FontFamily(
        Font(R.font.chakra_petch_medium, FontWeight.Medium),
        Font(R.font.chakra_petch_bold, FontWeight.Bold),
    )
}

object Estilos {
    val Etiqueta = TextStyle(fontFamily = Fuentes.Texto, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = Colores.Grafito)
    val Valor = TextStyle(fontFamily = Fuentes.Texto, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Colores.Hueso)
    val Titulo = TextStyle(fontFamily = Fuentes.Texto, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Colores.Hueso)
    val Boton = TextStyle(fontFamily = Fuentes.Texto, fontWeight = FontWeight.Bold, fontSize = 14.sp, letterSpacing = 0.5.sp)
}

/** Esquinas cortadas en diagonal, como las piezas de una carrocería. */
object Formas {
    val Panel = CutCornerShape(topStart = 18.dp, bottomEnd = 18.dp)
    val Marcha = CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp)
    val Freno = CutCornerShape(topStart = 12.dp, bottomEnd = 12.dp)
    val Boton = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp)
    val Placa = CutCornerShape(topStart = 6.dp, bottomEnd = 6.dp)
}

/** Fondo de fibra de carbono (tejido diagonal) con viñeta oscura en las orillas. */
fun Modifier.fibraDeCarbono(): Modifier = this.drawWithCache {
    val paso = 3.dp.toPx()
    val tejido = Brush.linearGradient(
        0f to Colores.Carbon,
        0.5f to Colores.Carbon,
        0.5f to Colores.CarbonTejido,
        1f to Colores.CarbonTejido,
        start = Offset.Zero,
        end = Offset(paso, paso),
        tileMode = TileMode.Repeated,
    )
    val vineta = Brush.radialGradient(
        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
        center = size.center,
        radius = size.maxDimension * 0.7f,
    )
    onDrawBehind {
        drawRect(tejido)
        drawRect(vineta)
    }
}

@Composable
fun TemaCarro(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Colores.Papaya,
            onPrimary = Colores.Carbon,
            background = Colores.Carbon,
            onBackground = Colores.Hueso,
            surface = Colores.Carbon,
            onSurface = Colores.Hueso,
            error = Colores.LedRojo,
        ),
        content = content,
    )
}

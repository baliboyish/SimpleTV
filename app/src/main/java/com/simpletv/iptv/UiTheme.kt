package com.simpletv.iptv

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

enum class AppThemeMode { CREAM, ESPRESSO }

@Immutable
data class ShellaPalette(
    val bgGradient: Brush,
    val ambientTopRight: Color,
    val ambientBottomLeft: Color,
    val cardBg: Color,
    val cardBorder: Color,
    val rowBg: Color,
    val rowFocusedBg: Color,
    val rowFocusedBorder: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentSoft: Color,
    val pillBg: Color,
    val pillBorder: Color,
    val pillSelectedBg: Color,
    val pillSelectedText: Color,
    val epgSlotBg: Color,
    val epgLiveBg: Color,
    val epgProgressTrack: Color,
    val dialogBg: Color,
    val dialogBorder: Color,
    val listFadeEnd: Color
)

val CreamPalette = ShellaPalette(
    bgGradient = Brush.linearGradient(
        colors = listOf(Color(0xFFFFF8EE), Color(0xFFEEDAC0), Color(0xFFDFC39F))
    ),
    ambientTopRight = Color(0x29B45309),
    ambientBottomLeft = Color(0x73FFFFFF),
    cardBg = Color(0xC7FFFDF9),
    cardBorder = Color(0xE6D6C7B2),
    rowBg = Color(0x8CFFFDF9),
    rowFocusedBg = Color(0xFFF3E8D6),
    rowFocusedBorder = Color(0xFFB45309),
    textPrimary = Color(0xFF1F1D1A),
    textMuted = Color(0xFF6B5E4E),
    accent = Color(0xFFB45309),
    accentSoft = Color(0xEBFEF3C7),
    pillBg = Color(0xCCFFFDF9),
    pillBorder = Color(0xF2D6C7B2),
    pillSelectedBg = Color(0xFFFEF3C7),
    pillSelectedText = Color(0xFFB45309),
    epgSlotBg = Color(0xCCFAF5EC),
    epgLiveBg = Color(0xEBFEF3C7),
    epgProgressTrack = Color(0x2EB45309),
    dialogBg = Color(0xFFFFFDF9),
    dialogBorder = Color(0xFFD6C7B2),
    listFadeEnd = Color(0xEBF6ECDD)
)

val EspressoPalette = ShellaPalette(
    bgGradient = Brush.linearGradient(
        colors = listOf(Color(0xFF120F0D), Color(0xFF1B1511), Color(0xFF291E16))
    ),
    ambientTopRight = Color(0x2EF59E0B),
    ambientBottomLeft = Color(0x24B45309),
    cardBg = Color(0xC2221B16),
    cardBorder = Color(0x33D6C7B2),
    rowBg = Color(0x732A221C),
    rowFocusedBg = Color(0xFF36271C),
    rowFocusedBorder = Color(0xFFF59E0B),
    textPrimary = Color(0xFFFAF5EC),
    textMuted = Color(0xFFC4B5A3),
    accent = Color(0xFFF59E0B),
    accentSoft = Color(0x47B45309),
    pillBg = Color(0xCC261E18),
    pillBorder = Color(0x38D6C7B2),
    pillSelectedBg = Color(0x38F59E0B),
    pillSelectedText = Color(0xFFFCD34D),
    epgSlotBg = Color(0xC72E251E),
    epgLiveBg = Color(0x47B45309),
    epgProgressTrack = Color(0x24FFFFFF),
    dialogBg = Color(0xFF211A15),
    dialogBorder = Color(0xFF4A3B2F),
    listFadeEnd = Color(0xF0181310)
)

val PreviewScrimGradient = Brush.verticalGradient(
    colors = listOf(Color.Transparent, Color(0xAD140F0C), Color(0xF2120E0B))
)

private val BadgeShape = RoundedCornerShape(7.dp)
private val LogoPlateColor = Color(0xFFFDFBF7)

@Composable
fun ChannelLogoBadge(
    logoUrl: String,
    abbr: String,
    badgeColor: Color,
    size: Dp = 30.dp
) {
    val context = LocalContext.current
    var loaded by remember(logoUrl) { mutableStateOf(false) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(BadgeShape)
            .background(if (loaded) LogoPlateColor else badgeColor, BadgeShape)
    ) {
        if (!loaded) {
            Text(
                text = abbr,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1
            )
        }
        if (logoUrl.isNotBlank()) {
            val request = remember(logoUrl) {
                ImageRequest.Builder(context)
                    .data(logoUrl)
                    .size(96, 96)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                imageLoader = remember(context) { NetworkClient.imageLoader(context) },
                contentDescription = abbr,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                onError = { loaded = false },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(2.dp)
            )
        }
    }
}

fun generateQrBitmap(content: String, sizePx: Int = 240): ImageBitmap? = runCatching {
    val hints = mapOf(EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        val rowOffset = y * sizePx
        for (x in 0 until sizePx) {
            pixels[rowOffset + x] = if (matrix.get(x, y)) 0xFF1F1D1A.toInt() else 0xFFFFFFFF.toInt()
        }
    }
    Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888).asImageBitmap()
}.getOrNull()

internal fun badgeStyle(name: String): Pair<String, Color> {
    val n = name.lowercase()
    return when {
        "rcti" in n -> "RCTI" to Color(0xFFDC2626)
        "antv" in n -> "ANTV" to Color(0xFFB91C1C)
        "sctv" in n -> "SCTV" to Color(0xFF2563EB)
        "indosiar" in n -> "IDS" to Color(0xFFE11D48)
        "mnctv" in n -> "MNC" to Color(0xFF0284C7)
        "gtv" in n -> "GTV" to Color(0xFF7C3AED)
        "trans7" in n -> "T7" to Color(0xFF0F766E)
        "trans tv" in n -> "TTV" to Color(0xFF059669)
        "mdtv" in n || "net" in n -> "NET" to Color(0xFF4F46E5)
        "rtv" in n -> "RTV" to Color(0xFFEA580C)
        "moji" in n -> "MOJI" to Color(0xFFDB2777)
        "cnn" in n -> "CNN" to Color(0xFFDC2626)
        "kompas" in n -> "KMP" to Color(0xFF1D4ED8)
        "metro" in n -> "MTR" to Color(0xFF0369A1)
        "tvone" in n -> "ONE" to Color(0xFFB91C1C)
        "inews" in n -> "iN" to Color(0xFF0EA5E9)
        "tvri" in n -> "TVRI" to Color(0xFF1E3A8A)
        "cbs" in n -> "CBS" to Color(0xFF334155)
        "fox" in n -> "FOX" to Color(0xFF1E40AF)
        "abc" in n -> "ABC" to Color(0xFF0F172A)
        else -> name.take(3).uppercase() to Color(0xFFB45309)
    }
}

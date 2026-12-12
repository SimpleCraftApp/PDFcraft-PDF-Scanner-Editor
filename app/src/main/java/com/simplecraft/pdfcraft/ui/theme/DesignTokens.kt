package com.simplecraft.pdfcraft.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Semantic tokens used by PDFcraft components. */
@Immutable
data class DocumentColors(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textDisabled: Color,
    val accent: Color,
    val border: Color,
    val selected: Color,
    val pressed: Color,
    val error: Color,
    val warning: Color,
    val success: Color,
    val information: Color,
)

object DocumentSpacing {
    val screen = 20.dp
    val section = 24.dp
    val item = 12.dp
    val compact = 8.dp
    val icon = 24.dp
    val touchTarget = 48.dp
    val toolbar = 56.dp
    val navigation = 64.dp
    val corner = 14.dp
    val elevation = 1.dp
    val divider = 1.dp
}

object DocumentTypography {
    val wordmark = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontSize = 21.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold)
    val screenTitle = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
    val section = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val filename = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 22.sp)
    val metadata = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum")
    val label = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
}

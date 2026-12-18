package com.cardlab.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

val Butter = Color(0xFFFFDF70)
val Coral = Color(0xFFF47B67)
val Mint = Color(0xFFC5E4D9)
val Sky = Color(0xFFBCE5FA)
val Lavender = Color(0xFFDFD6F6)
val Ink = Color(0xFF25252D)
val Cream = Color(0xFFFFF8E9)
// Breathing room below the device-specific safe area, separate from system insets.
internal val CardLabPageTopPadding = 12.dp
private val Light = lightColorScheme(primary=Ink,onPrimary=Cream,primaryContainer=Butter,onPrimaryContainer=Ink,secondaryContainer=Color(0xFFF6B5A8),onSecondaryContainer=Ink,tertiaryContainer=Mint,onTertiaryContainer=Ink,background=Cream,onBackground=Ink,surface=Color.White,onSurface=Ink,surfaceContainer=Color(0xFFF9F3E7),surfaceContainerHighest=Color(0xFFF4ECDE),surfaceVariant=Color(0xFFF0E8D8),onSurfaceVariant=Color(0xFF514B43))
private val Dark = darkColorScheme(primary=Butter,onPrimary=Ink,primaryContainer=Butter,onPrimaryContainer=Ink,secondaryContainer=Color(0xFFF6B5A8),onSecondaryContainer=Ink,tertiaryContainer=Mint,onTertiaryContainer=Ink,background=Ink,onBackground=Cream,surface=Ink,onSurface=Cream,surfaceContainer=Color(0xFF2B2B34),surfaceContainerHighest=Color(0xFF36363F),surfaceVariant=Color(0xFF36363F),onSurfaceVariant=Color(0xFFE4DCCD))
enum class CardLabAppearance(val label: String) {
 System("System"), Light("Light"), Dark("Dark"), Playful("Playful");
 companion object {
  fun fromPreference(value: String?) = entries.firstOrNull { it.name == value } ?: System
 }
}
private val Playful = lightColorScheme(
 primary=Color(0xFF245B91),onPrimary=Color.White,
 primaryContainer=Color(0xFFBCE5FA),onPrimaryContainer=Ink,
 secondary=Color(0xFF346C55),onSecondary=Color.White,
 secondaryContainer=Mint,onSecondaryContainer=Ink,
 tertiary=Color(0xFF67508D),onTertiary=Color.White,
 tertiaryContainer=Color(0xFFDFD6F6),onTertiaryContainer=Ink,
 background=Cream,onBackground=Ink,surface=Color.White,onSurface=Ink,
 surfaceContainer=Color(0xFFF8F2E8),surfaceContainerHighest=Color(0xFFF0EAF8),
 surfaceVariant=Color(0xFFF0E8D8),onSurfaceVariant=Color(0xFF514B43),
 error=Color(0xFFB3261E),onError=Color.White
)
private val LocalCardLabDark = androidx.compose.runtime.compositionLocalOf { false }
@Composable fun CardLabTheme(appearance: CardLabAppearance = CardLabAppearance.System, content: @Composable () -> Unit) {
 val base = Typography()
 val dark = when(appearance) {
  CardLabAppearance.System -> isSystemInDarkTheme()
  CardLabAppearance.Dark -> true
  else -> false
 }
 val scheme = if (appearance == CardLabAppearance.Playful) Playful else if (dark) Dark else Light
 androidx.compose.runtime.CompositionLocalProvider(LocalCardLabDark provides dark) {
 MaterialTheme(colorScheme=scheme, typography=base.copy(headlineLarge=base.headlineLarge.copy(fontWeight=FontWeight.ExtraBold),headlineMedium=base.headlineMedium.copy(fontWeight=FontWeight.Bold),titleLarge=base.titleLarge.copy(fontWeight=FontWeight.Bold)),shapes=Shapes(medium=RoundedCornerShape(8.dp),large=RoundedCornerShape(12.dp)),content=content)
 }
}
@Composable fun BrandHeader(modifier: Modifier = Modifier) {
 Row(modifier, verticalAlignment=Alignment.CenterVertically) {
  Image(painterResource(R.drawable.cardlab_mark),contentDescription=null,modifier=Modifier.size(40.dp))
  Column(Modifier.padding(start=8.dp)) {
   Text(buildAnnotatedString { append("Card"); withStyle(SpanStyle(color=if(LocalCardLabDark.current) Coral else Color(0xFFB84432))) { append("LAB") } },style=MaterialTheme.typography.titleLarge)
   Text("Little cards. Big possibilities.",style=MaterialTheme.typography.bodySmall)
  }
 }
}
@Composable fun ActionTile(title:String, subtitle:String, color:Color, onClick:()->Unit, modifier:Modifier=Modifier, compact:Boolean=false, marker:String?=null) {
 Card(onClick=onClick,modifier=modifier,colors=CardDefaults.cardColors(containerColor=color,contentColor=Ink),shape=MaterialTheme.shapes.large) {
  Column(Modifier.padding(if (compact) 12.dp else 20.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
   Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
    marker?.let { Text(it, Modifier.clearAndSetSemantics {}, style=MaterialTheme.typography.titleMedium) }
    Text(title, Modifier.weight(1f),style=if(compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge)
   }
   Text(subtitle,style=if(compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
  }
 }
}

package com.jstar.g1companion.ui2.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.jstar.g1companion.R

/**
 * Type ramp measured from the shipped app. The UI face is FK Grotesk Neue (Light 300 / Regular 400 /
 * Medium 500) bundled from the APK; language codes and the HUD clock use a dot/pixel face.
 */
object G1Type {
    /** UI grotesque, three weights. */
    val Grotesk = FontFamily(
        Font(R.font.fk_grotesk_light, FontWeight.Light),
        Font(R.font.fk_grotesk_regular, FontWeight.Normal),
        Font(R.font.fk_grotesk_medium, FontWeight.Medium)
    )

    /** Display grotesque used for large numerals (battery, usage, clock). */
    val Roster = FontFamily(Font(R.font.even_roster_grotesk, FontWeight.Normal))

    /** Tick glyph face used by their checkmarks. */
    val Check = FontFamily(Font(R.font.checkmark_box, FontWeight.Normal))

    val PageTitle = TextStyle(
        fontFamily = Grotesk, fontWeight = FontWeight.Normal, fontSize = 22.sp, lineHeight = 28.sp
    )
    val SectionHeader = TextStyle(
        fontFamily = Grotesk, fontWeight = FontWeight.Normal, fontSize = 15.5.sp, lineHeight = 20.sp
    )
    val CardLabel = TextStyle(
        fontFamily = Grotesk, fontWeight = FontWeight.Normal, fontSize = 18.sp, lineHeight = 24.sp
    )
    val RowLabel = TextStyle(
        fontFamily = Grotesk,
        fontWeight = FontWeight.Medium,
        fontSize = 19.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.2.sp
    )
    val RowValue = TextStyle(
        fontFamily = Grotesk, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp
    )
    val Metric = TextStyle(
        fontFamily = Roster, fontWeight = FontWeight.Normal, fontSize = 24.sp, lineHeight = 30.sp
    )
    /** Usage numerals: light grotesk, not the pixel face (reference Translate/Transcribe cards). */
    val UsageValue = TextStyle(
        fontFamily = Grotesk, fontWeight = FontWeight.Light, fontSize = 26.sp, lineHeight = 32.sp
    )
    val MetricCaption = TextStyle(
        fontFamily = Grotesk, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp
    )
    val Clock = TextStyle(
        fontFamily = Roster, fontWeight = FontWeight.Normal, fontSize = 48.sp, lineHeight = 56.sp
    )
    val Helper = TextStyle(
        fontFamily = Grotesk, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp
    )
    /** Language codes: dot/pixel face, wide tracking. */
    val Code = TextStyle(
        fontFamily = Roster, fontWeight = FontWeight.Normal, fontSize = 34.sp, letterSpacing = 1.sp
    )
    val WheelRow = TextStyle(
        fontFamily = Grotesk, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 24.sp
    )
}

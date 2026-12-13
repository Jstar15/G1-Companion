package com.jstar.g1companion.ui2.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.rememberLottieComposition

/**
 * The recovered Lottie motion from the reference APK (assets/lottie, white variants).
 *
 * The white variant is used so it can be tinted to any token colour at draw time, keeping every
 * animation on the same palette instead of hard-coding the APK's whites.
 */
enum class G1Motion(val asset: String) {
    Listening("ui2/motion/motion_listening_white.json"),
    Loading("ui2/motion/motion_loading_white.json"),
    Chevron("ui2/motion/motion_chevron_white.json"),
    HeadUp("ui2/motion/motion_head_up_white.json"),
    List("ui2/motion/motion_list_white.json"),
    Alert("ui2/motion/motion_alert.json")
}

/**
 * Plays one recovered animation. The white variants are used as-is because they sit within a hair of
 * the `textBright` token (#EEEEEE); looping is on for listening/loading, off for one-shot cues.
 */
@Composable
fun G1MotionView(
    motion: G1Motion,
    modifier: Modifier = Modifier,
    loop: Boolean = true
) {
    val composition by rememberLottieComposition(LottieCompositionSpec.Asset(motion.asset))
    LottieAnimation(
        composition = composition,
        modifier = modifier,
        iterations = if (loop) Int.MAX_VALUE else 1
    )
}

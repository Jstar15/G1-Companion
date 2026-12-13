package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.R
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Motion
import com.jstar.g1companion.ui2.components.G1MotionView
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One onboarding slide: their own artwork plus our copy. */
data class G1OnboardingPage(
    val imageRes: Int,
    val title: String,
    val body: String
)

val G1OnboardingPages: List<G1OnboardingPage> = listOf(
    G1OnboardingPage(
        imageRes = R.drawable.onb_g1_a_grey1,
        title = "Meet your G1",
        body = "A heads-up display that keeps you present. Everything you need, nothing you don't."
    ),
    G1OnboardingPage(
        imageRes = R.drawable.onb_touchpad,
        title = "Control it with a tap",
        body = "Tap, double-tap or press and hold the TouchBar to move through features."
    ),
    G1OnboardingPage(
        imageRes = R.drawable.onb_pairing,
        title = "Pair once",
        body = "Keep the glasses in the case for pairing, then connect whenever you put them on."
    )
)

/**
 * Splash: brandmark on the page background, then straight into the flow. No spinner, matching the
 * reference's short, quiet launch.
 */
@Composable
fun G1SplashScreen(onReady: () -> Unit) {
    G1Theme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(G1Colors.Background),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                G1Icon(
                    name = "brandmark",
                    modifier = Modifier.size(96.dp),
                    tint = G1Colors.TextBright
                )
                Spacer(Modifier.height(16.dp))
                Text(text = "Companion", style = G1Type.RowValue, color = G1Colors.TextSecondary)
            }
        }
    }
    LaunchedEffect(Unit) {
        delay(700)
        onReady()
    }
}

/** Onboarding carousel: artwork, headline, body, dots, and a single Continue action. */
@Composable
fun G1OnboardingScreen(
    pages: List<G1OnboardingPage> = G1OnboardingPages,
    onDone: () -> Unit,
    onSkip: () -> Unit
) {
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    val lastPage = pagerState.currentPage == pages.lastIndex

    G1Theme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(G1Colors.Background)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = G1Dimens.ScreenPadding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(G1Dimens.HeaderHeight),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(Modifier.weight(1f))
                Text(
                    text = "Skip",
                    style = G1Type.RowValue,
                    color = G1Colors.TextSecondary,
                    modifier = Modifier
                        .g1Pressable(onClick = onSkip)
                        .padding(8.dp)
                )
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) { index ->
                val page = pages[index]
                Column(modifier = Modifier.fillMaxSize()) {
                    Image(
                        painter = painterResource(page.imageRes),
                        contentDescription = page.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(G1Dimens.CardRadius))
                    )
                    Spacer(Modifier.height(24.dp))
                    Text(text = page.title, style = G1Type.PageTitle, color = G1Colors.TextPrimary)
                    Spacer(Modifier.height(12.dp))
                    Text(text = page.body, style = G1Type.RowValue, color = G1Colors.TextSecondary)
                    Spacer(Modifier.height(8.dp))
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                pages.indices.forEach { index ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .size(if (index == pagerState.currentPage) 8.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (index == pagerState.currentPage) G1Colors.TextBright
                                else G1Colors.TextDim
                            )
                    )
                }
            }

            G1PrimaryAction(
                label = if (lastPage) "Get started" else "Continue",
                onClick = {
                    if (lastPage) {
                        onDone()
                    } else {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                    }
                }
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * Connect / scan sheet: numbered steps, a live status card (searching animation while the repository
 * pairs both stems) and one primary action that switches between Connect and Continue.
 */
@Composable
fun G1ConnectGuideScreen(
    isConnected: Boolean,
    isConnecting: Boolean,
    deviceName: String?,
    stems: List<com.jstar.g1companion.core.G1DiscoveredStem>,
    onConnect: () -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit = onContinue
) {
    G1Theme {
        G1Scaffold(title = "Connect", onBack = onBack) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
                Column(modifier = Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(horizontal = 20.dp, vertical = 18.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            when {
                                isConnecting -> G1MotionView(
                                    motion = G1Motion.Loading,
                                    modifier = Modifier.size(32.dp)
                                )
                                isConnected -> G1Icon(
                                    name = "icon_checkmark",
                                    modifier = Modifier.size(24.dp),
                                    tint = G1Colors.Success
                                )
                                else -> G1Icon(
                                    name = "icon_glasses",
                                    modifier = Modifier.size(24.dp),
                                    tint = G1Colors.TextSecondary
                                )
                            }
                            Text(
                                text = when {
                                    isConnecting -> "Searching for your glasses"
                                    isConnected -> deviceName ?: "Connected"
                                    else -> "Not connected"
                                },
                                style = G1Type.RowLabel,
                                color = if (isConnected) G1Colors.TextPrimary else G1Colors.TextSecondary
                            )
                        }
                        if (isConnecting) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Keep both stems in the case and accept the Bluetooth prompts.",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        }
                    }

                    if (stems.isNotEmpty() && !isConnected) {
                        Spacer(Modifier.height(12.dp))
                        G1SectionHeader("Nearby")
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        ) {
                            G1ScanFormat.sorted(stems).forEachIndexed { index, stem ->
                                if (index > 0) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(1.dp)
                                            .background(G1Colors.Divider)
                                    )
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .padding(horizontal = 20.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = G1ScanFormat.stemTitle(stem),
                                        style = G1Type.RowLabel,
                                        color = G1Colors.TextPrimary
                                    )
                                    Text(
                                        text = G1ScanFormat.signalLabel(stem.rssi) + " - " + stem.address,
                                        style = G1Type.RowValue,
                                        color = G1Colors.TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(20.dp))
                    StepRow(
                        1,
                        "Keep the glasses in the case",
                        "Pairing needs both stems powered while they are in the case."
                    )
                    StepRow(
                        2,
                        "Tap Connect and allow Bluetooth",
                        "The glasses appear as two stems; accept both prompts."
                    )
                    StepRow(
                        3,
                        "Put them on",
                        "A head-up gesture opens Companion whenever you need it."
                    )
                }
                G1PrimaryAction(
                    label = when {
                        isConnected -> "Continue"
                        isConnecting -> "Connecting\u2026"
                        else -> "Connect"
                    },
                    enabled = !isConnecting,
                    onClick = { if (isConnected) onContinue() else onConnect() }
                )
                if (!isConnected) {
                    Text(
                        text = "Set up later",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .g1Pressable(onClick = onSkip)
                            .padding(vertical = 14.dp)
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun StepRow(number: Int, title: String, body: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(G1Colors.SurfaceAlt),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number.toString(),
                style = G1Type.RowValue,
                color = G1Colors.TextPrimary,
                textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = G1Type.RowLabel, color = G1Colors.TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(text = body, style = G1Type.RowValue, color = G1Colors.TextSecondary)
        }
    }
}

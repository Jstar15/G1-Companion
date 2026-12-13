package com.jstar.g1companion.ui2.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GridCard
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1ListRow
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1Motion
import com.jstar.g1companion.ui2.components.G1MotionView
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Living style guide for the clone: every token and primitive on one screen so the reference
 * screenshots can be diffed against it before page work starts.
 */
@Composable
fun G1GalleryScreen(onBack: () -> Unit) {
    G1Theme {
        G1Scaffold(title = "Style Guide", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                G1SectionHeader("Surface & type")
                G1Group {
                    G1ListRow(label = "Primary #D3D3D3", value = "17 sp")
                    G1ListRow(label = "Secondary #919191", value = "15 sp")
                    G1ListRow(label = "Destructive #FF453A", destructive = true, showChevron = true)
                }
                G1HelperText("Cards #232323 sit on a #2A2A2A page \u2014 the reference's inverted elevation.")

                G1SectionHeader("Rows")
                G1Group {
                    G1ListRow(label = "With icon", icon = "icon_settings", showChevron = true)
                    G1ListRow(label = "With value", icon = "icon_silent_mode", value = "On")
                    G1ListRow(label = "Plain row")
                }

                G1SectionHeader("Grid")
                Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                    G1GridCard(
                        label = "My G1",
                        icon = "icon_glasses",
                        modifier = Modifier.weight(1f),
                        trailing = {
                            Text(
                                text = "14%",
                                style = G1Type.MetricCaption,
                                color = G1Colors.TextSecondary
                            )
                        }
                    )
                    G1GridCard(
                        label = "Translate",
                        icon = "icon_language",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                    G1GridCard(label = "Navigate", icon = "icon_navigate", modifier = Modifier.weight(1f))
                    G1GridCard(label = "Teleprompt", icon = "icon_teleprompt", modifier = Modifier.weight(1f))
                }

                G1SectionHeader("Action")
                G1PrimaryAction(label = "Engage", onClick = {})

                G1SectionHeader("Motion (recovered Lottie)")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    G1MotionView(G1Motion.Listening, Modifier.size(48.dp))
                    G1MotionView(G1Motion.Loading, Modifier.size(48.dp))
                    G1MotionView(G1Motion.Chevron, Modifier.size(48.dp), loop = false)
                    G1MotionView(G1Motion.HeadUp, Modifier.size(48.dp), loop = false)
                    G1MotionView(G1Motion.List, Modifier.size(48.dp))
                }

                G1SectionHeader("Icons (recovered SVG set)")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf(
                        "icon_glasses", "icon_settings", "icon_silent_mode", "icon_mic",
                        "icon_ai", "icon_navigate", "icon_teleprompt", "icon_language"
                    ).forEach { name ->
                        G1Icon(
                            name = name,
                            modifier = Modifier.size(24.dp),
                            tint = G1Colors.TextPrimary
                        )
                    }
                }

                G1SectionHeader("Metrics")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, G1Dimens.CardShape)
                        .padding(20.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("4 min", style = G1Type.Metric, color = G1Colors.TextPrimary)
                        Text("Monthly Usage", style = G1Type.MetricCaption, color = G1Colors.TextSecondary)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("31 min", style = G1Type.Metric, color = G1Colors.TextPrimary)
                        Text("Total Usage", style = G1Type.MetricCaption, color = G1Colors.TextSecondary)
                    }
                }

                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

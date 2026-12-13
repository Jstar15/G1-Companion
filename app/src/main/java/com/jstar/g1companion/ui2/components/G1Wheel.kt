package com.jstar.g1companion.ui2.components

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Type
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The two-column language wheel from the reference Translate page.
 *
 * One wheel per column: rows are 34 dp, the row crossing the vertical centre is the selection,
 * neighbours dim with distance and the edges fade out. Selection applies as the wheel settles.
 * `centeredIndex` is a pure function so the maths is unit-tested without a display.
 */
object WheelMath {
    /** Index of the row currently under the centre of a snapping list. */
    fun centeredIndex(firstVisibleItemIndex: Int, firstVisibleItemScrollOffset: Int, itemHeightPx: Int): Int {
        if (itemHeightPx <= 0) return firstVisibleItemIndex
        val fraction = firstVisibleItemScrollOffset.toFloat() / itemHeightPx
        return firstVisibleItemIndex + fraction.roundToInt()
    }

    /** Alpha for a row `distance` rows away from the centre. */
    fun alphaForDistance(distance: Int): Float = when (abs(distance)) {
        0 -> 1f
        1 -> 0.55f
        2 -> 0.28f
        else -> 0.08f
    }
}

@Composable
fun G1Wheel(
    items: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    visibleRows: Int = 5,
    rowHeight: Dp = 34.dp
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex.coerceAtLeast(0))
    val density = LocalDensity.current
    val rowHeightPx = with(density) { rowHeight.roundToPx() }
    val centerOffsetPx = with(density) { (rowHeight * (visibleRows / 2)).roundToPx() }

    val centerIndex by remember {
        derivedStateOf {
            WheelMath.centeredIndex(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                rowHeightPx
            )
        }
    }

    LaunchedEffect(centerIndex, listState.isScrollInProgress) {
        // Emit only once the wheel has settled. Emitting mid-fling fired onSelected for every row
        // that passed the centre, which started a settings write per frame and made the wheel snap
        // back to a value the user had already scrolled past.
        if (listState.isScrollInProgress) return@LaunchedEffect
        if (centerIndex in items.indices && centerIndex != selectedIndex) onSelected(centerIndex)
    }
    LaunchedEffect(selectedIndex) {
        // Keep the wheel in sync when the value changes from outside (e.g. swap).
        if (selectedIndex != centerIndex && selectedIndex >= 0) {
            listState.scrollToItem(selectedIndex)
        }
    }

    Box(
        modifier = modifier.height(rowHeight * visibleRows),
        contentAlignment = Alignment.Center
    ) {
        LazyColumn(
            state = listState,
            flingBehavior = rememberSnapFlingBehavior(lazyListState = listState),
            contentPadding = PaddingValues(vertical = (rowHeight * (visibleRows / 2))),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(items.size) { index ->
                val distance = index - centerIndex
                Text(
                    text = items[index],
                    style = G1Type.WheelRow,
                    color = if (distance == 0) G1Colors.TextBright else G1Colors.TextSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeight)
                        .graphicsLayer { alpha = WheelMath.alphaForDistance(distance) },
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
        // Fade the edges like the reference wheel.
        androidx.compose.foundation.Canvas(modifier = Modifier.matchParentSize()) {
            drawRect(
                brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                    colors = listOf(
                        G1Colors.Surface,
                        androidx.compose.ui.graphics.Color.Transparent,
                        androidx.compose.ui.graphics.Color.Transparent,
                        G1Colors.Surface
                    )
                )
            )
        }
    }
}

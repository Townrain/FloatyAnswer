package com.kyant.backdrop.backdrops

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.internal.InverseLayerScope

private val DefaultOnDraw: ContentDrawScope.() -> Unit = { drawContent() }

@Composable
fun rememberLayerBackdrop(
    graphicsLayer: GraphicsLayer = rememberGraphicsLayer(),
    onDraw: ContentDrawScope.() -> Unit = DefaultOnDraw,
    captureBounds: IntRect? = null
): LayerBackdrop {
    val backdrop = remember(graphicsLayer, onDraw) {
        LayerBackdrop(graphicsLayer, onDraw, captureBounds)
    }
    // Bounds depend on window size / navigation-bar insets. Update the existing instance
    // instead of recreating it, otherwise its layerCoordinates would be lost until the next
    // global-position pass and the glass would temporarily have no backdrop.
    SideEffect { backdrop.captureBounds = captureBounds }
    return backdrop
}

@Stable
class LayerBackdrop internal constructor(
    val graphicsLayer: GraphicsLayer,
    internal val onDraw: ContentDrawScope.() -> Unit,
    initialCaptureBounds: IntRect? = null
) : Backdrop {

    override val isCoordinatesDependent: Boolean = true

    internal var layerCoordinates: LayoutCoordinates? by mutableStateOf(null)

    /** Optional draw-phase predicate set by the consumer of a backdrop that can be hidden. */
    internal var captureWhen: (() -> Boolean)? by mutableStateOf(null)

    /**
     * Optional sub-region, relative to the layerBackdrop node, that is actually recorded.
     * Coordinates passed to [drawBackdrop] stay in full-content coordinates; the draw
     * translation compensates for the cropped layer origin.
     */
    internal var captureBounds: IntRect? by mutableStateOf(initialCaptureBounds)

    private var inverseLayerScope: InverseLayerScope? = null

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        val coordinates = coordinates ?: return
        val layerCoordinates = layerCoordinates ?: return
        val bounds = captureBounds
        withTransform({
            if (layerBlock != null) {
                with(obtainInverseLayerScope()) { inverseTransform(density, layerBlock) }
            }
            val offset =
                try {
                    layerCoordinates.localPositionOf(coordinates)
                } catch (_: Exception) {
                    // TODO: outer transformations lead to wrong position calculation
                    coordinates.positionInWindow() - layerCoordinates.positionInWindow()
                }
            // The captured layer origin is captureBounds.topLeft, not (0, 0), when cropped.
            translate(
                (bounds?.left ?: 0) - offset.x,
                (bounds?.top ?: 0) - offset.y
            )
        }) {
            drawLayer(graphicsLayer)
        }
    }

    private fun obtainInverseLayerScope(): InverseLayerScope {
        return inverseLayerScope?.apply { reset() }
            ?: InverseLayerScope().also { inverseLayerScope = it }
    }
}

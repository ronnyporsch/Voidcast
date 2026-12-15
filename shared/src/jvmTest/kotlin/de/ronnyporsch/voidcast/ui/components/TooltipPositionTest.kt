package de.ronnyporsch.voidcast.ui.components

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

class TooltipPositionTest {
    private val window = IntSize(1000, 800)
    private val tooltip = IntSize(300, 40)

    @Test
    fun centeredAboveTheAnchor() =
        assertEquals(IntOffset(330, 456), tooltipPosition(IntRect(460, 500, 500, 540), window, tooltip, 4))

    @Test
    fun keptInsideTheRightEdge() =
        assertEquals(IntOffset(700, 456), tooltipPosition(IntRect(950, 500, 990, 540), window, tooltip, 4))

    @Test
    fun keptInsideTheLeftEdge() =
        assertEquals(IntOffset(0, 456), tooltipPosition(IntRect(10, 500, 50, 540), window, tooltip, 4))

    @Test
    fun belowTheAnchorWithoutRoomAbove() =
        assertEquals(IntOffset(330, 44), tooltipPosition(IntRect(460, 0, 500, 40), window, tooltip, 4))

    @Test
    fun widerThanTheWindowStartsAtTheLeftEdge() =
        assertEquals(0, tooltipPosition(IntRect(950, 500, 990, 540), IntSize(200, 800), tooltip, 4).x)
}

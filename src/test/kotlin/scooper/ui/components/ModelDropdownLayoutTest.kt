package scooper.ui.components

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Layout rules for the Settings model trigger row (SearchableModelDropdown):
 *
 * 1. The trigger input is a fixed 360dp box, matching the Create page pill
 *    style; neither the row nor the input stretches to the card content
 *    width.
 *
 * 2. The trailing Test button sits on the same row, right of the input after
 *    8dp of spacing, and must keep a positive measured width under the
 *    narrowest Settings content width the UI can produce.
 *
 * Pure Compose-layout math (no ui-test dependency in this project), mirroring
 * what the real Row/Box modifiers compute.
 */
class ModelDropdownLayoutTest {

    // Approximate smallest Settings Test button width in px at density 1.
    private val minTrailingContentWidthPx = 60

    // ---------------------------------------------------------------
    // Width constants: fixed trigger input, popup decoupled
    // ---------------------------------------------------------------

    @Test
    fun `model trigger input keeps the fixed width`() {
        assertEquals(360.dp, MODEL_TRIGGER_INPUT_WIDTH_DP.dp)
    }

    @Test
    fun `model dropdown popup width stays decoupled from the trigger width`() {
        // The popup width comes from the shared constants, not the anchor, so
        // changing the trigger layout must not change the panel width.
        assertEquals(
            320.dp,
            popupPanelWidth(
                MODEL_DROPDOWN_MIN_WIDTH_DP.dp,
                220.dp,
                MODEL_DROPDOWN_MAX_WIDTH_DP.dp,
            ),
        )
    }

    // ---------------------------------------------------------------
    // Trigger row: fixed-width input plus a visible trailing button
    // ---------------------------------------------------------------

    @Test
    fun `input box is fixed width and never stretches to the row`() {
        // The trigger box is always the fixed width, even when the parent is
        // much wider; only a narrow parent clamps it down.
        assertEquals(360, inputBoxWidth(Constraints(maxWidth = 520), Density(1f)))
        val unbounded = Constraints(maxWidth = Constraints.Infinity)
        assertEquals(360, inputBoxWidth(unbounded, Density(1f)))
    }

    @Test
    fun `fixed input leaves room for the trailing Test button`() {
        // Narrowest realistic Settings content width: 360dp input + 8dp
        // spacing + the Test button must all fit on one row.
        val row = Constraints(maxWidth = 360 + 8 + minTrailingContentWidthPx)
        assertEquals(minTrailingContentWidthPx, trailingContentMaxWidth(row, Density(1f)))
    }

    @Test
    fun `unbounded row gives unbounded trailing width`() {
        val row = Constraints(maxWidth = Constraints.Infinity)
        assertEquals(Constraints.Infinity, trailingContentMaxWidth(row, Density(1f)))
    }

    @Test
    fun `stretched input starves the trailing Test button again`() {
        // Regression guard for the original bug: an input that stretches to
        // the whole row width leaves the trailing Test button at zero. The
        // fixed-width input must always leave positive room on a wide parent.
        val row = Constraints(maxWidth = 520)
        val stretchedSlot = row.maxWidth - row.maxWidth -
            with(Density(1f)) { 8.dp.roundToPx() }
        assertTrue(stretchedSlot <= 0)
        assertTrue(trailingContentMaxWidth(row, Density(1f)) >= minTrailingContentWidthPx)
    }

    @Test
    fun `narrow parent clamps the input and trailing slot without going negative`() {
        // Parent narrower than input + spacing + button: the input is clamped
        // to the parent and the trailing slot is clamped at zero.
        val row = Constraints(maxWidth = 200)
        assertEquals(200, inputBoxWidth(row, Density(1f)))
        assertEquals(0, trailingContentMaxWidth(row, Density(1f)))
    }

    // ---------------------------------------------------------------
    // Read only trigger, single toggle
    // ---------------------------------------------------------------


}

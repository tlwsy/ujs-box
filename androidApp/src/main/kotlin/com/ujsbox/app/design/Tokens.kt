package com.ujsbox.app.design

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/**
 * Spacing scale strictly constrained by DESIGN.md §2 (4/8/12/16/20/24/32 dp).
 */
object UjsSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
}

/**
 * Corner radius scale strictly constrained by DESIGN.md §2 (8 / 16-20 / CircleShape).
 */
object UjsRadius {
    val small = 8.dp
    val card = 16.dp
    val sheet = 20.dp

    val smallShape: CornerBasedShape = RoundedCornerShape(small)
    val cardShape: CornerBasedShape = RoundedCornerShape(card)
    val sheetShape: CornerBasedShape = RoundedCornerShape(topStart = sheet, topEnd = sheet)
    val capsuleShape: CornerBasedShape = CircleShape
}

/**
 * Platform accessibility and wet-hand touch targets per DESIGN.md §1 and §5.2.
 */
object UjsTouchTarget {
    val minimum = 48.dp
    val waterPrimary = 56.dp
}

/**
 * Enforces tabular numerals on dynamic timers, balances, and transit countdowns.
 */
fun TextStyle.tabularNumbers(): TextStyle = copy(fontFeatureSettings = "tnum")

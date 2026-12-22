// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.ui.theme

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val defaults = androidx.compose.material3.Typography()
val Typography = defaults.copy(
    titleMedium = defaults.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = defaults.labelSmall.copy(letterSpacing = 0.2.sp),
)

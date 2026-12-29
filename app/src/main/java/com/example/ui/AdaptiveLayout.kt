package com.example.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class WidthSizeClass { COMPACT, MEDIUM, EXPANDED }
enum class HeightSizeClass { COMPACT, MEDIUM, EXPANDED }
enum class SplitOrientationPreference { AUTO, HORIZONTAL_SIDE_BY_SIDE, VERTICAL_STACKED }
enum class AdaptiveDestination(val label: String) {
    FILES("Files"),
    EDITOR("Editor"),
    CONSOLE("Console"),
    AI("AI")
}

@Immutable
data class AdaptiveWindowInfo(
    val widthSizeClass: WidthSizeClass,
    val heightSizeClass: HeightSizeClass,
    val availableWidth: Dp,
    val availableHeight: Dp
) {
    val isCompactWidth: Boolean get() = widthSizeClass == WidthSizeClass.COMPACT
    val isMediumWidth: Boolean get() = widthSizeClass == WidthSizeClass.MEDIUM
    val isExpandedWidth: Boolean get() = widthSizeClass == WidthSizeClass.EXPANDED
    val isShortHeight: Boolean get() = heightSizeClass == HeightSizeClass.COMPACT

    fun shouldUseSideBySideSplit(preference: SplitOrientationPreference): Boolean = when (preference) {
        SplitOrientationPreference.HORIZONTAL_SIDE_BY_SIDE -> true
        SplitOrientationPreference.VERTICAL_STACKED -> false
        SplitOrientationPreference.AUTO -> !isCompactWidth || (availableWidth > availableHeight && availableWidth >= 540.dp)
    }

    companion object {
        fun fromDimensions(width: Dp, height: Dp): AdaptiveWindowInfo {
            val wClass = when {
                width < 600.dp -> WidthSizeClass.COMPACT
                width < 840.dp -> WidthSizeClass.MEDIUM
                else -> WidthSizeClass.EXPANDED
            }
            val hClass = when {
                height < 480.dp -> HeightSizeClass.COMPACT
                height < 900.dp -> HeightSizeClass.MEDIUM
                else -> HeightSizeClass.EXPANDED
            }
            return AdaptiveWindowInfo(
                widthSizeClass = wClass,
                heightSizeClass = hClass,
                availableWidth = width,
                availableHeight = height
            )
        }
    }
}

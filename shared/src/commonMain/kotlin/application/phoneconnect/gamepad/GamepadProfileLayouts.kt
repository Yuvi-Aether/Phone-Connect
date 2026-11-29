package application.phoneconnect.gamepad

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

internal const val PLAYSTATION_REFERENCE_ASPECT = 360f / 195f
private const val OUTER_THIRD = 1f / 3f
private const val CONTROL_GAP = 6f

internal val GamepadLayout.referenceAspect: Float
    get() =
        when (this) {
            GamepadLayout.Xbox -> 360f / 184f
            GamepadLayout.PlayStation -> PLAYSTATION_REFERENCE_ASPECT
            GamepadLayout.Custom -> 2f
        }

// Keep the controls in the outer thirds within thumb reach and give the middle the extra width.
internal fun GamepadLayout.screenX(
    position: Float,
    aspectRatio: Float,
): Float {
    val scale = widthScale(aspectRatio)
    val middle = ((position - OUTER_THIRD) / OUTER_THIRD).coerceIn(0f, 1f)
    return position * scale + middle * (1f - scale)
}

internal fun GamepadLayout.layoutX(
    screenX: Float,
    aspectRatio: Float,
): Float {
    val x = screenX.coerceIn(0f, 1f)
    val scale = widthScale(aspectRatio)
    val outer = OUTER_THIRD * scale
    return when {
        x <= outer -> x / scale
        x >= 1f - outer -> 1f - (1f - x) / scale
        else -> OUTER_THIRD + (x - outer) * OUTER_THIRD / (1f - 2f * outer)
    }
}

private fun GamepadLayout.widthScale(aspectRatio: Float): Float =
    if (this != GamepadLayout.Custom && aspectRatio.isFinite() && aspectRatio > referenceAspect) {
        referenceAspect / aspectRatio
    } else {
        1f
    }

internal fun GamepadLayout.controlBounds(
    board: Size,
    placement: GamepadPlacement,
    control: GamepadControl,
): Rect {
    val aspect =
        placement.aspectRatio ?: when (control) {
            GamepadControl.LeftTrigger, GamepadControl.RightTrigger -> 1.60f
            GamepadControl.LeftBumper, GamepadControl.RightBumper, GamepadControl.View, GamepadControl.Menu -> 1.75f
            else -> 1f
        }
    val span = minOf(board.height, board.width / referenceAspect)
    val height = minOf(span * placement.size, board.width / aspect)
    val width = height * aspect
    val x = screenX(placement.x, board.width / board.height)
    return Rect(Offset(board.width * x - width / 2, board.height * placement.y - height / 2), Size(width, height))
}

internal fun GamepadProfile.visibleBounds(
    board: Size,
    available: Rect,
    exclusions: List<Rect>,
): Map<GamepadControl, Rect> {
    val positions = mutableMapOf<GamepadControl, Rect>()
    val controls =
        GamepadControl.entries
            .mapNotNull { control ->
                val placement = placement(control)
                if (placement.visible) control to layout.controlBounds(board, placement, control) else null
            }.sortedWith(compareBy({ (control, _) -> control == GamepadControl.Guide }, { (_, bounds) -> bounds.top }))
    for ((control, preferred) in controls) {
        val occupied = positions.values.map { it.inflate(CONTROL_GAP) }
        positions[control] = preferred.fitControl(available, exclusions + occupied)
    }
    return positions
}

internal fun Rect.fitControl(
    available: Rect,
    exclusions: List<Rect>,
): Rect {
    val fullSize = Size(width.coerceAtMost(available.width), height.coerceAtMost(available.height))

    fun at(
        left: Float,
        top: Float,
        size: Size,
    ): Rect =
        Rect(
            Offset(
                left.coerceIn(available.left, (available.right - size.width).coerceAtLeast(available.left)),
                top.coerceIn(available.top, (available.bottom - size.height).coerceAtLeast(available.top)),
            ),
            size,
        )

    fun find(size: Size): Rect? {
        val preferred = at(left + (width - size.width) / 2, top + (height - size.height) / 2, size)
        if (exclusions.none(preferred::overlaps)) return preferred
        val lefts = listOf(preferred.left) + exclusions.flatMap { listOf(it.left - size.width, it.right) }
        val tops = listOf(preferred.top) + exclusions.flatMap { listOf(it.top - size.height, it.bottom) }
        return lefts
            .asSequence()
            .flatMap { x -> tops.asSequence().map { y -> at(x, y, size) } }
            .filter { bounds -> exclusions.none(bounds::overlaps) }
            .minByOrNull { (it.topLeft - preferred.topLeft).getDistanceSquared() }
    }

    return find(fullSize) ?: find(fullSize * COMPACT_CONTROL_SCALE) ?: find(fullSize * MINIMUM_CONTROL_SCALE)
        ?: at(left, top, fullSize)
}

private class ReferenceLayout(
    private val width: Int,
    private val height: Int,
) {
    fun rectangle(
        left: Int,
        top: Int,
        width: Int,
        height: Int,
    ): GamepadPlacement =
        GamepadPlacement(
            x = (left + width / 2f) / this.width,
            y = (top + height / 2f) / this.height,
            size = height.toFloat() / this.height,
            aspectRatio = width.toFloat() / height,
        )

    fun circle(
        centerX: Int,
        centerY: Int,
        radius: Int,
    ): GamepadPlacement = rectangle(centerX - radius, centerY - radius, radius * 2, radius * 2)
}

internal val referencePlacements =
    mapOf(
        GamepadLayout.Xbox to
            with(ReferenceLayout(360, 184)) {
                mapOf(
                    GamepadControl.LeftTrigger to rectangle(16, 10, 88, 23),
                    GamepadControl.RightTrigger to rectangle(256, 10, 88, 23),
                    GamepadControl.LeftBumper to rectangle(16, 39, 88, 23),
                    GamepadControl.RightBumper to rectangle(256, 39, 88, 23),
                    GamepadControl.LeftStick to circle(53, 104, 34),
                    GamepadControl.RightStick to circle(230, 139, 34),
                    GamepadControl.Dpad to circle(125, 139, 30),
                    GamepadControl.Y to circle(300, 81, 13),
                    GamepadControl.B to circle(326, 107, 13),
                    GamepadControl.X to circle(274, 107, 13),
                    GamepadControl.A to circle(300, 133, 13),
                    GamepadControl.View to rectangle(123, 55, 37, 24),
                    GamepadControl.Menu to rectangle(200, 55, 37, 24),
                    GamepadControl.LeftClick to rectangle(36, 145, 34, 18),
                    GamepadControl.RightClick to rectangle(267, 153, 34, 18),
                    GamepadControl.Guide to circle(180, 29, 14),
                )
            },
        GamepadLayout.PlayStation to
            with(ReferenceLayout(360, 195)) {
                mapOf(
                    GamepadControl.LeftTrigger to rectangle(16, 12, 82, 19),
                    GamepadControl.RightTrigger to rectangle(262, 12, 82, 19),
                    GamepadControl.LeftBumper to rectangle(16, 37, 82, 18),
                    GamepadControl.RightBumper to rectangle(262, 37, 82, 18),
                    GamepadControl.LeftStick to circle(95, 151, 27),
                    GamepadControl.RightStick to circle(265, 151, 27),
                    GamepadControl.Dpad to circle(54, 96, 26),
                    GamepadControl.Y to circle(306, 79, 13),
                    GamepadControl.B to circle(330, 104, 13),
                    GamepadControl.X to circle(282, 104, 13),
                    GamepadControl.A to circle(306, 129, 13),
                    GamepadControl.View to rectangle(117, 64, 44, 18),
                    GamepadControl.Menu to rectangle(199, 64, 44, 18),
                    GamepadControl.LeftClick to rectangle(79, 177, 32, 18).copy(visible = false),
                    GamepadControl.RightClick to rectangle(249, 177, 32, 18).copy(visible = false),
                    GamepadControl.Guide to circle(180, 104, 12),
                )
            },
    )

private const val COMPACT_CONTROL_SCALE = 0.9f
private const val MINIMUM_CONTROL_SCALE = 0.75f

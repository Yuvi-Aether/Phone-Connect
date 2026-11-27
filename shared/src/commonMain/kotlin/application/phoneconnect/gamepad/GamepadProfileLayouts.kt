package application.phoneconnect.gamepad

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

internal const val PLAYSTATION_REFERENCE_ASPECT = 360f / 195f
private const val OUTER_THIRD = 1f / 3f
private const val CONTROL_GAP = 6f

internal val GamepadLayout.referenceAspect: Float
    get() = when (this) {
        GamepadLayout.Xbox -> 360f / 184f
        GamepadLayout.PlayStation -> PLAYSTATION_REFERENCE_ASPECT
        GamepadLayout.Racing -> 340f / 175f
        GamepadLayout.Custom -> 2f
    }

// Keep the controls in the outer thirds within thumb reach and give the middle the extra width.
internal fun GamepadLayout.screenX(position: Float, aspectRatio: Float): Float {
    val scale = widthScale(aspectRatio)
    val middle = ((position - OUTER_THIRD) / OUTER_THIRD).coerceIn(0f, 1f)
    return position * scale + middle * (1f - scale)
}

internal fun GamepadLayout.layoutX(screenX: Float, aspectRatio: Float): Float {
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

internal fun GamepadLayout.controlBounds(board: Size, placement: GamepadPlacement, control: GamepadControl): Rect {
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

internal fun GamepadProfile.visibleBounds(board: Size, available: Rect, exclusions: List<Rect>): Map<GamepadControl, Rect> {
    val positions = mutableMapOf<GamepadControl, Rect>()
    val controls = GamepadControl.entries.mapNotNull { control ->
        val placement = placement(control)
        if (placement.visible) control to layout.controlBounds(board, placement, control) else null
    }.sortedWith(compareBy({ (control, _) -> control == GamepadControl.Guide }, { (_, bounds) -> bounds.top }))
    for ((control, preferred) in controls) {
        val wheel = positions[GamepadControl.LeftStick]
        val horn = layout == GamepadLayout.Racing && control == GamepadControl.LeftClick
        val wheelPlacement = placement(GamepadControl.LeftStick)
        val hornPlacement = placement(GamepadControl.LeftClick)
        val bounds = if (horn && wheel != null && wheelPlacement.x == hornPlacement.x && wheelPlacement.y == hornPlacement.y) {
            preferred.translate(wheel.center - preferred.center)
        } else {
            preferred
        }
        val occupied = positions.mapNotNull { (placed, region) ->
            if (horn && placed == GamepadControl.LeftStick) null else region.inflate(CONTROL_GAP)
        }
        positions[control] = bounds.fitControl(available, exclusions + occupied)
    }
    return positions
}

internal fun Rect.fitControl(available: Rect, exclusions: List<Rect>): Rect {
    val fullSize = Size(width.coerceAtMost(available.width), height.coerceAtMost(available.height))
    fun at(left: Float, top: Float, size: Size): Rect = Rect(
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
        return lefts.asSequence().flatMap { x -> tops.asSequence().map { y -> at(x, y, size) } }
            .filter { bounds -> exclusions.none(bounds::overlaps) }
            .minByOrNull { (it.topLeft - preferred.topLeft).getDistanceSquared() }
    }

    return find(fullSize) ?: find(fullSize * 0.9f) ?: find(fullSize * 0.75f) ?: at(left, top, fullSize)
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
        GamepadLayout.Racing to
            mapOf(
                GamepadControl.LeftStick to GamepadPlacement(0.51765454f, 0.6198349f, 0.41957855f, aspectRatio = 1f),
                GamepadControl.LeftClick to GamepadPlacement(0.5184743f, 0.62331814f, 0.12800828f, aspectRatio = 1f),
                GamepadControl.X to GamepadPlacement(0.11678868f, 0.14567128f, 0.13142857f, aspectRatio = 49f / 23f),
                GamepadControl.B to GamepadPlacement(0.9947931f, 0.15858242f, 0.13142857f, aspectRatio = 49f / 23f),
                GamepadControl.RightBumper to GamepadPlacement(0.2743499f, 0.16354737f, 0.13142857f, aspectRatio = 49f / 23f),
                GamepadControl.View to GamepadPlacement(0.7164752f, 0.16596085f, 0.13142857f, aspectRatio = 49f / 23f),
                GamepadControl.Menu to GamepadPlacement(0.51629376f, 0.15752771f, 0.13142857f, aspectRatio = 49f / 23f),
                GamepadControl.LeftBumper to GamepadPlacement(0.22630069f, 0.65287364f, 0.38285714f, aspectRatio = 44f / 67f),
                GamepadControl.LeftTrigger to GamepadPlacement(0.090932384f, 0.5661213f, 0.5314286f, aspectRatio = 46f / 93f),
                GamepadControl.RightTrigger to GamepadPlacement(0.8629122f, 0.5757875f, 0.61142856f, aspectRatio = 51f / 107f),
                GamepadControl.A to GamepadPlacement(0.5118144f, 0.9990741f, 0.12f, aspectRatio = 171f / 21f),
                GamepadControl.Dpad to GamepadPlacement(0.52264434f, 0.36743584f, 0.29f, visible = false),
                GamepadControl.Guide to ReferenceLayout(340, 175).circle(237, 167, 10),
            ),
    )

package application.phoneconnect.gamepad

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GamepadTest {
    private val xbox = GamepadProfile(GamepadLayout.Xbox)

    @Test
    fun hidReportKeepsButtonsAxesAndTriggersIndependent() {
        val input =
            GamepadState()
                .withInput(GamepadControl.A, GamepadStick(), xbox)
                .withInput(GamepadControl.RightClick, GamepadStick(), xbox)
                .withInput(GamepadControl.LeftStick, GamepadStick(x = -1f), xbox)
                .withInput(GamepadControl.RightStick, GamepadStick(y = 1f), xbox)
                .withInput(GamepadControl.Dpad, GamepadStick(1f, -1f), xbox)
                .withInput(GamepadControl.LeftTrigger, GamepadStick(y = -1f), xbox)
                .withInput(GamepadControl.RightTrigger, GamepadStick(), xbox)

        assertContentEquals(
            byteArrayOf(1, 2, 1, -127, 0, 0, 127, 255.toByte(), 128.toByte()),
            GamepadHid.report(input),
        )
        val released = input.withInput(GamepadControl.A, null, xbox)
        assertFalse(released.pressed(GamepadControl.A))
        assertTrue(released.pressed(GamepadControl.RightClick))
        assertEquals(input.left, released.left)
        assertEquals(input.rightTrigger, released.rightTrigger)
        assertContentEquals(byteArrayOf(0, 0, 8, 0, 0, 0, 0, 0, 0), GamepadHid.report(GamepadState()))
    }

    @Test
    fun racingSteeringAndProfileTuningUseTheSameState() {
        val racing = GamepadProfile(GamepadLayout.Racing, sensitivity = 2f, deadZone = 0.20f, curve = 2f)
        val centered = GamepadState().withInput(GamepadControl.LeftStick, GamepadStick(0.10f, 1f), racing)
        val turn = centered.withInput(GamepadControl.LeftStick, GamepadStick(0.60f, 1f), racing)
        assertEquals(GamepadStick(), centered.left)
        assertEquals(0.50f, turn.left.x, absoluteTolerance = 0.001f)
        assertEquals(0f, turn.left.y)
        assertEquals(GamepadStick(), turn.withInput(GamepadControl.LeftStick, null, racing).left)
    }

    @Test
    fun motionAndReboundRacingControlsWorkTogether() {
        val racing =
            GamepadProfile(GamepadLayout.Racing, deadZone = 0f, motionMode = GamepadMotionMode.Steering)
                .bind(GamepadControl.B, GamepadControl.X)
                .bind(GamepadControl.LeftStick, GamepadControl.RightStick)
        val input = GamepadInput(racing)
        input.motion(GamepadMotionAngles(22.5f))
        input.touch(GamepadControl.LeftTrigger, GamepadStick(y = 0.5f))
        input.touch(GamepadControl.RightTrigger, GamepadStick(y = -0.5f))
        val shifting = input.touch(GamepadControl.B, GamepadStick())
        assertEquals(GamepadStick(x = 0.5f), shifting.right)
        assertEquals(0.25f, shifting.leftTrigger)
        assertEquals(0.75f, shifting.rightTrigger)
        assertTrue(shifting.pressed(GamepadControl.X))
        assertEquals(GamepadControl.B, racing.outputFor(GamepadControl.X))

        val touch = input.touch(GamepadControl.LeftStick, GamepadStick(-1f, 0.5f))
        assertEquals(GamepadStick(x = -1f), touch.right)
        assertEquals(touch, input.motion(GamepadMotionAngles(45f)))
        val released = input.touch(GamepadControl.LeftStick, null)
        assertEquals(GamepadStick(x = 1f), released.right)
        val noMotion = input.motion(null)
        assertEquals(GamepadStick(), noMotion.right)
        assertTrue(noMotion.pressed(GamepadControl.X))
        assertEquals(0.75f, noMotion.rightTrigger)
    }

    @Test
    fun motionUsesProfileRangeAndCurveOnTheSelectedStick() {
        val tuned =
            xbox.copy(
                motionMode = GamepadMotionMode.Aiming,
                motionRange = 30f,
                sensitivity = 2f,
                deadZone = 0.2f,
                curve = 2f,
            )
        val input = GamepadInput(tuned)
        assertEquals(GamepadStick(), input.motion(GamepadMotionAngles(0f, 5f)).right)
        val aiming = input.motion(GamepadMotionAngles(0f, -18f))
        assertEquals(-0.5f, aiming.right.y, absoluteTolerance = 0.001f)
        assertEquals(GamepadStick(), aiming.left)
        assertEquals(GamepadStick(-1f, 0f), input.motion(GamepadMotionAngles(-90f)).right)
        assertEquals(GamepadStick(), input.motion(GamepadMotionAngles(Float.NaN)).right)
        assertEquals(GamepadStick(), GamepadInput(xbox).motion(GamepadMotionAngles(30f)).right)
    }

    @Test
    fun racingPedalsCanSwapWithoutSharingATrigger() {
        val racing = GamepadProfile(GamepadLayout.Racing).bind(GamepadControl.RightTrigger, GamepadControl.LeftTrigger)
        val input = GamepadInput(racing)
        input.touch(GamepadControl.LeftTrigger, GamepadStick(y = -1f))
        val bothPedals = input.touch(GamepadControl.RightTrigger, GamepadStick(y = 0f))
        assertEquals(0.5f, bothPedals.leftTrigger)
        assertEquals(1f, bothPedals.rightTrigger)
        val released = input.touch(GamepadControl.RightTrigger, null)
        assertEquals(0f, released.leftTrigger)
        assertEquals(1f, released.rightTrigger)
    }

    @Test
    fun xboxReportUsesFullAxesAndRejectsInvalidButtons() {
        val report =
            GamepadState(
                buttons = GamepadControl.A.buttonBit or GamepadControl.RightClick.buttonBit,
                dpad = GamepadDirection.UpRight,
                left = GamepadStick(-1f, 1f),
                right = GamepadStick(1f, -1f),
                leftTrigger = 1f,
                rightTrigger = 0.5f,
            ).toXboxReport()
        assertContentEquals(byteArrayOf(-119, 16, -1, -128, 0, -128, 0, -128, -1, 127, -1, 127), report)
        assertContentEquals(ByteArray(XBOX_REPORT_BYTES), GamepadState().toXboxReport())
        assertTrue(report.isXboxReport())
        assertFalse(report.copyOf(11).isXboxReport())
        report[1] = 0x18
        assertFalse(report.isXboxReport())
        report[1] = 0x10
        report[0] = 0x03
        assertFalse(report.isXboxReport())
    }

    @Test
    fun playStationLayoutNamesMatchTheXboxInputs() {
        val controls =
            listOf(
                GamepadControl.A,
                GamepadControl.B,
                GamepadControl.X,
                GamepadControl.Y,
                GamepadControl.LeftBumper,
                GamepadControl.RightBumper,
                GamepadControl.LeftTrigger,
                GamepadControl.RightTrigger,
                GamepadControl.View,
                GamepadControl.Menu,
                GamepadControl.LeftClick,
                GamepadControl.RightClick,
                GamepadControl.Guide,
            )
        assertEquals(
            listOf("A", "B", "X", "Y", "LB", "RB", "LT", "RT", "View", "Menu", "LS click", "RS click", "Guide"),
            controls.map { it.displayLabel(GamepadLayout.PlayStation) },
        )
    }

    @Test
    fun homeSendsGuideAndReleasesWithoutAffectingOtherInputs() {
        for (layout in listOf(GamepadLayout.Xbox, GamepadLayout.PlayStation, GamepadLayout.Racing)) {
            val profile = GamepadProfile(layout)
            assertTrue(profile.placement(GamepadControl.Guide).visible)
            val input = GamepadInput(profile)
            val other = input.touch(GamepadControl.A, GamepadStick())
            val home = input.touch(GamepadControl.Guide, GamepadStick())
            val report = home.toXboxReport()
            assertEquals(0x14, report[1].toInt())
            assertTrue(report.isXboxReport())
            assertFalse(report.isXboxReport(allowGuide = false))
            assertContentEquals(other.toXboxReport(), home.toXboxReport(includeGuide = false))
            assertEquals(other, input.touch(GamepadControl.Guide, null))
        }
    }

    @Test
    fun profileEditsPreserveOtherControlsAndLayoutDefaults() {
        val playStation = GamepadProfile(GamepadLayout.PlayStation)
        val original = playStation.placement(GamepadControl.LeftStick)
        val adjusted = original.copy(x = 0.44f, size = 0.50f, visible = false)
        val edited = playStation.updatePlacement(GamepadControl.LeftStick, adjusted)
        assertEquals(adjusted, edited.placement(GamepadControl.LeftStick))
        assertEquals(original, playStation.placement(GamepadControl.LeftStick))
        assertEquals(playStation.placement(GamepadControl.RightStick), edited.placement(GamepadControl.RightStick))
        assertTrue(original != xbox.placement(GamepadControl.LeftStick))
    }

    @Test
    fun restoreLayoutClearsPlacementsAndKeepsTheProfilesOtherSettings() {
        val racing =
            GamepadProfile(GamepadLayout.Racing, sensitivity = 1.25f, motionMode = GamepadMotionMode.Aiming)
                .bind(GamepadControl.LeftTrigger, GamepadControl.RightTrigger)
        val wheel = racing.placement(GamepadControl.LeftStick)
        val edited =
            racing.updatePlacement(
                GamepadControl.LeftStick,
                wheel.copy(x = 0.9f, size = 0.3f, visible = false),
            )
        val restored = edited.restoreLayout()
        assertEquals(racing, restored)
        assertEquals(
            GamepadPlacement(0.51765454f, 0.6198349f, 0.41957855f, aspectRatio = 1f),
            restored.placement(GamepadControl.LeftStick),
        )
        assertFalse(restored.placement(GamepadControl.Dpad).visible)
        assertFalse(edited.placement(GamepadControl.LeftStick).visible)
    }

    @Test
    fun referenceControlsHaveProfileSpecificSizesAndRemainEditable() {
        val playStation = GamepadProfile(GamepadLayout.PlayStation)
        val racing = GamepadProfile(GamepadLayout.Racing)
        for ((stick, click) in listOf(
            GamepadControl.LeftStick to GamepadControl.LeftClick,
            GamepadControl.RightStick to GamepadControl.RightClick,
        )) {
            assertTrue(xbox.placement(click).visible)
            assertEquals(null, stickTapFor(xbox, stick))
            assertTrue(playStation.placement(stick).visible)
            val placement = playStation.placement(click)
            assertFalse(placement.visible)
            assertEquals(click, stickTapFor(playStation, stick))
            val edited = playStation.updatePlacement(click, placement.copy(visible = true))
            assertEquals(null, stickTapFor(edited, stick))
        }
        assertEquals(88f / 23f, xbox.placement(GamepadControl.LeftTrigger).aspectRatio)
        assertEquals(82f / 19f, playStation.placement(GamepadControl.LeftTrigger).aspectRatio)
        assertEquals(51f / 107f, racing.placement(GamepadControl.RightTrigger).aspectRatio)
        val wheel = racing.placement(GamepadControl.LeftStick)
        val horn = racing.placement(GamepadControl.LeftClick)
        val gear = racing.placement(GamepadControl.B)
        assertEquals(wheel.x, horn.x, absoluteTolerance = 0.01f)
        assertEquals(wheel.y, horn.y, absoluteTolerance = 0.01f)
        assertTrue(gear.y + gear.size / 2 < wheel.y - wheel.size / 2)
        val look = racing.placement(GamepadControl.RightStick)
        assertFalse(look.visible)
        val edited = racing.updatePlacement(GamepadControl.RightStick, look.copy(visible = true, x = 0.50f))
        assertTrue(edited.placement(GamepadControl.RightStick).visible)
        assertEquals(GamepadControl.RightStick, edited.outputFor(GamepadControl.RightStick))
        assertEquals(0.15f, GamepadProfile(GamepadLayout.Custom).placement(GamepadControl.LeftStick).x)
    }

    @Test
    fun widerPhonesPutTheOuterControllerGroupsCloserToTheEdges() {
        val profile = GamepadProfile(GamepadLayout.PlayStation)
        val left = profile.placement(GamepadControl.LeftStick)
        val right = profile.placement(GamepadControl.RightStick)
        val direction = profile.placement(GamepadControl.Dpad)
        assertTrue(direction.y + direction.size / 2 < left.y - left.size / 2)
        assertEquals(left.y, right.y)
        val wide = 2312f / 1080f
        for (layout in listOf(GamepadLayout.Xbox, GamepadLayout.PlayStation, GamepadLayout.Racing)) {
            val controls = GamepadProfile(layout)
            val leftControl =
                if (layout ==
                    GamepadLayout.Racing
                ) {
                    GamepadControl.LeftTrigger
                } else {
                    GamepadControl.LeftStick
                }
            val leftSideX = controls.placement(leftControl).x
            val rightTrigger = controls.placement(GamepadControl.RightTrigger).x
            assertEquals(leftSideX, layout.screenX(leftSideX, 16f / 9f), absoluteTolerance = 0.0001f)
            assertTrue(layout.screenX(leftSideX, wide) < leftSideX)
            assertTrue(layout.screenX(rightTrigger, wide) > rightTrigger)
            assertEquals(0.5f, layout.screenX(0.5f, wide), absoluteTolerance = 0.0001f)
        }
        assertEquals(0.16f, GamepadLayout.Custom.screenX(0.16f, wide), absoluteTolerance = 0.0001f)
    }

    @Test
    fun fullScreenControlsUseSpaceAboveTheCutoutAndClearItAndTheOptionsButton() {
        for (board in listOf(Size(480f, 270f), Size(900f, 405f))) {
            val available = Rect(4f, 4f, board.width - 4f, board.height - 22f)
            val camera = Rect(-4f, board.height * 0.32f, 54f, board.height * 0.55f)
            val menu = Rect(4f, available.bottom - 48f, 52f, available.bottom)
            val exclusions = listOf(camera, menu.inflate(4f))
            for (layout in GamepadLayout.entries) {
                val profile = GamepadProfile(layout)
                val positions = profile.visibleBounds(board, available, exclusions)
                assertEquals(GamepadControl.entries.count { profile.placement(it).visible }, positions.size)
                for ((control, fitted) in positions) {
                    assertTrue(
                        fitted.left >= available.left && fitted.right <= available.right,
                        "$layout $control $fitted",
                    )
                    assertTrue(
                        fitted.top >= available.top && fitted.bottom <= available.bottom,
                        "$layout $control $fitted",
                    )
                    assertTrue(exclusions.none(fitted::overlaps), "$layout $control $fitted intersects an exclusion")
                    val others = positions - control
                    for ((other, bounds) in others) {
                        if (layout == GamepadLayout.Racing &&
                            setOf(control, other) == setOf(GamepadControl.LeftStick, GamepadControl.LeftClick)
                        ) {
                            continue
                        }
                        assertFalse(fitted.overlaps(bounds), "$layout $control overlaps $other on $board")
                    }
                }
            }
            val trigger =
                xbox.layout.controlBounds(
                    board,
                    xbox.placement(GamepadControl.LeftTrigger),
                    GamepadControl.LeftTrigger,
                )
            val fitted = trigger.fitControl(available, exclusions)
            assertEquals(trigger.left, fitted.left)
            assertTrue(fitted.left < camera.right)
        }
    }

    @Test
    fun savedShouldersAndPedalsKeepAGapWithoutChangingTheirSavedPositions() {
        val board = Size(2408f / 2.75f, 1080f / 2.75f)
        val available = Rect(42f, 4f, board.width - 4f, board.height - 4f)
        for (layout in listOf(GamepadLayout.Xbox, GamepadLayout.PlayStation, GamepadLayout.Racing)) {
            val profile = GamepadProfile(layout)
            val trigger = profile.placement(GamepadControl.LeftTrigger)
            val bumper = profile.placement(GamepadControl.LeftBumper)
            val placedBumper = bumper.copy(x = trigger.x, y = trigger.y + (trigger.size + bumper.size) * 0.48f)
            val edited = profile.updatePlacement(GamepadControl.LeftBumper, placedBumper)
            val positions = edited.visibleBounds(board, available, emptyList())
            val lower = positions.getValue(GamepadControl.LeftBumper)
            val upper = positions.getValue(GamepadControl.LeftTrigger)
            assertFalse(lower.overlaps(upper.inflate(5f)), "$layout $lower touches $upper")
            assertEquals(placedBumper, edited.placement(GamepadControl.LeftBumper))
        }
    }

    @Test
    fun draggingUsesTheDisplayedPositionAtEveryAspectRatio() {
        for (layout in GamepadLayout.entries) {
            for (aspect in listOf(16f / 9f, 2312f / 1080f, 20f / 9f)) {
                for (position in listOf(0f, 0.16f, 0.316f, 1f / 3f, 0.5f, 2f / 3f, 0.83f, 1f)) {
                    val displayed = layout.screenX(position, aspect)
                    assertEquals(position, layout.layoutX(displayed, aspect), absoluteTolerance = 0.0001f)
                    val moved = (displayed + 0.08f).coerceAtMost(1f)
                    val edit = layout.layoutX(moved, aspect)
                    assertEquals(moved, layout.screenX(edit, aspect), absoluteTolerance = 0.0001f)
                }
            }
        }
    }

    @Test
    fun touchpadReleasesOnlyItsOwnStickAndButtonInput() {
        val controls = GamepadInput(GamepadProfile(GamepadLayout.PlayStation, deadZone = 0f))
        val swipe = GamepadStick(x = 0.75f)
        assertEquals(swipe, controls.touchpad(swipe).right)
        val direct = GamepadStick(y = -0.5f)
        assertEquals(direct, controls.touch(GamepadControl.RightStick, direct).right)
        assertEquals(direct, controls.touchpad(null).right)
        controls.touchpad(swipe)
        assertEquals(swipe, controls.touch(GamepadControl.RightStick, null).right)
        assertEquals(GamepadStick(), controls.touchpad(null).right)

        assertTrue(controls.pressTouchpad(true).pressed(GamepadControl.View))
        controls.touch(GamepadControl.View, GamepadStick())
        assertTrue(controls.pressTouchpad(false).pressed(GamepadControl.View))
        assertFalse(controls.touch(GamepadControl.View, null).pressed(GamepadControl.View))
    }
}

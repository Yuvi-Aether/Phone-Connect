package application.phoneconnect.gamepad

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import java.util.concurrent.Semaphore

internal object WindowsGamepad {
    private const val LIBRARY = "/gamepad/x64/PhoneConnectGamepad.dll"
    private const val MAX_PHONE_CONTROLLERS = 4
    private val controllerSlots = Semaphore(MAX_PHONE_CONTROLLERS)
    private val api by lazy {
        val library = Native.extractFromResourcePath(LIBRARY).apply { deleteOnExit() }
        Native.load(library.absolutePath, GamepadApi::class.java)
    }

    val available: Boolean
        get() =
            Platform.isWindows() && Platform.ARCH == "x86-64" &&
                WindowsGamepad::class.java.getResource(LIBRARY) != null

    fun driverReady(): Boolean = api.gamepadDriverReady() != 0

    fun open(): PcGamepad {
        check(controllerSlots.tryAcquire()) {
            "All $MAX_PHONE_CONTROLLERS GameMode controller slots are in use. Disconnect a phone and try again."
        }
        var opened = false
        try {
            val handle =
                checkNotNull(api.openGamepad()) {
                    "Windows could not create the controller. Check driver setup in GameMode."
                }
            val output =
                object : PcGamepad {
                    override fun write(report: ByteArray) {
                        check(api.writeGamepad(handle, report) != 0)
                    }

                    override fun close() {
                        try {
                            api.closeGamepad(handle)
                        } finally {
                            controllerSlots.release()
                        }
                    }
                }
            opened = true
            return output
        } finally {
            if (!opened) controllerSlots.release()
        }
    }

    private interface GamepadApi : Library {
        fun gamepadDriverReady(): Int

        fun openGamepad(): Pointer?

        fun writeGamepad(
            handle: Pointer,
            report: ByteArray,
        ): Int

        fun closeGamepad(handle: Pointer)
    }
}

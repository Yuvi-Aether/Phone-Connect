package application.phoneconnect.gamepad

import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Shell32
import com.sun.jna.platform.win32.ShellAPI
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.Semaphore

internal object GamepadDriver {
    private const val PACKAGE = "/gamepad/x64/ViGEmBus_1.22.0_x64_x86_arm64.exe"
    private const val SHA256 = "89220A7865076B342892F98865F3499FB7C4CFD673159E89D352C360FD014C6A"
    private val installer = Semaphore(1)

    fun install(): String? {
        check(installer.tryAcquire()) { "GameMode setup is already running." }
        try {
            if (WindowsGamepad.driverReady()) return null
            val file = Files.createTempFile("PhoneConnect-ViGEmBus-", ".exe")
            try {
                checkNotNull(javaClass.getResourceAsStream(PACKAGE)) {
                    "The GameMode driver package is missing."
                }.use { Files.copy(it, file, StandardCopyOption.REPLACE_EXISTING) }
                val hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))
                check(HexFormat.of().withUpperCase().formatHex(hash) == SHA256) {
                    "The GameMode driver package could not be verified."
                }
                return installPackage(file)
            } finally {
                Files.deleteIfExists(file)
            }
        } finally {
            installer.release()
        }
    }

    private fun installPackage(file: Path): String? {
        val setup =
            ShellAPI.SHELLEXECUTEINFO().apply {
                fMask = Shell32.SEE_MASK_NOCLOSEPROCESS or Shell32.SEE_MASK_FLAG_NO_UI
                lpVerb = "runas"
                lpFile = file.toString()
                lpParameters = "/exenoui /qn /norestart"
                nShow = WinUser.SW_SHOWNORMAL
            }
        if (!Shell32.INSTANCE.ShellExecuteEx(setup)) {
            val code = Native.getLastError()
            return if (code ==
                WinError.ERROR_CANCELLED
            ) {
                "GameMode setup cancelled."
            } else {
                "Setup could not start ($code)."
            }
        }
        val process = checkNotNull(setup.hProcess)
        val exit = IntByReference()
        try {
            val kernel = Kernel32.INSTANCE
            check(
                kernel.WaitForSingleObject(process, WinBase.INFINITE) == WinBase.WAIT_OBJECT_0 &&
                    kernel.GetExitCodeProcess(process, exit),
            ) { "Windows could not report the driver setup result." }
        } finally {
            Kernel32.INSTANCE.CloseHandle(process)
        }
        return when (val code = exit.value) {
            WinError.ERROR_SUCCESS -> {
                if (WindowsGamepad.driverReady()) null else "Restart Windows to finish GameMode setup."
            }

            WinError.ERROR_SUCCESS_REBOOT_REQUIRED -> {
                "Restart Windows to finish GameMode setup."
            }

            else -> {
                "GameMode setup could not finish (Windows code $code)."
            }
        }
    }
}

package application.phoneconnect.webcam

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat

internal interface CameraApi : Library {
    fun scCreateCamera(
        width: Int,
        height: Int,
        fps: Float,
    ): Pointer?

    fun scSendFrame(
        camera: Pointer,
        pixels: ByteArray,
    )

    fun scDeleteCamera(camera: Pointer)
}

internal object CameraRegistration {
    private const val NAME = "Phone Connect Camera"
    private const val CLSID = "{109BDE43-2661-43AC-94EE-B569D7291842}"
    private const val VIDEO_CATEGORY = "{860BB310-5D01-11D0-BD3B-00A0C911CE86}"

    fun install() {
        for (arch in listOf("x64", "Win32")) {
            val bytes = resource(arch)
            val dll = installedDll(arch)
            check(dll.parentFile.isDirectory || dll.parentFile.mkdirs()) { "Cannot create camera folder" }
            if (!dll.exists()) dll.writeBytes(bytes)
            check(
                dll.readBytes().contentEquals(bytes),
            ) { "Camera component checksum mismatch" }
            val classes = classesKey(arch)
            setRegistry("$classes\\CLSID\\$CLSID", "", NAME)
            setRegistry("$classes\\CLSID\\$CLSID\\InprocServer32", "", dll.absolutePath)
            setRegistry(
                "$classes\\CLSID\\$CLSID\\InprocServer32",
                "ThreadingModel",
                "Both",
            )
            val device = "$classes\\CLSID\\$VIDEO_CATEGORY\\Instance\\$CLSID"
            setRegistry(device, "CLSID", CLSID)
            setRegistry(device, "FriendlyName", NAME)
        }
    }

    fun remove() {
        for (arch in listOf("x64", "Win32")) {
            val classes = classesKey(arch)
            val server = "$classes\\CLSID\\$CLSID\\InprocServer32"
            val root = "$classes\\CLSID\\$CLSID"
            val device = "$classes\\CLSID\\$VIDEO_CATEGORY\\Instance\\$CLSID"
            listOf(device, server, root).forEach { key ->
                if (Advapi32Util.registryKeyExists(
                        WinReg.HKEY_CURRENT_USER,
                        key,
                    )
                ) {
                    Advapi32Util.registryDeleteKey(WinReg.HKEY_CURRENT_USER, key)
                }
            }
        }
    }

    private fun classesKey(arch: String) = if (arch == "x64") "Software\\Classes" else "Software\\Classes\\WOW6432Node"

    private fun resource(arch: String) =
        checkNotNull(VirtualCamera::class.java.getResourceAsStream("/camera/camera-$arch.dll")) {
            "The Windows camera component is missing. Rebuild the Windows app on Windows."
        }.use { it.readBytes() }

    private fun installedDll(arch: String): File {
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(resource(arch))
                .let { HexFormat.of().formatHex(it) }
        return File(
            System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"),
            "PhoneConnect/camera/$digest/camera-$arch.dll",
        )
    }

    private fun setRegistry(
        key: String,
        name: String,
        value: String,
    ) {
        Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, key)
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, key, name, value)
    }

    fun isInstalled(): Boolean =
        runCatching {
            listOf("x64", "Win32").all { arch ->
                val key = "${classesKey(arch)}\\CLSID\\$CLSID\\InprocServer32"
                val expected = installedDll(arch)
                expected.isFile && Advapi32Util.registryGetStringValue(
                    WinReg.HKEY_CURRENT_USER,
                    key,
                    "",
                ) == expected.absolutePath
            }
        }.getOrDefault(false)

    fun loadLibrary(): CameraApi =
        try {
            Native.load(installedDll("x64").absolutePath, CameraApi::class.java)
        } catch (error: LinkageError) {
            throw IllegalStateException("Cannot load the Windows camera component", error)
        }
}

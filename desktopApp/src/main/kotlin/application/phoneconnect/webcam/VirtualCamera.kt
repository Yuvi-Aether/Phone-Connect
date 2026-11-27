package application.phoneconnect.webcam

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.pairing.PhoneConnectController
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal interface CameraApi : Library {
    fun scCreateCamera(width: Int, height: Int, fps: Float): Pointer?
    fun scSendFrame(camera: Pointer, pixels: ByteArray)
    fun scDeleteCamera(camera: Pointer)
}

internal data class CameraStatus(
    val installed: Boolean = false, val active: Boolean = false, val message: String = ""
)

internal class VirtualCamera(private val controller: PhoneConnectController) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val statusValue = MutableStateFlow(CameraStatus(installed = isInstalled()))
    val status = statusValue.asStateFlow()
    private var api: CameraApi? = null
    private var handle: Pointer? = null
    private val lock = Any()
    private val black = ByteArray(WIDTH * HEIGHT * 3)

    init {
        if (!status.value.installed) install()
        scope.launch {
            var previous: ByteArray? = null
            var previousSession: String? = null
            var lastReceived = 0L
            var pixels = black
            var measuredFps = 0L
            var frames = 0L
            var measurementStart = System.nanoTime()
            try {
                while (true) {
                    val tick = System.nanoTime()
                    val state = controller.state.value
                    val session =
                        state.remoteSessions.firstOrNull { it.feature == RemoteFeature.Webcam && it.phase == RemotePhase.Active }
                    val frame = session?.let { state.webcamFrames[it.peerId] }
                    synchronized(lock) {
                        if (previousSession != session?.id) {
                            stopOutput()
                            previous = null
                            pixels = black
                            previousSession = session?.id
                            frames = 0
                            measuredFps = 0
                            measurementStart = tick
                        }
                        try {
                            if (frame != null && frame !== previous) {
                                pixels = cameraPixels(frame)
                                previous = frame
                                lastReceived = System.nanoTime()
                                frames++
                            }
                            if (session != null && frame != null && status.value.installed) {
                                if (handle == null) {
                                    val library = api ?: try {
                                        Native.load(
                                            installedDll("x64").absolutePath, CameraApi::class.java
                                        ).also { api = it }
                                    } catch (error: LinkageError) {
                                        throw IllegalStateException(
                                            "Cannot load the Windows camera component", error
                                        )
                                    }
                                    handle = checkNotNull(
                                        library.scCreateCamera(
                                            WIDTH, HEIGHT, 0f
                                        )
                                    ) { "Camera output is already in use by another Phone Connect instance." }
                                }
                                val elapsed = System.nanoTime() - measurementStart
                                if (elapsed >= 1_000_000_000L) {
                                    measuredFps = frames * 1_000_000_000L / elapsed
                                    frames = 0
                                    measurementStart = System.nanoTime()
                                }
                                val stale = System.nanoTime() - lastReceived > 2_000_000_000L
                                api!!.scSendFrame(handle!!, if (stale) black else pixels)
                                statusValue.value = status.value.copy(
                                    active = !stale,
                                    message = if (stale) "No recent video. Camera output cleared; check the phone connection."
                                    else "Live · $measuredFps fps · 640 × 480"
                                )
                            } else if (session == null) stopOutput()
                        } catch (error: Exception) {
                            stopOutput()
                            session?.let { controller.stopRemote(it.peerId, RemoteFeature.Webcam) }
                            statusValue.value =
                                status.value.copy(message = "Webcam stopped: ${error.message ?: "camera output failed"}")
                        }
                    }
                    delay(((16_666_667L - (System.nanoTime() - tick)) / 1_000_000L).coerceAtLeast(1))
                }
            } finally {
                synchronized(lock) { stopOutput() }
            }
        }
    }

    fun install() {
        scope.launch {
            synchronized(lock) {
                try {
                    for (arch in listOf("x64", "Win32")) {
                        val bytes = resource(arch)
                        val dll = installedDll(arch)
                        check(dll.parentFile.isDirectory || dll.parentFile.mkdirs()) { "Cannot create camera folder" }
                        if (!dll.exists()) dll.writeBytes(bytes)
                        check(
                            dll.readBytes().contentEquals(bytes)
                        ) { "Camera component checksum mismatch" }
                        val classes = classesKey(arch)
                        setRegistry("$classes\\CLSID\\$CLSID", "", NAME)
                        setRegistry("$classes\\CLSID\\$CLSID\\InprocServer32", "", dll.absolutePath)
                        setRegistry(
                            "$classes\\CLSID\\$CLSID\\InprocServer32", "ThreadingModel", "Both"
                        )
                        val device = "$classes\\CLSID\\$VIDEO_CATEGORY\\Instance\\$CLSID"
                        setRegistry(device, "CLSID", CLSID)
                        setRegistry(device, "FriendlyName", NAME)
                    }
                    statusValue.value = CameraStatus(true, message = "Camera ready")
                } catch (error: Exception) {
                    statusValue.value = status.value.copy(
                        installed = isInstalled(),
                        message = "Camera installation failed: ${error.message}"
                    )
                }
            }
        }
    }

    private fun removeRegistration() {
        for (arch in listOf("x64", "Win32")) {
            val classes = classesKey(arch)
            val server = "$classes\\CLSID\\$CLSID\\InprocServer32"
            val root = "$classes\\CLSID\\$CLSID"
            val device = "$classes\\CLSID\\$VIDEO_CATEGORY\\Instance\\$CLSID"
            listOf(device, server, root).forEach { key ->
                if (Advapi32Util.registryKeyExists(
                        WinReg.HKEY_CURRENT_USER,
                        key
                    )
                ) Advapi32Util.registryDeleteKey(WinReg.HKEY_CURRENT_USER, key)
            }
        }
    }

    private fun stopOutput() {
        handle?.let { camera ->
            api?.scSendFrame(camera, black)
            api?.scDeleteCamera(camera)
            handle = null
            statusValue.value =
                status.value.copy(active = false, message = "Camera stopped · Output cleared")
        }
    }

    override fun close() {
        scope.cancel()
        synchronized(lock) {
            stopOutput()
            runCatching { removeRegistration() }
        }
    }

    companion object {
        const val WIDTH = 640
        const val HEIGHT = 480
        const val NAME = "Phone Connect Camera"
        const val CLSID = "{109BDE43-2661-43AC-94EE-B569D7291842}"
        private const val VIDEO_CATEGORY = "{860BB310-5D01-11D0-BD3B-00A0C911CE86}"
        private fun classesKey(arch: String) =
            if (arch == "x64") "Software\\Classes" else "Software\\Classes\\WOW6432Node"

        private fun resource(arch: String) =
            checkNotNull(VirtualCamera::class.java.getResourceAsStream("/camera/camera-$arch.dll")) {
                "The Windows camera component is missing. Rebuild the Windows app on Windows."
            }.use { it.readBytes() }

        private fun installedDll(arch: String): File {
            val digest = MessageDigest.getInstance("SHA-256").digest(resource(arch))
                .joinToString("") { "%02x".format(it) }
            return File(
                System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"),
                "PhoneConnect/camera/$digest/camera-$arch.dll"
            )
        }

        private fun setRegistry(key: String, name: String, value: String) {
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, key)
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, key, name, value)
        }

        private fun isInstalled(): Boolean = runCatching {
            listOf("x64", "Win32").all { arch ->
                val key = "${classesKey(arch)}\\CLSID\\$CLSID\\InprocServer32"
                val expected = installedDll(arch)
                expected.isFile && Advapi32Util.registryGetStringValue(
                    WinReg.HKEY_CURRENT_USER, key, ""
                ) == expected.absolutePath
            }
        }.getOrDefault(false)
    }
}

internal fun cameraImage(bytes: ByteArray): BufferedImage {
    require(bytes.size in 1..2 * 1024 * 1024) { "Invalid camera frame size" }
    ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { input ->
        val decoder = ImageIO.getImageReaders(input).asSequence().firstOrNull()
            ?: error("Unsupported camera frame")
        try {
            decoder.input = input
            val width = decoder.getWidth(0)
            val height = decoder.getHeight(0)
            require(width in 1..1920 && height in 1..1920 && width.toLong() * height <= 1920 * 1080) { "Camera frame dimensions exceed the limit" }
            return decoder.read(0)
        } finally {
            decoder.dispose()
        }
    }
}

internal fun cameraPixels(bytes: ByteArray): ByteArray {
    val source = cameraImage(bytes)
    val output =
        BufferedImage(VirtualCamera.WIDTH, VirtualCamera.HEIGHT, BufferedImage.TYPE_3BYTE_BGR)
    val graphics = output.createGraphics()
    try {
        graphics.color = Color.BLACK
        graphics.fillRect(0, 0, output.width, output.height)
        graphics.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR
        )
        val scale =
            minOf(output.width.toDouble() / source.width, output.height.toDouble() / source.height)
        val width = (source.width * scale).toInt().coerceAtLeast(1)
        val height = (source.height * scale).toInt().coerceAtLeast(1)
        graphics.drawImage(
            source, (output.width - width) / 2, (output.height - height) / 2, width, height, null
        )
    } finally {
        graphics.dispose(); source.flush()
    }
    return (output.raster.dataBuffer as DataBufferByte).data
}

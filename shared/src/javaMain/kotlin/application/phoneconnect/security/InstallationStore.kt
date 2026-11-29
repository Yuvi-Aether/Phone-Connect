package application.phoneconnect.security

import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.Endpoint
import application.phoneconnect.model.TrustedDevice
import application.phoneconnect.pairing.ThemePreference
import java.io.File
import java.io.FileOutputStream
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import java.util.Properties
import java.util.UUID
import kotlin.io.encoding.Base64

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and BYTE_MASK) }

internal fun fingerprint(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()

internal fun randomToken(): String = ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes).hex()

internal fun publicKey(encoded: String) =
    KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.Default.decode(encoded)))

/** Stored in Android's private files directory or an owner-only desktop directory. */
class InstallationStore(
    val directory: File,
    private val platform: DevicePlatform,
    defaultName: String,
) {
    private val identityProperties: Properties
    private val preferences: Properties
    val keys: KeyPair
    val id: String

    init {
        require(directory.isDirectory || directory.mkdirs()) { "Cannot create local device storage" }
        identityProperties = read("identity.properties")
        if (identityProperties.isEmpty) {
            val generated =
                KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            identityProperties.setProperty("id", UUID.randomUUID().toString())
            identityProperties.setProperty(
                "public",
                Base64.Default.encode(generated.public.encoded),
            )
            identityProperties.setProperty(
                "private",
                Base64.Default.encode(generated.private.encoded),
            )
            write("identity.properties", identityProperties)
        }
        id = identityProperties.getProperty("id") ?: error("Device identity is damaged")
        keys =
            KeyPair(
                publicKey(identityProperties.getProperty("public")),
                KeyFactory.getInstance("RSA").generatePrivate(
                    PKCS8EncodedKeySpec(
                        Base64.Default.decode(identityProperties.getProperty("private")),
                    ),
                ),
            )
        preferences = read("preferences.properties")
        if (!preferences.containsKey("name")) {
            preferences.setProperty("name", defaultName.take(DeviceIdentity.MAX_NAME_LENGTH).ifBlank { platform.name })
            write("preferences.properties", preferences)
        }
        identity() // Validate saved data; never silently replace a damaged identity.
    }

    @Synchronized
    fun identity() = DeviceIdentity(id, preferences.getProperty("name"), platform)

    @Synchronized
    fun rename(name: String) {
        DeviceIdentity(id, name, platform)
        preferences.setProperty("name", name)
        write("preferences.properties", preferences)
    }

    val theme: ThemePreference
        @Synchronized get() = ThemePreference.valueOf(preferences.getProperty("theme", "System"))

    @Synchronized
    fun setTheme(theme: ThemePreference) {
        preferences.setProperty("theme", theme.name)
        write("preferences.properties", preferences)
    }

    val autoCopyClipboard: Boolean
        @Synchronized get() = preferences.getProperty("autoCopyClipboard", "true").toBoolean()

    @Synchronized
    fun setAutoCopyClipboard(enabled: Boolean) {
        preferences.setProperty("autoCopyClipboard", enabled.toString())
        write("preferences.properties", preferences)
    }

    val syncClipboardToPhone: Boolean
        @Synchronized get() = preferences.getProperty("syncClipboardToPhone", "true").toBoolean()

    @Synchronized
    fun setSyncClipboardToPhone(enabled: Boolean) {
        preferences.setProperty("syncClipboardToPhone", enabled.toString())
        write("preferences.properties", preferences)
    }

    @Synchronized
    fun trustedDevices(): List<TrustedDevice> {
        val data = read("trusted.properties")
        return data.getProperty("ids", "").split(',').filter(String::isNotEmpty).map { id ->
            fun field(name: String): String = data.getProperty("$id.$name") ?: error("Trusted device data is damaged")
            TrustedDevice(
                DeviceIdentity(id, field("name"), DevicePlatform.valueOf(field("platform"))),
                field("key"),
                data.getProperty("$id.fingerprint"),
                data.getProperty("$id.host")?.let { Endpoint(it, field("port").toInt()) },
                field("pairedAt").toLong(),
                data.getProperty("$id.alwaysAllowControl")?.toBooleanStrictOrNull() == true,
                data.getProperty("$id.alwaysAllowGamepad")?.toBooleanStrictOrNull() == true,
            )
        }
    }

    @Synchronized
    fun saveTrust(device: TrustedDevice) =
        writeTrust(trustedDevices().filterNot { it.identity.id == device.identity.id } + device)

    @Synchronized
    fun removeTrust(deviceId: String) = writeTrust(trustedDevices().filterNot { it.identity.id == deviceId })

    private fun writeTrust(devices: List<TrustedDevice>) {
        val data = Properties()
        data.setProperty("ids", devices.joinToString(",") { it.identity.id })
        devices.forEach { device ->
            fun field(
                name: String,
                value: String,
            ) {
                data.setProperty("${device.identity.id}.$name", value)
            }
            field("name", device.identity.name)
            field("platform", device.identity.platform.name)
            field("key", device.publicKey)
            field("pairedAt", device.pairedAtEpochMillis.toString())
            field("alwaysAllowControl", device.alwaysAllowControl.toString())
            field("alwaysAllowGamepad", device.alwaysAllowGamepad.toString())
            device.certificateFingerprint?.let { field("fingerprint", it) }
            device.endpoint?.let {
                field("host", it.host)
                field("port", it.port.toString())
            }
        }
        write("trusted.properties", data)
    }

    private fun read(name: String): Properties {
        val file = File(directory, name)
        val backup = File(directory, "$name.bak")
        if (!file.exists() && backup.exists()) check(backup.renameTo(file))
        return Properties().apply { if (file.exists()) file.inputStream().use(::load) }
    }

    private fun write(
        name: String,
        data: Properties,
    ) {
        val target = File(directory, name)
        val temporary = File(directory, "$name.tmp")
        val backup = File(directory, "$name.bak")
        FileOutputStream(temporary).use {
            data.store(it, "Phone Connect local state")
            it.fd.sync()
        }
        if (backup.exists()) check(backup.delete())
        if (target.exists()) check(target.renameTo(backup)) { "Cannot save local state" }
        if (!temporary.renameTo(target)) {
            backup.renameTo(target)
            error("Cannot save local state")
        }
        backup.delete()
    }
}

private const val BYTE_MASK = 0xff
private const val TOKEN_BYTES = 32

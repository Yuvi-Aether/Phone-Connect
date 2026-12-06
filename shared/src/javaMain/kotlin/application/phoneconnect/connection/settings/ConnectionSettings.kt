package application.phoneconnect.connection.settings

import application.phoneconnect.connection.pairing.Pairing
import application.phoneconnect.connection.peers.PeerSessions
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.model.AppState
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.SettingsActions
import application.phoneconnect.pairing.ThemePreference
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

internal class ConnectionSettings(
    private val store: InstallationStore,
    private val mutableState: MutableStateFlow<AppState>,
    scope: CoroutineScope,
    private val closed: AtomicBoolean,
    private val pairing: Pairing,
    private val features: PeerSessions,
) : SettingsActions {
    private val pending = Channel<() -> Unit>(Channel.UNLIMITED)
    val writer = scope.launch { for (save in pending) save() }

    override fun setAlwaysAllowControl(
        peerId: String,
        allowed: Boolean,
    ) {
        if (mutableState.value.device.platform != DevicePlatform.Windows) return
        val paired = mutableState.value.trustedDevices.find { it.identity.id == peerId } ?: return
        saveSetting("Couldn't save PC control permission") {
            synchronized(store) {
                val trusted = store.trustedDevices().find { it.identity.id == peerId }
                check(
                    trusted != null && trusted.publicKey == paired.publicKey &&
                        trusted.pairedAtEpochMillis == paired.pairedAtEpochMillis,
                ) { "Device is no longer paired" }
                store.saveTrust(trusted.copy(alwaysAllowControl = allowed))
                pairing.trusted.refreshTrust()
            }
            if (!allowed) features.control.stopRemote(peerId, RemoteFeature.Control)
        }
    }

    override fun setAlwaysAllowGamepad(
        peerId: String,
        allowed: Boolean,
    ) {
        if (mutableState.value.device.platform != DevicePlatform.Windows) return
        val paired = mutableState.value.trustedDevices.find { it.identity.id == peerId } ?: return
        val session = features.control.remote(peerId)
        saveSetting("Couldn't save GameMode permission") {
            synchronized(store) {
                val trusted = store.trustedDevices().find { it.identity.id == peerId }
                check(
                    trusted != null && trusted.publicKey == paired.publicKey &&
                        trusted.pairedAtEpochMillis == paired.pairedAtEpochMillis,
                ) { "Device is no longer paired" }
                store.saveTrust(trusted.copy(alwaysAllowGamepad = allowed))
                pairing.trusted.refreshTrust()
            }
            if (allowed) {
                session?.consent?.approve(
                    RemoteFeature.GameMode,
                    true,
                )
            } else {
                features.control.stopRemote(peerId, RemoteFeature.GameMode)
            }
        }
    }

    override fun setAutoCopyClipboard(enabled: Boolean) {
        saveSetting("Couldn't save clipboard settings") {
            store.setAutoCopyClipboard(enabled)
            mutableState.update { it.copy(autoCopyClipboard = enabled) }
        }
    }

    override fun setSyncClipboardToPhone(enabled: Boolean) {
        saveSetting("Couldn't save clipboard sync settings") {
            store.setSyncClipboardToPhone(enabled)
            mutableState.update { it.copy(syncClipboardToPhone = enabled) }
        }
    }

    override fun rename(name: String) {
        saveSetting("Couldn't save device name") {
            pairing.invitations.renameDevice(name)
        }
    }

    override fun setTheme(theme: ThemePreference) {
        saveSetting("Cannot save appearance") {
            store.setTheme(theme)
            mutableState.update { it.copy(theme = theme) }
        }
    }

    private fun saveSetting(
        failure: String,
        save: () -> Unit,
    ) {
        if (closed.get()) return
        pending.trySend {
            try {
                save()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: java.io.IOException) {
                reportError("$failure: ${error.message}")
            } catch (error: IllegalArgumentException) {
                reportError("$failure: ${error.message}")
            } catch (error: IllegalStateException) {
                reportError("$failure: ${error.message}")
            } catch (error: SecurityException) {
                reportError("$failure: ${error.message}")
            }
        }
    }

    private fun reportError(message: String) {
        mutableState.update { it.withMessage(message) }
    }

    fun close() = pending.close()
}

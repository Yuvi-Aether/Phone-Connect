package application.phoneconnect.connection.pairing

import application.phoneconnect.model.AppState
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class TrustedPeers(
    private val store: InstallationStore,
    private val mutableState: MutableStateFlow<AppState>,
) {
    fun trustsPhone(
        deviceId: String,
        encodedKey: String,
    ): Boolean = store.trustedDevices().any { it.identity.id == deviceId && it.publicKey == encodedKey }

    fun updateRemoteName(
        id: String,
        name: String,
    ) {
        if (mutableState.value.trustedDevices
                .find { it.identity.id == id }
                ?.identity
                ?.name == name
        ) {
            return
        }
        synchronized(store) {
            val trusted = store.trustedDevices().find { it.identity.id == id } ?: return
            if (trusted.identity.name != name) {
                store.saveTrust(trusted.copy(identity = trusted.identity.copy(name = name)))
                refreshTrust()
            }
        }
    }

    fun refreshTrust() {
        mutableState.update { it.copy(trustedDevices = store.trustedDevices()) }
    }

    fun forgetPc(
        id: String,
        pin: String,
    ) {
        synchronized(store) {
            val saved = store.trustedDevices().find { it.identity.id == id }
            if (saved?.certificateFingerprint == pin) {
                store.removeTrust(id)
                mutableState.update {
                    it.copy(
                        trustedDevices = store.trustedDevices(),
                        pairAgainDevice = saved.identity,
                    )
                }
            }
        }
    }

    fun dismissPairAgain() {
        mutableState.update { it.copy(pairAgainDevice = null) }
    }
}

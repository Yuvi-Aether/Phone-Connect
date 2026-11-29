package application.phoneconnect.pairing

internal const val PAIRING_CODE_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
internal const val PAIRING_CODE_LENGTH = 12

internal fun normalizePairingCode(text: String): String =
    text
        .uppercase()
        .replace('O', '0')
        .replace('I', '1')
        .replace('L', '1')
        .filterNot { it.isWhitespace() || it == '-' }

internal fun isShortPairingCode(code: String): Boolean =
    code.length == PAIRING_CODE_LENGTH && code.all { it in PAIRING_CODE_ALPHABET }

internal fun formatPairingCode(code: String): String = code.chunked(PAIRING_CODE_GROUP_LENGTH).joinToString("-")

private const val PAIRING_CODE_GROUP_LENGTH = 4

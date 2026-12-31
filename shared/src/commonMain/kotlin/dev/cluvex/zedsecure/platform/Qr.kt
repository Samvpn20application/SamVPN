package dev.cluvex.zedsecure.platform

data class QrMatrix(val size: Int, val dark: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]

    override fun equals(other: Any?): Boolean =
        this === other || (other is QrMatrix && size == other.size && dark.contentEquals(other.dark))

    override fun hashCode(): Int = 31 * size + dark.contentHashCode()
}

internal expect fun encodeQr(text: String): QrMatrix?

/** Texts up to this many UTF-8 bytes are encoded with error correction M, longer ones with L. */
internal const val QR_M_MAX_BYTES = 1000

package app.penaringan.office

object OfficeProtocol {
    const val PACKAGE = "app.penaringan.converter"
    const val SERVICE = "app.penaringan.converter.ConversionService"
    const val PERMISSION = "app.penaringan.converter.CONVERT"
    const val VERSION = 1

    const val CONVERT = 1
    const val CANCEL = 2
    const val SUCCEEDED = 3
    const val FAILED = 4

    const val INPUT = "input"
    const val OUTPUT = "output"
    const val FORMAT = "format"
    const val ERROR = "error"
    const val UNSUPPORTED = 1
    const val BUSY = 2
    const val INVALID_DOCUMENT = 3
    const val OUTPUT_TOO_LARGE = 4
    const val ENGINE_UNAVAILABLE = 5
    const val INPUT_LIMIT = 16L * 1024 * 1024
    const val OUTPUT_LIMIT = 64L * 1024 * 1024
    const val TIMEOUT_MS = 120_000L
}

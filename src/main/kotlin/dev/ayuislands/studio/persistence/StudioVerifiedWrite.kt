package dev.ayuislands.studio.persistence

import java.io.IOException

internal val transactionFileId = Regex("[A-Za-z0-9_-]{1,128}")

internal fun stagePrefix(name: String): String = "$name.tmp."

/** Runs the supplied move synchronously once, or returns false before moving. */
internal typealias StatePublication = (() -> Unit) -> Boolean

internal fun publishImmediately(replace: () -> Unit): Boolean {
    replace()
    return true
}

/** The caller validates the payload before writing. Only exact staged and replaced bytes acknowledge it. */
internal fun StudioFiles.writeVerified(
    name: String,
    bytes: ByteArray,
    transactionId: String,
    publish: StatePublication = ::publishImmediately,
) = whileWritable {
    require(transactionFileId.matches(transactionId)) { "Invalid transaction identifier" }
    removeStages(name)
    val temporary = stagePrefix(name) + transactionId
    writeStaged(temporary, bytes)
    if (!publish { replace(temporary, name) }) {
        remove(temporary)
        throw StoreDataException(StoreIssue.STALE)
    }
    requireExact(name, bytes)
}

/** An interrupted create leaves only a staging file; publication cannot replace an existing archive. */
internal fun StudioFiles.createVerified(
    name: String,
    bytes: ByteArray,
) = whileWritable {
    val temporary = stagePrefix(name) + "archive"
    if (read(name) == null) {
        writeStaged(temporary, bytes)
        publishNew(temporary, name)
    }
    requireExact(name, bytes)
    remove(temporary)
}

private fun StudioFiles.writeStaged(
    temporary: String,
    bytes: ByteArray,
) {
    stage(temporary).use { staged ->
        staged.write(bytes)
        staged.force()
    }
    requireExact(temporary, bytes)
}

private fun StudioFiles.requireExact(
    name: String,
    expected: ByteArray,
) {
    if (read(name)?.contentEquals(expected) != true) throw IOException("Store write did not read back exactly")
}

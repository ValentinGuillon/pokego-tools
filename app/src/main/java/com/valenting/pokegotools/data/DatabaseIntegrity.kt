package com.valenting.pokegotools.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.GZIPInputStream

const val MAX_MANIFEST_BYTES = 64 * 1024
private const val MAX_RAW_BYTES = 32 * 1024 * 1024
private const val MAX_COMPRESSED_BYTES = 16 * 1024 * 1024
private val SHA256 = Regex("[0-9a-f]{64}")

data class DatabaseManifest(
    val deliveryVersion: Int, val schemaVersion: Int, val status: String, val publishedAt: String?,
    val databaseFile: String, val encoding: String, val contentSha256: String, val compressedSha256: String,
    val sizeBytes: Int, val compressedSizeBytes: Int, val gameMasterTimestampMs: Long?,
    val sourceDates: Map<String, String?>, val counts: CatalogCounts
) {
    fun validate(allowPreview: Boolean) {
        require(deliveryVersion == 1 && schemaVersion == 1) { "Unsupported database version" }
        require(encoding == "gzip") { "Unsupported database encoding" }
        require(SHA256.matches(contentSha256) && SHA256.matches(compressedSha256)) { "Invalid fingerprint" }
        require(databaseFile == "snapshots/$contentSha256.json.gz") { "Unexpected snapshot path" }
        require(sizeBytes in 1..MAX_RAW_BYTES && compressedSizeBytes in 1..MAX_COMPRESSED_BYTES) { "Invalid snapshot size" }
        when (status) {
            "preview-only" -> require(allowPreview && publishedAt == null) { "Local preview not allowed" }
            "published" -> Instant.parse(requireNotNull(publishedAt))
            else -> error("Unknown database status")
        }
        require(gameMasterTimestampMs == null || gameMasterTimestampMs > 0)
        require(counts.species > 0 && counts.forms > 0 && counts.combatProfiles > 0 && counts.moves > 0 && counts.temporaryVariants >= 0)
    }
}

internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** Bound reads before allocating an unbounded payload. Reads one byte past the limit. */
internal fun readBounded(input: InputStream, limit: Int): ByteArray {
    require(limit > 0)
    val output = ByteArrayOutputStream(minOf(limit, 16 * 1024))
    val buffer = ByteArray(8192)
    var remaining = limit + 1
    while (remaining > 0) {
        val count = input.read(buffer, 0, minOf(buffer.size, remaining))
        if (count < 0) break
        if (count == 0) continue
        output.write(buffer, 0, count)
        remaining -= count
    }
    require(output.size() in 1..limit) { "Database input exceeds size limit or is empty" }
    return output.toByteArray()
}

internal fun verifiedPayload(manifest: DatabaseManifest, input: InputStream, allowPreview: Boolean): ByteArray {
    manifest.validate(allowPreview)
    val compressed = readBounded(input, manifest.compressedSizeBytes)
    require(compressed.size == manifest.compressedSizeBytes && sha256(compressed) == manifest.compressedSha256) {
        "Compressed snapshot integrity mismatch"
    }
    val raw = GZIPInputStream(ByteArrayInputStream(compressed)).use { readBounded(it, manifest.sizeBytes) }
    require(raw.size == manifest.sizeBytes && sha256(raw) == manifest.contentSha256) { "Database integrity mismatch" }
    return raw
}

package com.valenting.pokegotools.data

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class DatabaseIntegrityTest {
    private val raw = "synthetic payload".toByteArray()
    private val compressed = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(raw) }
    }.toByteArray()
    private val hash = sha256(raw)
    private val manifest = DatabaseManifest(1, 1, "preview-only", null, "snapshots/$hash.json.gz", "gzip",
        hash, sha256(compressed), raw.size, compressed.size, 1, emptyMap(), CatalogCounts(1, 1, 1, 1, 0))

    private fun rejects(block: () -> Unit) {
        try { block() } catch (_: IllegalArgumentException) { return }
        fail("Expected rejected input")
    }

    @Test fun androidAssetNamePreservesDeliveryContract() {
        assertEquals("manifest.json", packagedAssetPath("manifest.json"))
        assertEquals("snapshots/$hash.json.gz.bin", packagedAssetPath(manifest.databaseFile))
        assertEquals("snapshots/$hash.json.gz", manifest.databaseFile)
    }

    @Test fun validSnapshot() = assertArrayEquals(raw, verifiedPayload(manifest, compressed.inputStream(), true))
    @Test fun previewsRequireExplicitPermission() = rejects { manifest.validate(false) }
    @Test fun unsupportedSchemaRejected() = rejects { manifest.copy(schemaVersion = 2).validate(true) }
    @Test fun pathTraversalRejected() = rejects { manifest.copy(databaseFile = "../outside").validate(true) }
    @Test fun wrongCompressedHashRejected() = rejects { verifiedPayload(manifest.copy(compressedSha256 = "a".repeat(64)), compressed.inputStream(), true) }
    @Test fun wrongRawHashRejected() = rejects {
        val different = "a".repeat(64)
        verifiedPayload(manifest.copy(contentSha256 = different, databaseFile = "snapshots/$different.json.gz"), compressed.inputStream(), true)
    }
    @Test fun oversizedDecompressionRejected() = rejects { verifiedPayload(manifest.copy(sizeBytes = raw.size - 1), compressed.inputStream(), true) }
    @Test fun truncatedSnapshotRejected() = rejects { verifiedPayload(manifest, compressed.copyOf(compressed.size - 1).inputStream(), true) }
    @Test fun extraCompressedBytesRejected() = rejects { verifiedPayload(manifest, (compressed + 0.toByte()).inputStream(), true) }
    @Test fun boundedReadRejectsEmptyOrOversized() {
        rejects { readBounded(byteArrayOf().inputStream(), 8) }
        rejects { readBounded(ByteArray(9).inputStream(), 8) }
        assertEquals(8, readBounded(ByteArray(8).inputStream(), 8).size)
    }
    @Test fun frenchSearchNormalization() = assertEquals("coeur d'alola", foldSearch("  CŒUR D’Alola  "))
}

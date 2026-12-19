package com.valenting.pokegotools.data

import android.content.res.AssetManager
import java.io.InputStream

data class LoadedDatabase(val manifest: DatabaseManifest, val catalog: PokemonCatalog)

sealed interface DatabaseState {
    data object Loading : DatabaseState
    data object Missing : DatabaseState
    data class Ready(val database: LoadedDatabase) : DatabaseState
    data class Invalid(val reason: String) : DatabaseState
}

/** A pure delivery reader with an injectable file source for tests and future downloads. */
object CatalogLoader {
    fun load(open: (String) -> InputStream, allowPreview: Boolean = false): LoadedDatabase {
        val manifest = open("manifest.json").use { CatalogJson.manifest(readBounded(it, MAX_MANIFEST_BYTES)) }
        manifest.validate(allowPreview)
        val raw = open(manifest.databaseFile).use { verifiedPayload(manifest, it, allowPreview) }
        val catalog = CatalogJson.catalog(raw)
        require(catalog.counts == manifest.counts) { "Database count mismatch" }
        return LoadedDatabase(manifest, catalog)
    }
}

/** Keep gzip bytes opaque to Android packaging; the delivery manifest stays unchanged. */
internal fun packagedAssetPath(path: String): String = when {
    path == "manifest.json" -> path
    path.endsWith(".json.gz") -> "$path.bin"
    else -> error("Unexpected delivery asset path")
}

/** Called off the main thread. A broken or absent asset cannot crash app startup. */
class CatalogRepository(private val assets: AssetManager, private val allowPreview: Boolean) {
    fun load(): DatabaseState = try {
        if ("manifest.json" !in assets.list("pokego-db").orEmpty()) DatabaseState.Missing
        else DatabaseState.Ready(CatalogLoader.load({ path -> assets.open("pokego-db/${packagedAssetPath(path)}") }, allowPreview))
    } catch (e: Exception) {
        DatabaseState.Invalid(e.message ?: e.javaClass.simpleName)
    }
}

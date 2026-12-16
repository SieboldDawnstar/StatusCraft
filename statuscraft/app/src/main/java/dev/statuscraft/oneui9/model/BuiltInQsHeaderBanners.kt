package dev.statuscraft.oneui9.model

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache

const val BUILT_IN_BANNER_ASSET_PREFIX = "asset://"

data class BuiltInQsHeaderBanner(
    val id: String,
    val title: String,
    val assetPath: String,
    val category: String,
    val recommendedCropMode: String = "center"
) {
    val builtInUri: String
        get() = "$BUILT_IN_BANNER_ASSET_PREFIX$assetPath"
}

/**
 * Built-in Quick Settings Header Banner gallery backed by lightweight RGBA WebP assets
 * under `app/src/main/assets/qs_headers/`.
 */
object BuiltInQsHeaderBanners {

    val items: List<BuiltInQsHeaderBanner> = listOf(
        BuiltInQsHeaderBanner(
            id = "miles",
            title = "Spider-Man Miles",
            assetPath = "qs_headers/qs_banner_miles.webp",
            category = "Heroes",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "deadpool_rider",
            title = "Deadpool & Rider",
            assetPath = "qs_headers/qs_banner_deadpool_rider.webp",
            category = "Heroes",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "baby_venom",
            title = "Baby Venom",
            assetPath = "qs_headers/qs_banner_baby_venom.webp",
            category = "Heroes",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "ninja_turtles",
            title = "Ninja Turtles",
            assetPath = "qs_headers/qs_banner_ninja_turtles.webp",
            category = "Heroes",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "synthwave_palms",
            title = "Synthwave Palms",
            assetPath = "qs_headers/qs_banner_synthwave_palms.webp",
            category = "Retro",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "skyline_gtr",
            title = "Skyline GT-R",
            assetPath = "qs_headers/qs_banner_skyline_gtr.webp",
            category = "Cars",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "retro_lambo",
            title = "Retro Lambo",
            assetPath = "qs_headers/qs_banner_retro_lambo.webp",
            category = "Cars",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "neon_speed",
            title = "Neon Speed",
            assetPath = "qs_headers/qs_banner_neon_speed.webp",
            category = "Cars",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "cyber_rx7",
            title = "Cyber RX-7",
            assetPath = "qs_headers/qs_banner_cyber_rx7.webp",
            category = "Cars",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "moon_chill",
            title = "Moon Chill",
            assetPath = "qs_headers/qs_banner_moon_chill.webp",
            category = "Space",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "deep_orbit",
            title = "Deep Orbit",
            assetPath = "qs_headers/qs_banner_deep_orbit.webp",
            category = "Space",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "cosmic_surfer",
            title = "Cosmic Surfer",
            assetPath = "qs_headers/qs_banner_cosmic_surfer.webp",
            category = "Space",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "earthrise_ledge",
            title = "Earthrise Ledge",
            assetPath = "qs_headers/qs_banner_earthrise_ledge.webp",
            category = "Space",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "aurora_moon",
            title = "Aurora Moon",
            assetPath = "qs_headers/qs_banner_aurora_moon.webp",
            category = "Space",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "space_swing",
            title = "Space Swing",
            assetPath = "qs_headers/qs_banner_space_swing.webp",
            category = "Space",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "moonlit_peak",
            title = "Moonlit Peak",
            assetPath = "qs_headers/qs_banner_moonlit_peak.webp",
            category = "Nature",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "crescent_ridge",
            title = "Crescent Ridge",
            assetPath = "qs_headers/qs_banner_crescent_ridge.webp",
            category = "Nature",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "cloudy_night",
            title = "Cloudy Night",
            assetPath = "qs_headers/qs_banner_cloudy_night.webp",
            category = "Nature",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "crimson_horizon",
            title = "Crimson Horizon",
            assetPath = "qs_headers/qs_banner_crimson_horizon.webp",
            category = "Nature",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "midnight_highway",
            title = "Midnight Highway",
            assetPath = "qs_headers/qs_banner_midnight_highway.webp",
            category = "Nature",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "city_night",
            title = "City Night",
            assetPath = "qs_headers/qs_banner_city_night.webp",
            category = "City",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "cosmic_fibers",
            title = "Cosmic Fibers",
            assetPath = "qs_headers/qs_banner_cosmic_fibers.webp",
            category = "Abstract",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "neon_splash",
            title = "Neon Splash",
            assetPath = "qs_headers/qs_banner_neon_splash.webp",
            category = "Abstract",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "chevron_brick",
            title = "Chevron Brick",
            assetPath = "qs_headers/qs_banner_chevron_brick.webp",
            category = "Abstract",
            recommendedCropMode = "center"
        ),
        BuiltInQsHeaderBanner(
            id = "grim_chill",
            title = "Grim Chill",
            assetPath = "qs_headers/qs_banner_grim_chill.webp",
            category = "Dark",
            recommendedCropMode = "center"
        )
    )

    private val byAssetPath: Map<String, BuiltInQsHeaderBanner> =
        items.associateBy { it.assetPath }

    val categories: List<String> = listOf("All") + items.map { it.category }.distinct()

    private val thumbnailCache = object : LruCache<String, Bitmap>(4 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    fun clearThumbnails() {
        synchronized(thumbnailCache) {
            thumbnailCache.evictAll()
        }
    }

    /**
     * Validates a `localFilePath` value and returns the relative asset path if and only if
     * it refers to a registered built-in QS header banner asset.
     */
    fun resolveSafeAssetPath(localFilePath: String): String? {
        if (!localFilePath.startsWith(BUILT_IN_BANNER_ASSET_PREFIX)) return null
        val rel = localFilePath.removePrefix(BUILT_IN_BANNER_ASSET_PREFIX).trim()
        if (rel.isEmpty() || rel.contains("..") || rel.contains("\\")) return null
        if (!rel.startsWith("qs_headers/")) return null
        return byAssetPath[rel]?.assetPath
    }

    fun findByLocalFilePath(localFilePath: String): BuiltInQsHeaderBanner? {
        val safeRel = resolveSafeAssetPath(localFilePath) ?: return null
        return byAssetPath[safeRel]
    }

    fun poolForCategory(category: String): List<BuiltInQsHeaderBanner> {
        if (category.isBlank() || category.equals("All", ignoreCase = true)) return items
        val filtered = items.filter { it.category.equals(category, ignoreCase = true) }
        return if (filtered.isNotEmpty()) filtered else items
    }

    fun pickNextBanner(
        category: String,
        currentLocalFilePath: String,
        shuffle: Boolean
    ): BuiltInQsHeaderBanner {
        val pool = poolForCategory(category)
        if (pool.size <= 1) return pool.first()
        val currentIdx = pool.indexOfFirst { it.builtInUri == currentLocalFilePath }
        return if (shuffle) {
            val candidates = if (currentIdx >= 0) {
                pool.filterIndexed { idx, _ -> idx != currentIdx }
            } else {
                pool
            }
            candidates[kotlin.random.Random.nextInt(candidates.size)]
        } else {
            val nextIdx = if (currentIdx < 0) 0 else (currentIdx + 1) % pool.size
            pool[nextIdx]
        }
    }

    fun decodeSampledAsset(
        context: Context,
        assetPath: String,
        maxW: Int,
        maxH: Int
    ): Bitmap? {
        if (!byAssetPath.containsKey(assetPath)) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while ((bounds.outWidth / sample) > maxW * 2 || (bounds.outHeight / sample) > maxH * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun loadThumbnail(
        context: Context,
        assetPath: String,
        maxW: Int = 420,
        maxH: Int = 220
    ): Bitmap? {
        synchronized(thumbnailCache) {
            val existing = thumbnailCache.get(assetPath)
            if (existing != null && !existing.isRecycled) return existing
        }
        val decoded = decodeSampledAsset(context, assetPath, maxW, maxH) ?: return null
        synchronized(thumbnailCache) {
            thumbnailCache.put(assetPath, decoded)
        }
        return decoded
    }
}

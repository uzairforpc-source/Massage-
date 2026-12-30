package com.msgplus.app.emoji

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.LruCache
import com.msgplus.app.model.EmojiEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.InputStream

data class EmojiCoord(val x: Int, val y: Int, val base: EmojiEntry?)

/**
 * Loads the bundled 64x64 WhatsApp/Apple-style emoji atlas (4092x4092, 62x62 grid, pitch 66px, 1px margin)
 * using BitmapRegionDecoder so only visible emoji tiles are decoded into RAM (~12 MB LRU max).
 */
class WhatsAppEmojiStore(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    @Volatile
    var allEntries: List<EmojiEntry> = emptyList()
        private set

    @Volatile
    var byCategory: Map<Int, List<EmojiEntry>> = emptyMap()
        private set

    @Volatile
    var knownNormalizedKeys: Set<String> = emptySet()
        private set

    @Volatile
    private var coordsByNormalizedKey: Map<String, EmojiCoord> = emptyMap()

    @Volatile
    private var maxEmojiCharLen: Int = 28

    private var decoderLock = Any()
    private var regionDecoder: BitmapRegionDecoder? = null
    private var didStart = false

    private val bitmapCache = object : LruCache<Int, Bitmap>(900) {
        override fun sizeOf(key: Int, value: Bitmap): Int = 1
    }

    private val decodeOptions = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inScaled = false
    }

    fun prepareAsync() {
        synchronized(decoderLock) {
            if (didStart) return
            didStart = true
        }
        scope.launch {
            try {
                val catalogText = context.assets.open(CATALOG_FILE).bufferedReader().use { it.readText() }
                val entries = json.decodeFromString<List<EmojiEntry>>(catalogText)

                val grouped = HashMap<Int, MutableList<EmojiEntry>>()
                val coordMap = HashMap<String, EmojiCoord>(entries.size * 2)
                var maxLen = 12

                for (item in entries) {
                    grouped.getOrPut(item.c) { ArrayList() }.add(item)
                    val baseNorm = WhatsAppEmojiTokenizer.normalizeKey(item.e)
                    coordMap[baseNorm] = EmojiCoord(item.x, item.y, item)
                    if (item.e.length > maxLen) maxLen = item.e.length
                    item.s?.forEach { sv ->
                        val svNorm = WhatsAppEmojiTokenizer.normalizeKey(sv.e)
                        coordMap[svNorm] = EmojiCoord(sv.x, sv.y, item)
                        if (sv.e.length > maxLen) maxLen = sv.e.length
                    }
                }

                val stream: InputStream = context.assets.open(SHEET_FILE)
                val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BitmapRegionDecoder.newInstance(stream)
                } else {
                    @Suppress("DEPRECATION")
                    BitmapRegionDecoder.newInstance(stream, false)
                }

                synchronized(decoderLock) {
                    regionDecoder = decoder
                }

                allEntries = entries
                byCategory = grouped
                coordsByNormalizedKey = coordMap
                knownNormalizedKeys = coordMap.keys
                maxEmojiCharLen = (maxLen + 4).coerceAtLeast(24)
                _isReady.value = true
            } catch (_: Throwable) {
                // Keep app usable even if asset failed to open in an unexpected environment
                _isReady.value = true
            }
        }
    }

    fun tokenize(text: String): List<EmojiTextSegment> {
        val keys = knownNormalizedKeys
        if (keys.isEmpty()) return listOf(EmojiTextSegment.Plain(text))
        return WhatsAppEmojiTokenizer.tokenize(text, keys, maxEmojiCharLen)
    }

    fun emojiOnlyCount(text: String): Int {
        val keys = knownNormalizedKeys
        if (keys.isEmpty()) return 0
        return WhatsAppEmojiTokenizer.isEmojiOnly(text, keys)
    }

    fun coordFor(emojiOrKey: String): EmojiCoord? {
        val norm = WhatsAppEmojiTokenizer.normalizeKey(emojiOrKey)
        return coordsByNormalizedKey[norm]
    }

    fun getBitmapForKey(normalizedKey: String): Bitmap? {
        val coord = coordsByNormalizedKey[normalizedKey] ?: return null
        return getTile(coord.x, coord.y)
    }

    fun getTile(sheetX: Int, sheetY: Int): Bitmap? {
        val cacheKey = (sheetY shl 8) or (sheetX and 0xFF)
        bitmapCache.get(cacheKey)?.let { return it }

        val left = sheetX * CELL_PITCH + CELL_MARGIN
        val top = sheetY * CELL_PITCH + CELL_MARGIN
        val rect = Rect(left, top, left + TILE_SIZE, top + TILE_SIZE)

        val decoded = synchronized(decoderLock) {
            val dec = regionDecoder ?: return null
            if (rect.right > dec.width || rect.bottom > dec.height) return null
            try {
                dec.decodeRegion(rect, decodeOptions)
            } catch (_: Throwable) {
                null
            }
        } ?: return null

        bitmapCache.put(cacheKey, decoded)
        return decoded
    }

    companion object {
        private const val CATALOG_FILE = "whatsapp_emoji_catalog.json"
        private const val SHEET_FILE = "whatsapp_emoji_sheet_64.png"
        private const val TILE_SIZE = 64
        private const val CELL_MARGIN = 1
        private const val CELL_PITCH = 66 // 64px tile + 1px margin each side
    }
}

package com.msgplus.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.SportsSoccer
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.msgplus.app.emoji.EmojiTextSegment
import com.msgplus.app.emoji.WhatsAppEmojiStore
import com.msgplus.app.emoji.WhatsAppEmojiTokenizer
import com.msgplus.app.model.EmojiCategory
import com.msgplus.app.model.EmojiEntry
import kotlinx.coroutines.launch

/**
 * Renders any text string replacing every Unicode emoji (including emojis received from
 * stock Android / iOS phones) with crisp 64x64 WhatsApp-style bitmap glyphs.
 */
@Composable
fun WhatsAppEmojiText(
    text: String,
    emojiStore: WhatsAppEmojiStore,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    emojiScale: Float = 1.18f,
    highlightQuery: String = "",
    activeHighlight: Boolean = false
) {
    val ready by emojiStore.isReady.collectAsState()
    val effectiveSize: TextUnit = if (style.fontSize != TextUnit.Unspecified) {
        style.fontSize * emojiScale
    } else {
        18.sp
    }

    val segments = remember(text, ready) {
        if (!ready || text.isEmpty()) listOf(EmojiTextSegment.Plain(text))
        else emojiStore.tokenize(text)
    }

    val inlineContent = remember(segments, effectiveSize, ready) {
        val map = LinkedHashMap<String, InlineTextContent>()
        if (ready) {
            segments.forEach { seg ->
                if (seg is EmojiTextSegment.Emoji && !map.containsKey(seg.lookupKey)) {
                    val key = seg.lookupKey
                    val raw = seg.raw
                    map[key] = InlineTextContent(
                        placeholder = Placeholder(
                            width = effectiveSize,
                            height = effectiveSize,
                            placeholderVerticalAlign = PlaceholderVerticalAlign.Center
                        )
                    ) {
                        WhatsAppEmojiGlyph(
                            emojiStore = emojiStore,
                            emojiOrKey = key,
                            fallbackEmoji = raw,
                            size = 24.dp,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
        map
    }

    val q = highlightQuery.trim()
    val annotated = remember(segments, q, activeHighlight) {
        buildAnnotatedString {
            segments.forEach { seg ->
                when (seg) {
                    is EmojiTextSegment.Plain -> {
                        if (q.isEmpty()) {
                            append(seg.text)
                        } else {
                            val lower = seg.text.lowercase()
                            val qLower = q.lowercase()
                            var cursor = 0
                            while (cursor < seg.text.length) {
                                val hit = lower.indexOf(qLower, cursor)
                                if (hit < 0) {
                                    append(seg.text.substring(cursor))
                                    break
                                }
                                if (hit > cursor) append(seg.text.substring(cursor, hit))
                                pushStyle(
                                    SpanStyle(
                                        background = if (activeHighlight) Color(0xFFFFB300) else Color(0xFFFFEE58),
                                        color = Color(0xFF111827),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                                append(seg.text.substring(hit, hit + q.length))
                                pop()
                                cursor = hit + q.length
                            }
                        }
                    }
                    is EmojiTextSegment.Emoji -> {
                        if (ready && inlineContent.containsKey(seg.lookupKey)) {
                            appendInlineContent(seg.lookupKey, seg.raw)
                        } else {
                            append(seg.raw)
                        }
                    }
                }
            }
        }
    }

    Text(
        text = annotated,
        inlineContent = inlineContent,
        modifier = modifier,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow
    )
}

@Composable
fun WhatsAppEmojiGlyph(
    emojiStore: WhatsAppEmojiStore,
    emojiOrKey: String,
    fallbackEmoji: String = emojiOrKey,
    size: Dp = 30.dp,
    modifier: Modifier = Modifier
) {
    val ready by emojiStore.isReady.collectAsState()
    val imageBitmap = remember(emojiOrKey, ready) {
        if (!ready) null
        else emojiStore.getBitmapForKey(WhatsAppEmojiTokenizer.normalizeKey(emojiOrKey))?.asImageBitmap()
    }
    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap,
            contentDescription = fallbackEmoji,
            filterQuality = FilterQuality.High,
            modifier = modifier.size(size)
        )
    } else {
        Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
            Text(text = fallbackEmoji, fontSize = (size.value * 0.72f).sp)
        }
    }
}

@Composable
fun WhatsAppEmojiTileByCoord(
    emojiStore: WhatsAppEmojiStore,
    emoji: String,
    sheetX: Int,
    sheetY: Int,
    size: Dp = 30.dp,
    modifier: Modifier = Modifier
) {
    val ready by emojiStore.isReady.collectAsState()
    val imageBitmap = remember(sheetX, sheetY, ready) {
        if (!ready) null else emojiStore.getTile(sheetX, sheetY)?.asImageBitmap()
    }
    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap,
            contentDescription = emoji,
            filterQuality = FilterQuality.High,
            modifier = modifier.size(size)
        )
    } else {
        Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
            Text(text = emoji, fontSize = (size.value * 0.72f).sp)
        }
    }
}

private fun EmojiCategory.iconVector(): ImageVector = when (this) {
    EmojiCategory.RECENT -> Icons.Outlined.AccessTime
    EmojiCategory.SMILEYS_AND_PEOPLE -> Icons.Outlined.EmojiEmotions
    EmojiCategory.ANIMALS_AND_NATURE -> Icons.Outlined.Pets
    EmojiCategory.FOOD_AND_DRINK -> Icons.Outlined.Restaurant
    EmojiCategory.ACTIVITY -> Icons.Outlined.SportsSoccer
    EmojiCategory.TRAVEL_AND_PLACES -> Icons.Outlined.DirectionsCar
    EmojiCategory.OBJECTS -> Icons.Outlined.Lightbulb
    EmojiCategory.SYMBOLS -> Icons.Outlined.Tag
    EmojiCategory.FLAGS -> Icons.Outlined.Flag
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WhatsAppEmojiDrawer(
    emojiStore: WhatsAppEmojiStore,
    recentEmojis: List<String>,
    height: Dp = 296.dp,
    onInsertEmoji: (String) -> Unit,
    onBackspace: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalMsgPalette.current
    val haptics = LocalHapticFeedback.current
    val ready by emojiStore.isReady.collectAsState()
    val scope = rememberCoroutineScope()

    val categories = EmojiCategory.entries
    val pagerState = rememberPagerState(initialPage = 1, pageCount = { categories.size })
    var isSearching by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var skinToneAnchor by remember { mutableStateOf<EmojiEntry?>(null) }

    val searchResults = remember(searchQuery, ready) {
        val q = searchQuery.trim().lowercase()
        if (!ready) emptyList()
        else if (q.isEmpty()) emojiStore.allEntries.take(80)
        else {
            val terms = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
            emojiStore.allEntries.filter { entry ->
                terms.all { entry.k.contains(it) || entry.e == it }
            }.take(100)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(if (isSearching) 136.dp else height)
            .background(palette.surfaceAlt)
    ) {
        HorizontalDivider(color = palette.divider)

        if (isSearching) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
            ) {
                items(searchResults, key = { it.e }) { entry ->
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onInsertEmoji(entry.e)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        WhatsAppEmojiTileByCoord(emojiStore, entry.e, entry.x, entry.y, size = 32.dp)
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    isSearching = false
                    searchQuery = ""
                }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = palette.textSecondary
                    )
                }
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search WhatsApp emojis", fontSize = 14.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(22.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.divider,
                        focusedContainerColor = palette.surface,
                        unfocusedContainerColor = palette.surface
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                )
                IconButton(onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onBackspace()
                }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Backspace,
                        contentDescription = "Delete",
                        tint = palette.textSecondary
                    )
                }
            }
        } else {
            // 1. Category icon tab bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surface.copy(alpha = 0.85f))
            ) {
                categories.forEachIndexed { idx, cat ->
                    val selected = pagerState.currentPage == idx
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                skinToneAnchor = null
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                scope.launch { pagerState.animateScrollToPage(idx) }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = cat.iconVector(),
                                contentDescription = cat.title,
                                tint = if (selected) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp)
                                .background(if (selected) palette.accent else Color.Transparent)
                        )
                    }
                }
            }

            // 2. Swipeable emoji grids + skin-tone popover
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (!ready) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(color = palette.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Loading WhatsApp emojis…", color = palette.textSecondary, fontSize = 12.sp)
                    }
                } else {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        val cat = categories[page]
                        Column(modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = cat.title,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textSecondary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                            if (cat == EmojiCategory.RECENT) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(8),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(recentEmojis, key = { "r_$it" }) { ch ->
                                        val coord = remember(ch, ready) { emojiStore.coordFor(ch) }
                                        Box(
                                            modifier = Modifier
                                                .height(42.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .combinedClickable(
                                                    onClick = {
                                                        skinToneAnchor = null
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        onInsertEmoji(ch)
                                                    },
                                                    onLongClick = {
                                                        coord?.base?.takeIf { !it.s.isNullOrEmpty() }?.let {
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            skinToneAnchor = it
                                                        }
                                                    }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (coord != null) {
                                                WhatsAppEmojiTileByCoord(emojiStore, ch, coord.x, coord.y, size = 28.dp)
                                            } else {
                                                WhatsAppEmojiGlyph(emojiStore, ch, size = 28.dp)
                                            }
                                        }
                                    }
                                }
                            } else {
                                val items = remember(cat.id, ready) { emojiStore.byCategory[cat.id].orEmpty() }
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(8),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(items, key = { it.e }) { entry ->
                                        Box(
                                            modifier = Modifier
                                                .height(42.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .combinedClickable(
                                                    onClick = {
                                                        if (skinToneAnchor != null) {
                                                            skinToneAnchor = null
                                                        } else {
                                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            onInsertEmoji(entry.e)
                                                        }
                                                    },
                                                    onLongClick = {
                                                        if (!entry.s.isNullOrEmpty()) {
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            skinToneAnchor = entry
                                                        }
                                                    }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            WhatsAppEmojiTileByCoord(emojiStore, entry.e, entry.x, entry.y, size = 28.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Floating skin-tone selector strip
                skinToneAnchor?.let { anchor ->
                    val variants = anchor.s.orEmpty()
                    if (variants.isNotEmpty()) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 8.dp)
                                .shadow(8.dp, RoundedCornerShape(16.dp))
                                .border(1.dp, palette.divider, RoundedCornerShape(16.dp)),
                            shape = RoundedCornerShape(16.dp),
                            color = palette.surface
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            onInsertEmoji(anchor.e)
                                            skinToneAnchor = null
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    WhatsAppEmojiTileByCoord(emojiStore, anchor.e, anchor.x, anchor.y, size = 30.dp)
                                }
                                variants.forEach { sv ->
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                onInsertEmoji(sv.e)
                                                skinToneAnchor = null
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        WhatsAppEmojiTileByCoord(emojiStore, sv.e, sv.x, sv.y, size = 30.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Bottom action dock: Search + label + Backspace
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surface.copy(alpha = 0.85f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Search",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            skinToneAnchor = null
                            isSearching = true
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "WhatsApp Emojis",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textSecondary
                )
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onBackspace()
                }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Backspace,
                        contentDescription = "Delete",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

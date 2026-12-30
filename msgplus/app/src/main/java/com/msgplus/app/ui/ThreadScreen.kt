package com.msgplus.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Forward
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.msgplus.app.emoji.WhatsAppEmojiStore
import com.msgplus.app.model.ContactItem
import com.msgplus.app.model.SimInfo
import com.msgplus.app.model.SmsDirection
import com.msgplus.app.model.SmsMessage
import com.msgplus.app.model.SmsSendStatus
import com.msgplus.app.util.OtpExtractor
import com.msgplus.app.util.SmsReplyFormatter
import com.msgplus.app.util.ThreadKeyHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ThreadScreen(
    initialAddress: String,
    isNewCompose: Boolean,
    displayName: String,
    messages: List<SmsMessage>,
    contacts: List<ContactItem>,
    simSlots: List<SimInfo>,
    emojiStore: WhatsAppEmojiStore,
    recentEmojis: List<String>,
    initialDraft: String,
    isPinned: Boolean,
    isLocked: Boolean,
    isBlocked: Boolean,
    onSaveDraft: (String, String) -> Unit,
    onRecordRecentEmoji: (String) -> Unit,
    onBack: () -> Unit,
    onSendMessage: (recipient: String, body: String, sim: SimInfo) -> Unit,
    onRetryMessage: (SmsMessage) -> Unit,
    onDeleteMessage: (SmsMessage) -> Unit,
    onCopyText: (String, String) -> Unit,
    onCallAddress: (String) -> Unit,
    onTogglePin: () -> Unit,
    onToggleLock: () -> Unit,
    onToggleBlock: () -> Unit,
    onDeleteThread: () -> Unit,
    onForwardTo: (recipient: String, body: String) -> Unit
) {
    val palette = LocalMsgPalette.current
    val haptics = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var recipientInput by remember { mutableStateOf(if (isNewCompose) "" else initialAddress) }
    var resolvedAddress by remember { mutableStateOf(if (isNewCompose) "" else initialAddress) }
    val activeAddress = resolvedAddress.ifEmpty { recipientInput }
    val activeKey = remember(activeAddress) { ThreadKeyHelper.threadMatchKey(activeAddress) }
    val showComposePicker = isNewCompose && resolvedAddress.isEmpty()

    var draft by remember { mutableStateOf(initialDraft) }
    var selectedSimIndex by remember(simSlots) {
        val lastSlot = messages.lastOrNull()?.simSlot ?: 0
        val idx = simSlots.indexOfFirst { it.slotIndex == lastSlot }.coerceAtLeast(0)
        mutableIntStateOf(idx)
    }
    val currentSim = simSlots.getOrElse(selectedSimIndex) {
        SimInfo(0, -1, "SIM 1", "SIM 1")
    }

    var showEmojiTray by remember { mutableStateOf(false) }
    var replyingTo by remember { mutableStateOf<SmsMessage?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchMatchIdx by remember { mutableIntStateOf(0) }
    var highlightedMsgId by remember { mutableStateOf<Long?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var selectedMsgForSheet by remember { mutableStateOf<SmsMessage?>(null) }
    var forwardingMsg by remember { mutableStateOf<SmsMessage?>(null) }
    var confirmDeleteThread by remember { mutableStateOf(false) }

    // Save draft on dispose
    DisposableEffect(activeKey) {
        onDispose {
            if (activeKey.isNotEmpty()) onSaveDraft(activeKey, draft)
        }
    }

    // Known plain texts in thread for quote verification
    val knownOriginTexts = remember(messages) {
        messages.map { SmsReplyFormatter.plainPreviewText(it.body) }.toSet()
    }

    val searchMatchIds = remember(messages, searchQuery, showSearch) {
        val q = searchQuery.trim()
        if (!showSearch || q.isEmpty()) emptyList()
        else messages.filter { it.body.contains(q, ignoreCase = true) }.map { it.id }
    }

    val activeSearchId = searchMatchIds.getOrNull(
        searchMatchIdx.coerceIn(0, (searchMatchIds.size - 1).coerceAtLeast(0))
    )

    // Scroll to bottom when opening or receiving new message
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty() && !showSearch) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    // Flash highlight clear
    LaunchedEffect(highlightedMsgId) {
        if (highlightedMsgId != null) {
            delay(1300)
            highlightedMsgId = null
        }
    }

    val recipientSuggestions = remember(recipientInput, contacts) {
        val q = recipientInput.trim()
        if (q.isEmpty()) contacts.take(15)
        else contacts.filter {
            it.name.contains(q, ignoreCase = true) || it.phone.contains(q, ignoreCase = true)
        }.take(15)
    }

    val emojiReady by emojiStore.isReady.collectAsState()
    val draftHasEmoji = remember(draft, emojiReady) {
        emojiReady && draft.isNotEmpty() && emojiStore.tokenize(draft).any { it is com.msgplus.app.emoji.EmojiTextSegment.Emoji }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surface)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                if (activeKey.isNotEmpty()) onSaveDraft(activeKey, draft)
                onBack()
            }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = palette.textPrimary)
            }

            if (showComposePicker) {
                Text(
                    "New Message",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(palette.accentSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        ThreadKeyHelper.initialsFor(displayName.ifEmpty { activeAddress }),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.accentDeep
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName.ifEmpty { activeAddress },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (displayName.isNotEmpty() && displayName != activeAddress) {
                        Text(
                            text = activeAddress,
                            fontSize = 11.sp,
                            color = palette.textSecondary,
                            maxLines = 1
                        )
                    }
                }
                if (ThreadKeyHelper.isDialableAddress(activeAddress)) {
                    IconButton(onClick = { onCallAddress(activeAddress) }) {
                        Icon(Icons.Outlined.Call, contentDescription = "Call", tint = palette.accent)
                    }
                }
                IconButton(onClick = {
                    showSearch = !showSearch
                    if (!showSearch) searchQuery = ""
                }) {
                    Icon(Icons.Filled.Search, contentDescription = "Search", tint = palette.textPrimary)
                }
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = palette.textPrimary)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (isPinned) "Unpin Chat" else "Pin Chat") },
                            onClick = { showMenu = false; onTogglePin() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (isLocked) "Unlock Chat" else "Lock Chat") },
                            onClick = { showMenu = false; onToggleLock() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (isBlocked) "Unblock Sender" else "Block Sender") },
                            onClick = { showMenu = false; onToggleBlock() }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete Thread", color = Color(0xFFD93025)) },
                            onClick = { showMenu = false; confirmDeleteThread = true }
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = palette.divider)

        // New Compose Recipient Bar
        if (showComposePicker) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceAlt)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("To:", fontWeight = FontWeight.SemiBold, color = palette.textSecondary, fontSize = 15.sp)
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (recipientInput.isEmpty()) {
                        Text("Name, phone number, or sender ID", fontSize = 14.sp, color = palette.textSecondary)
                    }
                    BasicTextField(
                        value = recipientInput,
                        onValueChange = { recipientInput = it },
                        singleLine = true,
                        textStyle = TextStyle(color = palette.textPrimary, fontSize = 15.sp),
                        cursorBrush = SolidColor(palette.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (recipientInput.isNotBlank()) {
                    TextButton(onClick = { resolvedAddress = recipientInput.trim() }) {
                        Text("Done", color = palette.accent, fontWeight = FontWeight.Bold)
                    }
                }
            }
            HorizontalDivider(color = palette.divider)
        }

        // In-Chat Search Bar
        AnimatedVisibility(visible = showSearch && !showComposePicker) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceAlt)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surface)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    if (searchQuery.isEmpty()) {
                        Text("Search messages", fontSize = 14.sp, color = palette.textSecondary)
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            searchMatchIdx = 0
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = palette.textPrimary, fontSize = 14.sp),
                        cursorBrush = SolidColor(palette.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.isNotBlank()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (searchMatchIds.isEmpty()) "0" else "${searchMatchIdx + 1}/${searchMatchIds.size}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (searchMatchIds.isEmpty()) Color(0xFFD93025) else palette.textSecondary
                    )
                }
                IconButton(
                    onClick = {
                        if (searchMatchIds.isNotEmpty()) {
                            searchMatchIdx = (searchMatchIdx - 1 + searchMatchIds.size) % searchMatchIds.size
                            val targetIdx = messages.indexOfFirst { it.id == searchMatchIds[searchMatchIdx] }
                            if (targetIdx >= 0) scope.launch { listState.animateScrollToItem(targetIdx) }
                        }
                    },
                    enabled = searchMatchIds.isNotEmpty()
                ) {
                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Previous", tint = palette.textPrimary)
                }
                IconButton(
                    onClick = {
                        if (searchMatchIds.isNotEmpty()) {
                            searchMatchIdx = (searchMatchIdx + 1) % searchMatchIds.size
                            val targetIdx = messages.indexOfFirst { it.id == searchMatchIds[searchMatchIdx] }
                            if (targetIdx >= 0) scope.launch { listState.animateScrollToItem(targetIdx) }
                        }
                    },
                    enabled = searchMatchIds.isNotEmpty()
                ) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Next", tint = palette.textPrimary)
                }
                TextButton(onClick = {
                    showSearch = false
                    searchQuery = ""
                }) {
                    Text("Done", color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Main Area: contact suggestions (new compose) OR messages list
        if (showComposePicker) {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(recipientSuggestions, key = { it.id }) { contact ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                resolvedAddress = contact.phone
                                recipientInput = contact.phone
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(palette.accentSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(ThreadKeyHelper.initialsFor(contact.name), fontWeight = FontWeight.Bold, color = palette.accentDeep)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(contact.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = palette.textPrimary)
                            Text(contact.phone, fontSize = 13.sp, color = palette.textSecondary)
                        }
                    }
                    HorizontalDivider(color = palette.divider, modifier = Modifier.padding(start = 68.dp))
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable(enabled = showEmojiTray) { showEmojiTray = false },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(messages.size, key = { messages[it].id }) { index ->
                    val msg = messages[index]
                    val prev = messages.getOrNull(index - 1)
                    val showDate = prev == null || !ThreadKeyHelper.isSameDay(prev.timestampMs, msg.timestampMs)

                    if (showDate) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                color = palette.surfaceAlt,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = ThreadKeyHelper.formatDaySeparator(msg.timestampMs),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    MessageBubbleItem(
                        msg = msg,
                        knownOriginTexts = knownOriginTexts,
                        emojiStore = emojiStore,
                        searchQuery = if (showSearch) searchQuery else "",
                        isActiveSearchMatch = msg.id == activeSearchId,
                        isHighlighted = msg.id == highlightedMsgId,
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            selectedMsgForSheet = msg
                        },
                        onQuoteTap = { quoteText ->
                            val targetIdx = messages.indexOfLast {
                                SmsReplyFormatter.plainPreviewText(it.body) == quoteText
                            }
                            if (targetIdx >= 0) {
                                val targetId = messages[targetIdx].id
                                scope.launch {
                                    listState.animateScrollToItem(targetIdx)
                                    highlightedMsgId = targetId
                                }
                            }
                        },
                        onRetry = { onRetryMessage(msg) }
                    )
                }
            }
        }

        // Reply Quote Strip
        replyingTo?.let { target ->
            val preview = SmsReplyFormatter.plainPreviewText(target.body)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceAlt)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(34.dp)
                        .background(palette.accent, RoundedCornerShape(2.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (target.direction == SmsDirection.OUT) "Replying to yourself" else "Replying to $displayName",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.accent
                    )
                    WhatsAppEmojiText(
                        text = preview,
                        emojiStore = emojiStore,
                        style = TextStyle(fontSize = 13.sp),
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { replyingTo = null }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Cancel reply", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }

        // Live WhatsApp Emoji Preview Strip when composing emojis
        AnimatedVisibility(visible = draftHasEmoji) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceAlt.copy(alpha = 0.7f))
                    .padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Preview: ", fontSize = 11.sp, color = palette.textSecondary, fontWeight = FontWeight.Medium)
                WhatsAppEmojiText(
                    text = draft,
                    emojiStore = emojiStore,
                    style = TextStyle(fontSize = 14.sp),
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        HorizontalDivider(color = palette.divider)

        // Composer Dock
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surface)
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            // Emoji / Keyboard toggle
            IconButton(
                onClick = {
                    if (showEmojiTray) {
                        showEmojiTray = false
                        keyboard?.show()
                    } else {
                        keyboard?.hide()
                        showEmojiTray = true
                    }
                },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = if (showEmojiTray) Icons.Filled.Keyboard else Icons.Outlined.EmojiEmotions,
                    contentDescription = "Emojis",
                    tint = palette.accent
                )
            }

            // Dual-SIM Selector Pill (when 2+ SIMs active)
            if (simSlots.size > 1) {
                Box(
                    modifier = Modifier
                        .padding(end = 6.dp, bottom = 7.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.accentSoft)
                        .clickable {
                            selectedSimIndex = (selectedSimIndex + 1) % simSlots.size
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "S${currentSim.slotIndex + 1}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.accentDeep
                    )
                }
            }

            // Text Field
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(palette.surfaceAlt)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                if (draft.isEmpty()) {
                    Text("Text message", fontSize = 15.sp, color = palette.textSecondary)
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    maxLines = 5,
                    textStyle = TextStyle(color = palette.textPrimary, fontSize = 15.sp),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            // Send Button
            val canSend = draft.isNotBlank() && activeAddress.isNotBlank()
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (canSend) palette.accent else palette.textSecondary.copy(alpha = 0.25f))
                    .clickable(enabled = canSend) {
                        val recipient = activeAddress.trim()
                        val rawReply = draft.trim()
                        val finalBody = replyingTo?.let {
                            SmsReplyFormatter.formatQuotedSmsBody(it.body, rawReply)
                        } ?: rawReply
                        draft = ""
                        replyingTo = null
                        if (isNewCompose && resolvedAddress.isEmpty()) {
                            resolvedAddress = recipient
                        }
                        if (activeKey.isNotEmpty()) onSaveDraft(activeKey, "")
                        onSendMessage(recipient, finalBody, currentSim)
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Send",
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        // Bundled WhatsApp Emoji Drawer
        AnimatedVisibility(visible = showEmojiTray) {
            WhatsAppEmojiDrawer(
                emojiStore = emojiStore,
                recentEmojis = recentEmojis,
                onInsertEmoji = { emoji ->
                    draft += emoji
                    onRecordRecentEmoji(emoji)
                },
                onBackspace = {
                    if (draft.isNotEmpty()) {
                        // Delete full Unicode grapheme/codepoint cleanly
                        val bi = java.text.BreakIterator.getCharacterInstance()
                        bi.setText(draft)
                        val end = bi.last()
                        val prev = bi.previous()
                        draft = if (prev != java.text.BreakIterator.DONE && prev < end) {
                            draft.substring(0, prev)
                        } else {
                            ""
                        }
                    }
                }
            )
        }
    }

    // Long-press Message Action Sheet
    selectedMsgForSheet?.let { msg ->
        val plain = SmsReplyFormatter.plainPreviewText(msg.body, knownOriginTexts)
        val otpCode = if (msg.direction == SmsDirection.IN) OtpExtractor.extractCode(msg.body, msg.address) else null
        ModalBottomSheet(
            onDismissRequest = { selectedMsgForSheet = null },
            containerColor = palette.card
        ) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                ListItem(
                    headlineContent = { Text("Reply") },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null) },
                    modifier = Modifier.clickable {
                        replyingTo = msg
                        selectedMsgForSheet = null
                    }
                )
                ListItem(
                    headlineContent = { Text("Copy Message") },
                    leadingContent = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                    modifier = Modifier.clickable {
                        onCopyText("Message", plain)
                        selectedMsgForSheet = null
                    }
                )
                if (otpCode != null) {
                    ListItem(
                        headlineContent = { Text("Copy OTP ($otpCode)") },
                        leadingContent = { Icon(Icons.Outlined.Key, contentDescription = null) },
                        modifier = Modifier.clickable {
                            onCopyText("OTP Code", otpCode)
                            selectedMsgForSheet = null
                        }
                    )
                }
                ListItem(
                    headlineContent = { Text("Forward") },
                    leadingContent = { Icon(Icons.Outlined.Forward, contentDescription = null) },
                    modifier = Modifier.clickable {
                        forwardingMsg = msg
                        selectedMsgForSheet = null
                    }
                )
                ListItem(
                    headlineContent = { Text("Delete Message", color = Color(0xFFD93025)) },
                    leadingContent = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = Color(0xFFD93025)) },
                    modifier = Modifier.clickable {
                        onDeleteMessage(msg)
                        selectedMsgForSheet = null
                    }
                )
            }
        }
    }

    // Forward Picker Dialog
    forwardingMsg?.let { msg ->
        val plain = SmsReplyFormatter.plainPreviewText(msg.body, knownOriginTexts)
        AlertDialog(
            onDismissRequest = { forwardingMsg = null },
            title = { Text("Forward to…") },
            text = {
                LazyColumn(modifier = Modifier.height(260.dp)) {
                    items(contacts.take(30), key = { it.id }) { c ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onForwardTo(c.phone, plain)
                                    forwardingMsg = null
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(c.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(c.phone, fontSize = 12.sp, color = palette.textSecondary)
                            }
                        }
                        HorizontalDivider(color = palette.divider)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { forwardingMsg = null }) { Text("Cancel") }
            }
        )
    }

    if (confirmDeleteThread) {
        AlertDialog(
            onDismissRequest = { confirmDeleteThread = false },
            title = { Text("Delete conversation?") },
            text = { Text("Delete all messages with $displayName? This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteThread = false
                    onDeleteThread()
                }) {
                    Text("Delete", color = Color(0xFFD93025), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteThread = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubbleItem(
    msg: SmsMessage,
    knownOriginTexts: Set<String>,
    emojiStore: WhatsAppEmojiStore,
    searchQuery: String,
    isActiveSearchMatch: Boolean,
    isHighlighted: Boolean,
    onLongClick: () -> Unit,
    onQuoteTap: (String) -> Unit,
    onRetry: () -> Unit
) {
    val palette = LocalMsgPalette.current
    val isOut = msg.direction == SmsDirection.OUT
    val parsed = remember(msg.body, knownOriginTexts) {
        SmsReplyFormatter.parseQuotedSmsBody(msg.body, knownOriginTexts)
    }
    val mainBody = parsed?.reply ?: msg.body
    val emojiReady by emojiStore.isReady.collectAsState()
    val emojiOnlyCount = remember(mainBody, emojiReady) {
        if (!emojiReady) 0 else emojiStore.emojiOnlyCount(mainBody)
    }
    val isBigEmoji = emojiOnlyCount in 1..3 && parsed == null

    val bubbleBg = when {
        isHighlighted -> Color(0xFFFFD54F)
        isBigEmoji -> Color.Transparent
        isOut -> palette.bubbleOut
        else -> palette.bubbleIn
    }
    val textColor = when {
        isHighlighted -> Color(0xFF111827)
        isOut -> palette.bubbleOutText
        else -> palette.bubbleInText
    }
    val shape = if (isOut) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 5.dp, bottomEnd = 18.dp)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 296.dp)
                .clip(shape)
                .background(bubbleBg)
                .combinedClickable(onClick = {}, onLongClick = onLongClick)
                .padding(
                    horizontal = if (isBigEmoji) 4.dp else 13.dp,
                    vertical = if (isBigEmoji) 2.dp else 9.dp
                )
        ) {
            Column {
                if (parsed != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isOut) Color.White.copy(alpha = 0.16f) else palette.accentSoft)
                            .clickable { onQuoteTap(parsed.quote) }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(22.dp)
                                .background(if (isOut) Color.White.copy(alpha = 0.85f) else palette.accent, RoundedCornerShape(2.dp))
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        WhatsAppEmojiText(
                            text = parsed.quote,
                            emojiStore = emojiStore,
                            style = TextStyle(fontSize = 12.sp, fontStyle = FontStyle.Italic),
                            color = if (isOut) Color.White.copy(alpha = 0.9f) else palette.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                WhatsAppEmojiText(
                    text = mainBody,
                    emojiStore = emojiStore,
                    style = TextStyle(
                        fontSize = if (isBigEmoji) 38.sp else 15.sp,
                        lineHeight = if (isBigEmoji) 44.sp else 21.sp
                    ),
                    color = textColor,
                    emojiScale = if (isBigEmoji) 1.05f else 1.22f,
                    highlightQuery = searchQuery,
                    activeHighlight = isActiveSearchMatch
                )
            }
        }

        // Timestamp & status row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                text = ThreadKeyHelper.formatMessageTime(msg.timestampMs),
                fontSize = 10.sp,
                color = palette.textSecondary
            )
            if (isOut) {
                Spacer(modifier = Modifier.width(4.dp))
                when (msg.status) {
                    SmsSendStatus.SENDING -> Text("Sending…", fontSize = 10.sp, color = palette.textSecondary)
                    SmsSendStatus.DELIVERED -> Icon(
                        Icons.Filled.DoneAll,
                        contentDescription = "Delivered",
                        tint = palette.accent,
                        modifier = Modifier.size(13.dp)
                    )
                    SmsSendStatus.SENT -> Icon(
                        Icons.Filled.DoneAll,
                        contentDescription = "Sent",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    SmsSendStatus.FAILED -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable(onClick = onRetry)
                        ) {
                            Icon(Icons.Filled.ErrorOutline, contentDescription = "Failed", tint = Color(0xFFD93025), modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("Failed · Tap to retry", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFD93025))
                        }
                    }
                }
            }
        }
    }
}

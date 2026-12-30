package com.msgplus.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.msgplus.app.model.ContactItem
import com.msgplus.app.model.DetectedOtp
import com.msgplus.app.model.SimInfo
import com.msgplus.app.model.SmsDirection
import com.msgplus.app.model.SmsMessage
import com.msgplus.app.model.SmsSendStatus
import com.msgplus.app.model.SmsThread
import com.msgplus.app.notify.NotificationActionReceiver
import com.msgplus.app.notify.NotificationEngine
import com.msgplus.app.sms.SmsStatusReceiver
import com.msgplus.app.util.DefaultSmsHelper
import com.msgplus.app.util.OtpExtractor
import com.msgplus.app.util.ThreadKeyHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class SmsRepository(
    private val context: Context,
    private val prefs: MsgPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val contentResolver: ContentResolver = context.contentResolver
    private val requestCodeGen = AtomicInteger(1000)
    private val syntheticIdGen = AtomicLong(-1L)

    private val _messages = MutableStateFlow<List<SmsMessage>>(emptyList())
    val messages: StateFlow<List<SmsMessage>> = _messages.asStateFlow()

    private val _contacts = MutableStateFlow<List<ContactItem>>(emptyList())
    val contacts: StateFlow<List<ContactItem>> = _contacts.asStateFlow()

    private val _simSlots = MutableStateFlow<List<SimInfo>>(emptyList())
    val simSlots: StateFlow<List<SimInfo>> = _simSlots.asStateFlow()

    private val _latestOtp = MutableStateFlow<DetectedOtp?>(null)
    val latestOtp: StateFlow<DetectedOtp?> = _latestOtp.asStateFlow()

    private val _isDefaultSms = MutableStateFlow(DefaultSmsHelper.isDefaultSmsApp(context))
    val isDefaultSms: StateFlow<Boolean> = _isDefaultSms.asStateFlow()

    private val _activeThreadKey = MutableStateFlow<String?>(null)
    val activeThreadKey: StateFlow<String?> = _activeThreadKey.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private var contactMapByKey: Map<String, String> = emptyMap()
    private var observerRegistered = false
    private var reloadJob: Job? = null

    private val smsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scheduleRefresh()
        }
    }

    fun refreshEnvironmentState() {
        _isDefaultSms.value = DefaultSmsHelper.isDefaultSmsApp(context)
        registerObserverIfPermitted()
        refreshAllAsync()
    }

    fun setActiveThreadKey(threadKey: String?) {
        _activeThreadKey.value = threadKey
        if (!threadKey.isNullOrEmpty()) {
            NotificationEngine.clearForThread(context, threadKey)
        }
    }

    fun dismissLatestOtp() {
        _latestOtp.value = null
    }

    fun registerObserverIfPermitted() {
        if (observerRegistered || !hasReadSmsPermission()) return
        try {
            contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, smsObserver)
            observerRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun scheduleRefresh() {
        reloadJob?.cancel()
        reloadJob = scope.launch {
            delay(180)
            loadMessagesInternal()
        }
    }

    fun refreshAllAsync() {
        scope.launch {
            _isLoading.value = true
            try {
                loadSimSlotsInternal()
                loadContactsInternal()
                loadMessagesInternal()
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun hasReadSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun hasSendSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    fun contactNameFor(rawAddress: String): String? {
        val key = ThreadKeyHelper.threadMatchKey(rawAddress)
        return contactMapByKey[key]
    }

    fun buildThreads(lockedOnly: Boolean): List<SmsThread> {
        val s = prefs.state.value
        val all = _messages.value
        val grouped = HashMap<String, MutableList<SmsMessage>>()
        for (msg in all) {
            val key = ThreadKeyHelper.threadMatchKey(msg.address)
            if (key.isEmpty()) continue
            grouped.getOrPut(key) { ArrayList() }.add(msg)
        }

        return grouped.mapNotNull { (key, list) ->
            val isLocked = s.lockedKeys.contains(key)
            if (isLocked != lockedOnly) return@mapNotNull null
            val sorted = list.sortedByDescending { it.timestampMs }
            val latest = sorted.first()
            val dbUnread = list.count { it.direction == SmsDirection.IN && !it.read }
            val unreadCount = if (dbUnread > 0) dbUnread else if (s.manualUnreadKeys.contains(key)) 1 else 0
            val hasOtp = list.any {
                it.direction == SmsDirection.IN && OtpExtractor.extractCode(it.body, it.address) != null
            }
            val display = contactMapByKey[key] ?: latest.address
            SmsThread(
                threadKey = key,
                address = latest.address,
                displayName = display,
                latest = latest,
                unreadCount = unreadCount,
                messageCount = list.size,
                isPinned = s.pinnedKeys.contains(key),
                isLocked = isLocked,
                isBlocked = s.blockedKeys.contains(key),
                hasOtp = hasOtp
            )
        }.sortedWith(
            compareByDescending<SmsThread> { it.isPinned }
                .thenByDescending { it.latest.timestampMs }
        )
    }

    fun messagesForThread(threadKey: String): List<SmsMessage> {
        if (threadKey.isEmpty()) return emptyList()
        return _messages.value
            .filter { ThreadKeyHelper.threadMatchKey(it.address) == threadKey }
            .sortedWith(compareBy<SmsMessage> { it.timestampMs }.thenBy { it.id })
    }

    @SuppressLint("MissingPermission")
    private fun loadSimSlotsInternal() {
        val list = mutableListOf<SimInfo>()
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPhoneState) {
            try {
                val sm = context.getSystemService(SubscriptionManager::class.java)
                val active = sm?.activeSubscriptionInfoList.orEmpty()
                active.sortedBy { it.simSlotIndex }.forEach { info ->
                    val carrier = info.carrierName?.toString()?.trim().orEmpty()
                        .ifEmpty { info.displayName?.toString()?.trim().orEmpty() }
                        .ifEmpty { "SIM ${info.simSlotIndex + 1}" }
                    list.add(
                        SimInfo(
                            slotIndex = info.simSlotIndex.coerceAtLeast(0),
                            subscriptionId = info.subscriptionId,
                            label = "SIM ${info.simSlotIndex + 1}",
                            carrier = carrier
                        )
                    )
                }
            } catch (_: Throwable) {
            }
        }
        if (list.isEmpty()) {
            list.add(SimInfo(slotIndex = 0, subscriptionId = -1, label = "SIM 1", carrier = "SIM 1"))
        }
        _simSlots.value = list
    }

    private fun loadContactsInternal() {
        if (!hasContactsPermission()) return
        val items = ArrayList<ContactItem>()
        val byKey = HashMap<String, String>()
        val seen = HashSet<String>()
        try {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val id = cursor.getString(idIdx).orEmpty()
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val phone = cursor.getString(numIdx)?.trim().orEmpty()
                    if (name.isEmpty() || phone.isEmpty()) continue
                    val key = ThreadKeyHelper.threadMatchKey(phone)
                    if (key.isNotEmpty() && !byKey.containsKey(key)) {
                        byKey[key] = name
                    }
                    val dedup = "$name|$key"
                    if (seen.add(dedup)) {
                        items.add(ContactItem(id = "${id}_$key", name = name, phone = phone))
                    }
                }
            }
        } catch (_: Throwable) {
        }
        contactMapByKey = byKey
        _contacts.value = items
    }

    private fun loadMessagesInternal() {
        if (!hasReadSmsPermission()) return
        val subToSlot = _simSlots.value.associate { it.subscriptionId to it.slotIndex }
        val loaded = ArrayList<SmsMessage>(256)
        try {
            val projection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.THREAD_ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE,
                Telephony.Sms.READ,
                Telephony.Sms.STATUS,
                Telephony.Sms.SUBSCRIPTION_ID
            )
            contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                val threadIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                val addrIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)
                val statusIdx = cursor.getColumnIndex(Telephony.Sms.STATUS)
                val subIdx = cursor.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

                while (cursor.moveToNext() && loaded.size < 2000) {
                    val id = cursor.getLong(idIdx)
                    val threadId = if (threadIdx >= 0 && !cursor.isNull(threadIdx)) cursor.getLong(threadIdx) else -1L
                    val address = cursor.getString(addrIdx)?.trim().orEmpty()
                    if (address.isEmpty()) continue
                    val body = if (bodyIdx >= 0 && !cursor.isNull(bodyIdx)) cursor.getString(bodyIdx).orEmpty() else ""
                    val date = if (dateIdx >= 0 && !cursor.isNull(dateIdx)) cursor.getLong(dateIdx) else 0L
                    val type = if (typeIdx >= 0 && !cursor.isNull(typeIdx)) cursor.getInt(typeIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX
                    val read = if (readIdx >= 0 && !cursor.isNull(readIdx)) cursor.getInt(readIdx) != 0 else true
                    val rawStatus = if (statusIdx >= 0 && !cursor.isNull(statusIdx)) cursor.getInt(statusIdx) else Telephony.Sms.STATUS_NONE
                    val subId = if (subIdx >= 0 && !cursor.isNull(subIdx)) cursor.getInt(subIdx) else -1
                    val slot = subToSlot[subId] ?: 0

                    val direction = if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) {
                        SmsDirection.IN
                    } else {
                        SmsDirection.OUT
                    }
                    val status = when {
                        type == Telephony.Sms.MESSAGE_TYPE_FAILED -> SmsSendStatus.FAILED
                        type == Telephony.Sms.MESSAGE_TYPE_OUTBOX || type == Telephony.Sms.MESSAGE_TYPE_QUEUED -> SmsSendStatus.SENDING
                        rawStatus == Telephony.Sms.STATUS_COMPLETE -> SmsSendStatus.DELIVERED
                        else -> SmsSendStatus.SENT
                    }
                    loaded.add(
                        SmsMessage(
                            id = id,
                            threadId = threadId,
                            address = address,
                            body = body,
                            direction = direction,
                            timestampMs = date,
                            simSlot = slot,
                            subscriptionId = subId,
                            status = status,
                            read = read
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }

        // Preserve any unsaved local messages (when not yet default SMS app)
        val existingLocals = _messages.value.filter { it.id < 0L }
        val merged = (loaded + existingLocals).sortedByDescending { it.timestampMs }
        _messages.value = merged
    }

    fun handleIncomingSms(
        address: String,
        body: String,
        timestampMs: Long,
        subscriptionId: Int,
        persistToSystemDb: Boolean,
        onComplete: (() -> Unit)? = null
    ) {
        scope.launch {
            try {
                val threadKey = ThreadKeyHelper.threadMatchKey(address)
                val isBlocked = prefs.isThreadBlocked(threadKey)
                val isLocked = prefs.isThreadLocked(threadKey)
                val isCurrentlyOpen = _activeThreadKey.value == threadKey

                if (persistToSystemDb && DefaultSmsHelper.isDefaultSmsApp(context)) {
                    try {
                        val values = ContentValues().apply {
                            put(Telephony.Sms.ADDRESS, address)
                            put(Telephony.Sms.BODY, body)
                            put(Telephony.Sms.DATE, timestampMs)
                            put(Telephony.Sms.DATE_SENT, timestampMs)
                            put(Telephony.Sms.READ, if (isCurrentlyOpen) 1 else 0)
                            put(Telephony.Sms.SEEN, if (isCurrentlyOpen) 1 else 0)
                            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                            if (subscriptionId > 0) {
                                put(Telephony.Sms.SUBSCRIPTION_ID, subscriptionId)
                            }
                        }
                        contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
                    } catch (_: Throwable) {
                    }
                }

                // Always keep message visible immediately in UI
                loadMessagesInternal()

                if (isBlocked) return@launch

                val simSlot = _simSlots.value.firstOrNull { it.subscriptionId == subscriptionId }?.slotIndex ?: 0
                val displayName = contactNameFor(address) ?: address

                // Extract OTP (skip locked threads so sensitive code doesn't leak onto public banner)
                val otpCode = if (!isLocked) OtpExtractor.extractCode(body, address) else null
                val detectedOtp = otpCode?.let { code ->
                    val autoCopied = prefs.state.value.autoCopyOtp
                    if (autoCopied) {
                        Handler(Looper.getMainLooper()).post {
                            NotificationActionReceiver.copySensitiveText(context, "OTP Code", code)
                        }
                    }
                    DetectedOtp(
                        id = "${timestampMs}_$code",
                        code = code,
                        brand = OtpExtractor.brandName(address, body),
                        sender = address,
                        timestampMs = timestampMs,
                        copiedAutomatically = autoCopied
                    )
                }
                if (detectedOtp != null) {
                    _latestOtp.value = detectedOtp
                }

                if (!isCurrentlyOpen && prefs.state.value.showNotifications) {
                    NotificationEngine.showIncomingSms(
                        context = context,
                        senderDisplay = displayName,
                        senderAddress = address,
                        body = body,
                        simSlot = simSlot,
                        subscriptionId = subscriptionId,
                        tonePreset = prefs.state.value.smsTonePreset,
                        otp = detectedOtp,
                        isLocked = isLocked
                    )
                }
            } finally {
                onComplete?.invoke()
            }
        }
    }

    fun sendSmsAsync(
        rawAddress: String,
        body: String,
        subscriptionId: Int = -1,
        simSlot: Int = 0,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        val address = ThreadKeyHelper.sanitizeSmsRecipient(rawAddress)
        val cleanBody = body.trim()
        if (address.isEmpty() || cleanBody.isEmpty()) {
            onComplete?.invoke(false)
            return
        }

        scope.launch {
            val now = System.currentTimeMillis()
            val resolvedSubId = resolveSubscriptionId(subscriptionId, simSlot)
            val resolvedSlot = _simSlots.value.firstOrNull { it.subscriptionId == resolvedSubId }?.slotIndex ?: simSlot
            var persistedId = syntheticIdGen.decrementAndGet()

            if (DefaultSmsHelper.isDefaultSmsApp(context)) {
                try {
                    val values = ContentValues().apply {
                        put(Telephony.Sms.ADDRESS, address)
                        put(Telephony.Sms.BODY, cleanBody)
                        put(Telephony.Sms.DATE, now)
                        put(Telephony.Sms.READ, 1)
                        put(Telephony.Sms.SEEN, 1)
                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
                        put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_PENDING)
                        if (resolvedSubId > 0) put(Telephony.Sms.SUBSCRIPTION_ID, resolvedSubId)
                    }
                    val inserted = contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
                    inserted?.let { uri ->
                        persistedId = ContentUris.parseId(uri)
                    }
                } catch (_: Throwable) {
                }
            }

            // Optimistically append immediately for snappy chat UX
            val optimistic = SmsMessage(
                id = persistedId,
                threadId = -1L,
                address = address,
                body = cleanBody,
                direction = SmsDirection.OUT,
                timestampMs = now,
                simSlot = resolvedSlot,
                subscriptionId = resolvedSubId,
                status = SmsSendStatus.SENDING,
                read = true
            )
            _messages.value = listOf(optimistic) + _messages.value.filterNot { it.id == persistedId }

            val ok = dispatchViaSmsManager(persistedId, address, cleanBody, resolvedSubId)
            if (!ok) {
                updateMessageStatus(persistedId, SmsSendStatus.FAILED, address, cleanBody, resolvedSubId)
            }
            onComplete?.invoke(ok)
        }
    }

    fun retrySmsAsync(
        messageId: Long,
        address: String,
        body: String,
        subscriptionId: Int,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        scope.launch {
            val resolvedSubId = resolveSubscriptionId(subscriptionId, 0)
            _messages.value = _messages.value.map { msg ->
                if (msg.id == messageId) msg.copy(status = SmsSendStatus.SENDING) else msg
            }
            val ok = dispatchViaSmsManager(messageId, address, body, resolvedSubId)
            if (!ok) {
                updateMessageStatus(messageId, SmsSendStatus.FAILED, address, body, resolvedSubId)
            }
            onComplete?.invoke(ok)
        }
    }

    private fun resolveSubscriptionId(requestedSubId: Int, simSlot: Int): Int {
        if (requestedSubId > 0) return requestedSubId
        val slotMatch = _simSlots.value.firstOrNull { it.slotIndex == simSlot && it.subscriptionId > 0 }
        if (slotMatch != null) return slotMatch.subscriptionId
        return _simSlots.value.firstOrNull { it.subscriptionId > 0 }?.subscriptionId ?: -1
    }

    private fun dispatchViaSmsManager(
        messageId: Long,
        address: String,
        body: String,
        subscriptionId: Int
    ): Boolean {
        if (!hasSendSmsPermission()) return false
        return try {
            val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val base = context.getSystemService(SmsManager::class.java)
                    ?: @Suppress("DEPRECATION") SmsManager.getDefault()
                if (subscriptionId > 0) base.createForSubscriptionId(subscriptionId) else base
            } else {
                @Suppress("DEPRECATION")
                if (subscriptionId > 0) SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
                else SmsManager.getDefault()
            }

            val parts = smsManager.divideMessage(body)
            val sentIntents = ArrayList<PendingIntent>(parts.size)
            val deliveredIntents = ArrayList<PendingIntent>(parts.size)

            parts.forEachIndexed { idx, _ ->
                val sentReq = requestCodeGen.incrementAndGet()
                val sentIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_SENT
                    putExtra(NotificationEngine.EXTRA_MESSAGE_ID, messageId)
                    putExtra(NotificationEngine.EXTRA_ADDRESS, address)
                    putExtra(NotificationEngine.EXTRA_BODY, body)
                    putExtra(NotificationEngine.EXTRA_SUB_ID, subscriptionId)
                    putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, idx)
                    putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, parts.size)
                }
                sentIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        sentReq,
                        sentIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )

                val delReq = requestCodeGen.incrementAndGet()
                val delIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_DELIVERED
                    putExtra(NotificationEngine.EXTRA_MESSAGE_ID, messageId)
                    putExtra(NotificationEngine.EXTRA_ADDRESS, address)
                }
                deliveredIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        delReq,
                        delIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }

            if (parts.size == 1) {
                smsManager.sendTextMessage(address, null, parts[0], sentIntents[0], deliveredIntents[0])
            } else {
                smsManager.sendMultipartTextMessage(address, null, parts, sentIntents, deliveredIntents)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun updateMessageStatus(
        messageId: Long,
        status: SmsSendStatus,
        address: String = "",
        body: String = "",
        subscriptionId: Int = -1
    ) {
        scope.launch {
            _messages.value = _messages.value.map { msg ->
                if (msg.id == messageId) msg.copy(status = status) else msg
            }

            if (messageId > 0L && DefaultSmsHelper.isDefaultSmsApp(context)) {
                try {
                    val values = ContentValues()
                    when (status) {
                        SmsSendStatus.SENT -> {
                            values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
                            values.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_NONE)
                        }
                        SmsSendStatus.DELIVERED -> {
                            values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
                            values.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_COMPLETE)
                        }
                        SmsSendStatus.FAILED -> {
                            values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED)
                            values.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED)
                        }
                        SmsSendStatus.SENDING -> {
                            values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
                        }
                    }
                    val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId)
                    contentResolver.update(uri, values, null, null)
                } catch (_: Throwable) {
                }
            }

            if (status == SmsSendStatus.FAILED && address.isNotEmpty()) {
                NotificationEngine.showSmsFailed(context, address, body, subscriptionId, messageId)
            }
        }
    }

    fun markThreadReadAsync(threadKey: String, onComplete: (() -> Unit)? = null) {
        scope.launch {
            try {
                prefs.setManualUnread(threadKey, false)
                NotificationEngine.clearForThread(context, threadKey)
                val targetIds = _messages.value
                    .filter { ThreadKeyHelper.threadMatchKey(it.address) == threadKey && !it.read }
                    .map { it.id }

                _messages.value = _messages.value.map { msg ->
                    if (ThreadKeyHelper.threadMatchKey(msg.address) == threadKey) msg.copy(read = true) else msg
                }

                if (targetIds.isNotEmpty() && DefaultSmsHelper.isDefaultSmsApp(context)) {
                    val values = ContentValues().apply {
                        put(Telephony.Sms.READ, 1)
                        put(Telephony.Sms.SEEN, 1)
                    }
                    targetIds.filter { it > 0L }.forEach { id ->
                        try {
                            val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
                            contentResolver.update(uri, values, null, null)
                        } catch (_: Throwable) {
                        }
                    }
                }
            } finally {
                onComplete?.invoke()
            }
        }
    }

    fun markThreadUnreadAsync(threadKey: String) {
        scope.launch {
            prefs.setManualUnread(threadKey, true)
            val latestIncoming = _messages.value
                .filter { ThreadKeyHelper.threadMatchKey(it.address) == threadKey && it.direction == SmsDirection.IN }
                .maxByOrNull { it.timestampMs }
            if (latestIncoming != null) {
                _messages.value = _messages.value.map { msg ->
                    if (msg.id == latestIncoming.id) msg.copy(read = false) else msg
                }
                if (latestIncoming.id > 0L && DefaultSmsHelper.isDefaultSmsApp(context)) {
                    try {
                        val values = ContentValues().apply { put(Telephony.Sms.READ, 0) }
                        val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, latestIncoming.id)
                        contentResolver.update(uri, values, null, null)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    fun deleteMessageAsync(messageId: Long, onResult: ((Boolean) -> Unit)? = null) {
        scope.launch {
            var deleted = false
            if (messageId < 0L) {
                _messages.value = _messages.value.filterNot { it.id == messageId }
                deleted = true
            } else if (DefaultSmsHelper.isDefaultSmsApp(context)) {
                try {
                    val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId)
                    deleted = contentResolver.delete(uri, null, null) > 0
                    if (deleted) {
                        _messages.value = _messages.value.filterNot { it.id == messageId }
                    }
                } catch (_: Throwable) {
                }
            }
            onResult?.invoke(deleted)
        }
    }

    fun deleteThreadAsync(threadKey: String, onResult: ((Boolean) -> Unit)? = null) {
        scope.launch {
            if (!DefaultSmsHelper.isDefaultSmsApp(context)) {
                onResult?.invoke(false)
                return@launch
            }
            val matchingIds = _messages.value
                .filter { ThreadKeyHelper.threadMatchKey(it.address) == threadKey }
                .map { it.id }
            var anyDeleted = false
            matchingIds.forEach { id ->
                if (id < 0L) {
                    anyDeleted = true
                } else {
                    try {
                        val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
                        if (contentResolver.delete(uri, null, null) > 0) anyDeleted = true
                    } catch (_: Throwable) {
                    }
                }
            }
            if (anyDeleted) {
                _messages.value = _messages.value.filterNot {
                    ThreadKeyHelper.threadMatchKey(it.address) == threadKey
                }
                prefs.setManualUnread(threadKey, false)
                NotificationEngine.clearForThread(context, threadKey)
            }
            onResult?.invoke(anyDeleted)
        }
    }

    fun hasAnySmsUnread(threadKey: String): Boolean =
        _messages.value.any {
            ThreadKeyHelper.threadMatchKey(it.address) == threadKey &&
                it.direction == SmsDirection.IN && !it.read
        }
}

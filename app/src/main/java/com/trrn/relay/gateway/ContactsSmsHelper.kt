package com.trrn.relay.gateway

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.trrn.relay.protocol.CallLogEntry
import com.trrn.relay.protocol.ContactEntry
import com.trrn.relay.protocol.SmsMessageEntry
import java.text.DateFormat
import java.util.Date
import java.util.UUID

object ContactsSmsHelper {

    @SuppressLint("MissingPermission")
    fun readContacts(context: Context, limit: Int = 5000): List<ContactEntry> {
        val result = linkedMapOf<String, ContactEntry>()
        runCatching {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext() && result.size < limit) {
                    val rawNum = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                    val cleanNum = rawNum.replace(Regex("[^\\d+*#]"), "")
                    if (cleanNum.isBlank()) continue
                    val key = cleanNum.filter { it.isDigit() }.takeLast(10).ifEmpty { cleanNum }
                    if (result.containsKey(key)) continue
                    val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)
                        ?.takeIf { it.isNotBlank() } ?: cleanNum
                    val id = if (idIdx >= 0) "${cursor.getString(idIdx)}-$key" else key
                    result[key] = ContactEntry(id = id, name = name, phone = cleanNum)
                }
            }
        }
        return result.values.toList()
    }

    @SuppressLint("MissingPermission")
    fun readSmsHistory(context: Context, limit: Int = 2000): List<SmsMessageEntry> {
        val messages = mutableListOf<SmsMessageEntry>()
        runCatching {
            val projection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.TYPE,
                Telephony.Sms.DATE,
                Telephony.Sms.SUBSCRIPTION_ID
            )
            val subSlotMap = runCatching {
                val sm = context.getSystemService(SubscriptionManager::class.java)
                sm?.activeSubscriptionInfoList.orEmpty().associate { it.subscriptionId to it.simSlotIndex }
            }.getOrDefault(emptyMap())

            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val subIdx = cursor.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

                while (cursor.moveToNext() && messages.size < limit) {
                    val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX
                    if (type != Telephony.Sms.MESSAGE_TYPE_INBOX && type != Telephony.Sms.MESSAGE_TYPE_SENT) {
                        continue
                    }
                    val address = if (addrIdx >= 0) cursor.getString(addrIdx).orEmpty() else ""
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                    if (address.isBlank() || body.isBlank()) continue
                    val id = if (idIdx >= 0) "sms-${cursor.getString(idIdx)}" else UUID.randomUUID().toString()
                    val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else System.currentTimeMillis()
                    val subId = if (subIdx >= 0) cursor.getInt(subIdx) else -1
                    val slot = subSlotMap[subId] ?: 0
                    messages.add(
                        SmsMessageEntry(
                            id = id,
                            address = address,
                            body = body,
                            direction = if (type == Telephony.Sms.MESSAGE_TYPE_SENT) "out" else "in",
                            timestamp = date,
                            simSlot = slot
                        )
                    )
                }
            }
        }
        return messages.sortedBy { it.timestamp }
    }

    @SuppressLint("MissingPermission")
    fun readSmsSince(context: Context, sinceTimestampMs: Long, limit: Int = 200): List<SmsMessageEntry> {
        if (sinceTimestampMs <= 0L) {
            return readSmsHistory(context, limit = limit.coerceAtMost(400))
        }
        val messages = mutableListOf<SmsMessageEntry>()
        runCatching {
            val projection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.TYPE,
                Telephony.Sms.DATE,
                Telephony.Sms.SUBSCRIPTION_ID
            )
            val subSlotMap = runCatching {
                val sm = context.getSystemService(SubscriptionManager::class.java)
                sm?.activeSubscriptionInfoList.orEmpty().associate { it.subscriptionId to it.simSlotIndex }
            }.getOrDefault(emptyMap())

            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                "${Telephony.Sms.DATE} > ?",
                arrayOf(sinceTimestampMs.toString()),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val subIdx = cursor.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

                while (cursor.moveToNext() && messages.size < limit) {
                    val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX
                    if (type != Telephony.Sms.MESSAGE_TYPE_INBOX && type != Telephony.Sms.MESSAGE_TYPE_SENT) {
                        continue
                    }
                    val address = if (addrIdx >= 0) cursor.getString(addrIdx).orEmpty() else ""
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                    if (address.isBlank() || body.isBlank()) continue
                    val id = if (idIdx >= 0) "sms-${cursor.getString(idIdx)}" else UUID.randomUUID().toString()
                    val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else System.currentTimeMillis()
                    val subId = if (subIdx >= 0) cursor.getInt(subIdx) else -1
                    val slot = subSlotMap[subId] ?: 0
                    messages.add(
                        SmsMessageEntry(
                            id = id,
                            address = address,
                            body = body,
                            direction = if (type == Telephony.Sms.MESSAGE_TYPE_SENT) "out" else "in",
                            timestamp = date,
                            simSlot = slot
                        )
                    )
                }
            }
        }
        return messages.sortedBy { it.timestamp }
    }

    private const val ACTION_SMS_SENT = "com.trrn.relay.SMS_SENT"
    private const val ACTION_SMS_DELIVERED = "com.trrn.relay.SMS_DELIVERED"

    @SuppressLint("MissingPermission")
    fun sendSms(
        context: Context,
        to: String,
        body: String,
        simSlot: Int,
        requestId: String? = null,
        onStatusUpdate: ((requestId: String, status: String, error: String?) -> Unit)? = null
    ): Pair<Boolean, String?> {
        return runCatching {
            val sm = context.getSystemService(SubscriptionManager::class.java)
            val sub = sm?.activeSubscriptionInfoList.orEmpty().firstOrNull { it.simSlotIndex == simSlot }
            val smsManager: SmsManager = if (sub != null) {
                val modern = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(SmsManager::class.java)?.createForSubscriptionId(sub.subscriptionId)
                } else {
                    null
                }
                modern ?: run {
                    @Suppress("DEPRECATION")
                    SmsManager.getSmsManagerForSubscriptionId(sub.subscriptionId)
                }
            } else {
                val modern = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(SmsManager::class.java)
                } else {
                    null
                }
                modern ?: run {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
            }

            val reqId = requestId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            var sentIntent: PendingIntent? = null
            var deliveredIntent: PendingIntent? = null

            val parts = smsManager.divideMessage(body)
            val partCount = parts.size.coerceAtLeast(1)

            if (onStatusUpdate != null) {
                val appCtx = context.applicationContext
                val cleanupHandler = Handler(Looper.getMainLooper())
                val sentAction = "$ACTION_SMS_SENT.$reqId"
                val deliveredAction = "$ACTION_SMS_DELIVERED.$reqId"
                val sentRemaining = java.util.concurrent.atomic.AtomicInteger(partCount)
                val deliveredRemaining = java.util.concurrent.atomic.AtomicInteger(partCount)
                val anySentFailed = java.util.concurrent.atomic.AtomicBoolean(false)
                val firstSentError = java.util.concurrent.atomic.AtomicReference<Int?>(null)

                val sentReceiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        if (resultCode != Activity.RESULT_OK) {
                            anySentFailed.set(true)
                            firstSentError.compareAndSet(null, resultCode)
                        }
                        if (sentRemaining.decrementAndGet() <= 0) {
                            runCatching { appCtx.unregisterReceiver(this) }
                            if (anySentFailed.get()) {
                                onStatusUpdate(reqId, "failed", "Carrier error code ${firstSentError.get() ?: resultCode}")
                            } else {
                                onStatusUpdate(reqId, "sent", null)
                            }
                        }
                    }
                }
                val deliveredReceiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        if (resultCode == Activity.RESULT_OK && deliveredRemaining.decrementAndGet() <= 0) {
                            runCatching { appCtx.unregisterReceiver(this) }
                            onStatusUpdate(reqId, "delivered", null)
                        }
                    }
                }
                ContextCompat.registerReceiver(appCtx, sentReceiver, IntentFilter(sentAction), ContextCompat.RECEIVER_NOT_EXPORTED)
                ContextCompat.registerReceiver(appCtx, deliveredReceiver, IntentFilter(deliveredAction), ContextCompat.RECEIVER_NOT_EXPORTED)

                // Always release dynamic receivers even if the carrier never returns delivery reports
                cleanupHandler.postDelayed({ runCatching { appCtx.unregisterReceiver(sentReceiver) } }, 60_000L)
                cleanupHandler.postDelayed({ runCatching { appCtx.unregisterReceiver(deliveredReceiver) } }, 180_000L)

                if (parts.size > 1) {
                    val sentList = ArrayList<PendingIntent?>(parts.size)
                    val deliveredList = ArrayList<PendingIntent?>(parts.size)
                    for (idx in parts.indices) {
                        val sIntent = Intent(sentAction).setPackage(appCtx.packageName).putExtra("part", idx)
                        val dIntent = Intent(deliveredAction).setPackage(appCtx.packageName).putExtra("part", idx)
                        sentList.add(PendingIntent.getBroadcast(appCtx, reqId.hashCode() + idx * 2, sIntent, flags))
                        deliveredList.add(PendingIntent.getBroadcast(appCtx, reqId.hashCode() + idx * 2 + 1, dIntent, flags))
                    }
                    smsManager.sendMultipartTextMessage(to, null, parts, sentList, deliveredList)
                } else {
                    sentIntent = PendingIntent.getBroadcast(appCtx, reqId.hashCode(), Intent(sentAction).setPackage(appCtx.packageName), flags)
                    deliveredIntent = PendingIntent.getBroadcast(appCtx, reqId.hashCode() + 1, Intent(deliveredAction).setPackage(appCtx.packageName), flags)
                    smsManager.sendTextMessage(to, null, body, sentIntent, deliveredIntent)
                }
            } else {
                if (parts.size > 1) {
                    smsManager.sendMultipartTextMessage(to, null, parts, null, null)
                } else {
                    smsManager.sendTextMessage(to, null, body, null, null)
                }
            }
            true to null
        }.getOrElse { err ->
            false to (err.message ?: "Failed to send SMS")
        }
    }

    fun markThreadRead(context: Context, address: String): Boolean {
        val clean = address.trim()
        if (clean.isEmpty()) return false
        val digits = clean.filter { it.isDigit() }
        val tail = if (digits.length >= 10) digits.takeLast(10) else digits
        return runCatching {
            val values = ContentValues().apply { put(Telephony.Sms.READ, 1) }
            val updated = if (tail.length >= 7) {
                context.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    values,
                    "(${Telephony.Sms.ADDRESS} = ? OR ${Telephony.Sms.ADDRESS} LIKE ?) AND ${Telephony.Sms.READ} = 0",
                    arrayOf(clean, "%$tail")
                )
            } else {
                context.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    values,
                    "${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.READ} = 0",
                    arrayOf(clean)
                )
            }
            updated >= 0
        }.getOrDefault(false)
    }

    fun deleteSmsById(context: Context, messageId: String): Boolean {
        val rawId = messageId.removePrefix("sms-").trim()
        if (rawId.isEmpty() || !rawId.all { it.isDigit() }) return false
        return runCatching {
            val deleted = context.contentResolver.delete(
                Telephony.Sms.CONTENT_URI,
                "${Telephony.Sms._ID} = ?",
                arrayOf(rawId)
            )
            deleted > 0
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun readCallLog(context: Context, limit: Int = 500): List<CallLogEntry> {
        val entries = mutableListOf<CallLogEntry>()
        runCatching {
            val projection = arrayOf(
                CallLog.Calls._ID,
                CallLog.Calls.NUMBER,
                CallLog.Calls.TYPE,
                CallLog.Calls.DURATION,
                CallLog.Calls.DATE,
                CallLog.Calls.PHONE_ACCOUNT_ID
            )
            val formatter = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            val slotByAccountId = buildSlotByAccountId(context)

            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CallLog.Calls._ID)
                val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val durIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                val acctIdx = cursor.getColumnIndex(CallLog.Calls.PHONE_ACCOUNT_ID)

                while (cursor.moveToNext() && entries.size < limit) {
                    val number = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                    if (number.isBlank()) continue
                    val rawType = if (typeIdx >= 0) cursor.getInt(typeIdx) else CallLog.Calls.OUTGOING_TYPE
                    val callType = when (rawType) {
                        CallLog.Calls.INCOMING_TYPE -> "incoming"
                        CallLog.Calls.MISSED_TYPE -> "missed"
                        CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> "rejected"
                        else -> "outgoing"
                    }
                    val duration = if (durIdx >= 0) cursor.getInt(durIdx) else 0
                    val dateMs = if (dateIdx >= 0) cursor.getLong(dateIdx) else System.currentTimeMillis()
                    val acct = if (acctIdx >= 0) cursor.getString(acctIdx).orEmpty() else ""
                    val simSlot = resolveSimSlotForAccount(acct, slotByAccountId)
                    val id = if (idIdx >= 0) "log-${cursor.getString(idIdx)}" else "log-$dateMs-$number"
                    entries.add(
                        CallLogEntry(
                            id = id,
                            number = number,
                            simSlot = simSlot,
                            callType = callType,
                            durationSec = duration,
                            timestampMs = dateMs,
                            timestamp = formatter.format(Date(dateMs))
                        )
                    )
                }
            }
        }
        return entries
    }

    @SuppressLint("MissingPermission")
    fun readCallLogSince(context: Context, sinceTimestampMs: Long, limit: Int = 100): List<CallLogEntry> {
        if (sinceTimestampMs <= 0L) {
            return readCallLog(context, limit = limit.coerceAtMost(300))
        }
        val entries = mutableListOf<CallLogEntry>()
        runCatching {
            val projection = arrayOf(
                CallLog.Calls._ID,
                CallLog.Calls.NUMBER,
                CallLog.Calls.TYPE,
                CallLog.Calls.DURATION,
                CallLog.Calls.DATE,
                CallLog.Calls.PHONE_ACCOUNT_ID
            )
            val formatter = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            val slotByAccountId = buildSlotByAccountId(context)

            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                "${CallLog.Calls.DATE} > ?",
                arrayOf(sinceTimestampMs.toString()),
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CallLog.Calls._ID)
                val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val durIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                val acctIdx = cursor.getColumnIndex(CallLog.Calls.PHONE_ACCOUNT_ID)

                while (cursor.moveToNext() && entries.size < limit) {
                    val number = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                    if (number.isBlank()) continue
                    val rawType = if (typeIdx >= 0) cursor.getInt(typeIdx) else CallLog.Calls.OUTGOING_TYPE
                    val callType = when (rawType) {
                        CallLog.Calls.INCOMING_TYPE -> "incoming"
                        CallLog.Calls.MISSED_TYPE -> "missed"
                        CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> "rejected"
                        else -> "outgoing"
                    }
                    val duration = if (durIdx >= 0) cursor.getInt(durIdx) else 0
                    val dateMs = if (dateIdx >= 0) cursor.getLong(dateIdx) else System.currentTimeMillis()
                    val acct = if (acctIdx >= 0) cursor.getString(acctIdx).orEmpty() else ""
                    val simSlot = resolveSimSlotForAccount(acct, slotByAccountId)
                    val id = if (idIdx >= 0) "log-${cursor.getString(idIdx)}" else "log-$dateMs-$number"
                    entries.add(
                        CallLogEntry(
                            id = id,
                            number = number,
                            simSlot = simSlot,
                            callType = callType,
                            durationSec = duration,
                            timestampMs = dateMs,
                            timestamp = formatter.format(Date(dateMs))
                        )
                    )
                }
            }
        }
        return entries
    }

    @SuppressLint("MissingPermission")
    private fun buildSlotByAccountId(context: Context): Map<String, Int> {
        return runCatching {
            val sm = context.getSystemService(SubscriptionManager::class.java)
            val map = linkedMapOf<String, Int>()
            sm?.activeSubscriptionInfoList.orEmpty().forEach { info ->
                val slot = info.simSlotIndex
                val subKey = info.subscriptionId.toString()
                if (subKey.isNotEmpty()) {
                    map[subKey] = slot
                }
                val iccId = info.iccId.orEmpty().trim()
                if (iccId.isNotEmpty()) {
                    map[iccId] = slot
                }
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun resolveSimSlotForAccount(acct: String, slotByAccountId: Map<String, Int>): Int {
        val clean = acct.trim()
        if (clean.isEmpty() || slotByAccountId.isEmpty()) return 0
        slotByAccountId[clean]?.let { return it }
        // Match exact iccId or unambiguous longer token first, avoiding single-digit substring collisions
        return slotByAccountId.entries
            .filter { it.key.isNotEmpty() }
            .sortedByDescending { it.key.length }
            .firstOrNull { (key, _) ->
                if (key.length <= 2) {
                    clean.split(Regex("[^A-Za-z0-9]+")).any { it == key }
                } else {
                    clean.contains(key, ignoreCase = true)
                }
            }?.value ?: 0
    }
}

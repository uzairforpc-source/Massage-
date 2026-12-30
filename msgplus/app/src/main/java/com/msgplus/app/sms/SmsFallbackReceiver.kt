package com.msgplus.app.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.msgplus.app.MsgPlusApp
import com.msgplus.app.util.DefaultSmsHelper

/**
 * Fallback receiver when Msg+ is NOT yet set as the default SMS app.
 * Immediately exits when Msg+ IS the default app so messages never double-notify.
 */
class SmsFallbackReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (DefaultSmsHelper.isDefaultSmsApp(context)) return

        val app = context.applicationContext as? MsgPlusApp ?: return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (parts.isNullOrEmpty()) return

        val subId = intent.getIntExtra("subscription", intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1))
        val grouped = LinkedHashMap<String, Pair<StringBuilder, Long>>()
        for (sms in parts) {
            val addr = sms.displayOriginatingAddress ?: sms.originatingAddress ?: continue
            val ts = sms.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
            val existing = grouped[addr]
            if (existing == null) {
                grouped[addr] = StringBuilder(sms.messageBody.orEmpty()) to ts
            } else {
                existing.first.append(sms.messageBody.orEmpty())
            }
        }
        if (grouped.isEmpty()) return

        val pending = goAsync()
        val remaining = java.util.concurrent.atomic.AtomicInteger(grouped.size)
        grouped.forEach { (addr, pair) ->
            app.repository.handleIncomingSms(
                address = addr,
                body = pair.first.toString(),
                timestampMs = pair.second,
                subscriptionId = subId,
                persistToSystemDb = false
            ) {
                if (remaining.decrementAndGet() <= 0) {
                    try {
                        pending.finish()
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }
}

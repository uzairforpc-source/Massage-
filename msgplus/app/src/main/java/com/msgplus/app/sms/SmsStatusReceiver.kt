package com.msgplus.app.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.msgplus.app.MsgPlusApp
import com.msgplus.app.model.SmsSendStatus
import com.msgplus.app.notify.NotificationEngine

class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? MsgPlusApp ?: return
        val messageId = intent.getLongExtra(NotificationEngine.EXTRA_MESSAGE_ID, -1L)
        if (messageId == -1L) return
        val address = intent.getStringExtra(NotificationEngine.EXTRA_ADDRESS).orEmpty()
        val body = intent.getStringExtra(NotificationEngine.EXTRA_BODY).orEmpty()
        val subId = intent.getIntExtra(NotificationEngine.EXTRA_SUB_ID, -1)

        when (intent.action) {
            ACTION_SMS_SENT -> {
                val status = if (resultCode == Activity.RESULT_OK) {
                    SmsSendStatus.SENT
                } else {
                    SmsSendStatus.FAILED
                }
                app.repository.updateMessageStatus(messageId, status, address, body, subId)
            }

            ACTION_SMS_DELIVERED -> {
                if (resultCode == Activity.RESULT_OK) {
                    app.repository.updateMessageStatus(messageId, SmsSendStatus.DELIVERED, address)
                }
            }
        }
    }

    companion object {
        const val ACTION_SMS_SENT = "com.msgplus.app.ACTION_SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.msgplus.app.ACTION_SMS_DELIVERED"
        const val EXTRA_PART_INDEX = "extra_part_index"
        const val EXTRA_PART_COUNT = "extra_part_count"
    }
}

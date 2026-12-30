package com.msgplus.app.notify

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.msgplus.app.MsgPlusApp

class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? MsgPlusApp ?: return
        val notifId = intent.getIntExtra(NotificationEngine.EXTRA_NOTIF_ID, -1)
        val address = intent.getStringExtra(NotificationEngine.EXTRA_ADDRESS).orEmpty()
        val threadKey = intent.getStringExtra(NotificationEngine.EXTRA_THREAD_KEY).orEmpty()

        when (intent.action) {
            NotificationEngine.ACTION_REPLY -> {
                val remoteInput = RemoteInput.getResultsFromIntent(intent)
                val replyText = remoteInput?.getCharSequence(NotificationEngine.KEY_TEXT_REPLY)?.toString()?.trim().orEmpty()
                if (address.isNotEmpty() && replyText.isNotEmpty()) {
                    val subId = intent.getIntExtra(NotificationEngine.EXTRA_SUB_ID, -1)
                    val simSlot = intent.getIntExtra(NotificationEngine.EXTRA_SIM_SLOT, 0)
                    val pending = goAsync()
                    app.repository.sendSmsAsync(address, replyText, subId, simSlot) {
                        if (threadKey.isNotEmpty()) app.repository.markThreadReadAsync(threadKey)
                        if (notifId > 0) NotificationManagerCompat.from(context).cancel(notifId)
                        pending.finish()
                    }
                }
            }

            NotificationEngine.ACTION_MARK_READ -> {
                if (threadKey.isNotEmpty()) {
                    val pending = goAsync()
                    app.repository.markThreadReadAsync(threadKey) {
                        if (notifId > 0) NotificationManagerCompat.from(context).cancel(notifId)
                        pending.finish()
                    }
                } else if (notifId > 0) {
                    NotificationManagerCompat.from(context).cancel(notifId)
                }
            }

            NotificationEngine.ACTION_COPY_OTP -> {
                val code = intent.getStringExtra(NotificationEngine.EXTRA_OTP_CODE).orEmpty()
                if (code.isNotEmpty()) {
                    copySensitiveText(context, "OTP Code", code)
                    Toast.makeText(context, "Copied $code", Toast.LENGTH_SHORT).show()
                }
                if (notifId > 0) NotificationManagerCompat.from(context).cancel(notifId)
            }

            NotificationEngine.ACTION_RETRY_SMS -> {
                val body = intent.getStringExtra(NotificationEngine.EXTRA_BODY).orEmpty()
                val subId = intent.getIntExtra(NotificationEngine.EXTRA_SUB_ID, -1)
                val msgId = intent.getLongExtra(NotificationEngine.EXTRA_MESSAGE_ID, -1L)
                if (address.isNotEmpty() && body.isNotEmpty()) {
                    val pending = goAsync()
                    app.repository.retrySmsAsync(msgId, address, body, subId) {
                        if (notifId > 0) NotificationManagerCompat.from(context).cancel(notifId)
                        pending.finish()
                    }
                }
            }

            NotificationEngine.ACTION_DISMISS -> {
                if (notifId > 0) NotificationManagerCompat.from(context).cancel(notifId)
            }
        }
    }

    companion object {
        fun copySensitiveText(context: Context, label: String, text: String) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            val clip = ClipData.newPlainText(label, text)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                clip.description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            cm.setPrimaryClip(clip)
        }
    }
}

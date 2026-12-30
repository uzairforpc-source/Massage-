package com.msgplus.app.sms

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import com.msgplus.app.MsgPlusApp
import com.msgplus.app.util.ThreadKeyHelper

/**
 * Required by Android Default SMS Role to support "Reply with Message" on incoming calls.
 */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            val recipient = ThreadKeyHelper.extractUriRecipient(intent.dataString)
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            val app = applicationContext as? MsgPlusApp
            if (app != null && recipient.isNotEmpty() && text.isNotEmpty()) {
                app.repository.sendSmsAsync(recipient, text) {
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}

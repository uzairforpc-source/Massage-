package com.msgplus.app.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.msgplus.app.MainActivity
import com.msgplus.app.R
import com.msgplus.app.model.DetectedOtp
import com.msgplus.app.model.SmsTonePreset
import com.msgplus.app.util.SmsReplyFormatter
import com.msgplus.app.util.ThreadKeyHelper
import kotlin.math.abs

object NotificationEngine {

    const val CHANNEL_OTP = "msg_otp"
    const val CHANNEL_LOCKED = "msg_locked"
    const val CHANNEL_FAILED = "msg_failed"

    const val KEY_TEXT_REPLY = "key_text_reply"
    const val EXTRA_ADDRESS = "extra_address"
    const val EXTRA_THREAD_KEY = "extra_thread_key"
    const val EXTRA_SIM_SLOT = "extra_sim_slot"
    const val EXTRA_SUB_ID = "extra_sub_id"
    const val EXTRA_OTP_CODE = "extra_otp_code"
    const val EXTRA_LOCKED = "extra_locked"
    const val EXTRA_NOTIF_ID = "extra_notif_id"
    const val EXTRA_BODY = "extra_body"
    const val EXTRA_MESSAGE_ID = "extra_message_id"

    const val ACTION_REPLY = "com.msgplus.app.ACTION_REPLY"
    const val ACTION_MARK_READ = "com.msgplus.app.ACTION_MARK_READ"
    const val ACTION_COPY_OTP = "com.msgplus.app.ACTION_COPY_OTP"
    const val ACTION_RETRY_SMS = "com.msgplus.app.ACTION_RETRY_SMS"
    const val ACTION_DISMISS = "com.msgplus.app.ACTION_DISMISS"

    private const val GROUP_SMS = "com.msgplus.app.SMS_GROUP"

    private var previewPlayer: MediaPlayer? = null

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val channels = listOf(
            NotificationChannel(
                SmsTonePreset.GLASS.channelId,
                context.getString(R.string.channel_sms_glass),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
                setSound(rawUri(context, R.raw.msg_sms_glass), audioAttrs)
            },
            NotificationChannel(
                SmsTonePreset.DROPLET.channelId,
                context.getString(R.string.channel_sms_droplet),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
                setSound(rawUri(context, R.raw.msg_sms_droplet), audioAttrs)
            },
            NotificationChannel(
                SmsTonePreset.TRI_TONE.channelId,
                context.getString(R.string.channel_sms_tritone),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
                setSound(rawUri(context, R.raw.msg_sms_tritone), audioAttrs)
            },
            NotificationChannel(
                SmsTonePreset.SYSTEM_DEFAULT.channelId,
                context.getString(R.string.channel_sms_default),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), audioAttrs)
            },
            NotificationChannel(
                SmsTonePreset.SILENT.channelId,
                context.getString(R.string.channel_sms_silent),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                enableVibration(false)
                setShowBadge(true)
                setSound(null, null)
            },
            NotificationChannel(
                CHANNEL_OTP,
                context.getString(R.string.channel_otp),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
                setSound(rawUri(context, R.raw.msg_sms_glass), audioAttrs)
            },
            NotificationChannel(
                CHANNEL_LOCKED,
                context.getString(R.string.channel_locked),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                setShowBadge(true)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
                setSound(rawUri(context, R.raw.msg_sms_droplet), audioAttrs)
            },
            NotificationChannel(
                CHANNEL_FAILED,
                context.getString(R.string.channel_failed),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                setShowBadge(true)
            }
        )
        nm.createNotificationChannels(channels)
    }

    private fun rawUri(context: Context, resId: Int): Uri =
        Uri.parse("android.resource://${context.packageName}/$resId")

    fun notificationIdForThread(threadKey: String): Int =
        10_000 + abs(threadKey.hashCode() % 80_000)

    private fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun showIncomingSms(
        context: Context,
        senderDisplay: String,
        senderAddress: String,
        body: String,
        simSlot: Int,
        subscriptionId: Int,
        tonePreset: SmsTonePreset,
        otp: DetectedOtp?,
        isLocked: Boolean
    ) {
        if (!canPost(context)) return
        ensureChannels(context)

        val threadKey = ThreadKeyHelper.threadMatchKey(senderAddress)
        val notifId = if (isLocked) 9_999 else notificationIdForThread(threadKey)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_ADDRESS, if (isLocked) "" else senderAddress)
            putExtra(EXTRA_LOCKED, isLocked)
        }
        val openPending = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (isLocked) {
            val notif = NotificationCompat.Builder(context, CHANNEL_LOCKED)
                .setSmallIcon(R.drawable.ic_stat_msg)
                .setColor(0xFF007AFF.toInt())
                .setContentTitle("Locked Chat")
                .setContentText("New message")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(openPending)
                .build()
            safeNotify(context, notifId, notif)
            return
        }

        val channelId = if (otp != null) CHANNEL_OTP else tonePreset.channelId
        val cleanPreview = SmsReplyFormatter.plainPreviewText(body)

        val markReadIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = ACTION_MARK_READ
            putExtra(EXTRA_ADDRESS, senderAddress)
            putExtra(EXTRA_THREAD_KEY, threadKey)
            putExtra(EXTRA_NOTIF_ID, notifId)
        }
        val markReadPending = PendingIntent.getBroadcast(
            context,
            notifId + 1,
            markReadIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val replyIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = ACTION_REPLY
            putExtra(EXTRA_ADDRESS, senderAddress)
            putExtra(EXTRA_THREAD_KEY, threadKey)
            putExtra(EXTRA_SIM_SLOT, simSlot)
            putExtra(EXTRA_SUB_ID, subscriptionId)
            putExtra(EXTRA_NOTIF_ID, notifId)
        }
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPending = PendingIntent.getBroadcast(
            context,
            notifId + 2,
            replyIntent,
            replyFlags
        )
        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Reply")
            .build()
        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_stat_msg,
            "Reply",
            replyPending
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .build()

        val me = Person.Builder().setName("You").build()
        val sender = Person.Builder().setName(senderDisplay).build()
        val messagingStyle = NotificationCompat.MessagingStyle(me)
            .setConversationTitle(senderDisplay)
            .addMessage(cleanPreview, System.currentTimeMillis(), sender)

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_msg)
            .setColor(0xFF007AFF.toInt())
            .setStyle(messagingStyle)
            .setContentTitle(
                if (otp != null) "${otp.brand} Code: ${otp.code}" else senderDisplay
            )
            .setContentText(cleanPreview)
            .setSubText("SIM ${simSlot + 1}")
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(
                if (tonePreset == SmsTonePreset.SILENT && otp == null) {
                    NotificationCompat.PRIORITY_LOW
                } else {
                    NotificationCompat.PRIORITY_HIGH
                }
            )
            .setAutoCancel(true)
            .setGroup(GROUP_SMS)
            .setContentIntent(openPending)
            .addAction(replyAction)
            .addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_stat_msg,
                    "Mark as read",
                    markReadPending
                )
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                    .build()
            )

        if (otp != null) {
            val copyIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = ACTION_COPY_OTP
                putExtra(EXTRA_OTP_CODE, otp.code)
                putExtra(EXTRA_NOTIF_ID, notifId)
            }
            val copyPending = PendingIntent.getBroadcast(
                context,
                notifId + 3,
                copyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Copy ${otp.code}", copyPending)
        }

        safeNotify(context, notifId, builder.build())
    }

    fun showSmsFailed(
        context: Context,
        address: String,
        body: String,
        subscriptionId: Int,
        messageId: Long
    ) {
        if (!canPost(context)) return
        ensureChannels(context)
        val notifId = 90_000 + abs(messageId.toInt() % 5_000)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_ADDRESS, address)
        }
        val openPending = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val retryIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = ACTION_RETRY_SMS
            putExtra(EXTRA_ADDRESS, address)
            putExtra(EXTRA_BODY, body)
            putExtra(EXTRA_SUB_ID, subscriptionId)
            putExtra(EXTRA_MESSAGE_ID, messageId)
            putExtra(EXTRA_NOTIF_ID, notifId)
        }
        val retryPending = PendingIntent.getBroadcast(
            context,
            notifId + 1,
            retryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_FAILED)
            .setSmallIcon(R.drawable.ic_stat_msg)
            .setColor(0xFFD93025.toInt())
            .setContentTitle("Message not sent")
            .setContentText("Failed to send to $address. Tap to retry.")
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, "Retry", retryPending)
            .build()
        safeNotify(context, notifId, notif)
    }

    fun clearForThread(context: Context, threadKey: String) {
        if (threadKey.isEmpty()) return
        NotificationManagerCompat.from(context).cancel(notificationIdForThread(threadKey))
    }

    fun clearLockedNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(9_999)
    }

    fun sendTestNotification(context: Context, tonePreset: SmsTonePreset) {
        showIncomingSms(
            context = context,
            senderDisplay = "Msg+",
            senderAddress = "Msg+",
            body = "Notifications are working smoothly with ${tonePreset.label}! 😊",
            simSlot = 0,
            subscriptionId = -1,
            tonePreset = tonePreset,
            otp = null,
            isLocked = false
        )
    }

    fun previewTone(context: Context, preset: SmsTonePreset) {
        stopPreview()
        if (preset == SmsTonePreset.SILENT) return
        try {
            val uri = when (preset) {
                SmsTonePreset.GLASS -> rawUri(context, R.raw.msg_sms_glass)
                SmsTonePreset.DROPLET -> rawUri(context, R.raw.msg_sms_droplet)
                SmsTonePreset.TRI_TONE -> rawUri(context, R.raw.msg_sms_tritone)
                SmsTonePreset.SYSTEM_DEFAULT -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                SmsTonePreset.SILENT -> return
            }
            previewPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setLegacyStreamType(AudioManager.STREAM_NOTIFICATION)
                        .build()
                )
                setDataSource(context, uri)
                setOnCompletionListener { stopPreview() }
                prepare()
                start()
            }
        } catch (_: Throwable) {
            stopPreview()
        }
    }

    fun stopPreview() {
        try {
            previewPlayer?.release()
        } catch (_: Throwable) {
        }
        previewPlayer = null
    }

    private fun safeNotify(context: Context, id: Int, notification: android.app.Notification) {
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
        }
    }
}

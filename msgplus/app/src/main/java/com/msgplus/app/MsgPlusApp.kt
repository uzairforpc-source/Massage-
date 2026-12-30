package com.msgplus.app

import android.app.Application
import com.msgplus.app.data.MsgPreferences
import com.msgplus.app.data.SmsRepository
import com.msgplus.app.emoji.WhatsAppEmojiStore
import com.msgplus.app.notify.NotificationEngine

class MsgPlusApp : Application() {
    lateinit var preferences: MsgPreferences
        private set

    lateinit var repository: SmsRepository
        private set

    lateinit var emojiStore: WhatsAppEmojiStore
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = MsgPreferences(this)
        repository = SmsRepository(this, preferences)
        emojiStore = WhatsAppEmojiStore(this)
        NotificationEngine.ensureChannels(this)
        emojiStore.prepareAsync()
        repository.registerObserverIfPermitted()
    }
}

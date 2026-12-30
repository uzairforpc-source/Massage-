package com.msgplus.app.model

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable

enum class SmsDirection {
    IN,
    OUT
}

enum class SmsSendStatus {
    SENDING,
    SENT,
    DELIVERED,
    FAILED
}

data class SmsMessage(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val direction: SmsDirection,
    val timestampMs: Long,
    val simSlot: Int = 0,
    val subscriptionId: Int = -1,
    val status: SmsSendStatus = SmsSendStatus.SENT,
    val read: Boolean = true,
    val localTag: String? = null
)

data class SmsThread(
    val threadKey: String,
    val address: String,
    val displayName: String,
    val latest: SmsMessage,
    val unreadCount: Int,
    val messageCount: Int,
    val isPinned: Boolean,
    val isLocked: Boolean,
    val isBlocked: Boolean,
    val hasOtp: Boolean
)

data class ContactItem(
    val id: String,
    val name: String,
    val phone: String
)

data class SimInfo(
    val slotIndex: Int,
    val subscriptionId: Int,
    val label: String,
    val carrier: String
)

data class DetectedOtp(
    val id: String,
    val code: String,
    val brand: String,
    val sender: String,
    val timestampMs: Long,
    val copiedAutomatically: Boolean
)

data class ParsedQuotedSms(
    val quote: String,
    val reply: String
)

enum class AppThemeMode(val key: String, val label: String) {
    SYSTEM("system", "System (Auto)"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromKey(key: String?): AppThemeMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class AppAccentTheme(
    val key: String,
    val label: String,
    val color: Color,
    val deepColor: Color
) {
    OCEAN_BLUE("blue", "Ocean Blue", Color(0xFF007AFF), Color(0xFF0052C2)),
    GREEN("green", "Classic Green", Color(0xFF2EC75C), Color(0xFF147D3D)),
    EMERALD("emerald", "Emerald Mint", Color(0xFF0FB08F), Color(0xFF08705C)),
    SKY("sky", "Sky Azure", Color(0xFF14A3F0), Color(0xFF0A6EAD)),
    INDIGO("indigo", "Royal Indigo", Color(0xFF5752DB), Color(0xFF3833A8)),
    VIOLET("violet", "Midnight Violet", Color(0xFF944FE0), Color(0xFF612EA3)),
    TEAL("teal", "Teal Lagoon", Color(0xFF0F94A3), Color(0xFF0A6675)),
    ROSE("rose", "Crimson Rose", Color(0xFFE63866), Color(0xFFA81F47)),
    CORAL("coral", "Coral Sunset", Color(0xFFF56B47), Color(0xFFBD4229)),
    AMBER("amber", "Amber Gold", Color(0xFFEBA314), Color(0xFFAD700A)),
    COPPER("copper", "Warm Copper", Color(0xFFC2703D), Color(0xFF854724)),
    SLATE("slate", "Slate Graphite", Color(0xFF576B8A), Color(0xFF334259));

    val softTint: Color get() = color.copy(alpha = 0.14f)

    companion object {
        fun fromKey(key: String?): AppAccentTheme =
            entries.firstOrNull { it.key == key } ?: OCEAN_BLUE
    }
}

enum class SmsTonePreset(val key: String, val label: String, val channelId: String) {
    GLASS("glass", "Glass Chime", "msg_sms_glass"),
    DROPLET("droplet", "Droplet", "msg_sms_droplet"),
    TRI_TONE("tritone", "Tri-Tone", "msg_sms_tritone"),
    SYSTEM_DEFAULT("system_default", "Phone Default", "msg_sms_default"),
    SILENT("silent", "Silent", "msg_sms_silent");

    companion object {
        fun fromKey(key: String?): SmsTonePreset =
            entries.firstOrNull { it.key == key } ?: GLASS
    }
}

@Serializable
data class EmojiSkinVariant(
    val e: String,
    val x: Int,
    val y: Int
)

@Serializable
data class EmojiEntry(
    val e: String,
    val c: Int,
    val x: Int,
    val y: Int,
    val k: String,
    val s: List<EmojiSkinVariant>? = null
)

enum class EmojiCategory(val id: Int, val title: String) {
    RECENT(0, "Frequently used"),
    SMILEYS_AND_PEOPLE(1, "Smileys & people"),
    ANIMALS_AND_NATURE(2, "Animals & nature"),
    FOOD_AND_DRINK(3, "Food & drink"),
    ACTIVITY(4, "Activity"),
    TRAVEL_AND_PLACES(5, "Travel & places"),
    OBJECTS(6, "Objects"),
    SYMBOLS(7, "Symbols"),
    FLAGS(8, "Flags")
}

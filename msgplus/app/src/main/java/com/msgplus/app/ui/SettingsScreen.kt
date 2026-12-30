package com.msgplus.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.msgplus.app.BuildConfig
import com.msgplus.app.data.MsgSettingsState
import com.msgplus.app.model.AppAccentTheme
import com.msgplus.app.model.AppThemeMode
import com.msgplus.app.model.SmsTonePreset
import com.msgplus.app.notify.NotificationEngine

@Composable
fun SettingsScreen(
    settings: MsgSettingsState,
    isDefaultSms: Boolean,
    hasNotificationPermission: Boolean,
    onBack: () -> Unit,
    onRequestDefaultSms: () -> Unit,
    onRequestNotifications: () -> Unit,
    onSetThemeMode: (AppThemeMode) -> Unit,
    onSetAccentTheme: (AppAccentTheme) -> Unit,
    onSetSmsTone: (SmsTonePreset) -> Unit,
    onSetAutoCopyOtp: (Boolean) -> Unit,
    onSetShowNotifications: (Boolean) -> Unit,
    onUnblock: (String) -> Unit
) {
    val palette = LocalMsgPalette.current
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surfaceAlt)
            .statusBarsPadding()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surface)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = palette.textPrimary)
            }
            Text(
                "Settings",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary
            )
        }
        HorizontalDivider(color = palette.divider)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Default SMS App Card
            SettingsCard(title = "Default SMS App", icon = Icons.Outlined.Sms) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (isDefaultSms) "Msg+ is your default SMS app" else "Not set as default",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = palette.textPrimary
                        )
                        Text(
                            if (isDefaultSms) {
                                "Full read, write, delete, and delivery tracking active."
                            } else {
                                "Set Msg+ as default to send replies, mark read, and delete threads."
                            },
                            fontSize = 12.sp,
                            color = palette.textSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onRequestDefaultSms,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isDefaultSms) palette.accentSoft else palette.accent
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (isDefaultSms) "Default SMS Enabled" else "Make Msg+ Default",
                        color = if (isDefaultSms) palette.accentDeep else Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 2. Appearance & 12 Themes
            SettingsCard(title = "Appearance & Themes", icon = Icons.Outlined.Palette) {
                Text("Theme Mode", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textSecondary)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.surfaceAlt)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AppThemeMode.entries.forEach { mode ->
                        val selected = settings.themeMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) palette.accent else Color.Transparent)
                                .clickable { onSetThemeMode(mode) }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when (mode) {
                                    AppThemeMode.SYSTEM -> "Auto"
                                    AppThemeMode.LIGHT -> "Light"
                                    AppThemeMode.DARK -> "Dark"
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) Color.White else palette.textPrimary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Accent Color", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textSecondary)
                    Text(settings.accentTheme.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
                }
                Spacer(modifier = Modifier.height(10.dp))

                val themeRows = AppAccentTheme.entries.chunked(6)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    themeRows.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            row.forEach { theme ->
                                val selected = settings.accentTheme == theme
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(theme.color)
                                        .border(
                                            width = if (selected) 3.dp else 0.dp,
                                            color = if (selected) palette.textPrimary else Color.Transparent,
                                            shape = CircleShape
                                        )
                                        .clickable { onSetAccentTheme(theme) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = theme.label,
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Notifications & Tones
            SettingsCard(title = "Notifications & Tones", icon = Icons.Outlined.NotificationsActive) {
                if (!hasNotificationPermission) {
                    Button(
                        onClick = onRequestNotifications,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Allow Notifications", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                ToggleRow(
                    title = "Message Notifications",
                    subtitle = "Inline reply, OTP copy & locked privacy alerts",
                    checked = settings.showNotifications,
                    onCheckedChange = onSetShowNotifications
                )
                HorizontalDivider(color = palette.divider, modifier = Modifier.padding(vertical = 8.dp))
                ToggleRow(
                    title = "Auto-Copy OTP Codes",
                    subtitle = "Copy incoming banking & wallet verification codes automatically",
                    checked = settings.autoCopyOtp,
                    onCheckedChange = onSetAutoCopyOtp
                )
                HorizontalDivider(color = palette.divider, modifier = Modifier.padding(vertical = 8.dp))

                Text("SMS Sound", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textSecondary)
                Spacer(modifier = Modifier.height(6.dp))
                SmsTonePreset.entries.forEach { preset ->
                    val selected = settings.smsTonePreset == preset
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) palette.accentSoft else Color.Transparent)
                            .clickable {
                                onSetSmsTone(preset)
                                NotificationEngine.previewTone(context, preset)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            preset.label,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) palette.accentDeep else palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        if (preset != SmsTonePreset.SILENT) {
                            IconButton(
                                onClick = { NotificationEngine.previewTone(context, preset) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = "Preview", tint = palette.accent, modifier = Modifier.size(20.dp))
                            }
                        }
                        if (selected) {
                            Icon(Icons.Filled.Check, contentDescription = "Selected", tint = palette.accent, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { NotificationEngine.sendTestNotification(context, settings.smsTonePreset) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Send Test Notification", color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            }

            // 4. Locked Chats Info
            SettingsCard(title = "Locked Chats", icon = Icons.Outlined.Lock) {
                Text(
                    "Long-press any conversation in your inbox and tap Lock Chat. Pull firmly downward from the top of the inbox to reveal Locked Chats protected by your fingerprint, face, or device PIN.",
                    fontSize = 13.sp,
                    color = palette.textSecondary,
                    lineHeight = 19.sp
                )
                if (settings.lockedKeys.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "${settings.lockedKeys.size} locked chat${if (settings.lockedKeys.size == 1) "" else "s"}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accent
                    )
                }
            }

            // 5. Blocked Senders
            SettingsCard(title = "Blocked Senders", icon = Icons.Outlined.Block) {
                if (settings.blockedKeys.isEmpty()) {
                    Text("No blocked senders.", fontSize = 13.sp, color = palette.textSecondary)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        settings.blockedKeys.forEach { key ->
                            val display = settings.blockedDisplayMap[key] ?: key
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(display, fontSize = 14.sp, color = palette.textPrimary, modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = { onUnblock(key) }, shape = RoundedCornerShape(10.dp)) {
                                    Text("Unblock", fontSize = 12.sp, color = palette.accent)
                                }
                            }
                        }
                    }
                }
            }

            // 6. About
            SettingsCard(title = "About Msg+", icon = Icons.Outlined.Info) {
                Text("Version ${BuildConfig.VERSION_NAME}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                Spacer(modifier = Modifier.height(2.dp))
                Text("Package: ${BuildConfig.APPLICATION_ID}", fontSize = 12.sp, color = palette.textSecondary)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "100% offline, non-root SMS client with bundled WhatsApp-style emojis (1,895+ base emojis & skin tones).",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    val palette = LocalMsgPalette.current
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = palette.card),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalMsgPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            Text(subtitle, fontSize = 12.sp, color = palette.textSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = palette.accent
            )
        )
    }
}

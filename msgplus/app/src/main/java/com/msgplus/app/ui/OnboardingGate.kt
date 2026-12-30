package com.msgplus.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.SimCard
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.msgplus.app.R

@Composable
fun OnboardingScreen(
    isDefaultSms: Boolean,
    hasSmsPermission: Boolean,
    hasContactsPermission: Boolean,
    hasPhonePermission: Boolean,
    hasNotificationPermission: Boolean,
    onRequestPermissions: () -> Unit,
    onRequestDefaultSms: () -> Unit,
    onContinue: () -> Unit
) {
    val palette = LocalMsgPalette.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface)
            .statusBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(24.dp))

        Image(
            painter = painterResource(id = R.drawable.ic_launcher_foreground),
            contentDescription = "Msg+",
            modifier = Modifier
                .size(104.dp)
                .clip(RoundedCornerShape(26.dp))
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "Welcome to Msg+",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Fast, private SMS messaging with WhatsApp-style emojis, smart OTP copy, biometric Locked Chats, and custom themes.",
            fontSize = 14.sp,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
            lineHeight = 20.sp
        )

        Spacer(modifier = Modifier.height(26.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = palette.surfaceAlt),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PermissionStatusRow(Icons.Outlined.Sms, "SMS Messages", "Read, send, and sync texts", hasSmsPermission)
                PermissionStatusRow(Icons.Outlined.Contacts, "Contacts", "Display names and autocomplete", hasContactsPermission)
                PermissionStatusRow(Icons.Outlined.SimCard, "Dual SIM", "Pick SIM 1 or SIM 2 when replying", hasPhonePermission)
                PermissionStatusRow(Icons.Outlined.NotificationsActive, "Notifications", "Inline reply & instant OTP alerts", hasNotificationPermission)
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        if (!hasSmsPermission || !hasNotificationPermission) {
            Button(
                onClick = onRequestPermissions,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text("Grant Permissions", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Color.White)
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        if (!isDefaultSms) {
            Button(
                onClick = onRequestDefaultSms,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (hasSmsPermission) palette.accent else palette.accentSoft
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text(
                    "Set Msg+ as Default SMS App",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = if (hasSmsPermission) Color.White else palette.accentDeep
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        TextButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
            Text(
                if (isDefaultSms && hasSmsPermission) "Open Messages" else "Continue to Msg+",
                color = palette.accent,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun PermissionStatusRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean
) {
    val palette = LocalMsgPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null, tint = palette.accent, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = palette.textPrimary)
            Text(subtitle, fontSize = 12.sp, color = palette.textSecondary)
        }
        if (granted) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = "Granted",
                tint = Color(0xFF16A34A),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

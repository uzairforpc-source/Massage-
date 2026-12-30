package com.msgplus.app.util

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

object BiometricAuthHelper {

    fun isDeviceSecured(context: Context): Boolean {
        val kg = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return kg?.isDeviceSecure == true
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String = "Locked Chats",
        subtitle: String = "Use fingerprint, face, or screen lock to continue",
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        if (!isDeviceSecured(activity)) {
            // No lock screen enrolled on the device; avoid trapping users out of their chats
            onResult(true, null)
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onResult(true, null)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                onResult(false, if (cancelled) null else errString.toString())
            }

            override fun onAuthenticationFailed() {
                // Keep prompt open for retry; do not dismiss
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)
        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bm = BiometricManager.from(activity)
            val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
            val canAuth = bm.canAuthenticate(authenticators)
            if (canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
                infoBuilder.setAllowedAuthenticators(authenticators)
            } else {
                infoBuilder.setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            }
        } else {
            @Suppress("DEPRECATION")
            infoBuilder.setDeviceCredentialAllowed(true)
        }

        try {
            prompt.authenticate(infoBuilder.build())
        } catch (t: Throwable) {
            onResult(false, t.localizedMessage ?: "Authentication unavailable.")
        }
    }
}

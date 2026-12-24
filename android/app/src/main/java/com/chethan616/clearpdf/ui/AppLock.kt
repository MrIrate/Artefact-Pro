package com.chethan616.clearpdf.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/**
 * App lock and locked notes (#187): Android's own prompt, a fingerprint or face, or the phone's PIN,
 * pattern or password. Nothing is stored by Artefact: the phone checks who it is.
 */
object AppLock {
    /** Whether the phone has a screen lock to check against (without one there's nothing to ask). */
    fun canLock(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /**
     * Asks [activity]'s user to prove it's them; [then] runs only when they do, [cancelled] when they
     * back out of the prompt (or it can't be shown).
     */
    fun ask(activity: Activity, title: String, cancelled: () -> Unit = {}, then: () -> Unit) {
        if (!canLock(activity)) return then()
        val prompt = BiometricPrompt.Builder(activity).setTitle(title).apply {
            if (Build.VERSION.SDK_INT >= 30) setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            else @Suppress("DEPRECATION") setDeviceCredentialAllowed(true)
        }.build()
        // (a phone that refuses the prompt outright mustn't take the app down with it)
        runCatching {
            prompt.authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = then()

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = cancelled()
            })
        }.onFailure { cancelled() }
    }

    /** The locked notes' ids, also read by the widgets (they show a locked note's title only). */
    fun lockedNotes(context: Context): Set<String> =
        context.getSharedPreferences("app", Context.MODE_PRIVATE).getStringSet("lockedNotes", emptySet()).orEmpty()
}

package org.cipherdeck.android.util

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object BiometricStore {
    private const val KEY_ALIAS = "cipherdeck_biometric_wrap_v1"
    private const val PREFS = "cipherdeck_biometric_prefs"

    fun isAvailable(context: Context): Boolean {
        val mgr = BiometricManager.from(context)
        return mgr.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    fun hasWrappedPassword(context: Context, vaultPath: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.contains("ct_$vaultPath") && prefs.contains("iv_$vaultPath")
    }

    fun clearWrappedPassword(context: Context, vaultPath: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("ct_$vaultPath")
            .remove("iv_$vaultPath")
            .apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    fun enrollPassword(
        activity: FragmentActivity,
        vaultPath: String,
        password: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val c = result.cryptoObject?.cipher ?: return onError("Missing crypto object")
                        val ct = c.doFinal(password.toByteArray(Charsets.UTF_8))
                        val iv = c.iv
                        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putString("ct_$vaultPath", Base64.encodeToString(ct, Base64.NO_WRAP))
                            .putString("iv_$vaultPath", Base64.encodeToString(iv, Base64.NO_WRAP))
                            .apply()
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        onError(errString.toString())
                    }
                },
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Enable Biometric Unlock")
                .setSubtitle("Authenticate to store your vault key in Android Keystore")
                .setNegativeButtonText("Cancel")
                .build()
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        } catch (e: Exception) {
            onError(e.message ?: "Biometric enrollment failed")
        }
    }

    fun unlockPassword(
        activity: FragmentActivity,
        vaultPath: String,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        try {
            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ctB64 = prefs.getString("ct_$vaultPath", null) ?: return onError("Not enrolled")
            val ivB64 = prefs.getString("iv_$vaultPath", null) ?: return onError("Not enrolled")
            val ct = Base64.decode(ctB64, Base64.NO_WRAP)
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val c = result.cryptoObject?.cipher ?: return onError("Missing crypto object")
                        val pw = String(c.doFinal(ct), Charsets.UTF_8)
                        onSuccess(pw)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        onError(errString.toString())
                    }
                },
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock CipherDeck")
                .setSubtitle("Authenticate to unlock your vault")
                .setNegativeButtonText("Use Password")
                .build()
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        } catch (e: Exception) {
            onError(e.message ?: "Biometric unlock failed")
        }
    }
}

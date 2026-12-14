package com.goodwy.dialer.helpers

import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.DialogInterface
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.goodwy.dialer.R
import java.util.WeakHashMap

object CallAuthenticator {
    private const val DEVICE_CREDENTIAL_REQUEST = 7921
    private data class CredentialResult(
        val onSuccess: () -> Unit,
        val onCancelled: () -> Unit
    )
    private val pendingCredentialResults = WeakHashMap<Activity, CredentialResult>()

    fun authenticate(
        activity: Activity,
        reason: String,
        onSuccess: () -> Unit,
        onCancelled: () -> Unit = {}
    ) {
        if (!activity.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            Toast.makeText(
                activity,
                R.string.call_authentication_device_not_secure,
                Toast.LENGTH_LONG
            ).show()
            onCancelled()
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !hasBiometricEnrollment(activity)) {
            launchDeviceCredential(activity, reason, onSuccess, onCancelled)
            return
        }

        showBiometricPrompt(activity, reason, onSuccess, onCancelled)
    }

    fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int): Boolean {
        if (requestCode != DEVICE_CREDENTIAL_REQUEST) return false
        val result = synchronized(pendingCredentialResults) {
            pendingCredentialResults.remove(activity)
        }
        if (resultCode == Activity.RESULT_OK) result?.onSuccess?.invoke()
        else result?.onCancelled?.invoke()
        return true
    }

    @Suppress("DEPRECATION")
    private fun hasBiometricEnrollment(context: Context): Boolean {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val manager = context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                manager.canAuthenticate(
                    android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
                ) == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                val manager = context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                manager.canAuthenticate() == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                val manager = context.getSystemService(Context.FINGERPRINT_SERVICE) as android.hardware.fingerprint.FingerprintManager
                manager.isHardwareDetected && manager.hasEnrolledFingerprints()
            }
            else -> false
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("NewApi")
    private fun showBiometricPrompt(
        activity: Activity,
        reason: String,
        onSuccess: () -> Unit,
        onCancelled: () -> Unit
    ) {
        val builder = BiometricPrompt.Builder(activity)
            .setTitle(activity.getString(R.string.call_authentication_title))
            .setSubtitle(reason)
        var isOpeningDeviceCredential = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setDeviceCredentialAllowed(true)
        } else {
            builder.setNegativeButton(
                activity.getString(R.string.call_authentication_use_device_credential),
                activity.mainExecutor
            ) { _: DialogInterface, _: Int ->
                isOpeningDeviceCredential = true
                launchDeviceCredential(activity, reason, onSuccess, onCancelled)
            }
        }

        builder.build().authenticate(
            CancellationSignal(),
            activity.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    onSuccess()
                }

                override fun onAuthenticationFailed() {
                    Toast.makeText(
                        activity,
                        R.string.call_authentication_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (isOpeningDeviceCredential) {
                        isOpeningDeviceCredential = false
                        return
                    }
                    if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                    ) {
                        Toast.makeText(
                            activity,
                            R.string.call_authentication_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    onCancelled()
                }
            }
        )
    }

    private fun launchDeviceCredential(
        activity: Activity,
        reason: String,
        onSuccess: () -> Unit,
        onCancelled: () -> Unit
    ) {
        val intent = activity.getSystemService(KeyguardManager::class.java)
            .createConfirmDeviceCredentialIntent(
                activity.getString(R.string.call_authentication_title),
                reason
            )
        if (intent == null) {
            Toast.makeText(
                activity,
                R.string.call_authentication_device_not_secure,
                Toast.LENGTH_LONG
            ).show()
            onCancelled()
            return
        }

        synchronized(pendingCredentialResults) {
            pendingCredentialResults[activity] = CredentialResult(onSuccess, onCancelled)
        }
        try {
            activity.startActivityForResult(intent, DEVICE_CREDENTIAL_REQUEST)
        } catch (exception: Exception) {
            synchronized(pendingCredentialResults) {
                pendingCredentialResults.remove(activity)
            }
            throw exception
        }
    }
}

package com.goodwy.dialer.activities

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.app.role.RoleManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.telecom.TelecomManager
import android.widget.Toast
import com.goodwy.commons.extensions.*
import com.goodwy.commons.helpers.IS_RIGHT_APP
import com.goodwy.commons.helpers.REQUEST_CODE_SET_DEFAULT_DIALER
import com.goodwy.dialer.BuildConfig
import com.goodwy.dialer.R
import com.goodwy.dialer.extensions.config
import com.goodwy.dialer.extensions.getHandleToUse
import com.goodwy.dialer.helpers.SHOW_RECENT_CALLS_ON_DIALPAD
import com.goodwy.commons.helpers.ensureBackgroundThread
import com.goodwy.dialer.helpers.CallAuthenticator
import com.goodwy.dialer.helpers.StealthCallPolicy
import androidx.core.net.toUri

class DialerActivity : SimpleActivity() {
    private var callNumber: Uri? = null
    private var outgoingAuthCheckInProgress = false
    private var outgoingAuthenticationSucceeded = false

    @SuppressLint("SourceLockedOrientationActivity")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.O) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        if (intent.action == Intent.ACTION_CALL && intent.data != null) {
            callNumber = intent.data

            // make sure Simple Dialer is the default Phone app before initiating an outgoing call
            if (!isDefaultDialer()) {
                launchSetDefaultDialerIntent()
            } else {
                val key = intent.getStringExtra(IS_RIGHT_APP) ?: ""
                if (config.blockCallFromAnotherApp && key != BuildConfig.RIGHT_APP_KEY) {
                    val number = Uri.decode(intent.dataString).substringAfter("tel:")
                    Intent(Intent.ACTION_DIAL).apply {
                        data = Uri.fromParts("tel", number, null)
                        putExtra(SHOW_RECENT_CALLS_ON_DIALPAD, true)
                        launchActivityIntent(this)
                    }
                } else initOutgoingCall()
            }
        } else {
            toast(R.string.unknown_error_occurred)
            finish()
        }
    }

    @SuppressLint("MissingPermission")
    private fun initOutgoingCall() {
        try {
            val number = callNumber?.schemeSpecificPart.orEmpty()
            if (isNumberBlocked(number, getBlockedNumbers())) {
                toast(R.string.calling_blocked_number)
                finish()
                return
            }

            if (outgoingAuthCheckInProgress) return
            outgoingAuthCheckInProgress = true
            ensureBackgroundThread {
                try {
                    val requiresAuthentication =
                        StealthCallPolicy.requiresOutgoingAuthentication(this, number)
                    runOnUiThread {
                        if (isFinishing) return@runOnUiThread
                        outgoingAuthCheckInProgress = false
                        if (requiresAuthentication) {
                            CallAuthenticator.authenticate(
                                this,
                                getString(R.string.call_authentication_outgoing),
                                onSuccess = {
                                    outgoingAuthenticationSucceeded = true
                                    placeOutgoingCall()
                                },
                                onCancelled = { finish() }
                            )
                        } else {
                            placeOutgoingCall()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        config.lastError = "DialerActivity: $e"
                        showErrorToast(e)
                        finish()
                    }
                }
            }
        } catch (e: Exception) {
            showErrorToast(e)
            finish()
        }
    }

    @SuppressLint("MissingPermission")
    private fun placeOutgoingCall() {
        try {
            getHandleToUse(intent, callNumber.toString()) { handle ->
                if (handle != null) {
                    if (
                        outgoingAuthenticationSucceeded &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        getSystemService(RoleManager::class.java)
                            .isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION)
                    ) {
                        StealthCallPolicy.authorizeOutgoingCallOnce(
                            this,
                            callNumber?.schemeSpecificPart
                        )
                    }
                    Bundle().apply {
                        putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                        putBoolean(TelecomManager.EXTRA_START_CALL_WITH_VIDEO_STATE, false)
                        putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, false)
                        telecomManager.placeCall(callNumber, this)
                    }
                }
                finish()
            }
        } catch (e: Exception) {
            if (outgoingAuthenticationSucceeded) {
                StealthCallPolicy.consumeOutgoingCallAuthorization(
                    this,
                    callNumber?.schemeSpecificPart
                )
            }
            showErrorToast(e)
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (CallAuthenticator.onActivityResult(this, requestCode, resultCode)) {
            if (resultCode != RESULT_OK) finish()
            return
        }
        if (requestCode == REQUEST_CODE_SET_DEFAULT_DIALER) {
            if (!isDefaultDialer()) {
                try {
                    hideKeyboard()
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = "package:$packageName".toUri()
                        startActivity(this)
                    }
                    toast(R.string.default_phone_app_prompt, Toast.LENGTH_LONG)
                } catch (ignored: Exception) {
                }
                finish()
            } else {
                initOutgoingCall()
            }
        }
    }
}

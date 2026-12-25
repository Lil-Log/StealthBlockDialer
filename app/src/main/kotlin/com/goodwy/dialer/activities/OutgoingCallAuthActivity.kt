package com.goodwy.dialer.activities

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.telecom.PhoneAccountHandle
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import com.goodwy.dialer.R
import com.goodwy.dialer.helpers.CallAuthenticator
import com.goodwy.dialer.helpers.StealthCallPolicy

class OutgoingCallAuthActivity : Activity() {
    private var number: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        number = intent.getStringExtra(EXTRA_NUMBER)
        val targetNumber = number
        if (targetNumber.isNullOrBlank()) {
            finish()
            return
        }

        setContentView(
            TextView(this).apply {
                text = getString(R.string.external_call_auth_waiting)
                gravity = Gravity.CENTER
                setPadding(32, 32, 32, 32)
            }
        )
        CallAuthenticator.authenticate(
            activity = this,
            reason = getString(R.string.call_authentication_outgoing),
            onSuccess = { placeAuthenticatedCall(targetNumber) },
            onCancelled = { finish() }
        )
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (CallAuthenticator.onActivityResult(this, requestCode, resultCode) &&
            resultCode != RESULT_OK
        ) {
            finish()
        }
    }

    private fun placeAuthenticatedCall(targetNumber: String) {
        try {
            val account = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_PHONE_ACCOUNT, PhoneAccountHandle::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_PHONE_ACCOUNT)
            }
            val extras = Bundle().apply {
                account?.let {
                    putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it)
                }
                putBoolean(TelecomManager.EXTRA_START_CALL_WITH_VIDEO_STATE, false)
                putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, false)
            }
            StealthCallPolicy.authorizeOutgoingCallOnce(this, targetNumber)
            getSystemService(TelecomManager::class.java).placeCall(
                Uri.fromParts("tel", targetNumber, null),
                extras
            )
        } catch (exception: Exception) {
            StealthCallPolicy.consumeOutgoingCallAuthorization(this, targetNumber)
            Toast.makeText(this, R.string.external_call_auth_failed, Toast.LENGTH_LONG).show()
        } finally {
            finish()
        }
    }

    companion object {
        const val EXTRA_NUMBER = "external_call_auth_number"
        const val EXTRA_PHONE_ACCOUNT = "external_call_auth_phone_account"
    }
}

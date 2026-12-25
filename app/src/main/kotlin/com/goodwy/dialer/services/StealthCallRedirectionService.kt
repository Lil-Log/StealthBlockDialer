package com.goodwy.dialer.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.net.Uri
import android.os.Build
import android.telecom.CallRedirectionService
import android.telecom.PhoneAccountHandle
import android.util.Log
import androidx.core.app.NotificationCompat
import com.goodwy.dialer.R
import com.goodwy.dialer.activities.OutgoingCallAuthActivity
import com.goodwy.dialer.helpers.StealthCallPolicy

class StealthCallRedirectionService : CallRedirectionService() {
    override fun onPlaceCall(
        handle: Uri,
        initialPhoneAccount: PhoneAccountHandle?,
        allowInteractiveResponse: Boolean
    ) {
        val number = handle.schemeSpecificPart.orEmpty()
        if (number.isBlank() || StealthCallPolicy.consumeOutgoingCallAuthorization(this, number)) {
            placeCallUnmodified()
            return
        }

        try {
            if (StealthCallPolicy.requiresOutgoingAuthentication(this, number)) {
                cancelCall()
                showAuthenticationNotification(number, initialPhoneAccount)
            } else {
                placeCallUnmodified()
            }
        } catch (exception: Exception) {
            Log.e(TAG, "외부 앱 발신 인증을 확인하지 못했습니다", exception)
            cancelCall()
            showAuthenticationNotification(number, initialPhoneAccount)
        }
    }

    private fun showAuthenticationNotification(number: String, account: PhoneAccountHandle?) {
        try {
            val notificationManager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                notificationManager.getNotificationChannel(CHANNEL_ID) == null
            ) {
                notificationManager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.external_call_auth_channel),
                        NotificationManager.IMPORTANCE_HIGH
                    )
                )
            }

            val authIntent = android.content.Intent(this, OutgoingCallAuthActivity::class.java).apply {
                putExtra(OutgoingCallAuthActivity.EXTRA_NUMBER, number)
                putExtra(OutgoingCallAuthActivity.EXTRA_PHONE_ACCOUNT, account)
                flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                number.hashCode(),
                authIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_call_missed_vector)
                .setContentTitle(getString(R.string.external_call_auth_title))
                .setContentText(getString(R.string.external_call_auth_message, number))
                .setCategory(Notification.CATEGORY_CALL)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()

            notificationManager.notify(number.hashCode(), notification)
        } catch (exception: Exception) {
            Log.e(TAG, "발신 인증 알림을 표시하지 못했습니다", exception)
        }
    }

    companion object {
        private const val TAG = "StealthCallRedirect"
        private const val CHANNEL_ID = "stealth_outgoing_auth"
    }
}

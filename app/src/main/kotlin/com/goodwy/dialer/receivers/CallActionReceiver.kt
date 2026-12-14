package com.goodwy.dialer.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.goodwy.dialer.activities.CallActivity
import com.goodwy.dialer.extensions.audioManager
import com.goodwy.dialer.extensions.config
import com.goodwy.dialer.helpers.ACCEPT_CALL
import com.goodwy.dialer.helpers.CallManager
import com.goodwy.dialer.helpers.CallNotificationManager
import com.goodwy.dialer.helpers.DECLINE_CALL
import com.goodwy.dialer.helpers.MICROPHONE_CALL
import com.goodwy.dialer.helpers.SPEAKER_CALL
import com.goodwy.dialer.helpers.StealthCallPolicy

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            DECLINE_CALL -> CallManager.reject()
            ACCEPT_CALL -> {
                val currentCall = CallManager.getPrimaryCall()
                if (
                    currentCall != null &&
                    (CallManager.isStealthCall(currentCall) ||
                        StealthCallPolicy.isActiveStealthNumber(
                            context,
                            StealthCallPolicy.numberForCall(currentCall)
                        ))
                ) {
                    return
                }

                val requiresAuthentication =
                    currentCall != null &&
                        StealthCallPolicy.requiresIncomingAuthentication(context, currentCall)
                if (!context.config.keepCallsInPopUp || requiresAuthentication) {
                    val callActivityIntent = CallActivity.getStartIntent(context)
                    if (requiresAuthentication) {
                        callActivityIntent.putExtra(CallActivity.EXTRA_AUTHENTICATE_ON_OPEN, true)
                    }
                    context.startActivity(callActivityIntent)
                }
                if (requiresAuthentication) return

                CallManager.accept()
                if (context.config.keepCallsInPopUp && context.config.turnOnSpeakerInPopup) {
                    CallManager.toggleSpeakerRoute(true)
                }
            }

            MICROPHONE_CALL -> {
                val newMuteState = !CallManager.isMicrophoneMuted
                CallManager.isMicrophoneMuted = newMuteState

                // Apply status to service and audio manager
                CallManager.inCallService?.setMuted(newMuteState)
                context.audioManager.isMicrophoneMute = newMuteState

                CallNotificationManager(context).updateNotification()
            }

            SPEAKER_CALL -> {
//                val callManager = CallManager
//                val currentRoute = callManager.getCallAudioRoute()
//                val newRoute = if (currentRoute == AudioRoute.SPEAKER) {
//                    CallAudioState.ROUTE_WIRED_OR_EARPIECE
//                } else {
//                    CallAudioState.ROUTE_SPEAKER
//                }
//                callManager.setAudioRoute(newRoute)
//                CallNotificationManager(context).updateNotification()

                CallManager.toggleSpeakerRoute()
                CallNotificationManager(context).updateNotification()
            }
        }
    }
}

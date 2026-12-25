package com.goodwy.dialer.helpers

import android.content.Context
import android.telecom.Call
import android.telephony.PhoneNumberUtils
import android.util.Log
import com.goodwy.commons.extensions.baseConfig
import com.goodwy.commons.extensions.getMyContactsCursor
import com.goodwy.commons.helpers.ContactLookupResult
import com.goodwy.commons.helpers.SimpleContactsHelper

object StealthCallPolicy {
    private const val TAG = "StealthCallPolicy"
    private const val AUTHORIZATION_PREFS = "stealth_outgoing_authorizations"
    private const val AUTHORIZATION_WINDOW_MS = 30_000L

    fun normalizedNumber(number: String?): String =
        number?.let { PhoneNumberUtils.normalizeNumber(it) }.orEmpty()

    fun isActiveStealthNumber(context: Context, number: String?): Boolean {
        val normalized = normalizedNumber(number)
        if (normalized.isBlank()) return false
        return try {
            StealthBlockedNumbersRepository.isActive(context, normalized)
        } catch (exception: Exception) {
            Log.e(TAG, "스텔스 차단 일정을 확인하지 못했습니다", exception)
            context.baseConfig.lastError = "스텔스 차단 일정 확인 실패: $exception"
            true
        }
    }

    fun isRegisteredStealthNumber(context: Context, number: String?): Boolean {
        val normalized = normalizedNumber(number)
        if (normalized.isBlank()) return false
        return try {
            StealthBlockedNumbersRepository.isRegistered(context, normalized)
        } catch (exception: Exception) {
            Log.e(TAG, "스텔스 차단 목록을 확인하지 못했습니다", exception)
            context.baseConfig.lastError = "스텔스 차단 목록 확인 실패: $exception"
            true
        }
    }

    fun isSavedContact(context: Context, number: String?): Boolean {
        val normalized = normalizedNumber(number)
        if (normalized.isBlank()) return false

        return try {
            val cursor = context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true)
            try {
                SimpleContactsHelper(context).existsSync(normalized, cursor) != ContactLookupResult.NotFound
            } finally {
                cursor?.close()
            }
        } catch (exception: Exception) {
            Log.e(TAG, "연락처에서 전화번호를 확인하지 못했습니다", exception)
            false
        }
    }

    fun numberForCall(call: Call?): String? =
        call?.details?.handle?.schemeSpecificPart

    fun requiresOutgoingAuthentication(context: Context, number: String?): Boolean {
        if (number.isNullOrBlank() || PhoneNumberUtils.isEmergencyNumber(number)) return false
        return isRegisteredStealthNumber(context, number) || !isSavedContact(context, number)
    }

    fun authorizeOutgoingCallOnce(context: Context, number: String?) {
        val normalized = normalizedNumber(number)
        if (normalized.isBlank()) return
        context.getSharedPreferences(AUTHORIZATION_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(normalized, System.currentTimeMillis())
            .apply()
    }

    fun consumeOutgoingCallAuthorization(context: Context, number: String?): Boolean {
        val normalized = normalizedNumber(number)
        if (normalized.isBlank()) return false
        val preferences = context.getSharedPreferences(AUTHORIZATION_PREFS, Context.MODE_PRIVATE)
        val authorizedAt = preferences.getLong(normalized, 0L)
        preferences.edit().remove(normalized).apply()
        return authorizedAt > 0L &&
            System.currentTimeMillis() - authorizedAt in 0..AUTHORIZATION_WINDOW_MS
    }

    fun requiresIncomingAuthentication(context: Context, call: Call?): Boolean =
        call?.state == Call.STATE_RINGING &&
            !isActiveStealthNumber(context, numberForCall(call)) &&
            !isRegisteredStealthNumber(context, numberForCall(call)) &&
            !isSavedContact(context, numberForCall(call))
}

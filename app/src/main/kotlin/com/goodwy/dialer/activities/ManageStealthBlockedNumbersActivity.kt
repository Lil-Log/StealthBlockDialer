package com.goodwy.dialer.activities

import android.app.TimePickerDialog
import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.goodwy.commons.activities.BaseSimpleActivity
import com.goodwy.commons.helpers.APP_ICON_IDS
import com.goodwy.commons.helpers.APP_LAUNCHER_NAME
import com.goodwy.commons.helpers.ensureBackgroundThread
import com.goodwy.commons.extensions.getProperTextColor
import com.goodwy.dialer.R
import com.goodwy.dialer.databases.StealthBlockedNumberEntry
import com.goodwy.dialer.databases.StealthBlockedSchedule
import com.goodwy.dialer.databases.StealthScheduleRange
import com.goodwy.dialer.helpers.StealthBlockedNumbersRepository

class ManageStealthBlockedNumbersActivity : BaseSimpleActivity() {
    private lateinit var numberInput: EditText
    private lateinit var errorLabel: TextView
    private lateinit var numbersContainer: LinearLayout
    private lateinit var externalCallProtectionButton: Button
    private var numbers: List<StealthBlockedNumberEntry> = emptyList()
    private var contactNames = emptyMap<String, String>()
    private var waitingForNotificationPermission = false

    override fun getAppIconIDs() = intent.getIntegerArrayListExtra(APP_ICON_IDS) ?: ArrayList()

    override fun getAppLauncherName() = intent.getStringExtra(APP_LAUNCHER_NAME) ?: ""

    override fun getRepositoryName() = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(createContentView())
        refreshNumbers()
        requestContactPermissionIfNeeded()
    }

    private fun createContentView(): View {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }

        content.addView(
            TextView(this).apply {
                text = getString(R.string.stealth_blocked_numbers_title)
                textSize = 22f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(getProperTextColor())
            },
            matchWidthWrapHeight()
        )

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        numberInput = EditText(this).apply {
            hint = getString(R.string.add_stealth_blocked_number_hint)
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setSingleLine(true)
        }
        inputRow.addView(numberInput, LinearLayout.LayoutParams(0, dp(56), 1f))
        inputRow.addView(Button(this).apply {
            text = getString(R.string.add_button)
            setOnClickListener { addNumber() }
        }, wrapContentWrapHeight())
        content.addView(inputRow, matchWidthWrapHeight())

        errorLabel = TextView(this).apply {
            setTextColor(getColor(R.color.red_missed))
            visibility = View.GONE
        }
        content.addView(errorLabel, matchWidthWrapHeight())
        externalCallProtectionButton = Button(this).apply {
            setOnClickListener { requestCallRedirectionRole() }
        }
        content.addView(externalCallProtectionButton, matchWidthWrapHeight())

        content.addView(
            TextView(this).apply {
                text = getString(R.string.stealth_blocked_numbers_list_label)
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(20), 0, dp(8))
                setTextColor(getProperTextColor())
            },
            matchWidthWrapHeight()
        )
        numbersContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(numbersContainer, matchWidthWrapHeight())
        return scrollView
    }

    override fun onResume() {
        super.onResume()
        if (::externalCallProtectionButton.isInitialized) {
            updateExternalCallProtectionButton()
        }
    }

    private fun updateExternalCallProtectionButton() {
        val isEnabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION)
        externalCallProtectionButton.text = getString(
            if (isEnabled) R.string.external_call_protection_enabled
            else R.string.external_call_protection_enable
        )
    }

    private fun requestCallRedirectionRole() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Toast.makeText(this, R.string.external_call_protection_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            waitingForNotificationPermission = true
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST
            )
            return
        }
        launchCallRedirectionRoleRequest()
    }

    private fun launchCallRedirectionRoleRequest() {
        val roleManager = getSystemService(RoleManager::class.java)
        if (!roleManager.isRoleAvailable(RoleManager.ROLE_CALL_REDIRECTION)) {
            Toast.makeText(this, R.string.external_call_protection_unavailable, Toast.LENGTH_LONG).show()
        } else if (roleManager.isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION)) {
            Toast.makeText(this, R.string.external_call_protection_enabled, Toast.LENGTH_SHORT).show()
        } else {
            startActivityForResult(
                roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_REDIRECTION),
                CALL_REDIRECTION_ROLE_REQUEST
            )
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CALL_REDIRECTION_ROLE_REQUEST) {
            updateExternalCallProtectionButton()
        }
    }

    private fun addNumber() {
        val normalized = PhoneNumberUtils.normalizeNumber(numberInput.text.toString().trim())
        when {
            normalized.isBlank() -> showError(R.string.stealth_blocked_number_invalid)
            numbers.any { it.number.number == normalized } -> showError(R.string.stealth_blocked_number_duplicate)
            else -> {
                errorLabel.visibility = View.GONE
                persist {
                    StealthBlockedNumbersRepository.addStealthBlockedNumber(this, normalized)
                    runOnUiThread {
                        numberInput.text.clear()
                        Toast.makeText(
                            this,
                            R.string.stealth_blocked_number_added,
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshNumbers()
                    }
                }
            }
        }
    }

    private fun refreshNumbers() {
        ensureBackgroundThread {
            try {
                val latestNumbers =
                    StealthBlockedNumbersRepository.getStealthBlockedNumbersWithSchedules(this)
                val latestNames = if (hasContactsPermission()) {
                    latestNumbers.mapNotNull { entry ->
                        lookupContactName(entry.number.number)?.let { entry.number.number to it }
                    }.toMap()
                } else {
                    emptyMap()
                }
                runOnUiThread {
                    numbers = latestNumbers
                    contactNames = latestNames
                    renderNumbers()
                }
            } catch (exception: Exception) {
                Log.e(TAG, "스텔스 차단 목록을 불러오지 못했습니다", exception)
                runOnUiThread { Toast.makeText(this, R.string.stealth_database_error, Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun renderNumbers() {
        numbersContainer.removeAllViews()
        if (numbers.isEmpty()) {
            numbersContainer.addView(
                TextView(this).apply {
                    text = getString(R.string.stealth_blocked_numbers_empty)
                    setTextColor(getProperTextColor())
                },
                matchWidthWrapHeight()
            )
            return
        }

        numbers.forEachIndexed { index, entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            actions.addView(
                TextView(this).apply {
                    val number = entry.number.number
                    text = contactNames[number]?.let { "$it ($number)" } ?: number
                    textSize = 17f
                    setTextColor(getProperTextColor())
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            actions.addView(Button(this).apply {
                text = getString(R.string.stealth_schedule_configure)
                setOnClickListener { showScheduleDialog(entry) }
            }, wrapContentWrapHeight())
            actions.addView(Button(this).apply {
                text = getString(R.string.stealth_delete_button)
                contentDescription = getString(R.string.remove_stealth_blocked_number)
                setOnClickListener { removeNumber(entry.number.number) }
            }, wrapContentWrapHeight())
            row.addView(actions, matchWidthWrapHeight())
            row.addView(
                TextView(this).apply {
                    text = getScheduleSummary(entry.schedules)
                    textSize = 14f
                    setTextColor(getProperTextColor())
                },
                matchWidthWrapHeight()
            )
            numbersContainer.addView(row, matchWidthWrapHeight())

            if (index != numbers.lastIndex) {
                numbersContainer.addView(View(this).apply {
                    setBackgroundColor(getColor(R.color.divider))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            }
        }
    }

    private fun getScheduleSummary(schedules: List<StealthBlockedSchedule>): String {
        if (schedules.isEmpty()) return getString(R.string.stealth_schedule_always)
        val dayNames = mapOf(
            java.util.Calendar.SUNDAY to R.string.stealth_day_sunday,
            java.util.Calendar.MONDAY to R.string.stealth_day_monday,
            java.util.Calendar.TUESDAY to R.string.stealth_day_tuesday,
            java.util.Calendar.WEDNESDAY to R.string.stealth_day_wednesday,
            java.util.Calendar.THURSDAY to R.string.stealth_day_thursday,
            java.util.Calendar.FRIDAY to R.string.stealth_day_friday,
            java.util.Calendar.SATURDAY to R.string.stealth_day_saturday
        )
        return schedules.groupBy { it.startMinute to it.endMinute }
            .entries
            .joinToString(" · ") { (range, daySchedules) ->
                val days = daySchedules.map { getString(dayNames.getValue(it.dayOfWeek)) }
                    .joinToString(", ")
                getString(
                    R.string.stealth_schedule_summary,
                    days,
                    formatTime(range.first),
                    formatTime(range.second)
                )
            }
    }

    private fun showScheduleDialog(entry: StealthBlockedNumberEntry) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
        }
        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        val enabled = CheckBox(this).apply {
            text = getString(R.string.stealth_schedule_enable)
            isChecked = entry.number.scheduleEnabled
        }
        content.addView(enabled, matchWidthWrapHeight())
        val scheduleControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(scheduleControls, matchWidthWrapHeight())
        val rangeContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scheduleControls.addView(rangeContainer, matchWidthWrapHeight())
        val editors = mutableListOf<ScheduleEditor>()
        val dayResources = linkedMapOf(
            java.util.Calendar.MONDAY to R.string.stealth_day_monday,
            java.util.Calendar.TUESDAY to R.string.stealth_day_tuesday,
            java.util.Calendar.WEDNESDAY to R.string.stealth_day_wednesday,
            java.util.Calendar.THURSDAY to R.string.stealth_day_thursday,
            java.util.Calendar.FRIDAY to R.string.stealth_day_friday,
            java.util.Calendar.SATURDAY to R.string.stealth_day_saturday,
            java.util.Calendar.SUNDAY to R.string.stealth_day_sunday
        )

        fun addEditor(range: StealthScheduleRange?) {
            val editor = ScheduleEditor(
                startMinute = range?.startMinute ?: 9 * 60,
                endMinute = range?.endMinute ?: 17 * 60,
                days = dayResources.mapValues { (day, _) ->
                    val bit = 1 shl (day - 1)
                    CheckBox(this).apply {
                        text = getString(dayResources.getValue(day))
                        isChecked = range?.let { it.daysOfWeekMask and bit != 0 } ?: false
                    }
                }
            )
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            dayResources.keys.toList().chunked(4).forEach { dayChunk ->
                val dayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                dayChunk.forEach { day ->
                    dayRow.addView(editor.days.getValue(day), LinearLayout.LayoutParams(0, wrapContent, 1f))
                }
                row.addView(dayRow, matchWidthWrapHeight())
            }
            val timeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            editor.startButton = Button(this).apply {
                setOnClickListener {
                    showTimePicker(editor.startMinute) {
                        editor.startMinute = it
                        editor.updateTimeLabels()
                    }
                }
            }
            editor.endButton = Button(this).apply {
                setOnClickListener {
                    showTimePicker(editor.endMinute) {
                        editor.endMinute = it
                        editor.updateTimeLabels()
                    }
                }
            }
            val removeButton = Button(this).apply {
                text = getString(R.string.stealth_schedule_remove_range)
                setOnClickListener {
                    rangeContainer.removeView(row)
                    editors.remove(editor)
                }
            }
            editor.updateTimeLabels()
            timeRow.addView(editor.startButton, LinearLayout.LayoutParams(0, wrapContent, 1f))
            timeRow.addView(editor.endButton, LinearLayout.LayoutParams(0, wrapContent, 1f))
            timeRow.addView(removeButton, wrapContentWrapHeight())
            row.addView(timeRow, matchWidthWrapHeight())
            rangeContainer.addView(row, matchWidthWrapHeight())
            editors.add(editor)
        }

        val ranges = entry.schedules.groupBy { it.startMinute to it.endMinute }
            .map { (times, schedules) ->
                StealthScheduleRange(
                    daysOfWeekMask = schedules.fold(0) { mask, schedule ->
                        mask or (1 shl (schedule.dayOfWeek - 1))
                    },
                    startMinute = times.first,
                    endMinute = times.second
                )
            }
        ranges.forEach(::addEditor)
        if (ranges.isEmpty()) addEditor(null)
        scheduleControls.addView(Button(this).apply {
            text = getString(R.string.stealth_schedule_add_range)
            setOnClickListener { addEditor(null) }
        }, wrapContentWrapHeight())
        scheduleControls.addView(
            TextView(this).apply {
                text = getString(R.string.stealth_schedule_overnight_hint)
                setTextColor(getProperTextColor())
                setPadding(0, dp(8), 0, 0)
            },
            matchWidthWrapHeight()
        )
        scheduleControls.addView(
            TextView(this).apply {
                text = getString(R.string.stealth_schedule_always_hint)
                setTextColor(getProperTextColor())
                setPadding(0, dp(4), 0, 0)
            },
            matchWidthWrapHeight()
        )
        scheduleControls.addView(
            TextView(this).apply {
                text = getString(R.string.stealth_schedule_equal_times_hint)
                setTextColor(getProperTextColor())
                setPadding(0, dp(4), 0, 0)
            },
            matchWidthWrapHeight()
        )

        fun updateVisibility() {
            val visibility = if (enabled.isChecked) View.VISIBLE else View.GONE
            scheduleControls.visibility = visibility
        }
        enabled.setOnCheckedChangeListener { _, _ -> updateVisibility() }
        updateVisibility()

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.stealth_schedule_title)
            .setView(scrollView)
            .setPositiveButton(R.string.stealth_schedule_save, null)
            .setNegativeButton(R.string.stealth_schedule_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (enabled.isChecked && editors.isEmpty()) {
                    Toast.makeText(this, R.string.stealth_schedule_days_required, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (enabled.isChecked && editors.any { editor -> editor.days.values.none { it.isChecked } }) {
                    Toast.makeText(this, R.string.stealth_schedule_days_required, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val scheduleRanges = if (enabled.isChecked) {
                    editors.map { editor ->
                        StealthScheduleRange(
                            daysOfWeekMask = editor.days.filterValues { it.isChecked }.keys
                                .fold(0) { mask, day -> mask or (1 shl (day - 1)) },
                            startMinute = editor.startMinute,
                            endMinute = editor.endMinute
                        )
                    }
                } else {
                    emptyList()
                }
                persist {
                    StealthBlockedNumbersRepository.updateScheduleRanges(
                        this,
                        entry.number.number,
                        scheduleRanges
                    )
                    runOnUiThread {
                        dialog.dismiss()
                        refreshNumbers()
                    }
                }
            }
        }
        dialog.show()
    }

    private inner class ScheduleEditor(
        var startMinute: Int,
        var endMinute: Int,
        val days: Map<Int, CheckBox>
    ) {
        lateinit var startButton: Button
        lateinit var endButton: Button

        fun updateTimeLabels() {
            startButton.text = "${getString(R.string.stealth_schedule_start)} ${formatTime(startMinute)}"
            endButton.text = "${getString(R.string.stealth_schedule_end)} ${formatTime(endMinute)}"
        }
    }

    private fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestContactPermissionIfNeeded() {
        if (!hasContactsPermission()) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), CONTACT_PERMISSION_REQUEST)
        }
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CONTACT_PERMISSION_REQUEST && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            refreshNumbers()
        } else if (requestCode == NOTIFICATION_PERMISSION_REQUEST && waitingForNotificationPermission) {
            waitingForNotificationPermission = false
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                launchCallRedirectionRoleRequest()
            } else {
                Toast.makeText(
                    this,
                    R.string.external_call_protection_notification_permission,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun lookupContactName(number: String): String? {
        if (!hasContactsPermission()) return null
        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(number)
        )
        return contentResolver.query(
            lookupUri,
            arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getString(cursor.getColumnIndexOrThrow(ContactsContract.PhoneLookup.DISPLAY_NAME))
                    ?.takeIf(String::isNotBlank)
            } else {
                null
            }
        }
    }

    private fun showTimePicker(currentMinute: Int, onTimeSelected: (Int) -> Unit) {
        TimePickerDialog(
            this,
            { _, hour, minute -> onTimeSelected(hour * 60 + minute) },
            currentMinute / 60,
            currentMinute % 60,
            true
        ).show()
    }

    private fun removeNumber(number: String) {
        persist {
            StealthBlockedNumbersRepository.removeStealthBlockedNumber(this, number)
            runOnUiThread {
                Toast.makeText(this, R.string.stealth_blocked_number_removed, Toast.LENGTH_SHORT).show()
                refreshNumbers()
            }
        }
    }

    private fun persist(action: () -> Unit) {
        ensureBackgroundThread {
            try {
                action()
            } catch (exception: Exception) {
                Log.e(TAG, "스텔스 차단 설정을 저장하지 못했습니다", exception)
                runOnUiThread { Toast.makeText(this, R.string.stealth_database_error, Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun showError(messageId: Int) {
        errorLabel.setText(messageId)
        errorLabel.visibility = View.VISIBLE
    }

    private fun matchWidthWrapHeight() =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun wrapContentWrapHeight() =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun formatTime(minuteOfDay: Int): String =
        "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)

    companion object {
        private const val TAG = "ManageStealthNumbers"
        private const val wrapContent = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val CALL_REDIRECTION_ROLE_REQUEST = 5827
        private const val CONTACT_PERMISSION_REQUEST = 5828
        private const val NOTIFICATION_PERMISSION_REQUEST = 5829
    }
}

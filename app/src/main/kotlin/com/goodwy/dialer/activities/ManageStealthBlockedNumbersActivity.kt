package com.goodwy.dialer.activities

import android.app.TimePickerDialog
import android.graphics.Typeface
import android.os.Bundle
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
import com.goodwy.commons.activities.BaseSimpleActivity
import com.goodwy.commons.helpers.APP_ICON_IDS
import com.goodwy.commons.helpers.APP_LAUNCHER_NAME
import com.goodwy.commons.helpers.ensureBackgroundThread
import com.goodwy.commons.extensions.getProperTextColor
import com.goodwy.dialer.R
import com.goodwy.dialer.databases.StealthBlockedNumber
import com.goodwy.dialer.helpers.StealthBlockedNumbersRepository

class ManageStealthBlockedNumbersActivity : BaseSimpleActivity() {
    private lateinit var numberInput: EditText
    private lateinit var errorLabel: TextView
    private lateinit var numbersContainer: LinearLayout
    private var numbers: List<StealthBlockedNumber> = emptyList()

    override fun getAppIconIDs() = intent.getIntegerArrayListExtra(APP_ICON_IDS) ?: ArrayList()

    override fun getAppLauncherName() = intent.getStringExtra(APP_LAUNCHER_NAME) ?: ""

    override fun getRepositoryName() = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(createContentView())
        refreshNumbers()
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

    private fun addNumber() {
        val normalized = PhoneNumberUtils.normalizeNumber(numberInput.text.toString().trim())
        when {
            normalized.isBlank() -> showError(R.string.stealth_blocked_number_invalid)
            numbers.any { it.number == normalized } -> showError(R.string.stealth_blocked_number_duplicate)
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
                    StealthBlockedNumbersRepository.getStealthBlockedNumberEntries(this)
                runOnUiThread {
                    numbers = latestNumbers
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

        numbers.forEachIndexed { index, number ->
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
                    text = number.number
                    textSize = 17f
                    setTextColor(getProperTextColor())
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            actions.addView(Button(this).apply {
                text = getString(R.string.stealth_schedule_configure)
                setOnClickListener { showScheduleDialog(number) }
            }, wrapContentWrapHeight())
            actions.addView(Button(this).apply {
                text = getString(R.string.stealth_delete_button)
                contentDescription = getString(R.string.remove_stealth_blocked_number)
                setOnClickListener { removeNumber(number.number) }
            }, wrapContentWrapHeight())
            row.addView(actions, matchWidthWrapHeight())
            row.addView(
                TextView(this).apply {
                    text = getScheduleSummary(number)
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

    private fun getScheduleSummary(number: StealthBlockedNumber): String {
        if (!number.scheduleEnabled) return getString(R.string.stealth_schedule_always)
        val dayNames = listOf(
            R.string.stealth_day_sunday,
            R.string.stealth_day_monday,
            R.string.stealth_day_tuesday,
            R.string.stealth_day_wednesday,
            R.string.stealth_day_thursday,
            R.string.stealth_day_friday,
            R.string.stealth_day_saturday
        )
        val selectedDays = dayNames.mapIndexedNotNull { index, resource ->
            if (number.daysOfWeekMask and (1 shl index) != 0) getString(resource) else null
        }.joinToString(", ")
        return getString(
            R.string.stealth_schedule_summary,
            selectedDays,
            formatTime(number.startMinute),
            formatTime(number.endMinute)
        )
    }

    private fun showScheduleDialog(number: StealthBlockedNumber) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
        }
        val enabled = CheckBox(this).apply {
            text = getString(R.string.stealth_schedule_enable)
            isChecked = number.scheduleEnabled
        }
        content.addView(enabled, matchWidthWrapHeight())

        val dayChecks = mutableListOf<CheckBox>()
        val dayGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dayResources = listOf(
            R.string.stealth_day_sunday,
            R.string.stealth_day_monday,
            R.string.stealth_day_tuesday,
            R.string.stealth_day_wednesday,
            R.string.stealth_day_thursday,
            R.string.stealth_day_friday,
            R.string.stealth_day_saturday
        )
        dayResources.chunked(4).forEachIndexed { rowIndex, resources ->
            val dayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            resources.forEachIndexed { columnIndex, resource ->
                val dayIndex = rowIndex * 4 + columnIndex
                val checkBox = CheckBox(this).apply {
                    text = getString(resource)
                    isChecked = if (number.scheduleEnabled) {
                        number.daysOfWeekMask and (1 shl dayIndex) != 0
                    } else {
                        true
                    }
                }
                dayChecks.add(checkBox)
                dayRow.addView(checkBox, LinearLayout.LayoutParams(0, wrapContent, 1f))
            }
            dayGrid.addView(dayRow, matchWidthWrapHeight())
        }
        content.addView(dayGrid, matchWidthWrapHeight())

        var startMinute = number.startMinute
        var endMinute = number.endMinute
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val startButton = Button(this).apply {
            setOnClickListener {
                showTimePicker(startMinute) {
                    startMinute = it
                    text = "${getString(R.string.stealth_schedule_start)} ${formatTime(it)}"
                }
            }
        }
        val endButton = Button(this).apply {
            setOnClickListener {
                showTimePicker(endMinute) {
                    endMinute = it
                    text = "${getString(R.string.stealth_schedule_end)} ${formatTime(it)}"
                }
            }
        }
        startButton.text = "${getString(R.string.stealth_schedule_start)} ${formatTime(startMinute)}"
        endButton.text = "${getString(R.string.stealth_schedule_end)} ${formatTime(endMinute)}"
        timeRow.addView(startButton, LinearLayout.LayoutParams(0, wrapContent, 1f))
        timeRow.addView(endButton, LinearLayout.LayoutParams(0, wrapContent, 1f))
        content.addView(timeRow, matchWidthWrapHeight())
        content.addView(
            TextView(this).apply {
                text = getString(R.string.stealth_schedule_overnight_hint)
                setTextColor(getProperTextColor())
                setPadding(0, dp(8), 0, 0)
            },
            matchWidthWrapHeight()
        )
        content.addView(
            TextView(this).apply {
                text = getString(R.string.stealth_schedule_always_hint)
                setTextColor(getProperTextColor())
                setPadding(0, dp(4), 0, 0)
            },
            matchWidthWrapHeight()
        )
        content.addView(
            TextView(this).apply {
                text = getString(R.string.stealth_schedule_equal_times_hint)
                setTextColor(getProperTextColor())
                setPadding(0, dp(4), 0, 0)
            },
            matchWidthWrapHeight()
        )

        fun updateVisibility() {
            val visibility = if (enabled.isChecked) View.VISIBLE else View.GONE
            dayGrid.visibility = visibility
            timeRow.visibility = visibility
        }
        enabled.setOnCheckedChangeListener { _, _ -> updateVisibility() }
        updateVisibility()

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.stealth_schedule_title)
            .setView(content)
            .setPositiveButton(R.string.stealth_schedule_save, null)
            .setNegativeButton(R.string.stealth_schedule_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (enabled.isChecked && dayChecks.none { it.isChecked }) {
                    Toast.makeText(this, R.string.stealth_schedule_days_required, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val dayMask = dayChecks.mapIndexedNotNull { index, checkBox ->
                    if (checkBox.isChecked) 1 shl index else null
                }.sum()
                persist {
                    StealthBlockedNumbersRepository.updateSchedule(
                        this,
                        number.number,
                        enabled.isChecked,
                        dayMask,
                        startMinute,
                        endMinute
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
    }
}

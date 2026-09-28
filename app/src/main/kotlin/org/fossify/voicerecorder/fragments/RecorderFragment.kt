package org.fossify.voicerecorder.fragments

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import android.view.inputmethod.InputMethodManager
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.compose.extensions.getActivity
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.dialogs.PermissionRequiredDialog
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getColoredDrawableWithColor
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getFormattedDuration
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.openNotificationSettings
import org.fossify.commons.extensions.setDebouncedClickListener
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.value
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.FragmentRecorderBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.extensions.ensureStoragePermission
import org.fossify.voicerecorder.extensions.getFormattedFilename
import org.fossify.voicerecorder.extensions.putRecordingName
import org.fossify.voicerecorder.extensions.recordingNameErrorRes
import org.fossify.voicerecorder.extensions.setKeepScreenAwake
import org.fossify.voicerecorder.helpers.CANCEL_RECORDING
import org.fossify.voicerecorder.helpers.GET_RECORDER_INFO
import org.fossify.voicerecorder.helpers.RECORDING_PAUSED
import org.fossify.voicerecorder.helpers.RECORDING_RUNNING
import org.fossify.voicerecorder.helpers.RECORDING_STOPPED
import org.fossify.voicerecorder.helpers.TOGGLE_PAUSE
import org.fossify.voicerecorder.models.Events
import org.fossify.voicerecorder.services.RecorderService
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode
import java.util.Timer
import java.util.TimerTask

class RecorderFragment(
    context: Context,
    attributeSet: AttributeSet
) : MyViewPagerFragment(context, attributeSet) {

    /**
     * Recording-name-editor state machine, feature doc §4.
     * AUTO: showing the ticking, pattern-based default name.
     * EDITING: user is typing; ticking stopped; OK/Cancel shown.
     * FIXED: a validated custom name is set; Reset shown.
     */
    private enum class NameEditorState { AUTO, EDITING, FIXED }

    companion object {
        private const val NAME_TICK_MS = 1000L
    }

    private var status = RECORDING_STOPPED
    private var pauseBlinkTimer = Timer()
    private var nameTickTimer = Timer()
    private var nameEditorState = NameEditorState.AUTO
    private var fixedRecordingName = ""
    private var preEditRecordingName = ""
    private var bus: EventBus? = null
    private lateinit var binding: FragmentRecorderBinding

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentRecorderBinding.bind(this)
    }

    override fun onResume() {
        setupColors()
        if (!RecorderService.isRunning) {
            status = RECORDING_STOPPED
        }

        refreshView()
    }

    override fun onDestroy() {
        bus?.unregister(this)
        pauseBlinkTimer.cancel()
        nameTickTimer.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        setupColors()
        binding.recorderVisualizer.recreate()
        bus = EventBus.getDefault()
        bus!!.register(this)

        updateRecordingDuration(0)
        setupNameEditor()
        binding.toggleRecordingButton.setDebouncedClickListener {
            val activity = context as? BaseSimpleActivity
            activity?.ensureStoragePermission {
                if (it) {
                    activity.handleNotificationPermission { granted ->
                        if (granted) {
                            cycleRecordingState()
                        } else {
                            PermissionRequiredDialog(
                                activity = context as BaseSimpleActivity,
                                textId = org.fossify.commons.R.string.allow_notifications_voice_recorder,
                                positiveActionCallback = {
                                    (context as BaseSimpleActivity).openNotificationSettings()
                                }
                            )
                        }
                    }
                } else {
                    activity.toast(org.fossify.commons.R.string.no_storage_permissions)
                }
            }
        }

        binding.cancelRecordingButton.setDebouncedClickListener { showCancelRecordingDialog() }
        binding.saveRecordingButton.setDebouncedClickListener { saveRecording() }
        Intent(context, RecorderService::class.java).apply {
            action = GET_RECORDER_INFO
            try {
                context.startService(this)
            } catch (ignored: Exception) {
            }
        }
    }

    // ---- recording-name editor: feature doc §1, §4, §6.4 ----

    private fun setupNameEditor() {
        binding.recordingNameValue.apply {
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { enterEditing() }
        }

        binding.recordingNameOk.setDebouncedClickListener { confirmEditing() }
        binding.recordingNameCancel.setDebouncedClickListener { cancelEditing() }
        binding.recordingNameReset.setDebouncedClickListener { resetToDefault() }

        refreshNameEditorActions()
        startTicking()
    }

    private fun startTicking() {
        nameTickTimer.cancel()
        binding.recordingNameValue.setText(context.getFormattedFilename())
        nameTickTimer = Timer()
        nameTickTimer.scheduleAtFixedRate(getNameTickTask(), NAME_TICK_MS, NAME_TICK_MS)
    }

    private fun getNameTickTask() = object : TimerTask() {
        override fun run() {
            if (nameEditorState == NameEditorState.AUTO) {
                Handler(Looper.getMainLooper()).post {
                    binding.recordingNameValue.setText(context.getFormattedFilename())
                }
            }
        }
    }

    private fun enterEditing() {
        if (nameEditorState == NameEditorState.EDITING || status != RECORDING_STOPPED) {
            return
        }

        preEditRecordingName = if (nameEditorState == NameEditorState.FIXED) {
            fixedRecordingName
        } else {
            ""
        }

        nameTickTimer.cancel()
        nameEditorState = NameEditorState.EDITING
        binding.recordingNameValue.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()
            setSelection(text?.length ?: 0)
        }
        showKeyboard(binding.recordingNameValue)
        refreshNameEditorActions()
    }

    private fun confirmEditing() {
        val typedName = binding.recordingNameValue.value
        if (typedName.isEmpty() || typedName.recordingNameErrorRes() != null) {
            context.toast(R.string.recording_name_invalid_using_default)
            resetToDefault()
            return
        }

        fixedRecordingName = typedName
        nameEditorState = NameEditorState.FIXED
        stopEditingInput()
        refreshNameEditorActions()
    }

    private fun cancelEditing() {
        stopEditingInput()
        if (preEditRecordingName.isEmpty()) {
            resetToDefault()
        } else {
            fixedRecordingName = preEditRecordingName
            nameEditorState = NameEditorState.FIXED
            refreshNameEditorActions()
        }
    }

    private fun resetToDefault() {
        stopEditingInput()
        fixedRecordingName = ""
        nameEditorState = NameEditorState.AUTO
        refreshNameEditorActions()
        startTicking()
    }

    private fun stopEditingInput() {
        hideKeyboard(binding.recordingNameValue)
        binding.recordingNameValue.apply {
            isFocusable = false
            isFocusableInTouchMode = false
            clearFocus()
        }
    }

    private fun refreshNameEditorActions() {
        binding.recordingNameEditActions.beVisibleIf(nameEditorState == NameEditorState.EDITING)
        binding.recordingNameReset.beVisibleIf(nameEditorState == NameEditorState.FIXED)
        if (nameEditorState == NameEditorState.FIXED) {
            binding.recordingNameValue.setText(fixedRecordingName)
        }
    }

    private fun refreshNameEditorVisibility() {
        binding.recordingNameHolder.beVisibleIf(status == RECORDING_STOPPED)
    }

    private fun showKeyboard(view: View) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard(view: View) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    // ---- end recording-name editor ----

    private fun setupColors() {
        val properTextColor = context.getProperTextColor()
        val properPrimaryColor = context.getProperPrimaryColor()
        binding.toggleRecordingButton.apply {
            setImageDrawable(getToggleButtonIcon())
            background.applyColorFilter(properPrimaryColor)
        }

        binding.cancelRecordingButton.applyColorFilter(properTextColor)
        binding.saveRecordingButton.applyColorFilter(properTextColor)
        binding.recorderVisualizer.chunkColor = properPrimaryColor
        binding.recordingDuration.setTextColor(properTextColor)
        binding.recordingNameValue.setTextColor(properTextColor)
    }

    private fun updateRecordingDuration(duration: Int) {
        binding.recordingDuration.text = duration.getFormattedDuration()
    }

    private fun getToggleButtonIcon(): Drawable {
        val drawable = if (status == RECORDING_RUNNING || status == RECORDING_PAUSED) {
            R.drawable.ic_pause_recording_vector
        } else {
            R.drawable.ic_start_recording_vector
        }

        return resources.getColoredDrawableWithColor(
            drawableId = drawable,
            color = context.getProperPrimaryColor().getContrastColor()
        )
    }

    private fun cycleRecordingState() {
        when (status) {
            RECORDING_PAUSED,
            RECORDING_RUNNING -> {
                Intent(context, RecorderService::class.java).apply {
                    action = TOGGLE_PAUSE
                    context.startService(this)
                }
            }

            else -> {
                startRecording()
            }
        }

        status = if (status == RECORDING_RUNNING) RECORDING_PAUSED else RECORDING_RUNNING
        binding.toggleRecordingButton.setImageDrawable(getToggleButtonIcon())
    }

    private fun startRecording() {
        if (nameEditorState == NameEditorState.EDITING) {
            confirmEditing()
        }

        val customName = if (nameEditorState == NameEditorState.FIXED) fixedRecordingName else null
        Intent(context, RecorderService::class.java).apply {
            if (!customName.isNullOrEmpty()) {
                putRecordingName(customName)
            }
            context.startService(this)
        }
    }

    private fun showCancelRecordingDialog() {
        val activity = context as? BaseSimpleActivity ?: return
        ConfirmationDialog(
            activity = activity,
            message = activity.getString(R.string.discard_recording_confirmation),
            dialogTitle = activity.getString(R.string.discard_recording)
        ) {
            cancelRecording()
        }
    }

    private fun cancelRecording() {
        status = RECORDING_STOPPED
        if (nameEditorState == NameEditorState.FIXED) {
            resetToDefault()
        }
        Intent(context, RecorderService::class.java).apply {
            action = CANCEL_RECORDING
            context.startService(this)
        }
        refreshView()
    }

    private fun saveRecording() {
        status = RECORDING_STOPPED
        if (nameEditorState == NameEditorState.FIXED) {
            resetToDefault()
        }
        Intent(context, RecorderService::class.java).apply {
            context.stopService(this)
        }
        refreshView()
    }

    private fun getPauseBlinkTask() = object : TimerTask() {
        override fun run() {
            if (status == RECORDING_PAUSED) {
                // update just the alpha so that it will always be clickable
                Handler(Looper.getMainLooper()).post {
                    binding.toggleRecordingButton.alpha =
                        if (binding.toggleRecordingButton.alpha == 0f) 1f else 0f
                }
            }
        }
    }

    @SuppressLint("DiscouragedApi")
    private fun refreshView() {
        binding.toggleRecordingButton.setImageDrawable(getToggleButtonIcon())
        binding.saveRecordingButton.beVisibleIf(status != RECORDING_STOPPED)
        binding.cancelRecordingButton.beVisibleIf(status != RECORDING_STOPPED)
        refreshNameEditorVisibility()
        pauseBlinkTimer.cancel()

        when (status) {
            RECORDING_PAUSED -> {
                pauseBlinkTimer = Timer()
                pauseBlinkTimer.scheduleAtFixedRate(getPauseBlinkTask(), 500, 500)
            }

            RECORDING_RUNNING -> {
                binding.toggleRecordingButton.alpha = 1f
                if (context.config.keepScreenOn) {
                    context.getActivity().setKeepScreenAwake(true)
                }
            }

            else -> {
                binding.toggleRecordingButton.alpha = 1f
                binding.recorderVisualizer.recreate()
                binding.recordingDuration.text = null
            }
        }
    }

    @Suppress("unused")
    @Subscribe(threadMode = ThreadMode.MAIN)
    fun gotDurationEvent(event: Events.RecordingDuration) {
        updateRecordingDuration(event.duration)
    }

    @Suppress("unused")
    @Subscribe(threadMode = ThreadMode.MAIN)
    fun gotStatusEvent(event: Events.RecordingStatus) {
        val wasRecording = status != RECORDING_STOPPED
        status = event.status
        if (wasRecording && status == RECORDING_STOPPED && nameEditorState == NameEditorState.FIXED) {
            resetToDefault()
        }
        refreshView()
    }

    @Suppress("unused")
    @Subscribe(threadMode = ThreadMode.MAIN)
    fun gotAmplitudeEvent(event: Events.RecordingAmplitude) {
        val amplitude = event.amplitude
        if (status == RECORDING_RUNNING) {
            binding.recorderVisualizer.update(amplitude)
        }
    }
}

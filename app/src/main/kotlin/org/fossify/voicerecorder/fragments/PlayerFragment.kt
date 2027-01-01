package org.fossify.voicerecorder.fragments

import android.content.Context
import android.content.Context.RECEIVER_NOT_EXPORTED
import android.content.IntentFilter
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.AttributeSet
import android.widget.SeekBar
import androidx.core.net.toUri
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.areSystemAnimationsEnabled
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.copyToClipboard
import org.fossify.commons.extensions.getColoredDrawableWithColor
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getFormattedDuration
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.value
import org.fossify.commons.helpers.isQPlus
import org.fossify.commons.helpers.isTiramisuPlus
import org.fossify.commons.models.RadioItem
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.activities.SimpleActivity
import org.fossify.voicerecorder.adapters.RecordingsAdapter
import org.fossify.voicerecorder.databinding.FragmentPlayerBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.PlaybackPositions
import org.fossify.voicerecorder.helpers.PlaybackStep
import org.fossify.voicerecorder.helpers.RecordingOrder
import org.fossify.voicerecorder.helpers.adjacent
import org.fossify.voicerecorder.interfaces.RefreshRecordingsListener
import org.fossify.voicerecorder.models.Events
import org.fossify.voicerecorder.models.Recording
import org.fossify.voicerecorder.receivers.BecomingNoisyReceiver
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode
import kotlin.math.roundToInt

class PlayerFragment(
    context: Context,
    attributeSet: AttributeSet
) : MyViewPagerFragment(context, attributeSet), RefreshRecordingsListener {

    companion object {
        private const val FAST_FORWARD_SKIP_MS = 10000
    }

    private var player: MediaPlayer? = null
    private val positions = PlaybackPositions(context)
    private val handler = Handler(Looper.getMainLooper())
    private var current: Recording? = null
    private var prepared = false
    private var pendingSeek: Int? = null
    private var playWhenReady = false
    private var completed = false
    private var itemsIgnoringSearch = ArrayList<Recording>()
    private var lastSearchQuery = ""
    private var bus: EventBus? = null
    private var refreshOnResume = false
    private lateinit var binding: FragmentPlayerBinding

    private var becomingNoisyReceiver: BecomingNoisyReceiver? = null
    private var isReceiverRegistered = false

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentPlayerBinding.bind(this)
    }

    override fun onResume() {
        setupColors()
        getRecordingsAdapter()?.updateTextColor(context.getProperTextColor())
        if (refreshOnResume) {
            refreshOnResume = false
            loadRecordings()
        }
    }

    fun onPause() {
        savePlaybackPosition()
        refreshOnResume = true
    }

    override fun onDestroy() {
        releasePlayer()
        bus?.unregister(this)
        bus = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()

        bus = EventBus.getDefault()
        bus!!.register(this)
        setupColors()
        loadRecordings()
        setupViews()
    }

    override fun onLoadingStart() {
        if (itemsIgnoringSearch.isEmpty()) {
            binding.loadingIndicator.show()
        } else {
            binding.loadingIndicator.hide()
        }
    }

    override fun onLoadingEnd(recordings: ArrayList<Recording>) {
        binding.loadingIndicator.hide()
        itemsIgnoringSearch = recordings
        val active = current
        if (active != null) {
            val match = recordings.firstOrNull { it.playbackKey == active.playbackKey }
            if (match == null) {
                releasePlayer()
            } else {
                current = match
                binding.playerTitle.text = match.title
                getRecordingsAdapter()?.updateCurrentRecording(match.path)
            }
        }
        sortRecordings()
    }

    fun showRecordingOrder() {
        val date = context.getString(org.fossify.commons.R.string.last_modified)
        val filename = context.getString(org.fossify.commons.R.string.filename)
        val asc = context.getString(org.fossify.commons.R.string.ascending)
        val desc = context.getString(org.fossify.commons.R.string.descending)
        val options = arrayListOf(
            RadioItem(RecordingOrder.NEWEST.ordinal, "$date · $desc"),
            RadioItem(RecordingOrder.OLDEST.ordinal, "$date · $asc"),
            RadioItem(RecordingOrder.FILENAME_ASC.ordinal, "$filename · $asc"),
            RadioItem(RecordingOrder.FILENAME_DESC.ordinal, "$filename · $desc")
        )
        RadioGroupDialog(context as SimpleActivity, options, context.config.recordingOrder.ordinal) {
            context.config.recordingOrder = RecordingOrder.entries[it as Int]
            sortRecordings()
            binding.recordingsList.scrollToPosition(0)
        }
    }

    private fun sortRecordings() {
        itemsIgnoringSearch.sortWith(context.config.recordingOrder.comparator())
        onSearchTextChanged(lastSearchQuery)
    }

    private fun step(direction: PlaybackStep) {
        getRecordingsAdapter()?.recordings?.adjacent(current, direction)?.let(::playRecording)
    }

    private fun setupViews() {
        binding.playPauseBtn.setOnClickListener {
            when {
                current == null -> step(PlaybackStep.NEXT)
                playWhenReady -> pausePlayback()
                else -> resumePlayback()
            }
        }

        binding.playerProgressCurrent.setOnClickListener {
            skip(false)
        }

        binding.playerProgressMax.setOnClickListener {
            skip(true)
        }

        binding.previousBtn.setOnClickListener { step(PlaybackStep.PREVIOUS) }
        binding.nextBtn.setOnClickListener { step(PlaybackStep.NEXT) }

        binding.playerTitle.setOnLongClickListener {
            if (binding.playerTitle.value.isNotEmpty()) {
                context.copyToClipboard(binding.playerTitle.value)
            }
            true
        }

        binding.playerProgressbar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && prepared) seek(progress * 1000)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
    }

    override fun recordingsRemoved(removed: List<Recording>) {
        if (removed.any { it.playbackKey == current?.playbackKey }) releasePlayer(save = false)
        removed.forEach(positions::clear)
        itemsIgnoringSearch.removeAll(removed.toSet())
        onSearchTextChanged(lastSearchQuery)
        refreshRecordings()
    }

    override fun refreshRecordings() = loadRecordings()

    private fun setupAdapter(recordings: ArrayList<Recording>) {
        binding.recordingsPlaceholder.beVisibleIf(recordings.isEmpty())
        binding.recordingsFastscroller.beVisibleIf(recordings.isNotEmpty())
        if (recordings.isEmpty()) {
            val stringId = if (lastSearchQuery.isEmpty()) {
                if (isQPlus()) {
                    R.string.no_recordings_found
                } else {
                    R.string.no_recordings_in_folder_found
                }
            } else {
                org.fossify.commons.R.string.no_items_found
            }

            binding.recordingsPlaceholder.text = context.getString(stringId)
        }

        val adapter = getRecordingsAdapter()
        if (adapter == null) {
            RecordingsAdapter(context as SimpleActivity, recordings, this, binding.recordingsList) {
                playRecording(it as Recording)
            }.apply {
                binding.recordingsList.adapter = this
            }

            if (context.areSystemAnimationsEnabled) {
                binding.recordingsList.scheduleLayoutAnimation()
            }
        } else {
            adapter.updateItems(recordings)
        }
    }

    private fun releasePlayer(save: Boolean = true) {
        if (save) savePlaybackPosition()
        handler.removeCallbacks(progressUpdate)
        unregisterNoisyAudioReceiver()
        player?.release()
        player = null
        current = null
        prepared = false
        pendingSeek = null
        playWhenReady = false
        completed = false
        resetProgress(null)
        getRecordingsAdapter()?.updateCurrentRecording(null)
        binding.playPauseBtn.setImageDrawable(getToggleButtonIcon(false))
    }

    private fun playRecording(recording: Recording) {
        releasePlayer()
        current = recording
        playWhenReady = true
        resetProgress(recording)
        getRecordingsAdapter()?.updateCurrentRecording(recording.path)
        binding.playPauseBtn.setImageDrawable(getToggleButtonIcon(true))

        // Ignore callbacks that arrive after the user has changed selections.
        val media = MediaPlayer()
        player = media
        media.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
        media.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        media.setOnErrorListener { source, _, _ ->
            if (source === player) {
                releasePlayer(save = false)
                refreshRecordings()
            }
            true
        }
        media.setOnPreparedListener { source ->
            if (source !== player) return@setOnPreparedListener
            prepared = true
            val duration = source.duration
            val seconds = (duration / 1000.0).roundToInt().coerceAtLeast(0)
            binding.playerProgressbar.max = seconds
            binding.playerProgressMax.text = seconds.getFormattedDuration()
            val saved = positions.read(recording, duration)
            if (saved > 0) {
                seek(saved, playWhenReady)
            } else if (playWhenReady) {
                resumePlayback()
            }
        }
        media.setOnSeekCompleteListener { source ->
            if (source !== player) return@setOnSeekCompleteListener
            pendingSeek = null
            if (playWhenReady && !source.isPlaying) resumePlayback()
        }
        media.setOnCompletionListener { source ->
            if (source !== player) return@setOnCompletionListener
            val advance = playWhenReady
            completed = true
            pendingSeek = null
            playWhenReady = false
            positions.clear(recording)
            handler.removeCallbacks(progressUpdate)
            unregisterNoisyAudioReceiver()
            binding.playerProgressbar.progress = binding.playerProgressbar.max
            binding.playerProgressCurrent.text = binding.playerProgressMax.text
            binding.playPauseBtn.setImageDrawable(getToggleButtonIcon(false))
            if (advance) step(PlaybackStep.COMPLETION)
        }
        try {
            media.setDataSource(context, recording.path.toUri())
            media.prepareAsync()
        } catch (e: Exception) {
            releasePlayer(save = false)
            context.showErrorToast(e)
            refreshRecordings()
        }
    }

    private fun savePlaybackPosition() {
        val recording = current ?: return
        val media = player ?: return
        if (prepared && !completed) {
            positions.save(recording, pendingSeek ?: media.currentPosition, media.duration)
        }
    }

    private val progressUpdate = object : Runnable {
        override fun run() {
            val media = player ?: return
            if (!prepared || !playWhenReady) return
            val position = pendingSeek ?: media.currentPosition
            displayPosition(position)
            savePlaybackPosition()
            handler.postDelayed(this, 1000)
        }
    }

    private fun displayPosition(position: Int) {
        val seconds = (position / 1000.0).roundToInt()
        updateCurrentProgress(seconds)
        binding.playerProgressbar.progress = seconds
    }

    private fun updateCurrentProgress(seconds: Int) {
        binding.playerProgressCurrent.text = seconds.getFormattedDuration()
    }

    private fun resetProgress(recording: Recording?) {
        updateCurrentProgress(0)
        binding.playerProgressbar.progress = 0
        binding.playerProgressbar.max = recording?.duration ?: 0
        binding.playerTitle.text = recording?.title ?: ""
        binding.playerProgressMax.text = (recording?.duration ?: 0).getFormattedDuration()
    }

    fun onSearchTextChanged(text: String) {
        lastSearchQuery = text
        setupAdapter(itemsIgnoringSearch.filterTo(arrayListOf()) { it.title.contains(text, true) })
    }

    private fun pausePlayback() {
        playWhenReady = false
        unregisterNoisyAudioReceiver()
        if (prepared && player?.isPlaying == true) player?.pause()
        savePlaybackPosition()
        binding.playPauseBtn.setImageDrawable(getToggleButtonIcon(false))
        handler.removeCallbacks(progressUpdate)
    }

    private fun resumePlayback() {
        playWhenReady = true
        binding.playPauseBtn.setImageDrawable(getToggleButtonIcon(true))
        if (!prepared || pendingSeek != null) return
        completed = false
        registerNoisyAudioReceiver()
        player?.start()
        handler.removeCallbacks(progressUpdate)
        handler.postDelayed(progressUpdate, 1000)
    }

    private fun getToggleButtonIcon(isPlaying: Boolean): Drawable {
        val drawable = if (isPlaying) {
            org.fossify.commons.R.drawable.ic_pause_vector
        } else {
            org.fossify.commons.R.drawable.ic_play_vector
        }

        return resources.getColoredDrawableWithColor(
            drawableId = drawable,
            color = context.getProperPrimaryColor().getContrastColor()
        )
    }

    private fun skip(forward: Boolean) {
        val media = player ?: return
        if (!prepared) return
        val delta = if (forward) FAST_FORWARD_SKIP_MS else -FAST_FORWARD_SKIP_MS
        seek((pendingSeek ?: media.currentPosition) + delta)
    }

    private fun seek(position: Int, play: Boolean = true) {
        val media = player ?: return
        val target = position.coerceIn(0, media.duration.coerceAtLeast(0))
        completed = false
        playWhenReady = play
        pendingSeek = target
        displayPosition(target)
        media.seekTo(target.toLong(), MediaPlayer.SEEK_CLOSEST)
        savePlaybackPosition()
    }

    private fun getRecordingsAdapter() = binding.recordingsList.adapter as? RecordingsAdapter

    private fun setupColors() {
        val properPrimaryColor = context.getProperPrimaryColor()
        binding.recordingsFastscroller.updateColors(properPrimaryColor)
        context.updateTextColors(binding.playerHolder)

        val textColor = context.getProperTextColor()
        arrayListOf(binding.previousBtn, binding.nextBtn).forEach {
            it.applyColorFilter(textColor)
        }

        binding.playPauseBtn.background.applyColorFilter(properPrimaryColor)
        binding.playPauseBtn.setImageDrawable(getToggleButtonIcon(playWhenReady))

        binding.loadingIndicator.setIndicatorColor(properPrimaryColor)
    }

    fun finishActMode() = getRecordingsAdapter()?.finishActMode()

    @Suppress("unused")
    @Subscribe(threadMode = ThreadMode.MAIN)
    fun recordingCompleted(@Suppress("UNUSED_PARAMETER") event: Events.RecordingCompleted) {
        refreshRecordings()
    }

    @Suppress("unused")
    @Subscribe(threadMode = ThreadMode.MAIN)
    fun recordingMovedToRecycleBin(@Suppress("UNUSED_PARAMETER") event: Events.RecordingTrashUpdated) {
        refreshRecordings()
    }

    private fun registerNoisyAudioReceiver() {
        if (isReceiverRegistered) return
        if (becomingNoisyReceiver == null) {
            becomingNoisyReceiver = BecomingNoisyReceiver(onBecomingNoisy = ::pausePlayback)
        }

        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (isTiramisuPlus()) {
            context.registerReceiver(becomingNoisyReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(becomingNoisyReceiver, filter)
        }

        isReceiverRegistered = true
    }

    private fun unregisterNoisyAudioReceiver() {
        if (!isReceiverRegistered || becomingNoisyReceiver == null) return
        try {
            isReceiverRegistered = false
            context.unregisterReceiver(becomingNoisyReceiver)
        } catch (ignored: IllegalArgumentException) {
        }
    }
}

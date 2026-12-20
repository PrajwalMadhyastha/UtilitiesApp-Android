package com.prajwal.utilities.tools.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prajwal.utilities.tools.devices.data.BridgeError
import com.prajwal.utilities.tools.devices.data.BridgeResult
import com.prajwal.utilities.tools.devices.data.DevicesRepository
import com.prajwal.utilities.tools.devices.data.EnergyPeriod
import com.prajwal.utilities.tools.devices.data.PlugCommand
import com.prajwal.utilities.tools.devices.data.network.DeviceEvent
import com.prajwal.utilities.tools.devices.data.network.EnergySummary
import com.prajwal.utilities.tools.devices.data.network.PlugSettings
import com.prajwal.utilities.tools.devices.data.network.PlugSettingsPatch
import com.prajwal.utilities.tools.devices.data.network.PlugState
import com.prajwal.utilities.tools.devices.data.network.PowerSample
import com.prajwal.utilities.tools.devices.data.network.Schedule
import com.prajwal.utilities.tools.devices.data.network.SchedulePatch
import com.prajwal.utilities.tools.devices.data.network.ScheduleRequest
import com.prajwal.utilities.tools.devices.model.DeviceFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A section that loads on demand: data, whether it's loading, and the last error. */
data class Section<T>(
    val data: T? = null,
    val isLoading: Boolean = false,
    val error: BridgeError? = null
) {
    val hasLoaded: Boolean get() = data != null || error != null
}

data class PlugDetailUiState(
    val plugId: String,
    val plug: PlugState? = null,
    /** Wall-clock ms the running countdown ends, or null if none; the timer counts down to it locally. */
    val countdownEndsAtMs: Long? = null,
    val stateError: BridgeError? = null,
    val isStateLoading: Boolean = false,
    /** Optimistic on/off while a switch command is in flight. */
    val pendingOn: Boolean? = null,
    val isCountdownBusy: Boolean = false,

    val schedules: Section<List<Schedule>> = Section(),
    val scheduleBusyIds: Set<Int> = emptySet(),
    val isSavingSchedule: Boolean = false,

    val energyPeriod: EnergyPeriod = EnergyPeriod.DAY,
    val energy: Section<EnergySummary> = Section(),
    val power: Section<List<PowerSample>> = Section(),
    val events: Section<List<DeviceEvent>> = Section(),

    val settings: Section<PlugSettings> = Section(),
    val isSavingSettings: Boolean = false,

    val userMessage: String? = null
) {
    /** What the big switch shows: the optimistic value while a command runs, else the plug's state. */
    val displayOn: Boolean? get() = pendingOn ?: plug?.isOn
    val isSwitching: Boolean get() = pendingOn != null
}

/**
 * Plug detail. State polling is driven by the screen (only while it's started), via [pollState];
 * history sections load when their tab is first opened, and again on refresh.
 */
class PlugDetailViewModel(
    private val plugId: String,
    private val repository: DevicesRepository,
    /** Wall clock (epoch ms): countdown ends come from the bridge as absolute times. */
    private val clock: () -> Long = System::currentTimeMillis
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlugDetailUiState(plugId = plugId))
    val uiState: StateFlow<PlugDetailUiState> = _uiState.asStateFlow()

    // ── Live state ───────────────────────────────────────────────────

    /** One state fetch. Skipped while a command is in flight so a stale reading can't undo it. */
    suspend fun pollState() {
        if (_uiState.value.isSwitching || _uiState.value.isCountdownBusy) return
        _uiState.update { it.copy(isStateLoading = it.plug == null) }
        val result = repository.plug(plugId)
        if (_uiState.value.isSwitching) return
        _uiState.update { s ->
            when (result) {
                is BridgeResult.Success -> s.copy(
                    plug = result.data,
                    countdownEndsAtMs = countdownEndsAtMs(result.data, clock()),
                    stateError = null,
                    isStateLoading = false
                )
                is BridgeResult.Failure -> s.copy(stateError = result.error, isStateLoading = false)
            }
        }
    }

    fun refreshState() {
        viewModelScope.launch { pollState() }
    }

    /** Optimistic switch: flip the UI now, reconcile with the bridge's answer, roll back on failure. */
    fun setOn(on: Boolean) {
        if (_uiState.value.isSwitching) return
        _uiState.update { it.copy(pendingOn = on) }
        viewModelScope.launch {
            val result = repository.switchPlug(plugId, if (on) PlugCommand.ON else PlugCommand.OFF)
            _uiState.update { s ->
                when (result) {
                    is BridgeResult.Success -> s.copy(
                        plug = result.data, countdownEndsAtMs = countdownEndsAtMs(result.data, clock()), pendingOn = null, stateError = null
                    )
                    is BridgeResult.Failure -> s.copy(
                        pendingOn = null,
                        stateError = result.error.takeIf { it.needsSettings || it is BridgeError.PlugOffline },
                        plug = if (result.error is BridgeError.PlugOffline) s.plug?.copy(online = false) else s.plug,
                        userMessage = result.error.message
                    )
                }
            }
        }
    }

    fun toggle() {
        val current = _uiState.value.displayOn ?: return
        setOn(!current)
    }

    /** Starts a countdown (the plug flips after [seconds]); 0 cancels it. */
    fun setCountdown(seconds: Int) {
        if (_uiState.value.isCountdownBusy) return
        _uiState.update { it.copy(isCountdownBusy = true) }
        viewModelScope.launch {
            val result = repository.setCountdown(plugId, seconds)
            _uiState.update { s ->
                when (result) {
                    is BridgeResult.Success -> s.copy(
                        plug = result.data, countdownEndsAtMs = countdownEndsAtMs(result.data, clock()), isCountdownBusy = false,
                        userMessage = if (seconds == 0) "Timer cancelled" else null
                    )
                    is BridgeResult.Failure -> s.copy(isCountdownBusy = false, userMessage = result.error.message)
                }
            }
        }
    }

    /** Seconds left on the countdown at [nowMs] (wall clock), counted down locally between polls. */
    fun countdownRemaining(state: PlugDetailUiState, nowMs: Long = clock()): Int {
        val ends = state.countdownEndsAtMs ?: return 0
        val leftMs = ends - nowMs
        return if (leftMs <= 0) 0 else ((leftMs + 999) / 1000).toInt()
    }

    // ── Schedules ────────────────────────────────────────────────────

    fun loadSchedules() {
        _uiState.update { it.copy(schedules = it.schedules.copy(isLoading = true)) }
        viewModelScope.launch {
            val result = repository.schedules(plugId)
            _uiState.update { s -> s.copy(schedules = result.toSection(s.schedules) { list -> list.sortedBy { it.time } }) }
        }
    }

    fun setScheduleEnabled(schedule: Schedule, enabled: Boolean) {
        updateSchedule(schedule.id, SchedulePatch(enabled = enabled), optimistic = { it.copy(enabled = enabled) })
    }

    /** Creates a schedule, or edits [existingId]'s with only the fields that changed. */
    fun saveSchedule(existing: Schedule?, request: ScheduleRequest, onDone: () -> Unit) {
        _uiState.update { it.copy(isSavingSchedule = true) }
        viewModelScope.launch {
            val result = if (existing == null) {
                repository.createSchedule(plugId, request)
            } else {
                repository.updateSchedule(plugId, existing.id, schedulePatch(existing, request))
            }
            when (result) {
                is BridgeResult.Success -> {
                    _uiState.update { s ->
                        val list = (s.schedules.data ?: emptyList()).filterNot { it.id == result.data.id } + result.data
                        s.copy(
                            isSavingSchedule = false,
                            schedules = s.schedules.copy(data = list.sortedBy { it.time }, error = null),
                            userMessage = if (existing == null) "Schedule added" else "Schedule updated"
                        )
                    }
                    onDone()
                }
                is BridgeResult.Failure -> _uiState.update {
                    it.copy(isSavingSchedule = false, userMessage = result.error.message)
                }
            }
        }
    }

    fun deleteSchedule(schedule: Schedule) {
        _uiState.update { it.copy(scheduleBusyIds = it.scheduleBusyIds + schedule.id) }
        viewModelScope.launch {
            val result = repository.deleteSchedule(plugId, schedule.id)
            _uiState.update { s ->
                val base = s.copy(scheduleBusyIds = s.scheduleBusyIds - schedule.id)
                when (result) {
                    is BridgeResult.Success -> base.copy(
                        schedules = s.schedules.copy(data = s.schedules.data?.filterNot { it.id == schedule.id }),
                        userMessage = "Deleted \"${schedule.name.ifBlank { schedule.time }}\""
                    )
                    is BridgeResult.Failure -> base.copy(userMessage = result.error.message)
                }
            }
        }
    }

    private fun updateSchedule(id: Int, patch: SchedulePatch, optimistic: (Schedule) -> Schedule) {
        val before = _uiState.value.schedules.data
        _uiState.update { s ->
            s.copy(
                scheduleBusyIds = s.scheduleBusyIds + id,
                schedules = s.schedules.copy(data = before?.map { if (it.id == id) optimistic(it) else it })
            )
        }
        viewModelScope.launch {
            val result = repository.updateSchedule(plugId, id, patch)
            _uiState.update { s ->
                val base = s.copy(scheduleBusyIds = s.scheduleBusyIds - id)
                when (result) {
                    is BridgeResult.Success -> base.copy(
                        schedules = s.schedules.copy(data = s.schedules.data?.map { if (it.id == id) result.data else it })
                    )
                    is BridgeResult.Failure -> base.copy(
                        schedules = s.schedules.copy(data = before),
                        userMessage = result.error.message
                    )
                }
            }
        }
    }

    // ── Energy, power, activity ──────────────────────────────────────

    fun setEnergyPeriod(period: EnergyPeriod) {
        if (period == _uiState.value.energyPeriod && _uiState.value.energy.hasLoaded) return
        _uiState.update { it.copy(energyPeriod = period, energy = Section()) }
        loadEnergy()
    }

    /** Energy buckets for the current period plus the 24 h power curve. */
    fun loadEnergy() {
        val period = _uiState.value.energyPeriod
        _uiState.update {
            it.copy(energy = it.energy.copy(isLoading = true), power = it.power.copy(isLoading = true))
        }
        viewModelScope.launch {
            val energy = repository.energy(plugId, period)
            if (_uiState.value.energyPeriod == period) {
                _uiState.update { s -> s.copy(energy = energy.toSection(s.energy)) }
            }
        }
        viewModelScope.launch {
            val power = repository.power(plugId, 24)
            _uiState.update { s -> s.copy(power = power.toSection(s.power) { list -> list.sortedBy { it.time } }) }
        }
    }

    fun loadEvents() {
        _uiState.update { it.copy(events = it.events.copy(isLoading = true)) }
        viewModelScope.launch {
            val result = repository.events(plugId, 50)
            _uiState.update { s -> s.copy(events = result.toSection(s.events)) }
        }
    }

    // ── Settings ─────────────────────────────────────────────────────

    fun loadSettings() {
        _uiState.update { it.copy(settings = it.settings.copy(isLoading = true)) }
        viewModelScope.launch {
            val result = repository.settings(plugId)
            _uiState.update { s -> s.copy(settings = result.toSection(s.settings)) }
        }
    }

    fun updateSettings(patch: PlugSettingsPatch) {
        if (_uiState.value.isSavingSettings) return
        _uiState.update { it.copy(isSavingSettings = true) }
        viewModelScope.launch {
            val result = repository.updateSettings(plugId, patch)
            _uiState.update { s ->
                when (result) {
                    is BridgeResult.Success -> s.copy(
                        isSavingSettings = false,
                        settings = Section(data = result.data),
                        userMessage = "Setting saved"
                    )
                    is BridgeResult.Failure -> s.copy(isSavingSettings = false, userMessage = result.error.message)
                }
            }
        }
    }

    fun clearUserMessage() {
        _uiState.update { it.copy(userMessage = null) }
    }

    private fun <T> BridgeResult<T>.toSection(previous: Section<T>, transform: (T) -> T = { it }): Section<T> =
        when (this) {
            is BridgeResult.Success -> Section(data = transform(data))
            // Keep showing what we had; the error is shown above it.
            is BridgeResult.Failure -> Section(data = previous.data, error = error)
        }

    companion object {
        /**
         * When the plug's countdown ends, from `countdown_ends_at`; falls back to `countdown_s`
         * from [nowMs] for a bridge that doesn't send the end time.
         */
        fun countdownEndsAtMs(plug: PlugState, nowMs: Long): Long? {
            DeviceFormat.parseTime(plug.countdownEndsAt)?.let { ends ->
                val ms = ends.toInstant().toEpochMilli()
                return ms.takeIf { it > nowMs }
            }
            val secs = plug.countdownS ?: return null
            return if (secs > 0) nowMs + secs * 1000L else null
        }

        /** Only the fields that differ, so an edit can't clobber something it didn't touch. */
        fun schedulePatch(existing: Schedule, request: ScheduleRequest): SchedulePatch = SchedulePatch(
            name = request.name.takeIf { it != existing.name },
            time = request.time.takeIf { it != existing.time },
            days = request.days.sorted().takeIf { it != existing.days.sorted() },
            action = request.action.takeIf { it != existing.action },
            enabled = request.enabled.takeIf { it != existing.enabled }
        )
    }
}

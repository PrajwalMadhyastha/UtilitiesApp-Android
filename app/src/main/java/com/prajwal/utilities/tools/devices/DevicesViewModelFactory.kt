package com.prajwal.utilities.tools.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.prajwal.utilities.tools.devices.data.DevicesPreferences
import com.prajwal.utilities.tools.devices.data.DevicesRepository

class DevicesViewModelFactory(
    private val repository: DevicesRepository,
    private val preferences: DevicesPreferences
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(DevicesViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return DevicesViewModel(repository, preferences) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}

class PlugDetailViewModelFactory(
    private val plugId: String,
    private val repository: DevicesRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(PlugDetailViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return PlugDetailViewModel(plugId, repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}

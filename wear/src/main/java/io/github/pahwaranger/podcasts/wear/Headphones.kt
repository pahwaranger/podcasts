package io.github.pahwaranger.podcasts.wear

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Whether something is connected to hear podcasts on. The watch's own speaker doesn't count. */
fun headphonesOf(context: Context): StateFlow<Boolean> {
    val audio = context.getSystemService(AudioManager::class.java)
    fun connected() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in OUTPUTS }
    val state = MutableStateFlow(connected())
    val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { state.value = connected() }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { state.value = connected() }
    }
    audio.registerAudioDeviceCallback(callback, null)
    return state
}

private val OUTPUTS = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST, AudioDeviceInfo.TYPE_HEARING_AID,
)

/** Opens the watch's Bluetooth settings for headphones, which close by themselves once some are connected. */
fun connectHeadphones(context: Context) {
    val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra("EXTRA_CONNECTION_ONLY", true).putExtra("EXTRA_CLOSE_ON_CONNECT", true)
        .putExtra("android.bluetooth.devicepicker.extra.FILTER_TYPE", 1)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

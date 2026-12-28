package io.github.pahwaranger.podcasts.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val STATE = "content://androidx.car.app.connection".toUri()
private const val CHANGED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"

/** Whether the phone is showing apps on a car's screen, as Android Auto tells every app. */
fun carConnected(context: Context): Flow<Boolean> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { trySend(Unit) }
    }
    ContextCompat.registerReceiver(context, receiver, IntentFilter(CHANGED), ContextCompat.RECEIVER_EXPORTED)
    send(Unit)
    awaitClose { context.unregisterReceiver(receiver) }
}.conflate().map { readConnected(context) }.distinctUntilChanged().flowOn(Dispatchers.IO)

/** False as well when Android Auto isn't on the phone. */
private fun readConnected(context: Context): Boolean = runCatching {
    context.contentResolver.query(STATE, arrayOf("CarConnectionState"), null, null, null)?.use {
        it.moveToFirst() && it.getInt(0) != 0
    }
}.getOrNull() ?: false

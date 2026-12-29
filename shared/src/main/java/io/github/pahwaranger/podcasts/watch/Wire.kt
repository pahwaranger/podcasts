package io.github.pahwaranger.podcasts.watch

import android.content.Context
import android.net.Uri
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/** The other device: never seen with the app on it, out of reach, or close enough to talk to. */
enum class Peer { NONE, AWAY, NEAR }

/** The connection between the phone and the watch. Tests swap in one that needs neither. */
interface Wire {
    val peer: Flow<Peer>

    /** The last thing put at [path] on either device, or null if there is nothing. */
    fun item(path: String): Flow<ByteArray?>

    /** Leaves something for the other device, which gets it as soon as the two are connected. Up to 100 KB. */
    suspend fun put(path: String, bytes: ByteArray)

    /** Asks the other device for something now, and returns its answer, or null if it couldn't be reached. */
    suspend fun ask(bytes: ByteArray): ByteArray?
}

/**
 * Google's connection to the watch, which works over Bluetooth or the internet. Without Google Play services it acts as
 * if there were no other device.
 */
class GoogleWire(
    context: Context,
    /** The name that the other app goes by, from its res/values/wear.xml. */
    private val capability: String,
    /** How often to look again whether the other device is near. Google doesn't always say so by itself. */
    private val lookAgain: Duration? = null,
) : Wire {
    private val data = Wearable.getDataClient(context)
    private val messages = Wearable.getMessageClient(context)
    private val capabilities = Wearable.getCapabilityClient(context)

    override val peer: Flow<Peer> = callbackFlow {
        suspend fun look() {
            val near = nodes(CapabilityClient.FILTER_REACHABLE).any { it.isNearby }
            send(if (near) Peer.NEAR else if (nodes(CapabilityClient.FILTER_ALL).isNotEmpty()) Peer.AWAY else Peer.NONE)
        }
        val listener = CapabilityClient.OnCapabilityChangedListener { _: CapabilityInfo -> launch { look() } }
        capabilities.addListener(listener, capability)
        look()
        if (lookAgain != null) launch {
            while (true) {
                delay(lookAgain)
                look()
            }
        }
        awaitClose { capabilities.removeListener(listener, capability) }
    }.conflate().distinctUntilChanged()

    override fun item(path: String): Flow<ByteArray?> = callbackFlow {
        val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).authority("*").path(path).build()
        val listener = DataClient.OnDataChangedListener { events ->
            events.forEach { trySend(if (it.type == DataEvent.TYPE_CHANGED) it.dataItem.data else null) }
        }
        data.addListener(listener, uri, DataClient.FILTER_LITERAL)
        send(orNull { data.getDataItems(uri).await().let { items -> items.firstOrNull()?.data.also { items.release() } } })
        awaitClose { data.removeListener(listener) }
    }.conflate()

    override suspend fun put(path: String, bytes: ByteArray) {
        orNull { data.putDataItem(PutDataRequest.create(path).setData(bytes).setUrgent()).await() }
    }

    override suspend fun ask(bytes: ByteArray): ByteArray? {
        val node = nodes(CapabilityClient.FILTER_REACHABLE).sortedByDescending { it.isNearby }.firstOrNull() ?: return null
        return withTimeoutOrNull(10.seconds) { orNull { messages.sendRequest(node.id, Paths.ASK, bytes).await() } }
    }

    private suspend fun nodes(filter: Int): Set<Node> =
        orNull { capabilities.getCapability(capability, filter).await().nodes }.orEmpty()

    /** Google's services can be missing, out of date or busy. */
    private suspend fun <T> orNull(work: suspend () -> T): T? = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        const val PHONE = "podcasts_phone"
        const val WATCH = "podcasts_watch"
    }
}

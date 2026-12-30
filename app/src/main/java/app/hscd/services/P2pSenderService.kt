package app.hscd.services

import no.nordicsemi.android.kotlin.ble.client.main.service.ClientBleGattCharacteristic
import kotlinx.coroutines.cancel
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import kotlinx.coroutines.CancellationException
import app.hscd.utils.jsonPart
import app.hscd.utils.GroupAddress
import app.hscd.utils.Diag
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Binder
import android.text.format.Formatter
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.network.tls.certificates.buildKeyStore
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import app.hscd.AppSettings
import app.hscd.BleSecurity
import app.hscd.BuildConfig
import app.hscd.exceptions.CancelledByUserException
import app.hscd.MyApplication
import app.hscd.R
import app.hscd.exceptions.ExceptionWithMessage
import app.hscd.models.DeviceInfo
import app.hscd.models.P2pInfo
import app.hscd.models.TaskInfo
import app.hscd.models.WebSocketMessage
import app.hscd.utils.BleUtils
import app.hscd.utils.SendTracker
import app.hscd.utils.DeviceUtils
import app.hscd.utils.JsonWithUnknownKeys
import app.hscd.utils.NotificationUtils
import app.hscd.utils.TAG
import app.hscd.utils.awaitWithTimeout
import app.hscd.utils.createGroupSuspend
import app.hscd.utils.registerInternalBroadcastReceiver
import app.hscd.utils.removeGroupSuspend
import app.hscd.utils.requestGroupInfo
import app.hscd.utils.withTimeoutReason
import no.nordicsemi.android.kotlin.ble.client.main.callback.ClientBleGatt
import no.nordicsemi.android.kotlin.ble.core.RealServerDevice
import no.nordicsemi.android.kotlin.ble.core.data.util.DataByteArray
import org.json.JSONObject
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class P2pSenderService : BaseP2pService() {
    private val binder = LocalBinder()

    inner class LocalBinder : Binder() {
        fun getService(): P2pSenderService = this@P2pSenderService
    }

    override fun onBind(intent: Intent) = binder

    private var groupInfoFuture = CompletableDeferred<WifiP2pGroup>()

    private val currentTaskLock = Object()
    private var currentJob: Job? = null
    private var curreentTaskId: Int? = null

    private lateinit var notificationManager: NotificationManagerCompat

    private val internalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_CANCEL_SENDING -> {
                    cancel(intent.getIntExtra("taskId", -1))
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        notificationManager = NotificationManagerCompat.from(this)

        registerInternalBroadcastReceiver(internalReceiver, IntentFilter().apply {
            addAction(ACTION_CANCEL_SENDING)
        })
    }

    @Suppress("DEPRECATION")
    override fun onP2pBroadcast(intent: Intent) {
        when (intent.action) {
            WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                val connInfo = intent.getParcelableExtra<WifiP2pInfo>(
                    WifiP2pManager.EXTRA_WIFI_P2P_INFO
                )!!
                val group = intent.getParcelableExtra<WifiP2pGroup>(
                    WifiP2pManager.EXTRA_WIFI_P2P_GROUP
                )

                if (group != null) {
                    groupInfoFuture.complete(group)
                }

                Log.d(P2pSenderService.TAG, "P2P info: $connInfo, P2P group: $group")
            }

            WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                val peers =
                    intent.getParcelableExtra<WifiP2pDeviceList>(WifiP2pManager.EXTRA_P2P_DEVICE_LIST)!!
                Log.d(P2pSenderService.TAG, "P2P peers: $peers")
            }

            WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                val device =
                    intent.getParcelableExtra<WifiP2pDevice>(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE)!!
                Log.d(P2pSenderService.TAG, "Local P2P device: $device")
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun runTask(task: TaskInfo) = coroutineScope {
        val taskIdStr = task.id.toString()
        var totalSize = 0L
        var fileCount = 0
        var mimeType: String? = null

        for (fi in task.files) {
            totalSize += fi.size
            fileCount += 1

            if (mimeType == null) {
                mimeType = fi.mimeType
            } else if (mimeType != fi.mimeType) {
                mimeType = "*/*"
            }
        }

        val settings = AppSettings(this@P2pSenderService)

        val taskObj =
            JSONObject()
                .put("taskId", taskIdStr)
                .put("id", taskIdStr)
                .put("senderId", BleUtils.getSenderId())
                .put("senderName", settings.deviceName)
                .put("fileName", task.files.first().name)
                .put("mimeType", mimeType)
                .put("fileCount", fileCount)
                .put("totalSize", totalSize)

        val sharedTextContent = if (task.files.size == 1 && task.files[0].textContent != null) {
            val tc = task.files[0].textContent
            taskObj.put("catShareText", tc)
            tc
        } else {
            null
        }

        val websocketConnectFuture = CompletableDeferred<Unit>()
        val handshakeCompleteFuture = CompletableDeferred<Unit>()
        val transferStartFuture = CompletableDeferred<Unit>()
        val statusFuture = CompletableDeferred<Pair<Int, String>>()
        val transferCompleteFuture = CompletableDeferred<Unit>()
        val wsCloseFuture = CompletableDeferred<Unit>()

        val httpServer = embeddedServer(Netty, configure = {
            val keyStore = buildKeyStore {
                certificate("sampleAlias") {
                    password = "foobar"
                    domains = listOf("127.0.0.1", "0.0.0.0", "localhost")
                }
            }

            sslConnector(keyStore = keyStore,
                keyAlias = "sampleAlias",
                keyStorePassword = { "123456".toCharArray() },
                privateKeyPassword = { "foobar".toCharArray() }) {
                port = 0
            }

            enableHttp2 = false
        }) {
            install(WebSockets)

            routing {
                webSocket("/websocket") {
                    Log.i(TAG, "Got WS request from ${call.request.local.remoteAddress}")
                    websocketConnectFuture.complete(Unit)
                    Diag.log("send: other phone connected")

                    val versionNegotiationFuture = CompletableDeferred<Unit>()

                    launch {
                        try {
                            while (true) {
                                val frame = incoming.receive()
                                val message = (frame as? Frame.Text)
                                    ?.let { WebSocketMessage.fromText(it.readText()) }
                                if (message == null) {
                                    Diag.log("send: skipped a message we don't understand")
                                    continue
                                }
                                Diag.log("send: message ${message.type}:${message.name}")

                                when (message.type) {
                                    "action" -> {
                                        if (message.name.equals("status", ignoreCase = true)) {
                                            val payload = message.payload ?: continue
                                            statusFuture.complete(
                                                Pair(
                                                    payload.optInt("type"),
                                                    payload.optString("reason")
                                                )
                                            )
                                        }

                                        val ackMsg = WebSocketMessage(
                                            "ack", message.id, message.name, null
                                        )
                                        send(Frame.Text(ackMsg.toText()))
                                    }

                                    "ack" -> {
                                        val isVn = message.name.contentEquals(
                                            ACTION_VERSION_NEGOTIATION, true
                                        )
                                        if (isVn) {
                                            versionNegotiationFuture.complete(Unit)
                                        }
                                    }
                                }
                            }
                        } catch (e: Throwable) {
                            Log.e(TAG, "WebSocket failed", e)
                            throw e
                        } finally {
                            outgoing.close()
                        }
                    }

                    send(
                        Frame.Text(
                            WebSocketMessage(
                                "action",
                                0,
                                "versionNegotiation",
                                JSONObject()
                                    .put("version", 1)
                                    .put("versions", JSONArray().put(1))
                            ).toText()
                        )
                    )
                    versionNegotiationFuture.await()
                    send(
                        Frame.Text(
                            WebSocketMessage(
                                "action", 1, "sendRequest", taskObj
                            ).toText()
                        )
                    )
                    handshakeCompleteFuture.complete(Unit)
                    SendTracker.waiting(task.id)

                    wsCloseFuture.await()
                }

                get("/download") {
                    Log.i(TAG, "Got download request from ${call.request.local.remoteAddress}")
                    if (call.request.queryParameters["taskId"] == taskIdStr) {
                        transferStartFuture.complete(Unit)
                        SendTracker.sending(task.id, 0, totalSize)
                    } else {
                        call.respondText(
                            "Task ID not found",
                            ContentType.Text.Plain,
                            HttpStatusCode.NotFound
                        )
                        return@get
                    }

                    var processedSize = 0L
                    var lastProgressUpdate = 0L

                    call.respondOutputStream(ContentType.Application.Zip, HttpStatusCode.OK) {
                        val cr = contentResolver
                        ZipOutputStream(this).use { zo ->
                            if (sharedTextContent != null) {
                                val file = task.files[0]
                                zo.putNextEntry(ZipEntry("0/${file.name}"))
                                zo.write((file.fileContent ?: sharedTextContent).toByteArray(Charsets.UTF_8))
                                zo.closeEntry()
                                return@use
                            }

                            for ((i, rf) in task.files.withIndex()) {
                                cr.openInputStream(rf.uri)!!.use { ist ->
                                    zo.putNextEntry(ZipEntry("$i/${rf.name}"))

                                    val buffer = ByteArray(1024 * 1024 * 4)
                                    while (true) {
                                        val readLen = ist.read(buffer)
                                        if (readLen == -1) {
                                            break
                                        }
                                        zo.write(buffer, 0, readLen)
                                        processedSize += readLen.toLong()
                                        SendTracker.sending(task.id, processedSize, totalSize)

                                        // Update progress if needed
                                        val now = System.nanoTime()
                                        val elapsed = TimeUnit.SECONDS.convert(
                                            now - lastProgressUpdate, TimeUnit.NANOSECONDS
                                        )
                                        if (elapsed > 1) {
                                            updateNotification(
                                                createProgressNotification(
                                                    task.id,
                                                    task.device.name,
                                                    totalSize,
                                                    processedSize
                                                )
                                            )
                                            lastProgressUpdate = now
                                        }
                                    }

                                    zo.closeEntry()
                                }
                            }
                        }
                        transferCompleteFuture.complete(Unit)
                    }
                }
            }
        }

        try {
            httpServer.start()
            val serverPort = httpServer.engine.resolvedConnectors().first().port
            Log.d(TAG, "HTTP server listening on $serverPort")

            val groupInfo = p2pManager.requestGroupInfo(p2pChannel)
            if (groupInfo != null) {
                Log.i(TAG, "Removing existing group: $groupInfo")
                p2pManager.removeGroupSuspend(p2pChannel)
            }

            val link = AtomicReference<OfferLink?>()
            val ssid = "DIRECT-${DeviceUtils.getRandomChars(8)}"
            val psk = DeviceUtils.getRandomChars(8)

            try {
                val group = createGroup(ssid, psk, task.device.supports5Ghz)
                // We can't be sure which address a given brand checks, so each repeat of the offer
                // tries the next one.
                delay(300)
                val addresses = listOfNotNull(
                    GroupAddress.of(group.`interface`), GroupAddress.ANY
                )
                val frequency = groupFrequency(group)
                Diag.log("send: group ready on $frequency MHz, own address found=${addresses.size > 1}")

                val offer = GroupOffer(ssid, psk, serverPort, frequency)
                link.set(offerWithRetry(task, offer, addresses[0]))
                // Bluetooth stays connected until the other phone reaches us over Wi-Fi.
                val repeatOffers = launch {
                    for (i in 1..6) {
                        if (withTimeoutOrNull(7000L) { websocketConnectFuture.await() } != null) break
                        if (hasClient()) {
                            Diag.log("send: phone is on our Wi-Fi Direct, waiting for it to talk")
                            continue
                        }
                        Diag.log("send: not joined yet, offering again ($i)")
                        val address = addresses[i % addresses.size]
                        try {
                            val current = link.get() ?: openLink(task).also { link.set(it) }
                            writeOffer(current, offer, address)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Diag.log("send: repeat offer failed", e)
                            link.getAndSet(null)?.close()
                        }
                    }
                    if (websocketConnectFuture.isCompleted) link.getAndSet(null)?.close()
                }

                val transferJob = async {
                    websocketConnectFuture.awaitWithTimeout(
                        Duration.ofSeconds(60),
                        "Waiting for WS connect",
                        R.string.error_send_timeout_ws
                    )
                    handshakeCompleteFuture.awaitWithTimeout(
                        Duration.ofSeconds(5),
                        "Waiting for handshake",
                        R.string.error_send_timeout_handshake
                    )
                    transferStartFuture.awaitWithTimeout(
                        Duration.ofSeconds(60),
                        "Waiting for start transfer",
                        R.string.error_send_timeout_handshake
                    )
                    transferCompleteFuture.await()
                    withTimeoutOrNull(5000L) {
                        statusFuture.await()
                    }
                }
                val status = try {
                    select {
                        statusFuture.onAwait { it }
                        transferJob.onAwait { it }
                    }
                } finally {
                    repeatOffers.cancel()
                }
                Diag.log("send: final status $status")

                if (status != null) {
                    if (status.first == 3 && status.second != "no response") {
                        // Brands word this differently. Before the download it can only be a "no".
                        if (status.second == "user refuse" || !transferStartFuture.isCompleted) {
                            SendTracker.declined(task.id)
                        }
                        throw CancelledByUserException(true)
                    }
                    if (status.first == 1) {
                        delay(1000)
                        transferJob.cancel()
                        return@coroutineScope
                    }
                    throw RuntimeException("Transfer terminated with $status")
                } else {
                    throw TimeoutException("Status timed out")
                }
            } finally {
                link.getAndSet(null)?.close()
                try {
                    p2pManager.removeGroupSuspend(p2pChannel)
                } catch (e: Throwable) {
                    // Ignore
                    e.printStackTrace()
                }
            }
        } finally {
            wsCloseFuture.complete(Unit)
            httpServer.stop(1000, 1000)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun createGroup(ssid: String, psk: String, fiveGhz: Boolean): WifiP2pGroup {
        val bands = if (fiveGhz) {
            listOf(WifiP2pConfig.GROUP_OWNER_BAND_AUTO, WifiP2pConfig.GROUP_OWNER_BAND_2GHZ)
        } else {
            listOf(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ, WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
        }
        var last: Throwable? = null
        for (band in bands) {
            try {
                groupInfoFuture = CompletableDeferred()
                p2pManager.createGroupSuspend(
                    p2pChannel,
                    WifiP2pConfig.Builder().setGroupOperatingBand(band).setNetworkName(ssid)
                        .setPassphrase(psk).enablePersistentMode(false).build()
                )
                return groupInfoFuture.awaitWithTimeout(
                    Duration.ofSeconds(6), "Waiting for P2P group info", R.string.error_p2p_failed
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.log("send: could not create group on band $band", e)
                last = e
                p2pManager.removeGroup(p2pChannel, null)
                delay(1000)
            }
        }
        throw last!!
    }

    /** Right after creation the frequency can still be unknown. */
    @SuppressLint("MissingPermission")
    private suspend fun groupFrequency(group: WifiP2pGroup): Int? {
        if (group.frequency > 0) return group.frequency
        repeat(5) {
            val now = p2pManager.requestGroupInfo(p2pChannel)?.frequency ?: 0
            if (now > 0) return now
            delay(300)
        }
        return null
    }

    private suspend fun hasClient(): Boolean =
        !p2pManager.requestGroupInfo(p2pChannel)?.clientList.isNullOrEmpty()

    private class GroupOffer(
        val ssid: String, val psk: String, val port: Int, val frequency: Int?
    )

    /** An open Bluetooth connection to the receiving phone. */
    private class OfferLink(
        private val client: ClientBleGatt,
        private val scope: CoroutineScope,
        val target: ClientBleGattCharacteristic,
        val peer: DeviceInfo,
    ) {
        fun close() {
            client.close()
            scope.cancel()
        }
    }

    private suspend fun offerWithRetry(
        task: TaskInfo, offer: GroupOffer, address: String
    ): OfferLink {
        for (attempt in 1..3) {
            var link: OfferLink? = null
            try {
                link = openLink(task)
                writeOffer(link, offer, address)
                return link
            } catch (e: CancellationException) {
                link?.close()
                throw e
            } catch (e: Exception) {
                link?.close()
                Diag.log("send: Bluetooth try $attempt failed", e)
                if (attempt == 3) throw e
                delay(1500)
            }
        }
        error("unreachable")
    }

    @SuppressLint("MissingPermission")
    private suspend fun openLink(task: TaskInfo): OfferLink {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        var client: ClientBleGatt? = null
        try {
            return withTimeoutReason(
                Duration.ofSeconds(12), "BLE connect", R.string.error_bt_failed
            ) {
                val ble = ClientBleGatt.connect(
                    this@P2pSenderService, RealServerDevice(task.device.device), scope
                )
                client = ble
                try {
                    withTimeoutOrNull(3000L) { ble.requestMtu(512) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Diag.log("send: kept the default Bluetooth packet size", e)
                }
                val service = ble.discoverServices().findService(BleUtils.SERVICE_UUID)
                    ?: throw IllegalStateException("BLE service not found")
                val status = service.findCharacteristic(BleUtils.CHAR_STATUS_UUID)
                    ?: throw IllegalStateException("BLE status characteristic not found")
                val target = service.findCharacteristic(BleUtils.CHAR_P2P_UUID)
                    ?: throw IllegalStateException("BLE P2P characteristic not found")

                val json = jsonPart(status.read().value)
                val peer: DeviceInfo = JsonWithUnknownKeys.decodeFromString(json)
                // Field names only: they differ by brand, and the values are private.
                Diag.log("send: receiver state=${peer.state}, fields=${JSONObject(json).keys().asSequence().toList()}")
                OfferLink(ble, scope, target, peer)
            }
        } catch (e: Throwable) {
            client?.close()
            scope.cancel()
            throw e
        }
    }

    /** Tell the other phone over Bluetooth how to reach us over Wi-Fi Direct. */
    @SuppressLint("MissingPermission")
    private suspend fun writeOffer(link: OfferLink, offer: GroupOffer, address: String) =
        withTimeoutReason(Duration.ofSeconds(6), "BLE write", R.string.error_bt_failed) {
            val peer = link.peer
            val cipher = peer.key?.takeIf { it.isNotBlank() }?.let { BleSecurity.deriveSessionKey(it) }
            fun seal(s: String) = cipher?.encrypt(s) ?: s

            val info = P2pInfo(
                id = BleUtils.getSenderId(),
                ssid = seal(offer.ssid),
                psk = seal(offer.psk),
                mac = seal(address),
                port = offer.port,
                freq = offer.frequency,
                key = if (cipher != null) BleSecurity.getEncodedPublicKey() else null,
                catShare = peer.catShare?.let { BleUtils.CATSHARE_COMPAT_VERSION },
            )
            link.target.write(DataByteArray(Json.encodeToString(info).toByteArray()))
            Diag.log("send: Wi-Fi details delivered")
        }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent == null) {
            return START_NOT_STICKY
        }

        if (!MyApplication.getInstance().setBusy()) {
            Log.i(TAG, "Application is busy, skipping")
            NotificationUtils.showBusyToast(this)
            return START_NOT_STICKY
        }

        @Suppress("DEPRECATION") val task = intent.getParcelableExtra<TaskInfo>("task") ?: return START_NOT_STICKY
        val job = CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                startForeground(
                    NotificationUtils.SENDER_FG_ID,
                    createPendingNotification(task.id, task.device.name),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
                Diag.log("send: start, brand=${task.device.brand}, files=${task.files.size}")
                runTask(task)
                SendTracker.done(task.id)
                notificationManager.notify(
                    Random.nextInt(),
                    createCompletedNotification(task.device.name)
                )
            } catch (e: CancelledByUserException) {
                Diag.log("send: cancelled, by other phone=${e.isRemote}")
                SendTracker.failed(task.id, failureText(e))
                notificationManager.notify(
                    Random.nextInt(),
                    createFailedNotification(task.device.name, e)
                )
            } catch (e: Throwable) {
                Diag.log("send: FAILED", e)
                SendTracker.failed(task.id, failureText(e))
                notificationManager.notify(
                    Random.nextInt(),
                    createFailedNotification(task.device.name, e)
                )
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                MyApplication.getInstance().clearBusy()
                synchronized(currentTaskLock) {
                    curreentTaskId = null
                    currentJob = null
                }
            }
        }

        synchronized(currentTaskLock) {
            curreentTaskId = task.id
            currentJob = job
        }

        return START_NOT_STICKY
    }

    fun cancel(taskId: Int) {
        synchronized(currentTaskLock) {
            if (curreentTaskId == taskId) {
                currentJob?.cancel(CancelledByUserException(false))
            }
        }
    }

    private fun createNotificationBuilder(@DrawableRes icon: Int): NotificationCompat.Builder {
        return NotificationCompat.Builder(this, NotificationUtils.SENDER_CHAN_ID)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setSmallIcon(icon)
            .setPriority(NotificationCompat.PRIORITY_MAX)
    }

    private fun createCancelSendingAction(taskId: Int) = NotificationCompat.Action.Builder(
        R.drawable.ic_close,
        getString(android.R.string.cancel),
        PendingIntent.getBroadcast(
            this,
            taskId,
            Intent(ACTION_CANCEL_SENDING).putExtra("taskId", taskId),
            PendingIntent.FLAG_IMMUTABLE
        )
    ).build()

    private fun createPendingNotification(taskId: Int, targetName: String) =
        createNotificationBuilder(R.drawable.ic_upload_file)
            .setSubText(targetName)
            .setContentTitle(getString(R.string.preparing_transmission))
            .setContentText(getString(R.string.noti_connecting))
            .addAction(createCancelSendingAction(taskId))
            .setOngoing(true).build()

    private fun createProgressNotification(
        taskId: Int,
        targetName: String,
        totalSize: Long,
        processedSize: Long
    ): Notification {
        val n = createNotificationBuilder(R.drawable.ic_upload_file)
            .setContentTitle(getString(R.string.sending))
            .setSubText(targetName)
            .addAction(createCancelSendingAction(taskId))
            .setOnlyAlertOnce(true)
            .setOngoing(true)

        val progress = if (totalSize > 0) {
            100.0 * (processedSize.toDouble() / totalSize.toDouble())
        } else 0.0
        n.setProgress(100, progress.toInt(), false)

        val f1 = Formatter.formatShortFileSize(this, processedSize)
        val f2 = Formatter.formatShortFileSize(this, totalSize)
        n.setContentText("$f1 / $f2 | ${progress.toInt()}%")

        return n.build()
    }

    private fun failureText(e: Throwable): String = when (e) {
        is ExceptionWithMessage -> e.getMessage(this)
        is CancelledByUserException -> getString(
            if (e.isRemote) R.string.cancelled_by_user_remote else R.string.cancelled_by_user_local
        )

        else -> getString(R.string.noti_send_interrupted)
    }

    private fun createFailedNotification(targetName: String, exception: Throwable?): Notification {
        if (AppSettings(this).verbose && exception != null) {
            return createNotificationBuilder(R.drawable.ic_warning)
                .setContentTitle(getString(R.string.send_fail))
                .setSubText(targetName)
                .setContentText(getString(R.string.expand_for_details))
                .setStyle(NotificationCompat.BigTextStyle().bigText(exception.stackTraceToString()))
                .setAutoCancel(true)
                .build()
        }
        return createNotificationBuilder(R.drawable.ic_warning)
            .setContentTitle(getString(R.string.send_fail))
            .setSubText(targetName)
            .setContentText(
                if (exception != null && exception is ExceptionWithMessage) {
                    exception.getMessage(this)
                } else if (exception != null && exception is CancelledByUserException) {
                    if (exception.isRemote) {
                        getString(R.string.cancelled_by_user_remote)
                    } else {
                        getString(R.string.cancelled_by_user_local)
                    }
                } else {
                    getString(R.string.noti_send_interrupted)
                }
            )
            .setAutoCancel(true)
            .build()
    }

    private fun createCompletedNotification(targetName: String) =
        createNotificationBuilder(R.drawable.ic_done)
            .setContentTitle(getString(R.string.send_ok))
            .setSubText(targetName)
            .setAutoCancel(true)
            .build()

    @SuppressLint("MissingPermission")
    private fun updateNotification(n: Notification) {
        notificationManager.notify(NotificationUtils.SENDER_FG_ID, n)
    }

    companion object {
        private const val ACTION_VERSION_NEGOTIATION = "versionNegotiation"

        private const val ACTION_CANCEL_SENDING = "${BuildConfig.APPLICATION_ID}.CANCEL_SENDING"

        fun getIntent(context: Context, task: TaskInfo): Intent {
            return Intent(context, P2pSenderService::class.java).apply {
                putExtra("task", task)
            }
        }

        fun requestCancel(context: Context, taskId: Int) {
            context.sendBroadcast(Intent(ACTION_CANCEL_SENDING).putExtra("taskId", taskId))
        }

        fun startTaskChecked(context: Context, task: TaskInfo): Boolean {
            if (MyApplication.getInstance().getBusy()) {
                NotificationUtils.showBusyToast(context)
                return false
            }
            SendTracker.begin(task.id, task.device.name)
            context.startService(getIntent(context, task))
            return true
        }
    }
}
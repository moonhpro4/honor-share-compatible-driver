package app.hscd.services

import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import kotlinx.coroutines.CancellationException
import app.hscd.utils.Diag
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.Log
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.jvm.javaio.toInputStream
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import app.hscd.AppSettings
import app.hscd.BuildConfig
import app.hscd.FakeTrustManager
import app.hscd.MyApplication
import app.hscd.R
import app.hscd.exceptions.CancelledByUserException
import app.hscd.exceptions.ExceptionWithMessage
import app.hscd.models.P2pInfo
import app.hscd.models.ReceivedFile
import app.hscd.models.WebSocketMessage
import app.hscd.utils.NotificationUtils
import app.hscd.utils.ProgressCounter
import app.hscd.utils.TAG
import app.hscd.utils.awaitWithTimeout
import app.hscd.utils.checkP2pPermissions
import app.hscd.utils.connectSuspend
import app.hscd.utils.registerInternalBroadcastReceiver
import app.hscd.utils.removeGroupSuspend
import app.hscd.utils.requestGroupInfo
import app.hscd.utils.sendStatusIgnoreException
import okhttp3.ConnectionPool
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.net.ssl.SSLContext
import kotlin.math.min
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import androidx.core.net.toUri
import app.hscd.utils.ZipPathValidatorCallback

class P2pReceiverService : BaseP2pService() {
    private lateinit var notificationManager: NotificationManagerCompat

    private val internalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_CANCEL_RECEIVING -> {
                    cancel(intent.getIntExtra("taskId", -1))
                }
            }
        }
    }
    private var internalReceiverRegistered = false

    override fun onCreate() {
        super.onCreate()

        Log.d(TAG, "onCreate")

        if (!checkP2pPermissions()) {
            stopSelf()
            return
        }

        notificationManager = NotificationManagerCompat.from(this)

        registerInternalBroadcastReceiver(internalReceiver, IntentFilter().apply {
            addAction(ACTION_CANCEL_RECEIVING)
        })
        internalReceiverRegistered = true
    }

    private var p2pFuture = CompletableDeferred<Pair<WifiP2pInfo, WifiP2pGroup>>()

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
                Log.d(P2pReceiverService.TAG, "P2P info: $connInfo, P2P group: $group")

                if (connInfo.groupFormed && !connInfo.isGroupOwner && group != null) {
                    p2pFuture.complete(Pair(connInfo, group))
                }
            }
        }
    }


    private val currentTaskLock = Object()
    private var currentJob: Job? = null
    private var currentTaskId: Int? = null

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent == null) {
            return START_NOT_STICKY
        }

        if (!MyApplication.getInstance().setBusy()) {
            Log.i(TAG, "Application is busy, skipping")
            // The sender repeats its request until we join, so this is normal.
            return START_NOT_STICKY
        }

        val info = intent.getParcelableExtra<P2pInfo>("p2p_info") ?: return START_NOT_STICKY
        val localTaskId = Random.nextInt()
        val job = CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                enterForeground(createPrepareNotification(getString(R.string.noti_connecting)))
                runReceive(info, localTaskId)
                Diag.log("receive: finished")
            } catch (e: CancelledByUserException) {
                Diag.log("receive: cancelled, by other phone=${e.isRemote}")
                notificationManager.notify(
                    Random.nextInt(),
                    createFailedNotification(e)
                )
            } catch (e: Throwable) {
                Diag.log("receive: FAILED", e)
                notificationManager.notify(
                    Random.nextInt(),
                    createFailedNotification(e)
                )
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                notificationManager.cancel(NotificationUtils.RECEIVER_FG_ID)
                MyApplication.getInstance().clearBusy()
            }
        }

        synchronized(currentTaskLock) {
            currentTaskId = localTaskId
            currentJob = job
        }


        return START_NOT_STICKY
    }

    /**
     * Android 12+ refuses a second foreground service while HSCD is in the background, which is
     * exactly when files arrive. The listening service already keeps us alive, so a plain
     * notification will do.
     */
    private fun enterForeground(n: Notification) {
        try {
            startForeground(
                NotificationUtils.RECEIVER_FG_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } catch (e: RuntimeException) {
            Diag.log("receive: continuing under the listening service (${e.javaClass.simpleName})")
            updateNotification(n)
        }
    }

    private fun createContentValues(file: File): ContentValues {
        val extension = file.extension
        val mimeType = if (extension.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        } else null

        return ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, mimeType ?: "application/octet-stream")
            put(
                MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/HSCD"
            )
        }
    }

    private fun createNotificationBuilder(@DrawableRes icon: Int): NotificationCompat.Builder {
        return NotificationCompat.Builder(this, NotificationUtils.RECEIVER_CHAN_ID)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setSmallIcon(icon).setPriority(NotificationCompat.PRIORITY_MAX)
    }

    private fun createPrepareNotification(description: String) =
        createNotificationBuilder(R.drawable.ic_downloading).setOngoing(true)
            .setContentTitle(getString(R.string.preparing_transmission)).setContentText(description)
            .build()

    private fun createAskingNotification(
        taskId: Int,
        senderName: String,
        fileName: String,
        fileCount: Int,
        totalSize: Long,
        thumbnail: Bitmap?,
        textContent: String?
    ): Notification {
        val fmtSize = Formatter.formatShortFileSize(this, totalSize)
        val contentText = if (textContent == null) {
            resources.getQuantityString(
                R.plurals.noti_request_desc, fileCount, fileCount, fmtSize
            )
        } else {
            resources.getString(R.string.noti_request_desc_text)
        }

        val dismissIntent = PendingIntent.getBroadcast(
            this,
            taskId,
            Intent(ACTION_DISMISSED).apply { putExtra("taskId", taskId) },
            PendingIntent.FLAG_IMMUTABLE
        )

        val acceptIntent = PendingIntent.getBroadcast(
            this,
            taskId,
            Intent(ACTION_ACCEPTED).apply { putExtra("taskId", taskId) },
            PendingIntent.FLAG_IMMUTABLE
        )

        val n = createNotificationBuilder(R.drawable.ic_downloading).setContentTitle(senderName)
            .setContentText(contentText)
            .addAction(R.drawable.ic_done, getString(R.string.accept), acceptIntent)
            .addAction(R.drawable.ic_close, getString(R.string.reject), dismissIntent)
            .setDeleteIntent(dismissIntent)

        if (thumbnail != null) {
            n.setStyle(NotificationCompat.BigPictureStyle().bigPicture(thumbnail))
        }
        if (textContent != null) {
            n.setStyle(NotificationCompat.BigTextStyle().bigText(textContent))
        }

        return n.build()
    }

    private fun createProgressNotification(
        taskId: Int, senderName: String, totalSize: Long, processedSize: Long?
    ): Notification {
        val cancelIntent = PendingIntent.getBroadcast(
            this,
            taskId,
            Intent(ACTION_CANCEL_RECEIVING).apply { putExtra("taskId", taskId) },
            PendingIntent.FLAG_IMMUTABLE
        )

        val n =
            createNotificationBuilder(R.drawable.ic_downloading).setContentTitle(getString(R.string.receiving))
                .setSubText(senderName)
                .addAction(R.drawable.ic_close, getString(android.R.string.cancel), cancelIntent)
                .setOngoing(true).setOnlyAlertOnce(true)
        var text = getString(R.string.preparing)

        if (processedSize != null) {
            val progress = if (totalSize > 0) {
                100.0 * (processedSize.toDouble() / totalSize.toDouble())
            } else 0.0
            n.setProgress(100, progress.toInt(), false)

            val f1 = Formatter.formatShortFileSize(this, processedSize)
            val f2 = Formatter.formatShortFileSize(this, totalSize)
            text = "$f1 / $f2 | ${progress.toInt()}%"
        } else {
            n.setProgress(0, 0, true)
        }
        n.setContentText(text)

        return n.build()
    }

    private fun createCompletedNotification(
        senderName: String, receivedFiles: List<ReceivedFile>, isPartial: Boolean
    ): Notification {
        val style = NotificationCompat.BigTextStyle()
            .bigText(receivedFiles.take(5).joinToString("\n") { it.name })
        val builder =
            createNotificationBuilder(R.drawable.ic_done).setContentTitle(getString(R.string.recv_ok))
                .setSubText(senderName).setAutoCancel(true).setContentText(
                    if (isPartial) {
                        resources.getQuantityString(
                            R.plurals.noti_complete_partial, receivedFiles.size, receivedFiles.size
                        )
                    } else {
                        resources.getQuantityString(
                            R.plurals.noti_complete, receivedFiles.size, receivedFiles.size
                        )
                    }
                ).setStyle(style)

        val intent = if (receivedFiles.size == 1) {
            val rf = receivedFiles.first()
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(rf.uri, rf.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                putExtra(
                    "android.provider.extra.INITIAL_URI",
                    "content://downloads/public_downloads".toUri()
                )
            }
        }
        builder.setContentIntent(
            PendingIntent.getActivity(
                this, 0, intent, PendingIntent.FLAG_IMMUTABLE
            )
        )
        return builder.build()
    }

    private fun createFailedNotification(exception: Throwable?): Notification {
        if (AppSettings(this).verbose && exception != null) {
            return createNotificationBuilder(R.drawable.ic_warning)
                .setContentTitle(getString(R.string.recv_fail))
                .setContentText(getString(R.string.expand_for_details))
                .setStyle(NotificationCompat.BigTextStyle().bigText(exception.stackTraceToString()))
                .setAutoCancel(true).build()
        }
        return createNotificationBuilder(R.drawable.ic_warning)
            .setContentTitle(getString(R.string.recv_fail))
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
            .setAutoCancel(true).build()
    }

    @SuppressLint("MissingPermission")
    private fun updateNotification(n: Notification) {
        notificationManager.notify(NotificationUtils.RECEIVER_FG_ID, n)
    }

    @SuppressLint("MissingPermission")
    private suspend fun runReceive(p2pInfo: P2pInfo, localTaskId: Int) = coroutineScope {
        val client = HttpClient(OkHttp) {
            install(WebSockets)
            engine {
                config {
                    val sslContext = SSLContext.getInstance("TLSv1.2")
                    val tm = FakeTrustManager()
                    sslContext.init(null, arrayOf(tm), SecureRandom())

                    connectTimeout(3, TimeUnit.SECONDS)
                    connectionPool(
                        ConnectionPool(5, 10, TimeUnit.SECONDS)
                    )
                    sslSocketFactory(sslContext.socketFactory, tm)
                    hostnameVerifier { _, _ -> true }
                }
            }
        }

        val p2pConfig = WifiP2pConfig.Builder()
            .setNetworkName(p2pInfo.ssid)
            .setPassphrase(p2pInfo.psk)
            .build()

        client.use { client ->
            try {
                val wifiP2pInfo = joinGroup(p2pConfig)

                val hostPort = "${wifiP2pInfo.groupOwnerAddress.hostAddress}:${p2pInfo.port}"

                val sendRequestFuture = CompletableDeferred<JSONObject>()
                val statusFuture = CompletableDeferred<Pair<Int, String>>()
                // Set once everything has been received. The sender closes the connection as soon
                // as it has acknowledged our final status, which is then no longer an error.
                val received = AtomicBoolean(false)

                val wsSession = openWebSocket(client, "wss://${hostPort}/websocket")
                Diag.log("receive: talking to sender")

                val downloadJob = async {
                    val sendRequestPayload = sendRequestFuture.awaitWithTimeout(
                        Duration.ofSeconds(5), "Waiting for send request",
                        R.string.err_recv_req_timeout
                    )

                    // Honor phones may send only "id".
                    val taskId = sendRequestPayload.optString("taskId")
                        .ifBlank { sendRequestPayload.optString("id") }
                    val senderName = sendRequestPayload.optString("senderName")
                        .ifBlank { getString(R.string.unknown) }
                    val fileName = sendRequestPayload.optString("fileName")
                    val totalSize = sendRequestPayload.optLong("totalSize", 0)
                    val fileCount = sendRequestPayload.optInt("fileCount", 1)
                    Diag.log("receive: offered $fileCount file(s), $totalSize bytes")
                    val textContent = if (sendRequestPayload.has("catShareText")) {
                        sendRequestPayload.getString("catShareText")
                    } else {
                        null
                    }

                    val thumbPath = sendRequestPayload.optString("thumbnail")
                    val bigPicture = if (thumbPath.isNotEmpty()) {
                        val thumbUrl = "https://${hostPort}$thumbPath"
                        Log.d(TAG, "Fetching thumbnail from $thumbUrl")

                        // A preview is nice to have, never a reason to fail.
                        try {
                            withTimeoutOrNull(5000L) {
                                val body = client.get(thumbUrl).bodyAsBytes()
                                BitmapFactory.decodeByteArray(body, 0, body.size)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Diag.log("receive: no preview", e)
                            null
                        }
                    } else null

                    if (!AppSettings(this@P2pReceiverService).autoAccept) {
                        // Ask user for confirmation
                        updateNotification(
                            createAskingNotification(
                                localTaskId,
                                senderName,
                                fileName,
                                fileCount,
                                totalSize,
                                bigPicture,
                                textContent
                            )
                        )

                        _asking.value = Asking(localTaskId, senderName, fileCount)
                        val userResponse = try {
                            withTimeoutOrNull(25000L) { waitForAction(localTaskId) }
                        } finally {
                            _asking.value = null
                        }

                        if (userResponse != true) {
                            wsSession.sendStatusIgnoreException(
                                99,
                                taskId,
                                3,
                                "user refuse"
                            )
                            throw CancelledByUserException(false)
                        }
                    }

                    if (textContent != null) {
                        val cm = getSystemService(ClipboardManager::class.java)
                        cm.setPrimaryClip(ClipData.newPlainText("Shared Text", textContent))

                        showTextCopiedToast()

                        received.set(true)
                        wsSession.sendStatusIgnoreException(99, taskId, 1, "ok")
                        delay(1000)
                        return@async
                    }

                    Diag.log("receive: accepted, downloading")
                    updateNotification(
                        createProgressNotification(
                            localTaskId, senderName, totalSize, null
                        )
                    )

                    val downloadUrl = "https://${hostPort}/download?taskId=${taskId}"

                    val files = client.prepareGet(downloadUrl).execute { downloadRes ->
                        val ist = downloadRes.bodyAsChannel().toInputStream()

                        val progress = ProgressCounter(totalSize) { total, processed ->
                            updateNotification(
                                createProgressNotification(
                                    localTaskId,
                                    senderName,
                                    total,
                                    processed
                                )
                            )
                        }

                        ZipInputStream(ist).use { zipStream ->
                            saveArchive(zipStream, progress)
                        }
                    }

                    if (files.isNotEmpty()) {
                        notificationManager.notify(
                            Random.nextInt(), createCompletedNotification(
                                senderName, files, files.size != fileCount
                            )
                        )
                        received.set(true)
                        wsSession.sendStatusIgnoreException(99, taskId, 1, "ok")
                        delay(1000)
                    } else {
                        throw IllegalStateException("Failed to receive any file")
                    }
                }

                while (true) {
                    val run = select {
                        wsSession.incoming.onReceiveCatching { result ->
                            val frame = result.getOrNull()
                            if (frame == null) {
                                if (received.get()) {
                                    return@onReceiveCatching false
                                }
                                throw result.exceptionOrNull()
                                    ?: ClosedReceiveChannelException("WebSocket closed")
                            }

                            val message = (frame as? Frame.Text)
                                ?.let { WebSocketMessage.fromText(it.readText()) }
                            if (message == null) {
                                Diag.log("receive: skipped a message we don't understand")
                                return@onReceiveCatching true
                            }
                            Diag.log("receive: message ${message.type}:${message.name}")

                            if (message.type != "action") {
                                return@onReceiveCatching true// We only care about `action`
                            }

                            val payload = message.payload ?: return@onReceiveCatching true

                            val r = when (message.name.lowercase()) {
                                "versionnegotiation" -> {
                                    val inVersion = payload.optInt("version", 1)
                                    val currentVersion = min(inVersion, 1)

                                    JSONObject()
                                        .put("version", currentVersion)
                                        .put("threadLimit", 5)
                                }

                                "sendrequest" -> {
                                    sendRequestFuture.complete(payload)
                                    null
                                }

                                "status" -> {
                                    statusFuture.complete(
                                        Pair(
                                            payload.optInt("type"), payload.optString("reason")
                                        )
                                    )
                                    null
                                }

                                else -> {
                                    null
                                }
                            }

                            val ack = WebSocketMessage("ack", message.id, message.name, r)
                            wsSession.send(Frame.Text(ack.toText()))
                            true
                        }
                        downloadJob.onAwait {
                            // Completed successfully
                            false
                        }
                        statusFuture.onAwait { status ->
                            if (received.get()) {
                                return@onAwait false
                            }
                            if (status.first == 3 && status.second == "user refuse") {
                                throw CancelledByUserException(true)
                            }
                            throw RuntimeException("Transfer terminated with $status")
                        }
                    }

                    if (!run) {
                        break
                    }
                }
            } finally {
                p2pManager.removeGroup(p2pChannel, null)
                p2pManager.cancelConnect(p2pChannel, null)
            }
        }
    }

    /** Joining sometimes fails first time, for instance while another share feature lets go. */
    @SuppressLint("MissingPermission")
    private suspend fun joinGroup(config: WifiP2pConfig): WifiP2pInfo {
        var last: Throwable? = null
        for (attempt in 1..3) {
            try {
                p2pFuture = CompletableDeferred()
                if (p2pManager.requestGroupInfo(p2pChannel) != null) {
                    Diag.log("receive: leaving an old Wi-Fi Direct group")
                    p2pManager.removeGroupSuspend(p2pChannel)
                    delay(500)
                }
                p2pFuture = CompletableDeferred()
                p2pManager.connectSuspend(p2pChannel, config)
                val info = p2pFuture.awaitWithTimeout(
                    Duration.ofSeconds(12), "Waiting for P2P connect", R.string.error_p2p_failed
                ).first
                Diag.log("receive: joined Wi-Fi Direct on try $attempt")
                return info
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.log("receive: could not join Wi-Fi Direct, try $attempt", e)
                last = e
                p2pManager.cancelConnect(p2pChannel, null)
                delay(1000)
            }
        }
        throw last!!
    }

    /** The address can take a moment to become usable after joining. */
    private suspend fun openWebSocket(client: HttpClient, url: String): DefaultClientWebSocketSession {
        var last: Throwable? = null
        for (attempt in 1..6) {
            try {
                return client.webSocketSession(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.log("receive: sender not reachable, try $attempt", e)
                last = e
                delay(700)
            }
        }
        throw last!!
    }

    private fun saveArchive(
        zipStream: ZipInputStream,
        progress: ProgressCounter
    ): List<ReceivedFile> {
        val receivedFiles = mutableListOf<ReceivedFile>()
        var processedSize = 0L

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Disable validation as we only use the file name anyway
            dalvik.system.ZipPathValidator.setCallback(ZipPathValidatorCallback)
        }

        while (true) {
            val entry = zipStream.nextEntry ?: break
            if (entry.isDirectory) {
                continue
            }

            Log.d(P2pReceiverService.TAG, "Entry ${entry.name}")

            val entryFile = File(entry.name)
            val values = createContentValues(entryFile)

            try {
                val uri = contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                )
                    ?: throw RuntimeException("Failed to write ${entryFile.name} to media store")

                try {
                    val os = contentResolver.openOutputStream(uri)
                        ?: throw RuntimeException("Failed to open ${entryFile.name}")
                    val buffer = ByteArray(1024 * 1024 * 4)

                    os.use {
                        while (true) {
                            val readLen = zipStream.read(buffer)
                            if (readLen == -1) {
                                break
                            }
                            os.write(buffer, 0, readLen)

                            processedSize += readLen.toLong()
                            progress.update(processedSize)
                        }
                    }

                    receivedFiles.add(
                        ReceivedFile(
                            entryFile.name,
                            uri,
                            values.getAsString(MediaStore.Downloads.MIME_TYPE)
                        )
                    )
                } catch (e: Throwable) {
                    // Remove failed files
                    contentResolver.delete(uri, null, null)
                    throw e
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to receive ${entryFile.name}, stopping", e)
                break
            }
        }

        Log.d(TAG, "Received ${receivedFiles.size} files")

        return receivedFiles
    }

    private suspend fun waitForAction(taskId: Int) = suspendCancellableCoroutine {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getIntExtra("taskId", -1) != taskId) {
                    return
                }

                when (intent.action) {
                    ACTION_ACCEPTED -> it.resume(true) { cause, _, _ -> }
                    ACTION_DISMISSED -> it.resume(false) { cause, _, _ -> }
                }
            }
        }

        registerInternalBroadcastReceiver(receiver, IntentFilter().apply {
            addAction(ACTION_ACCEPTED)
            addAction(ACTION_DISMISSED)
        })

        it.invokeOnCancellation {
            unregisterReceiver(receiver)
        }
    }

    fun cancel(taskId: Int) {
        synchronized(currentTaskLock) {
            if (currentTaskId == taskId) {
                currentJob?.cancel(CancelledByUserException(false))
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()

        Log.d(TAG, "onDestroy")

        if (internalReceiverRegistered) {
            unregisterReceiver(internalReceiver)
        }
    }

    private fun showTextCopiedToast() {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(
                this@P2pReceiverService,
                R.string.msg_copied_to_clipboard,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /** A sender waiting for a yes or no, for screens such as TVs that don't pop up notifications. */
    data class Asking(val taskId: Int, val senderName: String, val fileCount: Int)

    companion object {
        private val _asking = MutableStateFlow<Asking?>(null)
        val asking = _asking.asStateFlow()

        fun answer(context: Context, taskId: Int, accept: Boolean) = context.sendBroadcast(
            Intent(if (accept) ACTION_ACCEPTED else ACTION_DISMISSED)
                .setPackage(context.packageName).putExtra("taskId", taskId)
        )

        fun getIntent(context: Context, p2pInfo: P2pInfo): Intent {
            return Intent(context, P2pReceiverService::class.java).apply {
                putExtra("p2p_info", p2pInfo)
            }
        }

        private val ACTION_DISMISSED = "${BuildConfig.APPLICATION_ID}.NOTIFICATION_DISMISSED"
        private val ACTION_ACCEPTED = "${BuildConfig.APPLICATION_ID}.NOTIFICATION_ACCEPTED"
        private val ACTION_CANCEL_RECEIVING = "${BuildConfig.APPLICATION_ID}.CANCEL_RECEIVING"
    }
}
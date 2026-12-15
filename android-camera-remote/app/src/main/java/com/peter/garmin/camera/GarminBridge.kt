package com.peter.garmin.camera

import android.content.Context
import com.garmin.android.connectiq.ConnectIQ
import com.garmin.android.connectiq.IQApp
import com.garmin.android.connectiq.IQDevice
import com.garmin.android.connectiq.exception.InvalidStateException
import com.garmin.android.connectiq.exception.ServiceUnavailableException
import java.text.Normalizer

class GarminBridge(context: Context, private val listener: Listener) {
    interface Listener {
        fun onGarminStatus(status: String)
        fun onWatchCommand(command: RemoteProtocol.WatchCommand)
    }

    private val appContext = context.applicationContext
    private val connectIQ = ConnectIQ.getInstance(appContext, ConnectIQ.IQConnectType.WIRELESS)
    private val watchApp = IQApp(RemoteProtocol.WATCH_APP_ID)
    private var selectedDevice: IQDevice? = null
    private var sdkReady = false

    private val sdkListener = object : ConnectIQ.ConnectIQListener {
        override fun onInitializeError(status: ConnectIQ.IQSdkErrorStatus) {
            sdkReady = false
            listener.onGarminStatus("Garmin SDK 錯誤：${status.name}")
        }

        override fun onSdkReady() {
            sdkReady = true
            selectKnownDevice()
        }

        override fun onSdkShutDown() {
            sdkReady = false
            listener.onGarminStatus("Garmin 連線已停止")
        }
    }

    fun start() {
        listener.onGarminStatus("正在連接 Garmin Connect…")
        connectIQ.initialize(appContext, true, sdkListener)
    }

    fun stop() {
        if (!sdkReady) return
        runCatching {
            connectIQ.unregisterAllForEvents()
            connectIQ.shutdown(appContext)
        }
    }

    fun send(payload: Map<String, Any>, completion: ((Boolean) -> Unit)? = null) {
        val device = selectedDevice
        if (device == null) {
            completion?.invoke(false)
            return
        }
        try {
            connectIQ.sendMessage(device, watchApp, payload) { _, _, status ->
                if (status != ConnectIQ.IQMessageStatus.SUCCESS) {
                    listener.onGarminStatus("訊息傳送失敗：${status.name}")
                }
                completion?.invoke(status == ConnectIQ.IQMessageStatus.SUCCESS)
            }
        } catch (_: InvalidStateException) {
            listener.onGarminStatus("Garmin SDK 尚未就緒")
            completion?.invoke(false)
        } catch (_: ServiceUnavailableException) {
            listener.onGarminStatus("請開啟 Garmin Connect")
            completion?.invoke(false)
        }
    }

    private fun selectKnownDevice() {
        try {
            val connected = connectIQ.connectedDevices.orEmpty()
            val known = connectIQ.knownDevices.orEmpty()
            selectedDevice = connected.firstOrNull(::isFenixWatch)
                ?: known.firstOrNull(::isFenixWatch)

            val device = selectedDevice
            if (device == null) {
                listener.onGarminStatus("找不到 fēnix 8，請確認 Garmin Connect")
                return
            }

            listener.onGarminStatus("${device.friendlyName}：${connectIQ.getDeviceStatus(device).name}")
            connectIQ.registerForDeviceEvents(device) { updated, status ->
                selectedDevice = updated
                listener.onGarminStatus("${updated.friendlyName}：${status.name}")
            }
            connectIQ.registerForAppEvents(device, watchApp) { _, _, message, status ->
                if (status == ConnectIQ.IQMessageStatus.SUCCESS) {
                    RemoteProtocol.parseWatchMessage(message)?.let(listener::onWatchCommand)
                }
            }
            connectIQ.getApplicationInfo(
                RemoteProtocol.WATCH_APP_ID,
                device,
                object : ConnectIQ.IQApplicationInfoListener {
                    override fun onApplicationInfoReceived(app: IQApp) {
                        listener.onGarminStatus("${device.friendlyName} · GCamera 已就緒")
                    }

                    override fun onApplicationNotInstalled(applicationId: String) {
                        listener.onGarminStatus("${device.friendlyName} · 尚未安裝手錶 App")
                    }
                }
            )
        } catch (_: InvalidStateException) {
            listener.onGarminStatus("Garmin SDK 尚未就緒")
        } catch (_: ServiceUnavailableException) {
            listener.onGarminStatus("請開啟 Garmin Connect")
        }
    }

    private fun isFenixWatch(device: IQDevice): Boolean {
        val normalized = Normalizer.normalize(device.friendlyName, Normalizer.Form.NFD)
            .replace("\\p{M}+".toRegex(), "")
            .lowercase()
        return normalized.contains("fenix")
    }
}

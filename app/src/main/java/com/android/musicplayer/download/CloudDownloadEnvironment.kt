package com.android.musicplayer.download

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.ContextCompat
import com.android.musicplayer.utils.AppPreferences

/** 当前网络是否允许下载；不允许时带上用户可理解的等待原因。 */
data class DownloadNetworkState(
    val allowed: Boolean,
    val waitingReason: DownloadWaitReason?
)

fun interface DownloadNetworkGate {
    fun current(): DownloadNetworkState
}

fun interface DownloadServiceLauncher {
    /** 返回 false 表示系统拒绝了本次前台服务启动。 */
    fun launch(): Boolean
}

/**
 * Android 环境相关逻辑集中在装配层，下载调度器本身可在 JVM 上完整测试。
 * 默认遵循用户的“仅 Wi-Fi 下载”设置；没有网络时给出等待网络的原因。
 */
object CloudDownloadEnvironment {

    fun networkGate(context: Context): DownloadNetworkGate {
        val appContext = context.applicationContext
        return DownloadNetworkGate {
            val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
            val network = connectivity?.activeNetwork
            val capabilities = network?.let { connectivity.getNetworkCapabilities(it) }
            val hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            if (!hasInternet) {
                DownloadNetworkState(allowed = false, waitingReason = DownloadWaitReason.NETWORK)
            } else {
                val wifiOnly = AppPreferences.isCloudWifiOnly(appContext)
                if (wifiOnly && !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                    DownloadNetworkState(allowed = false, waitingReason = DownloadWaitReason.WIFI)
                } else {
                    DownloadNetworkState(allowed = true, waitingReason = null)
                }
            }
        }
    }

    fun serviceLauncher(context: Context): DownloadServiceLauncher {
        val appContext = context.applicationContext
        return DownloadServiceLauncher {
            val intent = Intent(appContext, CloudDownloadService::class.java)
                .setAction(CloudDownloadService.ACTION_START)
            try {
                ContextCompat.startForegroundService(appContext, intent)
                true
            } catch (e: Exception) {
                android.util.Log.w("CloudDownload", "Unable to start download foreground service")
                false
            }
        }
    }
}

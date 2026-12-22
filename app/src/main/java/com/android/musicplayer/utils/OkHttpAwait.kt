package com.android.musicplayer.utils

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 用 enqueue 执行请求并支持协程取消：暂停下载、退出页面或销毁作用域时能立即取消底层连接，
 * 不会让挂起的 execute() 阻塞到读超时才响应取消。
 */
suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isCancelled) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isCancelled) {
                runCatching { response.close() }
            } else {
                continuation.resume(response)
            }
        }
    })
}

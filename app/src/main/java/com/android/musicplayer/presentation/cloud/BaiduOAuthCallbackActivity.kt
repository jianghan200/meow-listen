package com.android.musicplayer.presentation.cloud

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.android.musicplayer.presentation.main.MainActivity

/**
 * 百度授权完成后的透明中转页。只把结果安全地转交给 MainActivity；
 * 真正的 token 领取仍需要本机保存的 session secret，不经过 URL。
 */
class BaiduOAuthCallbackActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val status = intent?.data?.getQueryParameter("status")
        val reason = intent?.data?.getQueryParameter("reason")
        val next = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_OPEN_CLOUD, true)
            status?.let { putExtra(MainActivity.EXTRA_CLOUD_AUTH_STATUS, it) }
            reason?.let { putExtra(MainActivity.EXTRA_CLOUD_AUTH_REASON, it) }
        }
        startActivity(next)
        finish()
    }

}

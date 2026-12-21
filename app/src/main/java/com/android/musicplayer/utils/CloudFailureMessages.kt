package com.android.musicplayer.utils

import android.content.Context
import androidx.annotation.StringRes
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason

@StringRes
fun CloudFailureReason.messageRes(): Int = when (this) {
    CloudFailureReason.NOT_CONFIGURED -> R.string.cloud_error_not_configured
    CloudFailureReason.NOT_CONNECTED -> R.string.cloud_error_not_connected
    CloudFailureReason.AUTH_REQUIRED -> R.string.cloud_error_auth_required
    CloudFailureReason.AUTH_DENIED -> R.string.cloud_error_auth_denied
    CloudFailureReason.NETWORK -> R.string.cloud_error_network
    CloudFailureReason.QUOTA -> R.string.cloud_error_quota
    CloudFailureReason.PERMISSION -> R.string.cloud_error_permission
    CloudFailureReason.NOT_FOUND -> R.string.cloud_error_not_found
    CloudFailureReason.SERVER -> R.string.cloud_error_server
    CloudFailureReason.STORAGE_FULL -> R.string.cloud_error_storage_full
    CloudFailureReason.INCOMPLETE -> R.string.cloud_error_incomplete
    CloudFailureReason.BACKGROUND_LIMIT -> R.string.cloud_error_background_limit
    CloudFailureReason.UNKNOWN -> R.string.cloud_error_unknown
}

fun CloudException.userMessage(context: Context): String =
    context.getString(reason.messageRes())

fun CloudFailureReason.message(context: Context): String =
    context.getString(messageRes())

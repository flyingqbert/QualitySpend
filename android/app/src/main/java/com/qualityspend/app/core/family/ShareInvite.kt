package com.qualityspend.app.core.family

import android.content.Context
import android.content.Intent

/** The system share sheet with an invite's [text] (the join link and the code). */
fun Context.shareInvite(text: String, chooserTitle: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

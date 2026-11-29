package com.mindtype.ai.keyboard.clipboard

import android.content.ClipboardManager
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ClipboardManagerHelper(context: Context) {
    private val appContext = context.applicationContext
    private val dao = AppDatabase.getDatabase(appContext).clipboardDao()
    private val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var isListening = false

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        val clipData = clipboard.primaryClip ?: return@OnPrimaryClipChangedListener
        if (clipData.itemCount == 0) return@OnPrimaryClipChangedListener

        val text = clipData.getItemAt(0).text?.toString()?.trim()
        if (!text.isNullOrBlank() && text.length <= MAX_CLIP_LENGTH) {
            scope.launch {
                val lastText = dao.getLastItemContent()
                if (text != lastText) {
                    dao.insertAndTrim(ClipboardItem(content = text))
                }
            }
        }
    }

    fun startListening() {
        if (isListening) return
        clipboard.addPrimaryClipChangedListener(clipListener)
        isListening = true
    }

    fun stopListening() {
        if (isListening) {
            clipboard.removePrimaryClipChangedListener(clipListener)
            isListening = false
        }
        scope.cancel()
    }

    companion object {
        private const val MAX_CLIP_LENGTH = 4096
    }
}
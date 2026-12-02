package com.bytedance.spatialagendawall.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.bytedance.spatialagendawall.data.NoteMediaStore
import com.bytedance.spatialagendawall.domain.NoteAttachment
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MediaImportResult(val token: String, val attachment: NoteAttachment? = null, val failed: Boolean = false)

object MediaImport {
    private val mutableResult = MutableStateFlow<MediaImportResult?>(null)
    val result = mutableResult.asStateFlow()
    fun request(context: Context, token: String, mime: String) {
        context.startActivity(Intent(context, MediaImportActivity::class.java).putExtra("token", token).putExtra("mime", mime)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun deliver(result: MediaImportResult) { mutableResult.value = result }
    fun consume(token: String) { if (mutableResult.value?.token == token) mutableResult.value = null }
}

/** Android's system document picker supplies a single scoped read grant; the Stage remains alive. */
class MediaImportActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pickedUri: Uri? = null
    private var resultDelivered = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pickedUri = savedInstanceState?.getString("pickedUri")?.let(Uri::parse)
        if (pickedUri != null) copySelected(pickedUri!!)
        else if (savedInstanceState == null) {
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = intent.getStringExtra("mime") ?: "*/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, 92)
            } catch (_: Exception) { finishWith(null, true) }
        }
    }
    @Deprecated("Activity result bridge")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 92) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) finishWith(null, false)
        else { pickedUri = uri; copySelected(uri) }
    }
    private fun copySelected(uri: Uri) = scope.launch {
        try { finishWith(withContext(Dispatchers.IO) { NoteMediaStore(applicationContext).import(uri) }, false) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { finishWith(null, true) }
    }
    private fun finishWith(attachment: NoteAttachment?, failed: Boolean) {
        resultDelivered = true
        MediaImport.deliver(MediaImportResult(intent.getStringExtra("token").orEmpty(), attachment, failed))
        finish()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        pickedUri?.let { outState.putString("pickedUri", it.toString()) }
        super.onSaveInstanceState(outState)
    }
    override fun onDestroy() {
        scope.cancel()
        if (!isChangingConfigurations && !resultDelivered)
            MediaImport.deliver(MediaImportResult(intent.getStringExtra("token").orEmpty()))
        super.onDestroy()
    }
}

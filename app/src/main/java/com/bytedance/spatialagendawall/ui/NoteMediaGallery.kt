package com.bytedance.spatialagendawall.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bytedance.spatialagendawall.R
import com.bytedance.spatialagendawall.data.NoteMediaStore
import com.bytedance.spatialagendawall.domain.*
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun NoteMediaGallery(attachments: List<NoteAttachment>, compact: Boolean = false, active: Boolean = true, onRemove: ((NoteAttachment) -> Unit)? = null) {
    val c = LocalContext.current
    var expanded by remember(attachments.map { it.id }) { mutableStateOf(false) }
    if (compact && attachments.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${c.getString(R.string.attachments_label)} · ${attachments.size}", color = Color(0xFF242923))
            Button(onClick = { expanded = !expanded }) { Text(c.getString(if (expanded) R.string.close else R.string.view_content)) }
        }
        if (!expanded) return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        attachments.forEach { attachment -> key(attachment.id) {
            Column(Modifier.fillMaxWidth().background(Color(0xFFECECE5)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(attachment.displayName, fontSize = 17.sp, color = Color(0xFF242923))
                if (attachment.kind == AttachmentKind.IMAGE) MediaImage(attachment, compact)
                else MediaPlayback(attachment, compact, active)
                onRemove?.let { remove -> Button(onClick = { remove(attachment) }) { Text(c.getString(R.string.remove_attachment)) } }
            }
        } }
    }
}

@Composable
private fun MediaImage(attachment: NoteAttachment, compact: Boolean) {
    val c = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, attachment.relativePath) {
        value = withContext(Dispatchers.IO) { runCatching {
            val file = NoteMediaStore(c).file(attachment)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            var sample = 1
            val limit = if (compact) 384 else 1200
            while (options.outWidth / sample > limit || options.outHeight / sample > limit) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }.getOrNull() }
    }
    bitmap?.let { Image(it, attachment.displayName, contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().height(if (compact) 150.dp else 260.dp)) }
        ?: Text(c.getString(R.string.media_unavailable), color = Color(0xFF525B53))
}

/** One foreground player owns audio focus. A TextureView embeds video into the attachment's 2D texture. */
internal class NotePlayer(context: Context, attachment: NoteAttachment) {
    private val app = context.applicationContext as Application
    private val audio = context.getSystemService(AudioManager::class.java)
    private val player = MediaPlayer()
    var ready by mutableStateOf(false); private set
    var playing by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var position by mutableIntStateOf(0); private set
    var duration by mutableIntStateOf(0); private set
    private var surface: Surface? = null
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0) pause() }.build()
    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStopped(activity: Activity) { if (activity is com.bytedance.spatialagendawall.platform.LaunchActivity) pause() }
        override fun onActivityCreated(a: Activity, b: Bundle?) {}
        override fun onActivityStarted(a: Activity) {}
        override fun onActivityResumed(a: Activity) {}
        override fun onActivityPaused(a: Activity) { if (a is com.bytedance.spatialagendawall.platform.LaunchActivity) pause() }
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
    }
    init {
        app.registerActivityLifecycleCallbacks(lifecycle)
        try {
            player.setAudioAttributes(attributes)
            player.setOnPreparedListener { ready = true; duration = it.duration }
            player.setOnCompletionListener { playing = false; position = duration; audio.abandonAudioFocusRequest(focus) }
            player.setOnErrorListener { _, _, _ -> failed = true; playing = false; ready = false; audio.abandonAudioFocusRequest(focus); true }
            player.setDataSource(NoteMediaStore(context).file(attachment).path)
            player.prepareAsync()
        } catch (_: Exception) { failed = true }
    }
    fun setSurface(texture: SurfaceTexture?) {
        runCatching { player.setSurface(null) }
        surface?.release(); surface = texture?.let(::Surface)
        runCatching { player.setSurface(surface) }
    }
    fun toggle() {
        if (!ready) return
        if (playing) pause() else if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            runCatching { if (position >= duration) player.seekTo(0); player.start(); playing = true }
                .onFailure { failed = true; playing = false; audio.abandonAudioFocusRequest(focus) }
        }
    }
    fun pause() {
        if (playing) runCatching { player.pause() }
        playing = false
        audio.abandonAudioFocusRequest(focus)
    }
    fun seek(delta: Int) { if (ready) runCatching { player.seekTo((player.currentPosition.toLong() + delta).coerceIn(0, duration.toLong()).toInt()) } }
    fun update() { if (ready) runCatching { position = player.currentPosition } }
    fun close() { pause(); app.unregisterActivityLifecycleCallbacks(lifecycle); player.release(); surface?.release(); surface = null }
}

@Composable
private fun MediaPlayback(attachment: NoteAttachment, compact: Boolean, active: Boolean) {
    val c = LocalContext.current
    var opened by remember(attachment.id) { mutableStateOf(false) }
    if (!opened) {
        Button(onClick = { opened = true }) { Text(c.getString(if (attachment.kind == AttachmentKind.VIDEO) R.string.open_video else R.string.open_audio)) }
        return
    }
    val session = remember(attachment.id) { NotePlayer(c, attachment) }
    DisposableEffect(session) { onDispose { session.close() } }
    LaunchedEffect(session, active) { if (!active) session.pause() }
    LaunchedEffect(session) { while (true) { session.update(); delay(250) } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (attachment.kind == AttachmentKind.VIDEO) AndroidView(
            factory = { context -> TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { session.setSurface(t) }
                    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
                    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { session.pause(); session.setSurface(null); return true }
                    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
                }
            } }, modifier = Modifier.fillMaxWidth().aspectRatio((attachment.width ?: 16).toFloat() / (attachment.height ?: 9)).heightIn(max = if (compact) 180.dp else 320.dp))
        if (session.failed) Text(c.getString(R.string.media_playback_failed), color = Color(0xFFB43435))
        else Text("${timeLabel(session.position)} / ${timeLabel(session.duration)}", color = Color(0xFF242923))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = session.ready, onClick = { session.seek(-10_000) }) { Text("−10s") }
            Button(enabled = session.ready, onClick = session::toggle) { Text(c.getString(if (session.playing) R.string.pause else R.string.play_media)) }
            Button(enabled = session.ready, onClick = { session.seek(10_000) }) { Text("+10s") }
            Button(modifier = Modifier.semantics { contentDescription = c.getString(R.string.close) + ": " + attachment.displayName }, onClick = { opened = false }) { Text(c.getString(R.string.close)) }
        }
    }
}

private fun timeLabel(ms: Int) = "%d:%02d".format(ms / 60_000, (ms / 1000) % 60)

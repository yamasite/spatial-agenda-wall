package com.bytedance.spatialagendawall.ui

import android.content.ContentValues
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.bytedance.spatialagendawall.R
import com.bytedance.spatialagendawall.data.AgendaRepository
import com.bytedance.spatialagendawall.domain.AttachmentKind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AgendaMediaJourneyTest {
    @Test fun selectThreeMediaTypesSaveAndOpenVideo() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val c = ins.targetContext
        val device = UiDevice.getInstance(ins)
        var step = "Start"
        fun nodes(): List<AccessibilityNodeInfo> {
            ins.uiAutomation.clearCache()
            val result = mutableListOf<AccessibilityNodeInfo>()
            fun walk(node: AccessibilityNodeInfo?) {
                if (node == null) return
                result += node
                for (i in 0 until node.childCount) walk(node.getChild(i))
            }
            ins.uiAutomation.windows.forEach { walk(it.root) }
            if (result.isEmpty()) walk(ins.uiAutomation.rootInActiveWindow)
            return result
        }
        fun waitFor(scroll: Boolean = false, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
            val end = SystemClock.uptimeMillis() + 15_000
            var nextScroll = 0L
            while (SystemClock.uptimeMillis() < end) {
                val current = nodes()
                current.firstOrNull { it.isVisibleToUser && predicate(it) }?.let { return it }
                // Emulator 6.3 may overlay the picker with a compositor-load advisory.
                // Dismiss only its published Ignore action; retain every application window.
                current.firstOrNull { it.packageName?.toString() == "com.picoxr.systemui" &&
                    it.text?.toString() in setOf("忽略", "Ignore") }?.let { advisory ->
                    var action: AccessibilityNodeInfo? = advisory
                    while (action != null) {
                        if (action.performAction(AccessibilityNodeInfo.ACTION_CLICK)) break
                        action = action.parent
                    }
                }
                if (scroll && SystemClock.uptimeMillis() > nextScroll) {
                    val containers = current.filter { it.packageName?.toString() == c.packageName && it.isScrollable }
                    if (containers.none { it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) })
                        containers.firstOrNull { it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }
                    nextScroll = SystemClock.uptimeMillis() + 600
                }
                SystemClock.sleep(100)
            }
            device.dumpWindowHierarchy(File(c.getExternalFilesDir(null), "media-journey-failure.xml"))
            error("Expected native media node missing at $step")
        }
        fun clickNode(node: AccessibilityNodeInfo) {
            repeat(6) {
                var current: AccessibilityNodeInfo? = node
                while (current != null) {
                    current.refresh()
                    if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                    current = current.parent
                }
                SystemClock.sleep(100)
            }
            // DocumentsUI is a conventional Android Activity. Some ListView rows
            // expose bounds but reject ACTION_CLICK; use its native touchscreen,
            // then verify the next picker state. Never use this for Stage controls.
            if (node.packageName?.toString() == "com.android.documentsui") {
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                if (!bounds.isEmpty && device.click(bounds.centerX(), bounds.centerY())) return
            }
            device.dumpWindowHierarchy(File(c.getExternalFilesDir(null), "media-journey-failure.xml"))
            error("No click action at $step: ${node.text} / ${node.viewIdResourceName}")
        }
        fun click(id: Int, scroll: Boolean = false) { step = c.getString(id); clickNode(waitFor(scroll) { it.text?.toString() == c.getString(id) }) }
        fun setText(node: AccessibilityNodeInfo, text: String) {
            assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }))
        }
        val title = "Media demo ${System.currentTimeMillis()}"
        c.startActivity(c.packageManager.getLaunchIntentForPackage(c.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        click(R.string.new_note)
        waitFor { it.contentDescription?.toString() == c.getString(R.string.title) }
        var editable = nodes().filter { it.isEditable && it.packageName?.toString() == c.packageName }
        assertTrue(editable.size >= 2)
        setText(editable[0], title)
        setText(editable[1], "# A richer note\n**Bold** and *italic*, __underline__, ~~strike~~ and ==highlight==.\n- Picture, audio and video\n> Everything stays with this note.\n`local media`")
        click(R.string.rich_text_enabled, true)
        val originals = mutableListOf<android.net.Uri>()
        try {
            listOf(Triple("sample.png", "image/png", R.string.add_image), Triple("sample.wav", "audio/wav", R.string.add_audio), Triple("sample.mp4", "video/mp4", R.string.add_video)).forEach { (asset, mime, button) ->
                println("Importing fixture: $asset")
                val name = "agenda-${System.currentTimeMillis()}-$asset"
                val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })!!
                originals += uri
                c.contentResolver.openOutputStream(uri)!!.use { output -> ins.context.assets.open("media/$asset").use { it.copyTo(output) } }
                c.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                click(button, true)
                step = "System picker for $asset"
                waitFor { it.packageName?.toString() == "com.android.documentsui" }
                clickNode(waitFor { it.packageName?.toString() == "com.android.documentsui" &&
                    it.contentDescription?.toString() in setOf("显示根目录", "Show roots") })
                clickNode(waitFor { it.packageName?.toString() == "com.android.documentsui" &&
                    it.viewIdResourceName == "android:id/title" &&
                    (it.text?.toString()?.startsWith("下载") == true || it.text?.toString() == "Downloads") })
                // DocumentsUI persists its grid/list preference. Use the published
                // List view control so file-row click semantics are consistent.
                nodes().firstOrNull { it.packageName?.toString() == "com.android.documentsui" &&
                    it.contentDescription?.toString() in setOf("列表视图", "List view") }?.let(::clickNode)
                val chosen = waitFor { it.packageName?.toString() == "com.android.documentsui" &&
                    (it.text?.toString() == name || it.contentDescription?.toString()?.startsWith("$name,") == true) }
                clickNode(chosen)
                step = "Copied $asset"
                waitFor(true) { it.packageName?.toString() == c.packageName && it.text?.toString() == name }
            }
            click(R.string.save_to_library)
            waitFor { it.text?.toString() == title && !it.isEditable }
            val note = AgendaRepository(c).load().single { it.title == title }
            assertEquals("markdown", note.bodyFormat)
            assertEquals(setOf(AttachmentKind.IMAGE, AttachmentKind.AUDIO, AttachmentKind.VIDEO), note.attachments.map { it.kind }.toSet())
            originals.forEach { c.contentResolver.delete(it, null, null) }; originals.clear()
            clickNode(waitFor { it.contentDescription?.toString() == c.getString(R.string.view_content) + ": " + title })
            click(R.string.open_audio, true)
            click(R.string.play_media, true)
            waitFor { it.text?.toString() == c.getString(R.string.pause) }
            SystemClock.sleep(1200)
            waitFor(true) { it.text?.toString()?.matches(Regex("0:0[1-5] / 0:0[56]")) == true }
            click(R.string.pause)
            clickNode(waitFor { it.contentDescription?.toString() == c.getString(R.string.close) + ": " + note.attachments.single { a -> a.kind == AttachmentKind.AUDIO }.displayName })
            click(R.string.open_video, true)
            click(R.string.play_media, true)
            waitFor { it.text?.toString() == c.getString(R.string.pause) }
            SystemClock.sleep(1200)
            waitFor(true) { it.text?.toString()?.matches(Regex("0:0[1-5] / 0:0[56]")) == true }
            click(R.string.pause)
            waitFor { it.text?.toString() == c.getString(R.string.play_media) }
            // Repeated native placement destroys the preview and the old card. The
            // shared ShaderGraph must remain valid and all media must retain ownership.
            click(R.string.back_to_tasks)
            var previousAnchor: java.util.UUID? = null
            repeat(2) {
                step = "Place media note ${it + 1}"
                clickNode(waitFor { it.contentDescription?.toString() == c.getString(R.string.place) + ": " + title })
                click(R.string.attach_to_detected_surface)
                waitFor { it.text?.toString() == c.getString(R.string.status_attached) }
                val moved = AgendaRepository(c).load().single { it.uuid == note.uuid }
                assertNotNull(moved.anchorUuid)
                assertNotEquals(previousAnchor, moved.anchorUuid)
                assertEquals(note.body, moved.body)
                assertEquals(note.attachments, moved.attachments)
                previousAnchor = moved.anchorUuid
            }
            File(c.getExternalFilesDir(null), "media-demo-note-id.txt").writeText(note.uuid.toString())
            // Keep this one demonstration note active for native visual and restart acceptance.
        } finally { originals.forEach { c.contentResolver.delete(it, null, null) } }
    }
}

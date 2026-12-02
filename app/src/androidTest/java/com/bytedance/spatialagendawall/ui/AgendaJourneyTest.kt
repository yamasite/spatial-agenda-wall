package com.bytedance.spatialagendawall.ui

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.bytedance.spatialagendawall.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AgendaJourneyTest {
    @Test fun createPlanCompleteTrashAndUndo() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val context = ins.targetContext
        val device = UiDevice.getInstance(ins)
        device.wakeUp()
        fun s(id: Int) = context.getString(id)
        fun find(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            fun walk(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null) return null
                if (predicate(node)) return node
                for (i in 0 until node.childCount) walk(node.getChild(i))?.let { return it }
                return null
            }
            for (window in ins.uiAutomation.windows) walk(window.root)?.let { return it }
            return walk(ins.uiAutomation.rootInActiveWindow)
        }
        fun waitFor(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
            val end = SystemClock.uptimeMillis() + 12_000
            while (SystemClock.uptimeMillis() < end) {
                find(predicate)?.let { return it }; SystemClock.sleep(100)
            }
            device.takeScreenshot(File(context.getExternalFilesDir(null), "journey-failure.png"))
            device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "journey-failure.xml"))
            error("Expected accessible node was not found")
        }
        fun clickNode(node: AccessibilityNodeInfo) {
            var current: AccessibilityNodeInfo? = node
            while (current != null) {
                if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                current = current.parent
            }
            error("No published click action")
        }
        fun click(id: Int) = clickNode(waitFor { it.text?.toString() == s(id) })
        fun clickDescription(value: String) = clickNode(waitFor { it.contentDescription?.toString() == value })
        val title = "Agenda UI ${System.currentTimeMillis()}"
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        click(R.string.new_note)
        waitFor { it.contentDescription?.toString() == s(R.string.title) }
        val field = waitFor { it.isEditable && it.packageName?.toString() == context.packageName }
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, title) }
        assertTrue("Title input accepts text", field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
        device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "journey-input.xml"))
        click(R.string.save_to_library)
        waitFor { it.text?.toString() == title && !it.isEditable }
        clickDescription(s(R.string.add_my_day) + ": " + title)
        click(R.string.my_day)
        waitFor { it.text?.toString() == title }
        clickDescription(context.getString(R.string.complete_task_label, title))
        waitFor { it.text?.toString() == s(R.string.completion_cheer) }
        device.takeScreenshot(File(context.getExternalFilesDir(null), "journey-my-day.png"))
        clickDescription(s(R.string.delete) + ": " + title)
        waitFor { it.text?.toString() == s(R.string.moved_to_trash) }
        click(R.string.undo)
        waitFor { it.text?.toString() == title }
        clickDescription(s(R.string.delete) + ": " + title)
        click(R.string.trash)
        waitFor { it.text?.toString() == title }
        device.takeScreenshot(File(context.getExternalFilesDir(null), "journey-trash.png"))
        // Only this test's task is changed; leave it in recoverable trash.
    }
}

package com.bytedance.spatialagendawall.content

import android.content.Context
import com.bytedance.spatialagendawall.R
import com.bytedance.spatialagendawall.domain.SavedNote
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.ui.foundation.content.setAccessibilityActions

internal fun publishNoteAccessibility(content: SpatialViewContent, entity: Entity,
    note: SavedNote, context: Context, complete: () -> Unit) {
    val label = context.getString(R.string.complete)
    entity.components.set(AccessibilityComponent(label = note.title, value = label).apply {
        isAccessibilityElement = true
    })
    content.setAccessibilityActions(entity = entity, semanticId = "agenda.note.${note.uuid}") {
        onClick(label = label) { complete(); true }
    }
}

internal fun updateNoteAccessibility(entity: Entity, note: SavedNote, context: Context, contentPanel: Entity) {
    entity.components[AccessibilityComponent::class.java]?.apply {
        label = note.title
        value = context.getString(if (note.completed) R.string.complete else R.string.only_open)
    }
    contentPanel.components[AccessibilityComponent::class.java]?.label = note.title
}

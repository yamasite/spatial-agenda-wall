package com.bytedance.spatialagendawall.content

import com.bytedance.spatialagendawall.domain.DropCheck
import com.bytedance.spatialagendawall.domain.SavedNote
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.gesture.data.InputDevicePose
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind

internal class NoteDragContext(val note: SavedNote, val worldStart: Vector3, val inputStart: Vector3,
    var pose: InputDevicePose, var kind: InteractionKind) {
    var worldPosition = worldStart
    var target: DropCheck? = null
}

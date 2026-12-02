package com.bytedance.spatialagendawall.content

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.onSizeChanged
import com.bytedance.spatialagendawall.platform.SpatialPermission
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.bytedance.spatialagendawall.R
import com.bytedance.spatialagendawall.data.AgendaRepository
import com.bytedance.spatialagendawall.domain.*
import com.bytedance.spatialagendawall.ui.AgendaPanel
import com.bytedance.spatialagendawall.ui.NoteSurface
import com.bytedance.spatialagendawall.ui.theme.AgendaWallColors
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.ecs.resource.AssetBundle
import com.pico.spatial.core.ecs.resource.ShaderGraphMaterial
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Quat
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.plane.PlaneTrackingManager
import com.pico.spatial.sense.world.WorldTrackingManager
import com.pico.spatial.sense.world.WorldTrackingResult
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import com.pico.spatial.ui.foundation.gesture.*
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

@Composable
fun HomeStage() {
    val context = LocalContext.current
    val controller = remember { AgendaController(AgendaRepository(context)) }
    val notes by controller.notes.collectAsState()
    val scope = rememberCoroutineScope()
    val uiPreferences = remember { context.getSharedPreferences("agenda_wall_ui", 0) }
    var feedbackSound by remember { mutableStateOf(uiPreferences.getBoolean("feedback_sound", true)) }
    var feedbackMotion by remember { mutableStateOf(uiPreferences.getBoolean("feedback_motion", true)) }
    val feedback = remember { PaperFeedback(context, scope) }
    SideEffect { feedback.soundEnabled = feedbackSound; feedback.motionEnabled = feedbackMotion }
    DisposableEffect(feedback) { onDispose { feedback.close() } }
    val spatialGranted by SpatialPermission.granted.collectAsState()
    var pendingPlacement by remember { mutableStateOf<UUID?>(null) }
    var planeCount by remember { mutableIntStateOf(0) }
    var previewOnSurface by remember { mutableStateOf(false) }
    val scene = remember { AgendaScene() }
    var ready by remember { mutableStateOf(false) }
    var sceneMounted by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var panelVisible by remember { mutableStateOf(true) }
    var previewId by remember { mutableStateOf<UUID?>(null) }
    var placing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var dragContext by remember { mutableStateOf<NoteDragContext?>(null) }
    var pendingDragNote by remember { mutableStateOf<SavedNote?>(null) }
    var dragNotice by remember { mutableStateOf("") }
    var dragGuide by remember { mutableIntStateOf(R.string.drag_target_hint) }
    var guideHeightPx by remember { mutableIntStateOf(0) }
    var undoId by remember { mutableStateOf<UUID?>(null) }
    var paletteName by remember { mutableStateOf(context.getSharedPreferences("agenda_wall_ui", 0).getString("palette", "midnight") ?: "midnight") }
    val palette = when (paletteName) { "warm" -> AgendaWallColors.warm; "ocean" -> AgendaWallColors.ocean; else -> AgendaWallColors.midnight }
    var today by remember { mutableStateOf(LocalDate.now().toString()) }
    val density = LocalDensity.current
    val converter = LocalPhysicalLengthConverter.current
    val currentNotes by rememberUpdatedState(notes)
    LaunchedEffect(dragNotice) { if (dragNotice.isNotEmpty()) { delay(3000); dragNotice = "" } }

    fun failure(error: Throwable) {
        android.util.Log.e("AgendaOperation", "Agenda operation failed", error)
        if (error is CancellationException) throw error
        message = context.getString(when ((error as? ValidationException)?.reason) {
            SaveError.EMPTY -> R.string.status_generate_required
            SaveError.DATE -> R.string.error_due_date
            SaveError.ATTACHMENTS -> R.string.media_limit_hint
            SaveError.LIMIT -> R.string.error_capacity
            SaveError.MISSING -> R.string.error_missing_note
            null -> R.string.error_storage
        })
    }

    fun restoreDragSource(note: SavedNote, animate: Boolean) {
        val card = scene.noteEntities[note.uuid] ?: return
        feedback.remove(note.uuid)
        val target = Vector3(note.offsetX, note.offsetY, note.offsetZ)
        if (animate) feedback.release(note.uuid, card, target)
        else card.components[TransformComponent::class.java]?.apply {
            setPosition(target); setEulerAngles(com.pico.spatial.core.math.EulerAngles(0f, 0f, 0f)); setScaleVector(Vector3(1f))
        }
    }

    fun cancelDrag(showPanel: Boolean = false) {
        val source = dragContext?.note ?: pendingDragNote
        dragContext = null; pendingDragNote = null
        previewId = null; previewOnSurface = false; scene.cancelPreview()
        source?.let { restoreDragSource(it, true) }
        panelVisible = showPanel
        dragNotice = context.getString(R.string.drag_returned)
    }

    fun cancelPlacement() {
        if (placing) return
        if (dragContext != null || pendingDragNote != null) { cancelDrag(true); return }
        previewId = null
        previewOnSurface = false
        scene.cancelPreview()
        panelVisible = true
        message = context.getString(R.string.status_placement_cancelled)
    }

    fun place(note: SavedNote) {
        if (placing || busy || dragContext != null) return
        if (!spatialGranted) {
            pendingPlacement = note.uuid
            message = context.getString(R.string.spatial_permission_needed)
            SpatialPermission.request(context)
            return
        }
        previewId = note.uuid
        previewOnSurface = false
        scene.preview(note)
        panelVisible = false
        message = context.getString(R.string.hint_preview_active)
    }

    fun commitPlacement(id: UUID, worldPosition: Vector3, rotation: Quat, fromDrag: Boolean = false) {
        if (placing) return
        placing = true
        scope.launch {
            var created: UUID? = null
            var durable = false
            var succeeded = false
            try {
                val note = currentNotes.firstOrNull { it.uuid == id && it.deletedAt == 0L } ?: return@launch
                when (val result = WorldTrackingManager.createAnchor(worldPosition, rotation.toEulerAngles(), "AgendaNote_$id")) {
                    is WorldTrackingResult.Success -> {
                        val anchor = result.data ?: error("Empty anchor result")
                        created = anchor.anchorUUID
                        if (previewId != id) { WorldTrackingManager.removeAnchor(anchor.anchorUUID); created = null; return@launch }
                        val saved = controller.change(id) { require(it.deletedAt == 0L); it.copy(anchorUuid = anchor.anchorUUID, offsetX = 0f, offsetY = 0f, offsetZ = 0f) }
                        created = null // Local durable record now owns this anchor.
                        durable = true
                        android.util.Log.i("AgendaPlacement", "Anchor saved $id -> ${anchor.anchorUUID}; creating scene card")
                        feedback.remove(id)
                        scene.remove(id)
                        scene.cancelPreview()
                        addNoteEntity(scene.root, saved, scene.noteEntities,
                            scene.root.convertPositionFrom(anchor.transform.position, null),
                            scene.root.convertRotationFrom(anchor.transform.rotation.toQuat(), null), material = scene.paperMaterial)
                        previewId = null; panelVisible = !fromDrag
                        previewOnSurface = false
                        feedback.attached(id, scene.noteEntities[id])
                        message = context.getString(R.string.status_attached)
                        succeeded = true
                        android.util.Log.i("AgendaPlacement", "Scene card attached $id")
                        pendingDragNote = null
                        if (fromDrag) dragNotice = context.getString(R.string.drag_moved)
                        note.anchorUuid?.takeIf { it != anchor.anchorUUID }?.let { WorldTrackingManager.removeAnchor(it) }
                    }
                    is WorldTrackingResult.Error -> message = context.getString(R.string.error_anchor_attach)
                }
            } catch (e: Throwable) {
                created?.let { WorldTrackingManager.removeAnchor(it) }
                failure(e)
            } finally {
                if (!succeeded && (fromDrag || durable)) {
                    if (!durable) pendingDragNote?.let { restoreDragSource(it, true) }
                    pendingDragNote = null; dragContext = null; previewId = null; previewOnSurface = false
                    scene.cancelPreview(); panelVisible = true
                    dragNotice = context.getString(if (durable) R.string.error_anchor_restore else R.string.drag_save_failed)
                }
                placing = false
            }
        }
    }

    fun updateDrag(value: SpatialDragValue) {
        val active = dragContext ?: return
        active.pose = value.inputDevicePose; active.kind = value.interactionKind
        val raw = value.inputDevicePose.rawPosition
        val input = Vector3(raw.x, raw.y, raw.z)
        val direct = value.interactionKind == InteractionKind.DirectPinch || value.interactionKind == InteractionKind.Poke
        if (direct && input.length() > 1e-5f && active.inputStart.length() > 1e-5f) {
            active.worldPosition = active.worldStart + (input - active.inputStart)
        } else {
            // GazePinch carries a hand pose, not the gaze ray. SDK XYZ deltas also
            // keep movement available when a runtime supplies no usable ray pose.
            val delta = Vector3(convertPxToMeter(value.dragAmount.x, density, converter),
                -convertPxToMeter(value.dragAmount.y, density, converter), convertPxToMeter(value.dragAmount.z, density, converter))
            val camera = scene.camera
            active.worldPosition += if (camera == null) delta else
                camera.convertPositionTo(delta, null) - camera.convertPositionTo(Vector3(0f), null)
        }
        val rayTarget = if (!direct && value.interactionKind != InteractionKind.GazePinch)
            rayDropTarget(scene, active.note.uuid, value.inputDevicePose) else null
        val useRay = rayTarget != null && rayTarget.surfaceId != null
        val target = if (useRay) requireNotNull(rayTarget) else nearDropTarget(scene, active.note.uuid, active.worldPosition)
        active.target = target
        previewOnSurface = target.allowed
        dragGuide = when (target.rejection) {
            null -> R.string.drag_target_ready
            DropRejection.OCCUPIED -> R.string.drag_target_occupied
            DropRejection.TOO_SMALL -> R.string.drag_target_small
            DropRejection.OUTSIDE -> R.string.drag_target_outside
            else -> R.string.drag_target_hint
        }
        val plane = target.surfaceId?.let { scene.detectedPlanes[it] }
        val point = target.point?.vector3()
        val card = scene.noteEntities[active.note.uuid] ?: return
        val parent = card.getParent() ?: return
        if (plane != null && point != null) {
            val viewer = scene.camera?.convertPositionTo(Vector3(0f), null) ?: input
            val rotation = orientPlaneTowardViewer(plane, viewer)
            scene.preview?.apply {
                enabled = true
                components[TransformComponent::class.java]?.apply {
                    setPosition(scene.root.convertPositionFrom(point, null)); setQuaternion(scene.root.convertRotationFrom(rotation, null))
                }
            }
            scene.colorGuide(target.allowed)
            val lifted = if (!useRay) active.worldPosition else point + rotation.rotateVector(Vector3(0f, 0f, -0.025f))
            card.components[TransformComponent::class.java]?.apply {
                setPosition(parent.convertPositionFrom(lifted, null)); setQuaternion(parent.convertRotationFrom(
                    rotation.times(com.pico.spatial.core.math.EulerAngles(0f, 0f, if (feedbackMotion) (value.dragAmount.x * 0.7f).coerceIn(-5f, 5f) else 0f).toQuat()), null))
            }
        } else {
            scene.preview?.enabled = false
            card.components[TransformComponent::class.java]?.setPosition(parent.convertPositionFrom(active.worldPosition, null))
        }
        android.util.Log.d("AgendaDrag", "Target ${target.surfaceId} allowed=${target.allowed} kind=${value.interactionKind}")
    }

    fun beginDrag(value: SpatialDragValue) {
        if (!ready || !spatialGranted || busy || placing || previewId != null) return
        val entry = value.targetEntity?.let { findNoteTarget(it, scene.noteEntities) } ?: return
        val note = currentNotes.firstOrNull { it.uuid == entry.first && it.deletedAt == 0L } ?: return
        restoreDragSource(note, false)
        val raw = value.inputDevicePose.rawPosition
        dragContext = NoteDragContext(note, entry.second.convertPositionTo(Vector3(0f, 0f, 0f), null), Vector3(raw.x, raw.y, raw.z), value.inputDevicePose, value.interactionKind)
        previewId = note.uuid; panelVisible = false; previewOnSurface = false
        scene.preview(note, frameOnly = true)
        feedback.beginFreeDrag(note.uuid)
        message = context.getString(R.string.hint_preview_active)
        updateDrag(value)
        android.util.Log.i("AgendaDrag", "Drag started ${note.uuid}")
    }

    fun finishDrag(value: SpatialDragValue) {
        val active = dragContext ?: return
        updateDrag(value)
        val target = active.target
        val plane = target?.surfaceId?.let { scene.detectedPlanes[it] }
        val point = target?.point?.vector3()
        if (target?.allowed != true || plane == null || point == null) {
            cancelDrag(); android.util.Log.i("AgendaDrag", "Invalid drop returned ${active.note.uuid}"); return
        }
        pendingDragNote = active.note; dragContext = null
        val raw = value.inputDevicePose.rawPosition
        commitPlacement(active.note.uuid, point, orientPlaneTowardViewer(plane,
            scene.camera?.convertPositionTo(Vector3(0f), null) ?: Vector3(raw.x, raw.y, raw.z)), fromDrag = true)
    }

    fun complete(note: SavedNote) {
        scope.launch {
            try {
                val changed = controller.change(note.uuid) { it.copy(completed = !it.completed,
                    completedAt = if (it.completed) 0 else java.lang.System.currentTimeMillis()) }
                message = context.getString(if (changed.completed) R.string.completion_cheer else R.string.task_reopened)
                if (changed.completed) feedback.completed(note.uuid, scene.noteEntities[note.uuid])
            } catch (e: Throwable) { failure(e) }
        }
    }

    fun trash(note: SavedNote) {
        scope.launch {
            try {
                controller.change(note.uuid) { it.copy(deletedAt = java.lang.System.currentTimeMillis()) }
                undoId = note.uuid
                if (previewId == note.uuid) cancelPlacement()
                scene.remove(note.uuid)
                feedback.remove(note.uuid)
                message = context.getString(R.string.moved_to_trash)
            } catch (e: Throwable) { failure(e) }
        }
    }

    fun restore(note: SavedNote) {
        scope.launch {
            try {
                controller.change(note.uuid) { it.copy(deletedAt = 0) }
                undoId = null
                message = context.getString(R.string.task_restored)
            } catch (e: Throwable) { failure(e) }
        }
    }

    LaunchedEffect(Unit) {
        SpatialPermission.refresh(context)
        try {
            controller.load(); ready = true
            withContext(Dispatchers.IO) { com.bytedance.spatialagendawall.data.NoteMediaStore(context).collectGarbage(controller.notes.value) }
        } catch (e: Throwable) { failure(e) }
        while (true) { today = LocalDate.now().toString(); delay(30_000) }
    }

    LaunchedEffect(spatialGranted, pendingPlacement) {
        if (spatialGranted) pendingPlacement?.let { id ->
            pendingPlacement = null
            currentNotes.firstOrNull { it.uuid == id && it.deletedAt == 0L }?.let(::place)
        }
    }

    LaunchedEffect(scene) {
        var acquired: AssetBundle? = null
        var acquiredMaterial: com.pico.spatial.core.ecs.resource.Material? = null
        var transferred = false
        try {
            val bundle = withContext(Dispatchers.IO) {
                AssetBundle.load("asset://agenda-materials.bundle").also { acquired = it }
            }
            val material = withContext(Dispatchers.IO) { bundle.loadMaterial("Scenes/Hi/Root/AgendaPaper").also { it.toGlobal(); acquiredMaterial = it } }
            check(material is ShaderGraphMaterial) { "Expected Editor ShaderGraph material" }
            scene.bundle = bundle
            scene.paperMaterial = material
            scene.noteEntities.values.forEach { card -> card.components[ModelComponent::class.java]?.materials?.set(0, material) }
            if (dragContext == null && pendingDragNote == null) scene.preview?.components?.get(ModelComponent::class.java)?.materials?.set(0, material)
            transferred = true
            android.util.Log.i("AgendaVisuals", "ShaderGraph AgendaPaper loaded from agenda-materials.bundle")
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            android.util.Log.w("AgendaVisuals", "Enhanced material unavailable; retaining readable base cards", e)
        } finally {
            if (!transferred) withContext(NonCancellable + Dispatchers.IO) { acquiredMaterial?.close(); acquired?.close() }
        }
    }

    // Restore only anchors owned by local records. Never invent notes from orphan anchors.
    LaunchedEffect(ready, spatialGranted, sceneMounted, placing, notes.map { Triple(it.uuid, it.anchorUuid, it.deletedAt) }) {
        if (!ready || !spatialGranted || !sceneMounted || placing) return@LaunchedEffect
        val ids = currentNotes.filter { it.deletedAt == 0L && it.anchorUuid != null && it.uuid !in scene.noteEntities }.mapNotNull { it.anchorUuid }
        if (ids.isEmpty()) return@LaunchedEffect
        fun mount(anchor: com.pico.spatial.sense.world.WorldAnchor) {
            val note = currentNotes.firstOrNull { it.anchorUuid == anchor.anchorUUID && it.deletedAt == 0L } ?: return
            if (note.uuid !in scene.noteEntities) addNoteEntity(scene.root, note, scene.noteEntities,
                scene.root.convertPositionFrom(anchor.transform.position, null),
                scene.root.convertRotationFrom(anchor.transform.rotation.toQuat(), null), material = scene.paperMaterial)
        }
        suspend fun load(uuids: Array<UUID>): WorldTrackingResult<Array<com.pico.spatial.sense.world.WorldAnchor>> {
            var result = WorldTrackingManager.loadAnchor(uuids)
            repeat(2) { attempt ->
                val error = result as? WorldTrackingResult.Error ?: return result
                // Published SDK errors: provider not ready (-6), request throttled (-8).
                if (error.errorCode !in setOf(-6, -8)) return result
                delay(1000L * (attempt + 1))
                result = WorldTrackingManager.loadAnchor(uuids)
            }
            return result
        }
        try {
            val restored = mutableSetOf<UUID>()
            when (val result = load(ids.toTypedArray())) {
                is WorldTrackingResult.Success -> result.data?.forEach { anchor -> mount(anchor); restored += anchor.anchorUUID }
                is WorldTrackingResult.Error -> android.util.Log.w("AgendaPlacement", "Batch anchor restore error ${result.errorCode}: ${result.errorMessage}")
            }
            // One stale UUID must not prevent the provider from restoring other notes.
            // Also handle providers that return a successful but partial batch.
            if (ids.size > 1) for (id in ids.filterNot { it in restored }) {
                when (val result = load(arrayOf(id))) {
                    is WorldTrackingResult.Success -> result.data?.forEach { anchor -> mount(anchor); restored += anchor.anchorUUID }
                    is WorldTrackingResult.Error -> android.util.Log.w("AgendaPlacement", "Anchor restore error $id (${result.errorCode}): ${result.errorMessage}")
                }
            }
            val missing = ids.count { it !in restored }
            android.util.Log.i("AgendaPlacement", "Anchor restore finished: ${restored.size} restored, $missing unavailable")
            if (missing > 0) message = context.getString(R.string.error_anchor_restore)
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            android.util.Log.w("AgendaPlacement", "Anchor restore failed", e)
            message = context.getString(R.string.error_anchor_restore)
        }
    }

    DisposableEffect(scene, spatialGranted) {
        if (!spatialGranted) return@DisposableEffect onDispose { }
        val planes = PlaneTrackingManager.subscribeAnchorUpdate { update ->
            scope.launch {
                val anchor = update.anchor
                when (update.event) {
                    AnchorUpdate.Event.REMOVED -> { scene.detectedPlanes.remove(anchor.anchorUUID); scene.planeEntities.remove(anchor.anchorUUID)?.destroy(true)
                        dragContext?.takeIf { it.target?.surfaceId == anchor.anchorUUID }?.let {
                            it.target = DropCheck(null, null, DropRejection.NO_SURFACE); previewOnSurface = false
                            scene.preview?.enabled = false; dragGuide = R.string.drag_target_hint
                        } }
                    AnchorUpdate.Event.ADDED, AnchorUpdate.Event.UPDATED -> scene.detectedPlanes[anchor.anchorUUID] = DetectedPlane(
                        anchor.transform.position, anchor.transform.rotation.toQuat(), anchor.planeOrientation.name,
                        anchor.semantics.name, anchor.boundingBoxSize.x * anchor.boundingBoxSize.y,
                        anchor.boundingBoxSize.x, anchor.boundingBoxSize.y)
                    else -> Unit
                }
                refreshInteractionPlanes(scene.root, scene.detectedPlanes, scene.planeEntities)
                planeCount = scene.planeEntities.size
                android.util.Log.i("AgendaPlacement", "Plane event ${update.event}: $planeCount usable surfaces")
            }
        }
        val anchors = WorldTrackingManager.subscribeAnchorUpdate { update ->
            scope.launch {
                val note = currentNotes.firstOrNull { it.anchorUuid == update.anchor.anchorUUID } ?: return@launch
                val card = scene.noteEntities[note.uuid] ?: return@launch
                if (update.event == AnchorUpdate.Event.REMOVED) {
                    if (dragContext?.note?.uuid == note.uuid) cancelDrag()
                    scene.remove(note.uuid); return@launch
                }
                card.getParent()?.components?.get(TransformComponent::class.java)?.apply {
                    setPosition(scene.root.convertPositionFrom(update.anchor.transform.position, null))
                    setQuaternion(scene.root.convertRotationFrom(update.anchor.transform.rotation.toQuat(), null))
                }
            }
        }
        PlaneTrackingManager.start()
        onDispose { planes.cancel(); anchors.cancel(); PlaneTrackingManager.stop() }
    }

    DisposableEffect(scene) { onDispose { scene.destroy() } }

    SpatialView(
        modifier = Modifier.pointerInput(Unit) {
            detectSpatialPointerEvent(context) { events ->
                val event = events.firstOrNull() ?: return@detectSpatialPointerEvent false
                val id = previewId ?: return@detectSpatialPointerEvent false
                if (placing || dragContext != null || pendingDragNote != null) return@detectSpatialPointerEvent false
                val planeId = findPlaneTarget(event.targetedEntity, scene.planeEntities) ?: run {
                    previewOnSurface = false; scene.preview?.enabled = false; return@detectSpatialPointerEvent false
                }
                val plane = scene.detectedPlanes[planeId] ?: return@detectSpatialPointerEvent false
                val position = raycastPlanePosition(scene.root, event, planeId, scene.planeEntities) ?: return@detectSpatialPointerEvent false
                val raw = event.inputDevicePose.rawPosition
                val rotation = orientPlaneTowardViewer(plane, Vector3(raw.x, raw.y, raw.z))
                previewOnSurface = true
                scene.preview?.apply {
                    enabled = true
                    components[TransformComponent::class.java]?.apply { setPosition(position); setQuaternion(scene.root.convertRotationFrom(rotation, null)) }
                }
                android.util.Log.d("AgendaPlacement", "Surface hit: plane=$planeId release=${event.isUpEvent()}")
                if (event.isUpEvent()) commitPlacement(id, scene.root.convertPositionTo(position, null), rotation)
                true
            }
        }.pointerInput(Unit) {
            detectSpatialDragGesture(context, targetedToEntity = TargetEntity.any(),
                onDragStart = { _, value -> beginDrag(value) },
                onDragEnd = { value -> finishDrag(value) },
                onDragCancel = { if (dragContext != null) cancelDrag() },
                onDrag = { value -> updateDrag(value) })
        },
        initial = { content, attachments ->
            content.addEntity(scene.root)
            val camera = AnchorEntity(AnchorTarget.createCameraTarget()).apply {
                setName("AgendaPanelCamera")
                components[AnchorComponent::class.java]?.positionOffset = Vector3(0f, 0.10f, -1.00f)
            }
            attachments.entity("AgendaWallPanel")?.let { panel ->
                panel.components.set(AccessibilityComponent(label = context.getString(R.string.a11y_main_panel), value = context.getString(R.string.a11y_main_panel_value)).apply { isAccessibilityElement = true })
                content.setAccessibilityActions(panel, "agenda.panel.main") { }
                camera.addChild(panel)
            }
            attachments.entity("AgendaReopenPanel")?.let { panel ->
                panel.components.set(AccessibilityComponent(label = context.getString(R.string.a11y_guide_panel), value = context.getString(R.string.a11y_guide_panel_value)).apply { isAccessibilityElement = true })
                content.setAccessibilityActions(panel, "agenda.panel.guide") { }
                camera.addChild(panel)
            }
            scene.camera = camera
            content.addEntity(camera)
            sceneMounted = true
        },
        update = { content, attachments ->
            attachments.entity("AgendaWallPanel")?.apply {
                enabled = panelVisible
                components[TransformComponent::class.java]?.setScaleVector(Vector3(1.60f))
            }
            attachments.entity("AgendaReopenPanel")?.apply {
                enabled = !panelVisible
                components[TransformComponent::class.java]?.apply {
                    setScaleVector(Vector3(1.60f))
                    val centerY = if (dragContext != null || pendingDragNote != null)
                        -0.35f - convertPxToMeter(guideHeightPx.toFloat(), density, converter) * 0.80f else -0.35f
                    setPosition(Vector3(0f, centerY, 0f))
                }
            }
            scene.preview?.takeIf { dragContext == null && pendingDragNote == null }?.let { entity -> attachments.entity("PreviewNotePanel")?.let { panel ->
                panel.components.set(AccessibilityComponent(label = context.getString(R.string.a11y_preview_panel), value = context.getString(R.string.a11y_preview_panel_value)).apply { isAccessibilityElement = true })
                content.setAccessibilityActions(panel, "agenda.panel.preview") { }
                if (panel.getParent() != entity) { panel.getParent()?.removeChild(panel); entity.addChild(panel); setNotePanelFront(panel) }
                scene.previewPanel = panel
            } }
            notes.filter { it.deletedAt == 0L }.forEach { note ->
                val entity = scene.noteEntities[note.uuid]
                if (entity != null) {
                    entity.enabled = previewId != note.uuid || dragContext?.note?.uuid == note.uuid || pendingDragNote?.uuid == note.uuid
                    attachments.entity("NotePanel_${note.uuid}")?.let { panel ->
                        if (scene.mountedPanels[note.uuid] != panel) {
                            panel.components.set(AccessibilityComponent(label = note.title, value = context.getString(R.string.a11y_note_content)).apply { isAccessibilityElement = true })
                            content.setAccessibilityActions(panel, "agenda.note-panel.${note.uuid}") { }
                            panel.getParent()?.removeChild(panel); entity.addChild(panel); setNotePanelFront(panel); scene.mountedPanels[note.uuid] = panel
                            publishNoteAccessibility(content, entity, note, context) { complete(note) }
                        }
                        updateNoteAccessibility(entity, note, context, panel)
                    }
                }
            }
        },
        attachments = {
            notes.filter { it.deletedAt == 0L }.forEach { note -> AttachmentPanel("NotePanel_${note.uuid}") { NoteSurface(note, palette, onComplete = { complete(note) }) } }
            AttachmentPanel("PreviewNotePanel") { if (dragContext == null && pendingDragNote == null) notes.firstOrNull { it.uuid == previewId }?.let { NoteSurface(it, palette, preview = true) } }
            AttachmentPanel("AgendaWallPanel") {
                AgendaPanel(notes = notes, today = today, ready = ready, busy = busy || placing, message = message, isVisible = panelVisible,
                    feedbackSound = feedbackSound, feedbackMotion = feedbackMotion,
                    onFeedbackSound = { feedbackSound = it; uiPreferences.edit().putBoolean("feedback_sound", it).apply() },
                    onFeedbackMotion = { feedbackMotion = it; uiPreferences.edit().putBoolean("feedback_motion", it).apply() },
                    paletteName = paletteName, palette = palette, undoAvailable = undoId != null,
                    onClose = { panelVisible = false }, onRetry = { scope.launch { try { controller.load(); ready = true; message = "" } catch (e: Throwable) { failure(e) } } }, onPalette = { paletteName = it; context.getSharedPreferences("agenda_wall_ui", 0).edit().putString("palette", it).apply() },
                    onSave = { draft, shouldPlace, done -> scope.launch {
                        busy = true
                        try { val saved = controller.save(draft, context.getString(R.string.untitled_note)); message = context.getString(R.string.status_note_saved); done(); busy = false; if (shouldPlace) place(saved) }
                        catch (e: Throwable) { failure(e) } finally { busy = false }
                    } },
                    onComplete = ::complete, onTrash = ::trash, onRestore = ::restore, onPlace = ::place,
                    onMyDay = { note -> scope.launch { try { controller.change(note.uuid) { it.copy(myDay = if (it.myDay == today) "" else today) } } catch (e: Throwable) { failure(e) } } },
                    onUndo = { notes.firstOrNull { it.uuid == undoId }?.let(::restore) },
                    onPurge = { scope.launch {
                        busy = true
                        var failed = false
                        try {
                            for (note in currentNotes.filter { it.deletedAt > 0 }) {
                                val result = note.anchorUuid?.let { WorldTrackingManager.removeAnchor(it) }
                                if (result is WorldTrackingResult.Error) { failed = true; continue }
                                controller.removePermanently(note.uuid)
                                scene.remove(note.uuid)
                            }
                            undoId = null
                            message = context.getString(if (failed) R.string.error_anchor_delete else R.string.trash_emptied)
                        } catch (e: Throwable) { failure(e) } finally { busy = false }
                    } })
            }
            AttachmentPanel("AgendaReopenPanel") {
                Column(Modifier.width(480.dp).onSizeChanged { guideHeightPx = it.height }.background(palette.fieldSurface, RoundedCornerShape(20.dp)).padding(18.dp)) {
                if (previewId != null && dragContext == null && pendingDragNote == null) Text(context.getString(if (planeCount == 0) R.string.waiting_for_surface else R.string.surfaces_ready, planeCount), fontSize = 18.sp, color = palette.primaryText)
                if (dragContext != null || pendingDragNote != null) Text(context.getString(dragGuide), fontSize = 20.sp, color = if (previewOnSurface) androidx.compose.ui.graphics.Color(0xFF17613C) else palette.primaryText)
                else if (previewId != null && planeCount > 0) Text(context.getString(if (previewOnSurface) R.string.surface_aligned else R.string.placement_guide), fontSize = 18.sp, color = palette.primaryText)
                if (previewId != null && !placing && message.isNotBlank() && message != context.getString(R.string.hint_preview_active)) Text(message, fontSize = 18.sp, color = palette.primaryText)
                if (placing) Text(context.getString(R.string.status_attaching))
                if (previewId != null && dragContext == null && pendingDragNote == null) Button(enabled = !placing && planeCount > 0, onClick = {
                    val id = previewId
                    val plane = id?.let { chooseFreePlacementPlane(scene, it) }
                    if (id != null && plane != null) commitPlacement(id, plane.position,
                        orientPlaneTowardViewer(plane, Vector3(0f, 1.6f, 0f)))
                    else if (id != null) message = context.getString(R.string.no_free_surface)
                }) { Text(context.getString(R.string.attach_to_detected_surface)) }
                if (dragNotice.isNotBlank()) Text(dragNotice, fontSize = 18.sp, color = palette.primaryText)
                if (dragContext == null && pendingDragNote == null) Button(enabled = !placing, onClick = { if (dragContext != null || pendingDragNote != null) cancelDrag(true) else if (previewId != null) cancelPlacement() else panelVisible = true }) { Text(context.getString(R.string.open_wall)) }
                if (previewId != null) Button(enabled = !placing, onClick = ::cancelPlacement) { Text(context.getString(R.string.cancel_placement)) }
                }
            }
        })
}

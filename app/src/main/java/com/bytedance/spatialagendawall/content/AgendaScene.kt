package com.bytedance.spatialagendawall.content

import com.bytedance.spatialagendawall.domain.SavedNote
import com.bytedance.spatialagendawall.domain.DropPoint
import com.bytedance.spatialagendawall.domain.DropSurface
import com.bytedance.spatialagendawall.domain.DropCheck
import com.bytedance.spatialagendawall.domain.DropRejection
import com.bytedance.spatialagendawall.domain.checkDrop
import com.bytedance.spatialagendawall.domain.nearestDrop
import com.pico.spatial.ui.foundation.gesture.data.InputDevicePose
import java.util.UUID
import com.pico.spatial.ui.foundation.gesture.SpatialPointerInfo
import com.pico.spatial.core.ecs.resource.Material
import com.pico.spatial.core.ecs.resource.AssetBundle
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.PhysicalLengthConverter
import com.pico.spatial.core.ecs.AnchorComponent
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.simulation.CollisionCastHitMode
import com.pico.spatial.core.ecs.simulation.CollisionGroup
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

private const val MAX_INTERACTION_PLANES = 12

internal fun setNotePanelFront(panel: Entity) {
    panel.components[TransformComponent::class.java]?.apply {
        // Keep the panel normal unchanged and put it just outside the card's
        // visible local -Z face. Flipping around Y would put the text inside
        // the real wall.
        setPosition(Vector3(0f, 0f, -0.007f))
        setEulerAngles(EulerAngles(0f, 0f, 0f))
        // AttachmentPanel's local X axis is mirrored relative to the card
        // surface. Flip only X so glyphs read normally without changing the
        // panel's front/back normal or moving it into the wall.
        setScaleVector(Vector3(-1f, 1f, 1f))
    }
}

internal data class DetectedPlane(
    val position: Vector3,
    val rotation: Quat,
    val orientation: String,
    val semantic: String,
    val area: Float,
    val width: Float = 0f,
    val height: Float = 0f,
)

internal fun refreshInteractionPlanes(
    root: Entity,
    detectedPlanes: Map<UUID, DetectedPlane>,
    planeEntities: MutableMap<UUID, Entity>,
) {
    val selected = detectedPlanes.entries
        .sortedWith(
            compareByDescending<Map.Entry<UUID, DetectedPlane>> { it.value.interactionPriority() }
                .thenByDescending { it.value.area }
                .thenBy { it.value.position.length() },
        )
        .take(MAX_INTERACTION_PLANES)
        .associate { it.key to it.value }

    planeEntities.keys.toList().filterNot { it in selected }.forEach { id ->
        planeEntities.remove(id)?.destroy(true)
    }

    selected.forEach { (id, plane) ->
        val entity = planeEntities[id] ?: Entity().apply {
            setName("DetectedSurface_${id.toString().replace("-", "_")}")
            components.set(InteractableComponent())
            components.set(CollisionComponent(listOf(ShapeResource.createStaticMesh(MeshResource.loadFromPlaneAnchor(id))), PhysicsMaterialResource()))
            root.addChild(this)
            planeEntities[id] = this
        }
        entity.components[TransformComponent::class.java]?.apply {
            setPosition(root.convertPositionFrom(plane.position, null))
            setQuaternion(root.convertRotationFrom(plane.rotation, null))
        }
    }
}

internal fun DetectedPlane.interactionPriority(): Int = when {
    orientation == "VERTICAL" -> 10_000
    semantic in setOf("WALL", "DOOR", "WINDOW", "OPENING", "WALL_ART", "SCREEN") -> 9_000
    semantic in setOf("FLOOR", "TABLE", "CEILING") -> 5_000
    else -> 1_000
}

internal fun chooseFreePlacementPlane(scene: AgendaScene, noteId: UUID): DetectedPlane? {
    val occupied = scene.noteEntities.filterKeys { it != noteId }.values.map { it.convertPositionTo(Vector3(0f, 0f, 0f), null) }
    return scene.detectedPlanes.filterKeys { it in scene.planeEntities }.values
        .sortedWith(compareByDescending<DetectedPlane> { it.interactionPriority() }.thenBy { it.position.length() })
        .firstOrNull { plane -> occupied.none { position ->
            val dx = plane.position.x - position.x
            val dy = plane.position.y - position.y
            val dz = plane.position.z - position.z
            dx * dx + dy * dy + dz * dz < .14f
        } }
}

internal fun findNoteTarget(target: Entity, noteEntities: Map<UUID, Entity>): Pair<UUID, Entity>? {
    var current: Entity? = target
    while (current != null) {
        noteEntities.entries.firstOrNull { it.value == current }?.let { return it.key to it.value }
        current = current.getParent()
    }
    return null
}

internal fun findPlaneTarget(target: Entity?, planeEntities: Map<UUID, Entity>): UUID? {
    var current = target
    while (current != null) {
        planeEntities.entries.firstOrNull { it.value == current }?.let { return it.key }
        current = current.getParent()
    }
    return null
}

internal fun raycastPlanePosition(
    root: Entity,
    event: SpatialPointerInfo,
    planeId: UUID?,
    planeEntities: Map<UUID, Entity>,
): Vector3? {
    val scene = root.scene ?: return null
    val targetPlane = planeId ?: return null
    val rawPosition = event.inputDevicePose.rawPosition
    val rawRotation = event.inputDevicePose.rawRotation.toQuaternion()
    if (rawPosition.x == 0f && rawPosition.y == 0f && rawPosition.z == 0f) return null

    val worldOrigin = Vector3(rawPosition.x, rawPosition.y, rawPosition.z)
    val localOrigin = root.convertPositionFrom(worldOrigin, null)
    val localRotation = root.convertRotationFrom(rawRotation, null)
    val localDirection = localRotation.rotateVector(Vector3(0f, 0f, -1f)).normalize()
    val hits = scene.rayCast(
        localOrigin,
        localDirection,
        10f,
        CollisionCastHitMode.ALL,
        CollisionGroup(CollisionGroup.COLLISION_GROUP_DEFAULT),
        root,
    )
    return hits.results.firstOrNull { findPlaneTarget(it.entity, planeEntities) == targetPlane }?.position
}

private fun Vector3.dropPoint() = DropPoint(x, y, z)
internal fun DropPoint.vector3() = Vector3(x, y, z)
private fun AgendaScene.dropSurfaces() = detectedPlanes.filterKeys { it in planeEntities }.map { (id, plane) ->
    DropSurface(id, plane.position.dropPoint(), plane.rotation.rotateVector(Vector3(1f, 0f, 0f)).dropPoint(),
        plane.rotation.rotateVector(Vector3(0f, 1f, 0f)).dropPoint(), plane.rotation.rotateVector(Vector3(0f, 0f, -1f)).dropPoint(), plane.width, plane.height)
}
private fun AgendaScene.occupiedPoints() = noteEntities.mapValues { it.value.convertPositionTo(Vector3(0f, 0f, 0f), null).dropPoint() }

internal fun rayDropTarget(scene: AgendaScene, noteId: UUID, pose: InputDevicePose): DropCheck {
    val world = Vector3(pose.rawPosition.x, pose.rawPosition.y, pose.rawPosition.z)
    if (!world.x.isFinite() || !world.y.isFinite() || !world.z.isFinite() || world.length() < 1e-5f)
        return DropCheck(null, null, DropRejection.NO_SURFACE)
    val root = scene.root
    val nativeScene = root.scene ?: return DropCheck(null, null, DropRejection.NO_SURFACE)
    val origin = root.convertPositionFrom(world, null)
    val direction = root.convertRotationFrom(pose.rawRotation.toQuaternion(), null).rotateVector(Vector3(0f, 0f, -1f)).normalize()
    val hits = nativeScene.rayCast(origin, direction, 10f, CollisionCastHitMode.ALL,
        CollisionGroup(CollisionGroup.COLLISION_GROUP_DEFAULT), root)
    val nearest = hits.results.mapNotNull { hit -> findPlaneTarget(hit.entity, scene.planeEntities)?.let { it to hit.position } }
        .minByOrNull { (_, point) -> (point - origin).length() } ?: return DropCheck(null, null, DropRejection.NO_SURFACE)
    val surface = scene.dropSurfaces().firstOrNull { it.id == nearest.first } ?: return DropCheck(null, null, DropRejection.NO_SURFACE)
    return checkDrop(noteId, root.convertPositionTo(nearest.second, null).dropPoint(), surface, scene.occupiedPoints())
}

internal fun nearDropTarget(scene: AgendaScene, noteId: UUID, worldPosition: Vector3) =
    nearestDrop(noteId, worldPosition.dropPoint(), scene.dropSurfaces(), scene.occupiedPoints())

internal fun orientPlaneTowardViewer(plane: DetectedPlane, viewerWorldPosition: Vector3): Quat {
    if (viewerWorldPosition.length() < 1e-4f) return plane.rotation
    val frontNormal = plane.rotation.rotateVector(Vector3(0f, 0f, -1f))
    val toViewer = viewerWorldPosition - plane.position
    if (toViewer.length() < 1e-4f || Vector3.dot(frontNormal, toViewer) >= 0f) {
        return plane.rotation
    }
    // Flip only the surface frame once at placement time. The card and its
    // text remain fixed afterward; they do not track the viewer.
    return plane.rotation.times(EulerAngles(0f, 180f, 0f).toQuat()).normalize()
}

internal fun addNoteEntity(
    root: Entity,
    note: SavedNote,
    noteEntities: MutableMap<UUID, Entity>,
    initialPosition: Vector3? = null,
    initialRotation: Quat? = null,
    material: Material? = null,
) {
    // PICO's world-anchor sample uses a regular Entity with an AnchorComponent.
    // The returned WorldAnchor pose is applied in the root's local space so the
    // first frame is already at the surface instead of the Stage origin.
    val anchorEntity = Entity().apply {
        setName("NoteAnchor_${note.uuid.toString().replace("-", "_")}")
        components[AnchorComponent::class.java] = AnchorComponent(AnchorTarget.createWorldAnchorTarget(requireNotNull(note.anchorUuid)))
        components[TransformComponent::class.java]?.apply {
            initialPosition?.let(::setPosition)
            initialRotation?.let(::setQuaternion)
        }
    }
    addNoteVisual(anchorEntity, note, noteEntities, material = material)
    root.addChild(anchorEntity)
}

internal fun addNoteVisual(root: Entity, note: SavedNote, noteEntities: MutableMap<UUID, Entity>, visible: Boolean = true, material: Material? = null) {
    val cardMaterial = material?.takeIf { it.valid } ?: UnlitMaterial.create().apply { setBaseColor(Color4.fromLinearHex("FFD166FF")) }
    val card = ModelEntity(MeshResource.createBox(Vector3(0.34f, 0.23f, 0.003f)), cardMaterial).apply {
        setName("NoteCard_${note.uuid.toString().replace("-", "_")}")
        enabled = visible
        components[TransformComponent::class.java]?.setPosition(Vector3(note.offsetX, note.offsetY, note.offsetZ))
        // Placement previews must not intercept the ray intended for the surface.
        if (visible) {
        components.set(InteractableComponent())
        // Keep a forgiving grab volume around the thin visual card. The
        // collision box is intentionally a little wider/deeper than the mesh
        // so pinch/poke input can acquire the note reliably without changing
        // its rendered size or its surface attachment pose.
        components.set(
            CollisionComponent(
                listOf(ShapeResource.createBox(Vector3(0.38f, 0.27f, 0.05f))),
                PhysicsMaterialResource(),
            ),
        )
        }
        // The card itself stays aligned with the plane normal. Only the text
        // attachment is allowed to face the viewer; rotating this surface
        // entity would make a wall note leave the wall (and a table note stand
        // up) even though its anchor position is correct.
    }
    val edgeMaterial = UnlitMaterial.create().apply { setBaseColor(Color4.fromLinearHex("E6A93AFF")) }
    val edge = ModelEntity(MeshResource.createBox(Vector3(0.35f, 0.24f, 0.0015f)), edgeMaterial).apply {
        setName("NoteBackEdge_${note.uuid.toString().replace("-", "_")}")
        components[TransformComponent::class.java]?.setPosition(Vector3(0f, 0f, 0.0035f))
    }
    card.addChild(edge)
    root.addChild(card)
    noteEntities[note.uuid] = card
}

internal fun convertPxToMeter(px: Float, density: androidx.compose.ui.unit.Density, converter: PhysicalLengthConverter): Float = with(density) { converter.dpToLength(px.toDp(), LengthUnit.Meters) }


internal class AgendaScene {
    val root = Entity().apply { setName("AgendaWallRoot") }
    var camera: Entity? = null
    val detectedPlanes = mutableMapOf<UUID, DetectedPlane>()
    val planeEntities = mutableMapOf<UUID, Entity>()
    val noteEntities = mutableMapOf<UUID, Entity>()
    val mountedPanels = mutableMapOf<UUID, Entity>()
    var preview: Entity? = null
    var previewPanel: Entity? = null
    var bundle: AssetBundle? = null
    var paperMaterial: Material? = null
    private var guideMaterial: UnlitMaterial? = null
    private var guideAllowed: Boolean? = null

    fun remove(id: UUID) {
        mountedPanels.remove(id)?.let { panel -> panel.getParent()?.removeChild(panel) }
        noteEntities.remove(id)?.let { card ->
            val owner = card.getParent()
            if (owner != null && owner != root) owner.destroy(true) else card.destroy(true)
        }
    }

    fun cancelPreview() {
        // Attachment panels belong to SpatialView. Detach before destroying scene-owned visuals.
        previewPanel?.let { panel -> if (panel.getParent() == preview) preview?.removeChild(panel) }
        previewPanel = null
        preview?.destroy(true)
        preview = null
        guideMaterial?.close(); guideMaterial = null; guideAllowed = null
    }

    fun preview(note: SavedNote, frameOnly: Boolean = false) {
        cancelPreview()
        if (frameOnly) preview = Entity().apply { setName("DragLandingPreview"); enabled = false; root.addChild(this) }
        else {
            val temporary = mutableMapOf<UUID, Entity>()
            addNoteVisual(root, note.copy(offsetX = 0f, offsetY = 0f, offsetZ = 0f), temporary, visible = false, material = paperMaterial)
            preview = temporary[note.uuid]
        }
        val material = UnlitMaterial.create().apply { toGlobal(); setBaseColor(Color4.fromLinearHex("3F9A6EFF")) }
        guideMaterial = material
        listOf(
            Vector3(.36f, .006f, .003f) to Vector3(0f, .124f, -.016f),
            Vector3(.36f, .006f, .003f) to Vector3(0f, -.124f, -.016f),
            Vector3(.006f, .248f, .003f) to Vector3(.178f, 0f, -.016f),
            Vector3(.006f, .248f, .003f) to Vector3(-.178f, 0f, -.016f),
        ).forEach { (size, position) -> preview?.addChild(ModelEntity(MeshResource.createBox(size), material).apply {
            setName("PlacementGuide")
            components[TransformComponent::class.java]?.setPosition(position)
        }) }
    }

    fun colorGuide(allowed: Boolean) {
        if (guideAllowed != allowed) guideMaterial?.setBaseColor(Color4.fromLinearHex(if (allowed) "3F9A6EFF" else "B43435FF"))
        guideAllowed = allowed
    }

    fun destroy() {
        cancelPreview()
        mountedPanels.clear()
        noteEntities.clear()
        planeEntities.clear()
        detectedPlanes.clear()
        root.destroy(true)
        paperMaterial?.close()
        paperMaterial = null
        bundle?.close()
        bundle = null
    }
}

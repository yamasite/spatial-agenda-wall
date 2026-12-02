package com.bytedance.spatialagendawall.domain

import java.util.UUID
import kotlin.math.abs

data class DropPoint(val x: Float, val y: Float, val z: Float) {
    fun finite() = x.isFinite() && y.isFinite() && z.isFinite()
    operator fun minus(other: DropPoint) = DropPoint(x - other.x, y - other.y, z - other.z)
    operator fun times(value: Float) = DropPoint(x * value, y * value, z * value)
    fun dot(other: DropPoint) = x * other.x + y * other.y + z * other.z
}
data class DropSurface(val id: UUID, val center: DropPoint, val axisX: DropPoint, val axisY: DropPoint,
    val normal: DropPoint, val width: Float, val height: Float)
enum class DropRejection { NO_SURFACE, TOO_SMALL, OUTSIDE, OCCUPIED }
data class DropCheck(val surfaceId: UUID?, val point: DropPoint?, val rejection: DropRejection?) {
    val allowed get() = surfaceId != null && point != null && rejection == null
}

/** Validate the complete paper footprint before creating a replacement anchor. */
fun checkDrop(noteId: UUID, position: DropPoint, surface: DropSurface, occupied: Map<UUID, DropPoint>): DropCheck {
    if (!position.finite() || !surface.center.finite() || !surface.normal.finite() || !surface.axisX.finite() ||
        !surface.axisY.finite() || !surface.width.isFinite() || !surface.height.isFinite())
        return DropCheck(null, null, DropRejection.NO_SURFACE)
    val delta = position - surface.center
    val distance = delta.dot(surface.normal)
    val point = position - surface.normal * distance
    if (surface.width < .36f || surface.height < .25f)
        return DropCheck(surface.id, point, DropRejection.TOO_SMALL)
    if (abs(distance) > .12f || abs(delta.dot(surface.axisX)) > surface.width / 2 - .18f ||
        abs(delta.dot(surface.axisY)) > surface.height / 2 - .125f)
        return DropCheck(surface.id, point, DropRejection.OUTSIDE)
    if (occupied.any { (id, other) -> id != noteId && (point - other).let { it.dot(it) < .14f } })
        return DropCheck(surface.id, point, DropRejection.OCCUPIED)
    return DropCheck(surface.id, point, null)
}

fun nearestDrop(noteId: UUID, position: DropPoint, surfaces: List<DropSurface>, occupied: Map<UUID, DropPoint>): DropCheck {
    val candidates = surfaces.filter { abs((position - it.center).dot(it.normal)) <= .12f }
        .sortedBy { abs((position - it.center).dot(it.normal)) }
    val checks = candidates.map { checkDrop(noteId, position, it, occupied) }
    return checks.firstOrNull { it.allowed } ?: checks.firstOrNull() ?: DropCheck(null, null, DropRejection.NO_SURFACE)
}

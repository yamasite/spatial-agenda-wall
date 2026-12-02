package com.bytedance.spatialagendawall.domain

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class DropTargetTest {
    private val note = UUID.randomUUID()
    private val wall = DropSurface(UUID.randomUUID(), DropPoint(0f, 1f, -2f),
        DropPoint(1f, 0f, 0f), DropPoint(0f, 1f, 0f), DropPoint(0f, 0f, 1f), 2f, 2f)

    @Test fun snapsToWallAndIgnoresTheDraggedNote() {
        val point = DropPoint(.3f, 1.4f, -1.9f)
        val result = checkDrop(note, point, wall, mapOf(note to point))
        assertTrue(result.allowed)
        assertEquals(DropPoint(.3f, 1.4f, -2f), result.point)
    }

    @Test fun rejectsOccupiedAndInsufficientFootprint() {
        val center = wall.center
        assertEquals(DropRejection.OCCUPIED, checkDrop(note, center, wall,
            mapOf(UUID.randomUUID() to DropPoint(.2f, 1f, -2f))).rejection)
        assertEquals(DropRejection.TOO_SMALL, checkDrop(note, center, wall.copy(width = .3f), emptyMap()).rejection)
        assertEquals(DropRejection.OUTSIDE, checkDrop(note, DropPoint(.9f, 1f, -2f), wall, emptyMap()).rejection)
    }

    @Test fun requiresProximityAndFiniteCoordinates() {
        assertEquals(DropRejection.OUTSIDE, checkDrop(note, DropPoint(0f, 1f, -1.7f), wall, emptyMap()).rejection)
        assertEquals(DropRejection.NO_SURFACE, nearestDrop(note, DropPoint(0f, 1f, 0f), listOf(wall), emptyMap()).rejection)
        assertFalse(checkDrop(note, DropPoint(Float.NaN, 1f, -2f), wall, emptyMap()).allowed)
        assertFalse(checkDrop(note, wall.center, wall.copy(width = Float.POSITIVE_INFINITY), emptyMap()).allowed)
    }

    @Test fun selectsValidCrossSurfaceTargetAndProjectsOntoTable() {
        val table = DropSurface(UUID.randomUUID(), DropPoint(0f, 1f, -2f),
            DropPoint(1f, 0f, 0f), DropPoint(0f, 0f, 1f), DropPoint(0f, 1f, 0f), 2f, 2f)
        val point = DropPoint(0f, 1.05f, -2.05f)
        val result = nearestDrop(note, point, listOf(wall.copy(width = .1f), table), emptyMap())
        assertTrue(result.allowed)
        assertEquals(table.id, result.surfaceId)
        assertEquals(DropPoint(0f, 1f, -2.05f), result.point)
    }
}

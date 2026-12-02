package com.bytedance.spatialagendawall.content

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import com.bytedance.spatialagendawall.R
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.*
import java.util.UUID
import kotlin.math.cos
import kotlin.math.exp

/** Small visual springs live on the card, never on its persistent world anchor. */
internal class PaperFeedback(context: Context, private val scope: CoroutineScope) {
    var soundEnabled = true
    var motionEnabled = true
    private val jobs = mutableMapOf<UUID, Job>()
    private val baseZ = mutableMapOf<UUID, Float>()
    private val settlingZ = mutableMapOf<UUID, Float>()
    private val tilts = mutableMapOf<UUID, Float>()
    private val loaded = mutableSetOf<Int>()
    private val pool = SoundPool.Builder().setMaxStreams(2).setAudioAttributes(AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val lift: Int
    private val attach: Int
    private val complete: Int
    init {
        pool.setOnLoadCompleteListener { _, id, status -> if (status == 0) loaded += id }
        lift = pool.load(context, R.raw.paper_lift, 1)
        attach = pool.load(context, R.raw.paper_attach, 1)
        complete = pool.load(context, R.raw.task_complete, 1)
    }
    private fun sound(id: Int) { if (soundEnabled && id in loaded) pool.play(id, .16f, .16f, 1, 0, 1f) }
    fun attached(id: UUID, entity: Entity?) { sound(attach); entity?.let { pulse(id, it) } }
    fun completed(id: UUID, entity: Entity?) { sound(complete); entity?.let { pulse(id, it) } }
    fun beginFreeDrag(id: UUID) { remove(id); sound(lift) }
    fun drag(id: UUID, entity: Entity, deltaX: Float) {
        val transform = entity.components[TransformComponent::class.java] ?: return
        jobs.remove(id)?.cancel()
        if (id !in baseZ) { baseZ[id] = settlingZ.remove(id) ?: transform.position.z; sound(lift) }
        val tilt = if (motionEnabled) (deltaX * .7f).coerceIn(-5f, 5f) else 0f
        tilts[id] = tilt
        transform.setEulerAngles(EulerAngles(0f, 0f, tilt))
        val p = transform.position
        transform.setPosition(Vector3(p.x, p.y, baseZ.getValue(id) - if (motionEnabled) .012f else 0f))
    }
    fun release(id: UUID, entity: Entity, returnPosition: Vector3? = null): Vector3? {
        val transform = entity.components[TransformComponent::class.java] ?: return null
        val p = transform.position
        val target = returnPosition ?: Vector3(p.x, p.y, baseZ.remove(id) ?: p.z)
        baseZ.remove(id)
        val tilt = tilts.remove(id) ?: 0f
        settlingZ[id] = target.z
        jobs.remove(id)?.cancel()
        if (!motionEnabled) {
            transform.setPosition(target); transform.setEulerAngles(EulerAngles(0f, 0f, 0f)); transform.setScaleVector(Vector3(1f))
            settlingZ.remove(id)
        } else jobs[id] = scope.launch {
            val start = SystemClock.elapsedRealtime()
            while (isActive) {
                val seconds = (SystemClock.elapsedRealtime() - start) / 1000f
                if (seconds >= .5f) break
                val decay = exp(-11f * seconds) * cos(24f * seconds)
                transform.setPosition(Vector3(target.x + (p.x - target.x) * decay, target.y + (p.y - target.y) * decay, target.z + (p.z - target.z) * decay))
                transform.setEulerAngles(EulerAngles(0f, 0f, tilt * decay))
                transform.setScaleVector(Vector3(1f - .02f * decay))
                delay(16)
            }
            transform.setPosition(target); transform.setEulerAngles(EulerAngles(0f, 0f, 0f)); transform.setScaleVector(Vector3(1f))
            settlingZ.remove(id)
        }
        return target
    }
    private fun pulse(id: UUID, entity: Entity) {
        if (!motionEnabled) return
        if (jobs[id]?.isActive == true) return
        jobs.remove(id)?.cancel()
        jobs[id] = scope.launch {
            val transform = entity.components[TransformComponent::class.java] ?: return@launch
            val start = SystemClock.elapsedRealtime()
            while (isActive) {
                val seconds = (SystemClock.elapsedRealtime() - start) / 1000f
                if (seconds >= .45f) break
                transform.setScaleVector(Vector3(1f - .06f * exp(-12f * seconds) * cos(25f * seconds)))
                delay(16)
            }
            transform.setScaleVector(Vector3(1f))
        }
    }
    fun remove(id: UUID) { jobs.remove(id)?.cancel(); baseZ.remove(id); settlingZ.remove(id); tilts.remove(id) }
    fun close() { jobs.values.forEach(Job::cancel); jobs.clear(); pool.release() }
}

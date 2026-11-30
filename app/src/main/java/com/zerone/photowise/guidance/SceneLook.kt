package com.zerone.photowise.guidance

import kotlin.math.abs
import kotlin.math.min

/**
 * 用背景的亮度、反差、饱和度和冷暖，在本地决定相机曝光、白平衡，
 * 以及成片上的对比度、饱和度、亮度。不连云端，也不加载新模型。
 *
 * 对比度和饱和度没有跨机型的相机接口，只记在配方里，快门时烘焙进 JPEG。
 */
object SceneLook {

    fun advise(plan: ShotPlan?, stats: BackgroundStats): SceneAdvice {
        if (plan == ShotPlan.SILHOUETTE) return silhouette(stats)

        val face = stats.faceLuma
        val bg = stats.bgLuma
        val sat = stats.bgSat ?: 0f
        val std = stats.bgStd ?: 40f
        val warm = stats.bgWarm ?: 0f
        val green = stats.bgGreen ?: 0f
        val hi = stats.highlightRatio ?: 0f

        if (bg != null && face != null && face < 95f && bg > face * 1.45f) {
            return backlit(bg, hi)
        }
        if (bg != null && bg < 50f && (face == null || face < 80f)) {
            return night(face)
        }
        if (bg != null && bg > 200f && sat < 0.18f && hi > 0.08f) {
            return snow()
        }
        if (bg != null && warm > 25f && bg in 80f..190f && sat > 0.15f) {
            return golden(face)
        }
        if (bg != null && warm > 18f && bg < 100f) {
            return indoor(face)
        }
        if (bg != null && green > 12f && sat > 0.15f && bg in 50f..200f) {
            return foliage(face)
        }
        if (bg != null && warm < -18f && bg > 120f && sat > 0.12f) {
            return blueSky(face)
        }
        if (bg != null && bg in 90f..170f && std < 28f && sat < 0.25f && abs(warm) < 20f) {
            return overcast(face)
        }
        return neutral(face)
    }

    /** HUD 一行，例如「阴天 · 对比+ · 饱和+ · EV0」。 */
    fun describe(advice: SceneAdvice): String {
        val parts = ArrayList<String>(5)
        parts.add(advice.kind.title)
        if (advice.contrast >= 1.02f) parts.add("对比+")
        else if (advice.contrast <= 0.98f) parts.add("对比-")
        if (advice.saturation >= 1.02f) parts.add("饱和+")
        else if (advice.saturation <= 0.98f) parts.add("饱和-")
        if (advice.brightness >= 1f) parts.add("亮度+")
        else if (advice.brightness <= -1f) parts.add("亮度-")
        val ev = if (advice.ev > 0) "+${advice.ev}" else advice.ev.toString()
        parts.add("EV$ev")
        return parts.joinToString(" · ")
    }

    private fun silhouette(stats: BackgroundStats): SceneAdvice {
        val sky = stats.bgLuma ?: stats.faceLuma
        val ev = when {
            sky == null -> 0
            sky < 130f -> 2
            sky < 160f -> 1
            sky > 220f -> -1
            else -> 0
        }
        return advice(SceneKind.SILHOUETTE, ev, AwbMode.AUTO, 1.08f, 1f, 0f, meterOnFace = false)
    }

    private fun backlit(bg: Float, highlight: Float): SceneAdvice {
        var ev = if (bg > 190f) 1 else 2
        if (highlight > 0.15f) ev = min(ev, -1)
        else if (highlight > 0.08f) ev = min(ev, 0)
        return advice(SceneKind.BACKLIT, ev, AwbMode.AUTO, 0.95f, 1f, 4f, meterOnFace = true)
    }

    private fun night(face: Float?): SceneAdvice =
        advice(SceneKind.NIGHT, faceEv(face).coerceAtMost(2), AwbMode.AUTO, 0.96f, 0.94f, 8f, true)

    private fun snow(): SceneAdvice =
        advice(SceneKind.SNOW, -1, AwbMode.AUTO, 0.92f, 1.06f, -6f, true)

    private fun golden(face: Float?): SceneAdvice =
        advice(SceneKind.GOLDEN, faceEv(face), AwbMode.AUTO, 1.02f, 0.96f, 0f, true)

    private fun indoor(face: Float?): SceneAdvice =
        advice(SceneKind.INDOOR, faceEv(face), AwbMode.INCANDESCENT, 1f, 0.96f, 6f, true)

    private fun foliage(face: Float?): SceneAdvice =
        advice(SceneKind.FOLIAGE, faceEv(face), AwbMode.DAYLIGHT, 1.04f, 1.04f, 0f, true)

    private fun blueSky(face: Float?): SceneAdvice =
        advice(SceneKind.BLUE_SKY, faceEv(face), AwbMode.DAYLIGHT, 1.04f, 1.06f, 0f, true)

    private fun overcast(face: Float?): SceneAdvice {
        val ev = if (face != null && face in 110f..175f) 0 else faceEv(face)
        return advice(SceneKind.OVERCAST, ev, AwbMode.CLOUDY, 1.12f, 1.10f, 0f, true)
    }

    private fun neutral(face: Float?): SceneAdvice =
        advice(SceneKind.NEUTRAL, faceEv(face), AwbMode.AUTO, 1f, 1f, 0f, true)

    private fun faceEv(face: Float?): Int {
        val f = face ?: return 0
        return when {
            f < 75f -> 3
            f < 100f -> 2
            f < 120f -> 1
            f > 200f -> -2
            f > 175f -> -1
            else -> 0
        }
    }

    private fun advice(
        kind: SceneKind,
        ev: Int,
        awb: AwbMode,
        contrast: Float,
        saturation: Float,
        brightness: Float,
        meterOnFace: Boolean
    ) = SceneAdvice(kind, ev, awb, contrast, saturation, brightness, meterOnFace)
}

enum class SceneKind(val title: String) {
    BACKLIT("逆光"),
    SNOW("雪地"),
    OVERCAST("阴天"),
    BLUE_SKY("蓝天"),
    FOLIAGE("绿植"),
    GOLDEN("暖光"),
    INDOOR("室内"),
    NIGHT("夜景"),
    SILHOUETTE("剪影"),
    NEUTRAL("一般")
}

enum class AwbMode { AUTO, DAYLIGHT, CLOUDY, INCANDESCENT }

/** 人体框外的背景统计。亮度 0–255，饱和度 0–1，冷暖为 R−B。 */
data class BackgroundStats(
    val faceLuma: Float? = null,
    val bgLuma: Float? = null,
    val bgStd: Float? = null,
    val bgSat: Float? = null,
    val bgWarm: Float? = null,
    val bgGreen: Float? = null,
    val highlightRatio: Float? = null
)

data class SceneAdvice(
    val kind: SceneKind,
    val ev: Int,
    val awb: AwbMode,
    val contrast: Float,
    val saturation: Float,
    val brightness: Float,
    val meterOnFace: Boolean
) {
    fun lookIsNeutral(): Boolean =
        abs(contrast - 1f) < 0.01f && abs(saturation - 1f) < 0.01f && abs(brightness) < 0.5f

    fun cameraKey(): String = "${kind.name}:$ev:${awb.name}"
}

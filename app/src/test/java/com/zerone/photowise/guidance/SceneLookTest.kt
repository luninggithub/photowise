package com.zerone.photowise.guidance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneLookTest {

    @Test
    fun `backlit_raisesExposure_untilHighlightsClip`() {
        val open = SceneLook.advise(ShotPlan.ENV, stats(face = 70f, bg = 160f, hi = 0f))
        assertEquals(SceneKind.BACKLIT, open.kind)
        assertEquals(2, open.ev)
        assertTrue(open.meterOnFace)
        assertEquals(4f, open.brightness)

        val clipped = SceneLook.advise(ShotPlan.ENV, stats(face = 70f, bg = 210f, hi = 0.10f))
        assertEquals(0, clipped.ev)

        val blown = SceneLook.advise(ShotPlan.ENV, stats(face = 70f, bg = 210f, hi = 0.20f))
        assertEquals(-1, blown.ev)
    }

    @Test
    fun `snow_protectsHighlights_andFace`() {
        val snow = SceneLook.advise(
            ShotPlan.ENV,
            stats(face = 140f, bg = 220f, sat = 0.08f, hi = 0.12f)
        )
        assertEquals(SceneKind.SNOW, snow.kind)
        assertEquals(-1, snow.ev)
        assertTrue(snow.contrast < 1f)
        assertTrue(snow.saturation > 1f)
        assertTrue(snow.brightness < 0f)

        val darkFace = SceneLook.advise(
            ShotPlan.ENV,
            stats(face = 80f, bg = 220f, sat = 0.08f, hi = 0.12f)
        )
        assertEquals(SceneKind.BACKLIT, darkFace.kind)
        assertEquals(0, darkFace.ev)
    }

    @Test
    fun `overcast_addsContrastAndCloudyWhiteBalance`() {
        val look = SceneLook.advise(
            ShotPlan.ENV,
            stats(face = 140f, bg = 120f, std = 15f, sat = 0.10f, warm = 0f)
        )
        assertEquals(SceneKind.OVERCAST, look.kind)
        assertEquals(AwbMode.CLOUDY, look.awb)
        assertEquals(0, look.ev)
        assertEquals(1.12f, look.contrast)
        assertEquals(1.10f, look.saturation)
        assertTrue(SceneLook.describe(look).contains("阴天"))
        assertTrue(SceneLook.describe(look).contains("对比+"))
        assertTrue(SceneLook.describe(look).contains("饱和+"))
    }

    @Test
    fun `night_capsExposureAtPlusTwo`() {
        val look = SceneLook.advise(ShotPlan.HALF, stats(face = 40f, bg = 30f))
        assertEquals(SceneKind.NIGHT, look.kind)
        assertEquals(2, look.ev)
        assertTrue(look.brightness > 0f)
        assertTrue(look.saturation < 1f)
    }

    @Test
    fun `blueSky_usesDaylight`() {
        val look = SceneLook.advise(
            ShotPlan.ENV,
            stats(face = 140f, bg = 170f, sat = 0.35f, warm = -30f, std = 40f)
        )
        assertEquals(SceneKind.BLUE_SKY, look.kind)
        assertEquals(AwbMode.DAYLIGHT, look.awb)
    }

    @Test
    fun `foliage_greenBeforeOvercast`() {
        val look = SceneLook.advise(
            ShotPlan.ENV,
            stats(face = 140f, bg = 130f, sat = 0.40f, green = 20f, std = 18f)
        )
        assertEquals(SceneKind.FOLIAGE, look.kind)
        assertEquals(AwbMode.DAYLIGHT, look.awb)
    }

    @Test
    fun `goldenHour_keepsAutoWhiteBalance`() {
        val look = SceneLook.advise(
            ShotPlan.ENV,
            stats(face = 140f, bg = 140f, sat = 0.30f, warm = 40f)
        )
        assertEquals(SceneKind.GOLDEN, look.kind)
        assertEquals(AwbMode.AUTO, look.awb)
        assertTrue(look.saturation < 1f)
    }

    @Test
    fun `indoor_usesIncandescent`() {
        val look = SceneLook.advise(
            ShotPlan.HALF,
            stats(face = 80f, bg = 70f, sat = 0.20f, warm = 30f)
        )
        assertEquals(SceneKind.INDOOR, look.kind)
        assertEquals(AwbMode.INCANDESCENT, look.awb)
        assertEquals(6f, look.brightness)
    }

    @Test
    fun `silhouette_doesNotLiftThePerson`() {
        val look = SceneLook.advise(
            ShotPlan.SILHOUETTE,
            stats(face = 40f, bg = 100f, hi = 0f)
        )
        assertEquals(SceneKind.SILHOUETTE, look.kind)
        assertEquals(2, look.ev)
        assertEquals(0f, look.brightness)
        assertEquals(1f, look.saturation)
        assertTrue(look.contrast > 1f)
        assertFalse(look.meterOnFace)
    }

    @Test
    fun `neutral_leavesLookAlone`() {
        val look = SceneLook.advise(
            ShotPlan.ENV,
            stats(face = 140f, bg = 140f, std = 40f, sat = 0.30f, warm = 5f, green = 2f)
        )
        assertEquals(SceneKind.NEUTRAL, look.kind)
        assertEquals(0, look.ev)
        assertTrue(look.lookIsNeutral())
    }

    private fun stats(
        face: Float,
        bg: Float,
        std: Float = 30f,
        sat: Float = 0.2f,
        warm: Float = 0f,
        green: Float = 0f,
        hi: Float = 0.01f
    ) = BackgroundStats(
        faceLuma = face,
        bgLuma = bg,
        bgStd = std,
        bgSat = sat,
        bgWarm = warm,
        bgGreen = green,
        highlightRatio = hi
    )
}

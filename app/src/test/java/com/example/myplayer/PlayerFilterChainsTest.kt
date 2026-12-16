package com.example.myplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerFilterChainsTest {
    @Test
    fun emptySettingsProduceNoFilters() {
        assertEquals("", buildVideoFilterChain(VideoFilterSettings(), 1920.0, 1080.0))
        assertEquals("", buildAudioFilterChain(AudioFilterSettings()))
    }

    @Test
    fun videoFiltersKeepExistingOrderAndFormatting() {
        val settings = VideoFilterSettings(
            cropLeft = 10f,
            cropRight = 5f,
            cropTop = 2f,
            cropBottom = 3f,
            hqdn3dOn = true,
            hqdn3dSpatial = 4f,
            hqdn3dTemporal = 6f,
            gradfunOn = true,
            gradfunStrength = 1.25f,
            flipH = true,
            flipV = true,
            sharpness = 0.5f
        )
        assertEquals(
            "crop=1632:1026:192:21,hqdn3d=4.0:3.0:6.0:4.5,gradfun=1.25:16,hflip,vflip,unsharp=5:5:0.50",
            buildVideoFilterChain(settings, 1920.0, 1080.0)
        )
    }

    @Test
    fun invalidCropDimensionsAreIgnoredWithoutDroppingOtherFilters() {
        val settings = VideoFilterSettings(cropLeft = 80f, cropRight = 30f, flipH = true)
        assertEquals("hflip", buildVideoFilterChain(settings, 1920.0, 1080.0))
        assertEquals("", buildVideoFilterChain(settings.copy(flipH = false), 0.0, 1080.0))
    }

    @Test
    fun audioFiltersKeepExistingOrderAndFormatting() {
        assertEquals(
            "dynaudnorm,extrastereo,earwax,equalizer=f=100:width_type=o:width=2:g=2.5,equalizer=f=10000:width_type=o:width=2:g=-1.0",
            buildAudioFilterChain(
                AudioFilterSettings(
                    dynaudnormOn = true,
                    extrastereoOn = true,
                    earwaxOn = true,
                    bassGain = 2.5f,
                    trebleGain = -1f
                )
            )
        )
    }
}

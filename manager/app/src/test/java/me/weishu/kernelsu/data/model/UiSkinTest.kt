package me.weishu.kernelsu.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class UiSkinTest {
    @Test fun android10And11OnlyUseMaterial() {
        for (sdk in listOf(29, 30)) {
            assertEquals(UiSkin.MATERIAL, UiSkin.effective(UiSkin.COUI, sdk))
            assertEquals(UiSkin.MATERIAL, UiSkin.effective(UiSkin.MATERIAL, sdk))
            assertEquals(listOf(UiSkin.MATERIAL), UiSkin.supportedForDevice(sdk))
        }
    }

    @Test fun android12AndLaterKeepBothSkinsAndExistingDefaults() {
        for (sdk in listOf(31, 33, 34)) {
            assertEquals(UiSkin.COUI, UiSkin.effective(UiSkin.COUI, sdk))
            assertEquals(UiSkin.MATERIAL, UiSkin.effective(UiSkin.MATERIAL, sdk))
            assertEquals(UiSkin.MATERIAL, UiSkin.effective(null, sdk))
            assertEquals(UiSkin.MATERIAL, UiSkin.effective("unknown", sdk))
            assertEquals(listOf(UiSkin.COUI, UiSkin.MATERIAL), UiSkin.supportedForDevice(sdk))
        }
    }
}

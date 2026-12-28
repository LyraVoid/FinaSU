package me.weishu.kernelsu.ui.util

import android.net.Uri
import android.os.Parcel
import androidx.core.os.ParcelCompat
import androidx.savedstate.serialization.decodeFromSavedState
import androidx.savedstate.serialization.encodeToSavedState
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.weishu.kernelsu.ui.navigation3.Route
import me.weishu.kernelsu.ui.screen.flash.FlashIt
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FlashBootParcelTest {
    @Test
    fun restoresFlashRoutesWithAdvancedOptions() {
        val config = BootConfigOptions(noPreinit = true, forcedFeatures = listOf("sulog=0"))
        val lkm = LkmSelection.KmiString("android15-6.6")
        val routes = listOf(
            FlashIt.FlashBoot(
                boot = Uri.parse("content://test/boot.img"),
                lkm = lkm,
                ota = false,
                blockModules = "test_mod",
                bootConfig = config.copy(noInstall = true),
            ),
            FlashIt.DownloadBoot(
                url = "https://example.com/update.zip",
                partition = "boot",
                lkm = lkm,
                blockModules = "test_mod",
                bootConfig = config,
            ),
        )
        for (flashIt in routes) {
            val route = Route.Flash(flashIt)
            val encoded = encodeToSavedState(Route.Flash.serializer(), route)
            assertEquals(route, decodeFromSavedState(Route.Flash.serializer(), encoded))
        }
    }

    @Test
    fun restoresLegacyFlashBootParcel() {
        val boot = Uri.parse("content://test/boot.img")
        val lkm = LkmSelection.KmiNone
        val expected = FlashIt.FlashBoot(boot, lkm, false, "init_boot", true, false, true)
        assertEquals(expected, readLegacyParcel(FlashIt.FlashBoot::class.java) {
            writeParcelable(boot, 0)
            writeParcelable(lkm, 0)
            writeInt(0) // ota
            writeString("init_boot")
            writeInt(1) // allowShell
            writeInt(0) // enableAdb
            writeInt(1) // backup
        })
    }

    @Test
    fun restoresLegacyDownloadBootParcel() {
        val url = "https://example.com/update.zip"
        val lkm = LkmSelection.KmiString("android15-6.6")
        val expected = FlashIt.DownloadBoot(url, "boot", lkm, false, true, false)
        assertEquals(expected, readLegacyParcel(FlashIt.DownloadBoot::class.java) {
            writeString(url)
            writeString("boot")
            writeParcelable(lkm, 0)
            writeInt(0) // allowShell
            writeInt(1) // enableAdb
            writeInt(0) // backup
        })
    }

    private fun <T : FlashIt> readLegacyParcel(type: Class<T>, write: Parcel.() -> Unit): T? {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeString(type.name)
            parcel.write()
            parcel.setDataPosition(0)
            ParcelCompat.readParcelable(parcel, type.classLoader, type)
        } finally {
            parcel.recycle()
        }
    }
}

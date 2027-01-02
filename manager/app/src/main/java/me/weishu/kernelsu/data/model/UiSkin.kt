package me.weishu.kernelsu.data.model

import android.os.Build

/**
 * Component skin of the whole manager.
 *
 * [MATERIAL] is the default look, keeping the Material components.
 * [COUI] renders the COUI component set on top of the same colour scheme.
 */
object UiSkin {
    const val MATERIAL = "material"
    const val COUI = "coui"

    fun fromValue(value: String?): String = when (value) {
        COUI -> COUI
        else -> MATERIAL
    }

    private val allSkins = listOf(COUI, MATERIAL)
    private val materialOnly = listOf(MATERIAL)

    fun supportsCoui(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= Build.VERSION_CODES.S

    fun effective(value: String?, sdkInt: Int = Build.VERSION.SDK_INT): String =
        if (supportsCoui(sdkInt)) fromValue(value) else MATERIAL

    fun supportedForDevice(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        if (supportsCoui(sdkInt)) allSkins else materialOnly
}

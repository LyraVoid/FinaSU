package me.weishu.kernelsu.data.model

/**
 * Component skin of the whole manager.
 *
 * [MATERIAL] is the default Material 3 Expressive look. [COUI] renders the COUI component set on
 * top of the same colour scheme, for ColorOS-style surfaces.
 */
object UiSkin {
    const val MATERIAL = "material"
    const val COUI = "coui"

    fun fromValue(value: String?): String = when (value) {
        COUI -> COUI
        else -> MATERIAL
    }

    val supported: List<String> = listOf(MATERIAL, COUI)
}

package me.weishu.kernelsu.data.model

/**
 * Component skin of the whole manager.
 *
 * [COUI] is the default look, rendering the COUI component set on top of the same colour scheme.
 * [MATERIAL] keeps the Material components.
 */
object UiSkin {
    const val MATERIAL = "material"
    const val COUI = "coui"

    fun fromValue(value: String?): String = when (value) {
        MATERIAL -> MATERIAL
        else -> COUI
    }

    val supported: List<String> = listOf(COUI, MATERIAL)
}

package me.weishu.kernelsu.ui.util

import android.os.Parcel
import android.os.Parcelable
import androidx.core.os.ParcelCompat
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ByteArraySerializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import me.weishu.kernelsu.ui.screen.flash.FlashIt
import me.weishu.kernelsu.ui.screen.modulerepo.StoreModuleArg
import me.weishu.kernelsu.ui.viewmodel.TemplateViewModel

object FlashItSerializer : BaseParcelableSerializer<FlashIt>(FlashIt::class.java) {
    // FlashIt is sealed and the Parcelable creator belongs to each concrete subtype.
    override fun write(parcel: Parcel, value: FlashIt) = parcel.writeParcelable(value, 0)

    override fun read(parcel: Parcel): FlashIt =
        requireNotNull(ParcelCompat.readParcelable(parcel, FlashIt::class.java.classLoader, FlashIt::class.java))
}
object StoreModuleArgSerializer : BaseParcelableSerializer<StoreModuleArg>(StoreModuleArg::class.java)
object TemplateInfoSerializer : BaseParcelableSerializer<TemplateViewModel.TemplateInfo>(TemplateViewModel.TemplateInfo::class.java)

open class BaseParcelableSerializer<T : Parcelable>(
    private val clazz: Class<T>
) : KSerializer<T> {

    private val delegate = ByteArraySerializer()
    override val descriptor = delegate.descriptor

    private val creator: Parcelable.Creator<T> by lazy {
        @Suppress("UNCHECKED_CAST")
        clazz.getField("CREATOR").get(null) as Parcelable.Creator<T>
    }

    protected open fun write(parcel: Parcel, value: T) = value.writeToParcel(parcel, 0)

    protected open fun read(parcel: Parcel): T = creator.createFromParcel(parcel)

    override fun serialize(encoder: Encoder, value: T) {
        val parcel = Parcel.obtain()
        try {
            write(parcel, value)
            val bytes = parcel.marshall()
            encoder.encodeSerializableValue(delegate, bytes)
        } finally {
            parcel.recycle()
        }
    }

    override fun deserialize(decoder: Decoder): T {
        val bytes = decoder.decodeSerializableValue(delegate)
        val parcel = Parcel.obtain()
        try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            return read(parcel)
        } finally {
            parcel.recycle()
        }
    }
}

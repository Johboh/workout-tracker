package dev.johboh.workouttracker.domain.format

import kotlin.math.abs
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive

/**
 * Writes whole numbers as JSON integers (`24`, not `24.0`), as the server does, so a retried upload
 * is equal to the stored copy.
 */
object WholeNumberSerializer : KSerializer<Double> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("WholeNumber", PrimitiveKind.DOUBLE)

    override fun serialize(encoder: Encoder, value: Double) {
        if (encoder is JsonEncoder && value % 1.0 == 0.0 && abs(value) < 1e15) {
            encoder.encodeJsonElement(JsonPrimitive(value.toLong()))
        } else {
            encoder.encodeDouble(value)
        }
    }

    override fun deserialize(decoder: Decoder): Double = decoder.decodeDouble()
}

/** A number in the logged or template format. */
typealias Num = @Serializable(with = WholeNumberSerializer::class) Double

object DomainJson {
    /** Templates as the server takes them: no nulls, no default flags, unknown keys ignored on read. */
    val template = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
    }

    /** Logged entries: every column present, null where empty. */
    val entries = Json {
        ignoreUnknownKeys = true
        explicitNulls = true
        encodeDefaults = true
    }

    /** Local storage (the active session, stored structures): tolerant of older and newer shapes. */
    val local = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
}

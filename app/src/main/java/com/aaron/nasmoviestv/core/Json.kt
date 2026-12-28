package com.aaron.nasmoviestv.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/** JSON settings that match Swift's Codable on the iOS side: nil keys omitted, unknown keys ignored. */
val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    coerceInputValues = true
    isLenient = true
}

/**
 * Dates as ISO-8601 strings *without* fractional seconds ("2026-10-10T20:30:00Z"), exactly what Swift's
 * `JSONEncoder.DateEncodingStrategy.iso8601` writes and accepts. Decoding is tolerant (fractions, offsets, epoch numbers).
 */
object IsoInstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("IsoInstant", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(format(value))
    override fun deserialize(decoder: Decoder): Instant = parse(decoder.decodeString()) ?: Instant.EPOCH
    fun format(i: Instant): String = i.truncatedTo(ChronoUnit.SECONDS).toString()
    fun parse(s: String): Instant? = runCatching { Instant.parse(s) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
        ?: s.toDoubleOrNull()?.let { Instant.ofEpochMilli((it * 1000).toLong()) }
}

typealias IsoInstant = @kotlinx.serialization.Serializable(with = IsoInstantSerializer::class) Instant

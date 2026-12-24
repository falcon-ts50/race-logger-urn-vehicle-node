package io.github.falconts50.urn.mobile.ui

import io.github.falconts50.urn.mobile.core.ChannelDefinition
import io.github.falconts50.urn.mobile.core.StreamKind
import kotlinx.serialization.json.*
import kotlin.math.round

internal const val PHONE_AIR = "phone-environment"
internal const val WEATHER = "open-meteo"

internal enum class AirSignal(
    val bit: Int, val semantic: String, val label: String, val unit: String, val apiKey: String,
) {
    PRESSURE(1, "environment.pressure", "Давление воздуха", "hPa", "surface_pressure"),
    TEMPERATURE(2, "environment.temperature", "Температура", "°C", "temperature_2m"),
    HUMIDITY(4, "environment.relativeHumidity", "Влажность", "%", "relative_humidity_2m");

    val phone = ChannelDefinition("phone.$semantic", PHONE_AIR, semantic, "$label · у телефона", unit,
        StreamKind.MOTION, capabilityEvidence = "DEVICE_API", nominalRateHz = 1.0)
    val weather = ChannelDefinition("weather.$semantic", WEATHER, semantic, "$label · Open-Meteo", unit,
        StreamKind.LOCATION, capabilityEvidence = "WEATHER_MODEL", nominalRateHz = 1.0 / 900)

    fun valid(value: Double) = value.isFinite() && when (this) {
        PRESSURE -> value > 0
        TEMPERATURE -> value >= -273.15
        HUMIDITY -> value in 0.0..100.0
    }
}

/** A single model snapshot. Keep its validity time even when it predates the run. */
internal data class WeatherSnapshot(val epochUs: Long, val values: Map<String, Double>) {
    companion object {
        fun url(latitude: Double, longitude: Double): String {
            fun coarse(value: Double) = round(value * 100) / 100
            return "https://api.open-meteo.com/v1/forecast?latitude=${coarse(latitude)}&longitude=${coarse(longitude)}" +
                "&timeformat=unixtime&current=" + AirSignal.entries.joinToString(",") { it.apiKey }
        }

        fun parse(json: String, nowMillis: Long): WeatherSnapshot? {
            val root = Json.parseToJsonElement(json) as? JsonObject ?: return null
            val units = root["current_units"] as? JsonObject ?: return null
            val data = root["current"] as? JsonObject ?: return null
            val time = (data["time"] as? JsonPrimitive)?.longOrNull ?: return null
            val now = nowMillis / 1000
            if (time !in (now - 3600)..(now + 900)) return null
            val values = buildMap {
                for (signal in AirSignal.entries) {
                    if ((units[signal.apiKey] as? JsonPrimitive)?.content != signal.unit) continue
                    val value = (data[signal.apiKey] as? JsonPrimitive)?.doubleOrNull ?: continue
                    if (signal.valid(value)) put(signal.weather.id, value)
                }
            }
            return if (values.isEmpty()) null else WeatherSnapshot(time * 1_000_000, values)
        }
    }
}

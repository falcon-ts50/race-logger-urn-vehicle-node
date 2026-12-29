package io.github.falconts50.urn.mobile.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object CoreJson {
    val format = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encodeCatalog(catalog: ProfileCatalog): String = format.encodeToString(catalog)
    fun decodeCatalog(text: String): ProfileCatalog = format.decodeFromString(text)
    fun encodeSession(session: RecordedSession): String = format.encodeToString(session.withoutIosUptime())
    fun decodeSession(text: String): RecordedSession =
        format.decodeFromString<RecordedSession>(text).also { it.validate() }
}

package dev.trackforge.player.core.database

import androidx.room.TypeConverter
import dev.trackforge.player.core.model.CompilationMode
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LyricsSource
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Manual (non-@Serializable) converters so core:model's enums stay plain Kotlin. */
internal class Converters {

    @TypeConverter
    fun rootTypeToString(value: RootType): String = value.name

    @TypeConverter
    fun rootTypeFromString(value: String): RootType = RootType.valueOf(value)

    @TypeConverter
    fun rootAvailabilityToString(value: RootAvailability): String = value.name

    /** Unknown (newer-build) values read as [RootAvailability.OK]: the next scan re-probes the tree. */
    @TypeConverter
    fun rootAvailabilityFromString(value: String): RootAvailability =
        RootAvailability.entries.firstOrNull { it.name == value } ?: RootAvailability.OK

    @TypeConverter
    fun variantTypeToString(value: VariantType): String = value.name

    @TypeConverter
    fun variantTypeFromString(value: String): VariantType = VariantType.valueOf(value)

    @TypeConverter
    fun variantStatusToString(value: VariantStatus): String = value.name

    @TypeConverter
    fun variantStatusFromString(value: String): VariantStatus = VariantStatus.valueOf(value)

    @TypeConverter
    fun compilationModeToString(value: CompilationMode): String = value.name

    @TypeConverter
    fun compilationModeFromString(value: String): CompilationMode = CompilationMode.valueOf(value)

    @TypeConverter
    fun tagMaskFieldsToString(value: Set<TagMaskField>): String = value.joinToString(",") { it.name }

    @TypeConverter
    fun tagMaskFieldsFromString(value: String): Set<TagMaskField> =
        if (value.isBlank()) emptySet() else value.split(",").map { TagMaskField.valueOf(it) }.toSet()

    @TypeConverter
    fun stringListToJson(value: List<String>): String =
        Json.encodeToString(ListSerializer(String.serializer()), value)

    @TypeConverter
    fun stringListFromJson(value: String): List<String> =
        if (value.isBlank()) emptyList() else Json.decodeFromString(ListSerializer(String.serializer()), value)

    @TypeConverter
    fun queueItemSourceToString(value: QueueItemSource): String = value.name

    @TypeConverter
    fun queueItemSourceFromString(value: String): QueueItemSource = QueueItemSource.valueOf(value)

    @TypeConverter
    fun shuffleModeToString(value: ShuffleMode): String = value.name

    @TypeConverter
    fun shuffleModeFromString(value: String): ShuffleMode = ShuffleMode.valueOf(value)

    @TypeConverter
    fun repeatModeToString(value: RepeatMode): String = value.name

    @TypeConverter
    fun repeatModeFromString(value: String): RepeatMode = RepeatMode.valueOf(value)

    @TypeConverter
    fun variantModeToString(value: VariantMode): String = value.name

    @TypeConverter
    fun variantModeFromString(value: String): VariantMode = VariantMode.valueOf(value)

    @TypeConverter
    fun healthIssueTypeToString(value: HealthIssueType): String = value.name

    @TypeConverter
    fun healthIssueTypeFromString(value: String): HealthIssueType = HealthIssueType.valueOf(value)

    @TypeConverter
    fun lyricsSourceToString(value: LyricsSource): String = value.name

    @TypeConverter
    fun lyricsSourceFromString(value: String): LyricsSource = LyricsSource.valueOf(value)
}

package com.nitomash.bpmplayer.data.db

import androidx.room.TypeConverter
import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.FolderKind
import com.nitomash.bpmplayer.data.db.entity.TrackSourceAvailability
import com.nitomash.bpmplayer.data.db.entity.TrackSourceKind
import com.nitomash.bpmplayer.data.playlist.PlaylistTrackSort

class Converters {

    @TypeConverter
    fun bpmSourceFromValue(value: Int?): BpmSource? = value?.let(BpmSource::fromValue)

    @TypeConverter
    fun bpmSourceToValue(source: BpmSource?): Int? = source?.value

    @TypeConverter
    fun folderKindFromValue(value: String?): FolderKind? = value?.let(FolderKind::valueOf)

    @TypeConverter
    fun folderKindToValue(value: FolderKind?): String? = value?.name

    @TypeConverter
    fun playlistTrackSortFromValue(value: Int?): PlaylistTrackSort? = value?.let(PlaylistTrackSort::fromValue)

    @TypeConverter
    fun playlistTrackSortToValue(sort: PlaylistTrackSort?): Int? = sort?.value

    @TypeConverter
    fun trackSourceAvailabilityFromValue(value: String?): TrackSourceAvailability? =
        value?.let(TrackSourceAvailability::valueOf)

    @TypeConverter
    fun trackSourceAvailabilityToValue(value: TrackSourceAvailability?): String? = value?.name

    @TypeConverter
    fun trackSourceKindFromValue(value: String?): TrackSourceKind? = value?.let(TrackSourceKind::valueOf)

    @TypeConverter
    fun trackSourceKindToValue(value: TrackSourceKind?): String? = value?.name

    @TypeConverter
    fun stringListFromValue(value: String?): List<String> =
        value?.takeIf { it.isNotEmpty() }
            ?.split(LINK_SEPARATOR)
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?: emptyList()

    @TypeConverter
    fun stringListToValue(value: List<String>?): String =
        value?.filter { it.isNotBlank() }?.distinct()?.joinToString(LINK_SEPARATOR).orEmpty()

    private companion object {
        const val LINK_SEPARATOR = "\u001F"
    }
}

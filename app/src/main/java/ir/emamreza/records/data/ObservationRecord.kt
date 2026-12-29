package ir.emamreza.records.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "observations")
data class ObservationRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val shape: String = "",
    val estimatedAltitude: String = "",
    val lightDescription: String = "",
    val observedPath: String = "",
    val observationPlace: String = "",
    val soundDescription: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val notes: String = "",
    val mediaUris: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

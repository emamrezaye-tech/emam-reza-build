package ir.emamreza.records.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "virtual_space_records",
    indices = [Index("createdAt"), Index("fullName"), Index("publishingPlatform"), Index("userId")]
)
data class VirtualSpaceRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fullName: String = "",
    val mobile: String = "",
    val publishingPlatform: String = "",
    val userId: String = "",
    val topic: String = "",
    val description: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

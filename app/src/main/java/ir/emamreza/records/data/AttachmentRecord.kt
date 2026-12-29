package ir.emamreza.records.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "attachments")
data class AttachmentRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ownerType: String,
    val ownerId: Long,
    val displayName: String,
    val mimeType: String = "application/octet-stream",
    val contentUri: String,
    val createdAt: Long = System.currentTimeMillis()
)

package ir.emamreza.records.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Delete
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ForeignRecordDao {
    @Query("SELECT * FROM foreign_records ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ForeignRecord>>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: ForeignRecord): Long
    @Update
    suspend fun update(record: ForeignRecord)
    @Delete
    suspend fun delete(record: ForeignRecord)
    @Query("DELETE FROM foreign_records WHERE id IN (:ids)")
    suspend fun deleteByIdsChunk(ids: List<Long>)
    @Transaction
    suspend fun deleteByIds(ids: List<Long>) {
        ids.chunked(500).forEach { chunk -> if (chunk.isNotEmpty()) deleteByIdsChunk(chunk) }
    }
    @Query("SELECT COUNT(*) FROM foreign_records")
    fun observeCount(): Flow<Int>
}

@Dao
interface ObservationDao {
    @Query("SELECT * FROM observations ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ObservationRecord>>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: ObservationRecord): Long
    @Update
    suspend fun update(record: ObservationRecord)
    @Delete
    suspend fun delete(record: ObservationRecord)
    @Query("DELETE FROM observations WHERE id IN (:ids)")
    suspend fun deleteByIdsChunk(ids: List<Long>)
    @Transaction
    suspend fun deleteByIds(ids: List<Long>) {
        ids.chunked(500).forEach { chunk -> if (chunk.isNotEmpty()) deleteByIdsChunk(chunk) }
    }
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments WHERE ownerType = :type AND ownerId = :id ORDER BY createdAt DESC")
    fun observeForOwner(type: String, id: Long): Flow<List<AttachmentRecord>>
    @Query("SELECT * FROM attachments WHERE ownerType = :type AND ownerId = :id")
    suspend fun getForOwner(type: String, id: Long): List<AttachmentRecord>
    @Query("DELETE FROM attachments WHERE ownerType = :type AND ownerId = :id")
    suspend fun deleteForOwner(type: String, id: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(attachment: AttachmentRecord)
    @Delete
    suspend fun delete(attachment: AttachmentRecord)
    @Query("SELECT COUNT(DISTINCT ownerId) FROM attachments WHERE ownerType = 'person'")
    fun observePersonOwnersWithAttachments(): Flow<Int>
}

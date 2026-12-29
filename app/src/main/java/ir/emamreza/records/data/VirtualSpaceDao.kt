package ir.emamreza.records.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface VirtualSpaceDao {
    @Query("SELECT * FROM virtual_space_records ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<VirtualSpaceRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: VirtualSpaceRecord): Long

    @Update
    suspend fun update(record: VirtualSpaceRecord)

    @Delete
    suspend fun delete(record: VirtualSpaceRecord)

    @Query("DELETE FROM virtual_space_records WHERE id IN (:ids)")
    suspend fun deleteByIdsChunk(ids: List<Long>)

    /** Split large selections to stay below SQLite's bind-parameter limit. */
    @Transaction
    suspend fun deleteByIds(ids: List<Long>) {
        ids.chunked(500).forEach { chunk -> if (chunk.isNotEmpty()) deleteByIdsChunk(chunk) }
    }

    @Query("SELECT COUNT(*) FROM virtual_space_records")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM virtual_space_records WHERE fullName LIKE '%' || :q || '%' OR mobile LIKE '%' || :q || '%' OR publishingPlatform LIKE '%' || :q || '%' OR userId LIKE '%' || :q || '%' OR topic LIKE '%' || :q || '%' OR description LIKE '%' || :q || '%' ORDER BY createdAt DESC")
    fun search(q: String): Flow<List<VirtualSpaceRecord>>
}

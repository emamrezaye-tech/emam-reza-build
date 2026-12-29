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
interface CaseDao {
    @Query("SELECT * FROM case_records ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<CaseRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: CaseRecord): Long

    @Update
    suspend fun update(record: CaseRecord)

    @Delete
    suspend fun delete(record: CaseRecord)

    @Query("DELETE FROM case_records WHERE id IN (:ids)")
    suspend fun deleteByIdsChunk(ids: List<Long>)

    /** Split large selections to stay below SQLite's bind-parameter limit. */
    @Transaction
    suspend fun deleteByIds(ids: List<Long>) {
        ids.chunked(500).forEach { chunk -> if (chunk.isNotEmpty()) deleteByIdsChunk(chunk) }
    }

    @Query("""
        SELECT * FROM case_records
        WHERE (:nid != '' AND nationalId = :nid)
           OR (:mobile != '' AND mobile = :mobile)
           OR (LOWER(TRIM(fullName)) = LOWER(TRIM(:fullName))
               AND LOWER(TRIM(fatherName)) = LOWER(TRIM(:fatherName)))
        ORDER BY createdAt DESC
        LIMIT 10
    """)
    suspend fun findPossibleDuplicates(
        nid: String, mobile: String, fullName: String, fatherName: String
    ): List<CaseRecord>

    @Query("SELECT COUNT(*) FROM case_records")
    fun observeCount(): Flow<Int>
}

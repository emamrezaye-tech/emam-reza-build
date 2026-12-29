package ir.emamreza.records.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class UserActionCount(
    val username: String,
    val feature: String,
    val action: String,
    val total: Int
)

@Dao
interface UserManagementDao {
    @Query("SELECT * FROM user_accounts ORDER BY createdAt DESC")
    fun observeUsers(): Flow<List<UserAccount>>

    @Query("SELECT * FROM user_accounts WHERE username = :username COLLATE NOCASE LIMIT 1")
    suspend fun findUser(username: String): UserAccount?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertUser(user: UserAccount): Long

    @Query("UPDATE user_accounts SET enabled = :enabled WHERE id = :userId")
    suspend fun setUserEnabled(userId: Long, enabled: Boolean)

    @Query("UPDATE user_accounts SET expiresAt = :expiresAt WHERE id = :userId")
    suspend fun setExpiry(userId: Long, expiresAt: Long)

    @Query("UPDATE user_accounts SET lastLoginAt = :time WHERE id = :userId")
    suspend fun setLastLogin(userId: Long, time: Long)

    @Insert
    suspend fun insertAuditEvent(event: UserAuditEvent)

    @Query("""SELECT usernameSnapshot AS username, feature, action, COUNT(*) AS total
        FROM user_audit_events
        WHERE (:fromTime = 0 OR occurredAt >= :fromTime)
          AND (:toTime = 0 OR occurredAt <= :toTime)
        GROUP BY usernameSnapshot, feature, action
        ORDER BY usernameSnapshot, total DESC""")
    fun observeActionReport(fromTime: Long = 0, toTime: Long = 0): Flow<List<UserActionCount>>

    @Query("SELECT COUNT(*) FROM user_audit_events WHERE userId = :userId")
    fun observeUserActionCount(userId: Long): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveLicenseState(state: LicenseState)

    @Query("SELECT * FROM license_state WHERE id = 1 LIMIT 1")
    suspend fun getLicenseState(): LicenseState?
}

package ir.emamreza.records.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Passwords are stored only as salted PBKDF2 verifiers, never as plaintext. */
@Entity(tableName = "user_accounts", indices = [Index(value = ["username"], unique = true)])
data class UserAccount(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val username: String,
    val passwordSalt: ByteArray,
    val passwordHash: ByteArray,
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long,
    val enabled: Boolean = true,
    val lastLoginAt: Long = 0,
    /** App-install identifier; license activation is bound to this installation. */
    val deviceBinding: String = ""
) {
    override fun equals(other: Any?): Boolean = other is UserAccount &&
        id == other.id && username == other.username &&
        passwordSalt.contentEquals(other.passwordSalt) &&
        passwordHash.contentEquals(other.passwordHash) &&
        createdAt == other.createdAt && expiresAt == other.expiresAt &&
        enabled == other.enabled && lastLoginAt == other.lastLoginAt &&
        deviceBinding == other.deviceBinding

    override fun hashCode(): Int = 31 * username.hashCode() + passwordHash.contentHashCode()
}

/** One row per user action; reports can aggregate counts by user, feature and date. */
@Entity(tableName = "user_audit_events", indices = [
    Index(value = ["userId", "occurredAt"]),
    Index(value = ["feature", "action", "occurredAt"])
])
data class UserAuditEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val userId: Long,
    val usernameSnapshot: String,
    val feature: String,
    val action: String,
    val occurredAt: Long = System.currentTimeMillis()
)

/** Local activation state; expiry locks access without deleting any records. */
@Entity(tableName = "license_state")
data class LicenseState(
    @PrimaryKey val id: Int = 1,
    val username: String,
    val deviceBinding: String,
    val expiresAt: Long,
    val lastTrustedWallTime: Long,
    val activationCodeId: String
)

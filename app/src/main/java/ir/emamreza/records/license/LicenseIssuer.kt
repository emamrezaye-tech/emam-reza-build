package ir.emamreza.records.license

data class LicenseUserSummary(
    val username: String,
    val issuedCount: Long,
    val lastIssuedAt: Long,
    val lastCycle: Int
)

data class LicenseIssueHistory(
    val sequence: Long,
    val issuedAt: Long,
    val expiresAt: Long
)

// Issuance counters use Long so removing the fixed cap does not introduce an Int overflow.
interface LicenseIssuer {
    fun publicKeyBase64(): String
    fun fingerprint(): String
    fun registeredCount(): Long
    fun currentCycle(): Int
    fun userSummaries(query: String = "", limit: Int = 500): List<LicenseUserSummary>
    fun issueHistory(username: String, limit: Int = 500): List<LicenseIssueHistory>
    fun issueCode(username: String, deviceBinding: String, expiresAt: Long, sequence: Long): String
}

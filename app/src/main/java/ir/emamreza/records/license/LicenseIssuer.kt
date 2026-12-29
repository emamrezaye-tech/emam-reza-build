package ir.emamreza.records.license

interface LicenseIssuer {
    fun publicKeyBase64(): String
    fun fingerprint(): String
    fun registeredCount(): Int
    fun issueCode(username: String, deviceBinding: String, expiresAt: Long, sequence: Long): String
}

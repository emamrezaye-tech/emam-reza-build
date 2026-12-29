package ir.emamreza.records.license

import android.content.Context

/** The user edition deliberately contains no signing implementation or private-key access. */
object LicenseIssuerFactory {
    fun create(context: Context): LicenseIssuer? = null
}

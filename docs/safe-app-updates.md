# Safe Android app updates

## In-place update rules
- User edition application ID remains `ir.emamreza.records`.
- Admin edition application ID remains `ir.emamreza.records.admin`.
- Do not change either application ID after distribution.
- Every distributed release must be signed with the same persistent Android release keystore. Never use CI-generated debug APKs as production updates.
- Increase `versionCode` for every published update.
- Keep Room database migrations for every schema change. Never use destructive migration or clear app data as an update strategy.
- Android in-place updates preserve the app's private database and files when the package ID and signing certificate match and the user installs a higher versionCode.

## One-time GitHub Actions setup
Create one long-lived release keystore and keep a secure offline backup. Do not commit it to this repository. Add these GitHub Actions repository secrets:
- `ANDROID_KEYSTORE_BASE64`: base64-encoded keystore file contents
- `ANDROID_KEYSTORE_PASSWORD`: keystore password
- `ANDROID_KEY_ALIAS`: key alias
- `ANDROID_KEY_PASSWORD`: key password

The workflow creates signed Release APKs only when all four secrets exist. Otherwise it builds Debug APKs clearly marked testing-only; those are not guaranteed to update an APK signed by a different key.

## Important transition note
Earlier APKs built as Debug on temporary GitHub runners may have different debug signing certificates. Android will reject an update signed by a different certificate. For any already-installed build whose signing key was not retained, a one-time migration to the permanent release-signed app may require a carefully backed-up export and restore. Do not uninstall the existing app until its encrypted backup has been verified on another safe location/device.

## Data preservation
The Room database currently uses explicit migrations through schema version 6. Add and test a forward migration for every future schema change. Keep attachments in app-private storage and do not clear them during upgrades. Test updates from the previous published APK with real records and attachments before distribution.


## Release build verification
After the repository signing secrets are configured, a push to `main` or a manual workflow run starts the signed release build. Only the `*-Release-APK` artifacts are candidates for distribution; `*-Debug-Testing-Only` artifacts must not be installed as production updates.

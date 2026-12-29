# Android release signing

The Admin and User release APKs must be signed with the same persistent release keystore for each application ID across updates.

## GitHub Actions secrets

Configure these repository secrets (values must never be committed):

- `ANDROID_KEYSTORE_BASE64`: Base64-encoded JKS keystore.
- `ANDROID_KEYSTORE_PASSWORD`: keystore password.
- `ANDROID_KEY_ALIAS`: private-key alias.
- `ANDROID_KEY_PASSWORD`: private-key password.

The workflow validates the decoded keystore and alias before building release APKs. If validation fails, it produces debug APKs for testing only; those are not release updates.

## Recovery

Keep encrypted offline copies of the original `.jks` file and its passwords in separate secure locations. Loss of the keystore or passwords prevents signing compatible future updates. Never upload the keystore or passwords to the repository.
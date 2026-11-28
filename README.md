# MY VAULT — Android

A local-first personal vault for storing bank account details, card details, website/app logins, email accounts, Wi-Fi credentials, and secure notes.

## Current implementation

- Kotlin + Jetpack Compose Android application (min SDK 26).
- Dark premium interface with a yellow, borderless key launcher mark.
- Category-based records. Only fields that are filled are shown on the details screen.
- Manual editing of every supported field.
- Individual copy controls with a bottom success message and best-effort clipboard clearing after 30 seconds.
- Built-in password generator using a cryptographically secure random source. The default pattern starts with special, uppercase, lowercase, and numeric characters.
- Local vault data encrypted with AES-256-GCM. Master-password keys are derived with Argon2id.
- Optional fingerprint unlock using a biometric-authenticated Android Keystore AES key. Master-password unlock remains available.
- Encrypted `.pvault` backups using Argon2id + AES-256-GCM, import/restore, and a single rolling backup file in a user-selected Documents folder.
- No Internet permission, cloud account, analytics or remote service.
- Android screenshot protection, 60-second background auto-lock, and Android backup/transfer exclusion.

## Build

The GitHub Actions workflow at `.github/workflows/android.yml` runs JVM unit tests, assembles the debug APK, and uploads it as an Actions artifact.

You can also build locally with JDK 17 and Gradle 8.9:

```sh
gradle testDebugUnitTest
gradle assembleDebug
```

APK output:

`app/build/outputs/apk/debug/app-debug.apk`

## First run and backup

1. Create a unique master password of at least 10 characters.
2. Save the generated 64-character recovery phrase somewhere separate and secure.
3. Open Settings and choose a writable folder, such as Documents/MyVault.
4. The app creates `MyVault_Backup.pvault` and updates it after changes.
5. To restore after reinstalling, choose the backup file and enter its recovery phrase. Set a new master password for the new installation.

The backup file contains encrypted content, not readable credentials. Keep an independent copy of the backup and recovery phrase. If both are lost, the vault cannot be recovered.

## Important security notes

This project is an initial implementation, not a professionally audited password manager. No application can guarantee 100% security. Do not enter real banking credentials until you have reviewed the source, tested the build on your device, and are comfortable with the threat model. Rooted or malware-infected devices, unlocked sessions, keyboards, clipboard consumers, physical access, and weak master passwords remain risks.

The recovery phrase is highly sensitive. Anyone who has both the encrypted backup file and the recovery phrase can restore the vault. The app intentionally has no plaintext TXT export.

Payment-card PIN storage is optional and highly sensitive. Avoid storing PINs where possible. Never store CVV or OTP values.

The app does not log in to banks or change bank passwords automatically. The generator only creates a candidate password; you must change it with the bank and then save the new value in MY VAULT.

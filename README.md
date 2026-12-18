# My Vault — Android

A local-first personal vault for bank account details, payment cards, website/app logins, email accounts, Wi-Fi credentials and secure notes.

## Version 2.0.0

- Kotlin + Jetpack Compose Android application (min SDK 26).
- Four-digit PIN-only app unlock. No master-password login and no fingerprint login.
- PIN wrapper is bound to an Android Keystore HMAC key and a per-installation Argon2id derivation.
- Local vault contents remain encrypted using AES-256-GCM.
- The encrypted `.pvault` backup envelope is still **format version 1** and continues to use Argon2id + AES-256-GCM. Its JSON envelope and VaultJson schema have not been changed.
- Restore an encrypted `.pvault` backup with its recovery phrase to set or replace the four-digit PIN.
- Five incorrect PIN attempts trigger a temporary lockout, with increasing delays on repeated lockout rounds.
- Custom password generator: choose exact uppercase, lowercase, number and symbol counts; select the permitted symbols; optionally exclude ambiguous characters.
- Animated PIN keypad and settings overlay; Follow phone, OLED black and Light themes.
- Auto-lock options, clipboard clearing, encrypted backup folder selection and restore.
- Category-based records, detail masking, edit/delete and individual copy controls.
- Screen capture protection, offline by design, no cloud account, analytics or network permission.

## Important update and recovery note

Version 1 stored the local vault key behind the old master password. Version 2 removes that login method. When upgrading an existing version 1 installation, the app opens the recovery screen instead of asking for a master password. Import the existing `.pvault` backup and enter the recovery phrase saved when the vault was created; only after the backup is successfully verified will the new PIN-based local vault files replace the old local files.

Keep a separate copy of both the encrypted `.pvault` file and its recovery phrase. The backup file alone cannot be decrypted. If you have not saved the recovery phrase, do not uninstall or clear the old app data before recovering your vault.

The same `.pvault` version 1 backup format is used after the update. Existing backup files are not converted to a new format. The new local PIN wrapper is device-bound; after reinstalling the app or restoring on a new device, use the encrypted backup and recovery phrase to establish a new four-digit PIN.

A four-digit PIN is for convenient local app access, not a replacement for the high-entropy backup recovery phrase. The PIN is combined with a device-bound Android Keystore key so a copied metadata file alone does not provide an offline PIN verifier. A rooted or compromised device, a compromised active session, or a device-level attack can still expose data.

## Build

The GitHub Actions workflow at `.github/workflows/android.yml` runs JVM unit tests, assembles the debug APK and uploads it as an Actions artifact.

Build locally with JDK 17 and Gradle 8.9:

```sh
gradle testDebugUnitTest
gradle assembleDebug
```

APK output:

`app/build/outputs/apk/debug/app-debug.apk`

## First run

1. Create and confirm a four-digit PIN.
2. Save the recovery phrase shown on first launch.
3. Open Settings → Backup & Restore and choose a writable backup folder.
4. My Vault creates or updates `MyVault_Backup.pvault` after vault changes.
5. If the PIN is forgotten, choose **Forgot PIN?**, select the encrypted backup, enter the recovery phrase and set a new PIN.

## Security reminders

- Keep the recovery phrase private and separate from the backup file. Anyone with both can restore the vault.
- The app does not log in to banks or change passwords automatically.
- Avoid storing payment-card PINs. Never store CVV or OTP values.
- Clipboard clearing is best-effort; other apps or keyboards may observe copied content.
- This project has not undergone a professional security audit. Do not treat it as a guarantee of protection against rooted or compromised devices.

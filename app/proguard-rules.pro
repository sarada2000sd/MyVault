# Keep Bouncy Castle Argon2 implementation used by reflection-sensitive runtimes.
-keep class org.bouncycastle.crypto.** { *; }
-dontwarn org.bouncycastle.**

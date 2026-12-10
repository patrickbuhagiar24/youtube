plugins {
    id("com.android.application")
}

// Release builds are signed only when the owner supplies a private keystore via
// local environment variables or GitHub Actions secrets. Never commit the key.
val youtvReleaseStoreFile = System.getenv("YOUTV_RELEASE_STORE_FILE")
val youtvReleaseStorePassword = System.getenv("YOUTV_RELEASE_STORE_PASSWORD")
val youtvReleaseKeyAlias = System.getenv("YOUTV_RELEASE_KEY_ALIAS")
val youtvReleaseKeyPassword = System.getenv("YOUTV_RELEASE_KEY_PASSWORD")
val hasYoutvReleaseSigning = listOf(
    youtvReleaseStoreFile,
    youtvReleaseStorePassword,
    youtvReleaseKeyAlias,
    youtvReleaseKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "com.patrickbuhagiar.youtv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.patrickbuhagiar.youtv"
        minSdk = 23
        // Keep API 23+ devices, including the Android 9 / API 28 TV box, supported.
        // The release linter requires targetSdk 33; this does not raise minSdk.
        targetSdk = 33
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        if (hasYoutvReleaseSigning) {
            create("release") {
                storeFile = file(youtvReleaseStoreFile!!)
                storeType = "JKS"
                storePassword = youtvReleaseStorePassword
                keyAlias = youtvReleaseKeyAlias
                keyPassword = youtvReleaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasYoutvReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

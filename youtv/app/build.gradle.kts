plugins {
    id("com.android.application")
}

android {
    namespace = "com.patrickbuhagiar.youtv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.patrickbuhagiar.youtv"
        minSdk = 23
        // The target hardware is Android 9 / API 28. Keep the app compatible
        // with that TV box while compiling against the current Android SDK.
        targetSdk = 28
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

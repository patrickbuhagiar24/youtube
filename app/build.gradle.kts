plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.patrickbuhagiar.youtv"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.patrickbuhagiar.youtv"
        minSdk = 28
        targetSdk = 37
        // Amlogic p291 reports armeabi-v7a despite its 64-bit-capable Cortex-A53 CPU.
        // Restrict the APK to the ABI the installed Android userspace can actually load.
        ndk {
            abiFilters += setOf("armeabi-v7a")
        }
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.geckoview)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
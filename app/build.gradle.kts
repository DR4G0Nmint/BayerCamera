plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.athena.bayerlab"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.athena.bayerlab"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        // Release signing is driven by environment variables so secrets never
        // have to live in the repository. When the variables are absent the
        // release build stays unsigned.
        if (!System.getenv("BAYERLAB_KEYSTORE").isNullOrBlank()) {
            create("release") {
                storeFile = file(System.getenv("BAYERLAB_KEYSTORE")!!)
                storePassword = System.getenv("BAYERLAB_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("BAYERLAB_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("BAYERLAB_KEY_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation("androidx.compose.ui:ui:1.8.3")
    implementation("androidx.compose.foundation:foundation:1.8.3")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.activity:activity-compose:1.13.0")
}

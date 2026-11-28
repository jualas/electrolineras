plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "es.jualas.electrolineras.automotive"
    compileSdk = 35

    defaultConfig {
        applicationId = "es.jualas.electrolineras"
        minSdk = 29
        targetSdk = 35
        versionCode = 20001
        versionName = "2.0.0-aaos"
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
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":car"))
    implementation("androidx.car.app:app-automotive:1.7.0")
}

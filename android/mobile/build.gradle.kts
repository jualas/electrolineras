import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use { load(it) }
    }
}

val mapsApiKey: String = (
    System.getenv("MAPS_API_KEY")
        ?: localProps.getProperty("MAPS_API_KEY")
        ?: ""
    ).trim().let { if (it == "CHANGE_ME") "" else it }

val defaultApiBaseUrl: String = (
    System.getenv("ELECTRO_API_BASE_URL")
        ?: localProps.getProperty("ELECTRO_API_BASE_URL")
        ?: "https://electro.jualas.es"
    ).trim().trimEnd('/').ifEmpty { "https://electro.jualas.es" }

android {
    namespace = "es.jualas.electrolineras"
    compileSdk = 35

    defaultConfig {
        applicationId = "es.jualas.electrolineras"
        minSdk = 29
        targetSdk = 35
        versionCode = 20001
        versionName = "2.0.1"

        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsApiKey\"")
        buildConfigField("String", "DEFAULT_API_BASE_URL", "\"$defaultApiBaseUrl\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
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
    implementation("androidx.car.app:app-projected:1.7.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")

    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.google.android.gms:play-services-maps:19.0.0")
    implementation("com.google.maps.android:maps-compose:6.4.1")

    testImplementation("junit:junit:4.13.2")
}

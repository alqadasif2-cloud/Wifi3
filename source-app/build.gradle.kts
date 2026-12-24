plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}
android {
    namespace = "com.backup.source"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.backup.source11"; minSdk = 24; targetSdk = 34; versionCode = 2; versionName = "2.0"
        val defUser = (project.findProperty("BACKUP_DEFAULT_USER") as? String) ?: System.getenv("BACKUP_DEFAULT_USER") ?: "eslam"
        buildConfigField("String", "DEFAULT_USER", "\"$defUser\"")
        buildConfigField("String", "FIRESTORE_DB_ID", "\"ai-studio-backupsystem-c352d81f-6879-4c6c-9ad3-596ed8c1faf2\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation(platform("com.google.firebase:firebase-bom:33.1.2"))
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-firestore-ktx")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
}

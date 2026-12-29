plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "0").toInt()
require(buildNumber in 0..2000000000)
val sourceRepo = System.getenv("GITHUB_REPOSITORY").orEmpty()
require(sourceRepo.isEmpty() || sourceRepo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")))

android {
    namespace = "com.nikita.habits"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.nikita.habits"
        minSdk = 26
        targetSdk = 34
        versionCode = 10000 + buildNumber
        versionName = "1.0.$buildNumber"
        buildConfigField("String", "SOURCE_REPO", "\"$sourceRepo\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    // Keep every supported ABI in the single APK, compress native speech libraries for delivery.
    packaging { jniLibs { useLegacyPackaging = true } }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("com.alphacephei:vosk-android:0.3.47")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
}
android { testOptions.unitTests.isIncludeAndroidResources = true }
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}

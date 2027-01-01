plugins {
    id("com.android.application") version "8.7.3"
}
android {
    namespace = "ca.orford.dashboard"
    compileSdk = 35
    defaultConfig {
        applicationId = "ca.orford.dashboard"
        minSdk = 30
        targetSdk = 35
        versionCode = 6
        versionName = "1.5"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
}

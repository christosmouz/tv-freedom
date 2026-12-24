import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Same arrangement as the TV app: `release.signing` in local.properties names a file kept outside this
// repository. Without it a release build carries the debug signature: fine for trying, not for handing out.
val releaseSigning: Properties? = rootProject.file("local.properties").takeIf { it.isFile }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } }.getProperty("release.signing") }
    ?.let { file(it) }?.takeIf { it.isFile }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "org.tvfreedom.phone"

    signingConfigs {
        if (releaseSigning != null) create("release") {
            storeFile = file(releaseSigning.getProperty("storeFile"))
            storePassword = releaseSigning.getProperty("storePassword")
            keyAlias = releaseSigning.getProperty("keyAlias")
            keyPassword = releaseSigning.getProperty("keyPassword")
        }
    }
    compileSdk = 34

    defaultConfig {
        applicationId = "org.tvfreedom.phone"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            it.systemProperty("roborazzi.test.record", "true")
            // Where the pictures of the screens go: -Pshots=/some/folder, or the build folder.
            it.systemProperty("shots", providers.gradleProperty("shots").orNull ?: layout.buildDirectory.dir("shots").get().asFile.path)
            it.maxHeapSize = "2g"
        }
    }
}

// The letters and the app pictures have one home, the TV app. This app gets a copy when it is built.
val sharedRes = layout.buildDirectory.dir("generated/shared/res")
val sharedAssets = layout.buildDirectory.dir("generated/shared/assets")
val copyFont = tasks.register<Copy>("copyFont") {
    from("../../core/app/src/main/res/font")
    into(sharedRes.map { it.dir("font") })
}
val copyAssets = tasks.register<Copy>("copyAssets") {
    from("../../core/app/src/main/assets/icons") {
        listOf(
            "com.google.android.youtube.tv", "com.netflix.ninja", "com.spotify.tv.android",
            "com.apple.atve.androidtv.appletv", "com.plexapp.android", "tv.twitch.android.app",
        ).forEach { include("$it.webp") }
        into("icons")
    }
    listOf("../../design/Inter-OFL-LICENSE.txt", "../../LICENSE", "../../NOTICE").forEach { from(it) { into("licences") } }
    into(sharedAssets)
}
android.sourceSets["main"].res.srcDir(sharedRes)
android.sourceSets["main"].assets.srcDir(sharedAssets)
tasks.named("preBuild") { dependsOn(copyFont, copyAssets) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // Lets only the TV's own page speak to the app. Android itself has no way to say which page may.
    implementation("androidx.webkit:webkit:1.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Draws the screens without a phone. Only used by the tests.
    testImplementation(platform("androidx.compose:compose-bom:2024.10.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.39.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.39.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

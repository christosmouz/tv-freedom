import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The release key lives outside this repository. `release.signing` in
// local.properties names a properties file with storeFile, storePassword,
// keyAlias and keyPassword. Without it a release build carries the debug
// signature: fine for trying a change, not for handing to anyone.
val releaseSigning: Properties? = rootProject.file("local.properties").takeIf { it.isFile }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } }.getProperty("release.signing") }
    ?.let { file(it) }?.takeIf { it.isFile }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "org.tvfreedom.core"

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
        applicationId = "org.tvfreedom.core"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "0.2.1"
        // Where tv-freedom's own releases are published, as "owner/name" on GitHub.
        // Empty in a fork with no releases of its own: the app then never looks for a newer self.
        buildConfigField("String", "UPDATE_REPO", "\"christosmouz/tv-freedom\"")
    }

    buildTypes {
        release {
            // Shrunk and optimized: this is the build that goes on a TV. The
            // debug build runs the same screens several times slower.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        buildConfig = true
    }
}

// The package catalog has one home: the computer tool. The TV app gets a copy.
val catalogAssets = layout.buildDirectory.dir("generated/catalog")
val copyCatalog = tasks.register<Copy>("copyCatalog") {
    from("../../installer/internal/known/packages.json", "../../installer/internal/known/apps.json")
    into(catalogAssets.map { it.dir("catalog") })
}
android.sourceSets["main"].assets.srcDir(catalogAssets)
tasks.named("preBuild") { dependsOn(copyCatalog) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Talks to the TV's own debugging service, so setup needs no computer. Apache 2.0.
    implementation("dev.mobile:dadb:1.2.10")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

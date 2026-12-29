import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Your own signing key, kept outside the repo. Without this file every build uses this computer's Android debug key,
// which is fine for your own TV. An app signed with one key can't be updated in place by a build signed with another.
//   ~/.config/quiet/signing.properties: storeFile, storePassword, keyAlias, keyPassword
val signingFile = File(System.getProperty("user.home"), ".config/quiet/signing.properties")
val signing = providers.fileContents(layout.projectDirectory.file(signingFile.path)).asText.orNull
    ?.let { text -> Properties().apply { load(text.reader()) } }

// The one place for the version. -Pquiet.version builds another one, to test updating.
val version = providers.gradleProperty("quiet.version").getOrElse("1.1.0")
// Where a release looks for newer ones. Only the release workflow sets it: Android wouldn't let a release replace a
// build signed with another key, so your own builds don't look.
val updates = providers.gradleProperty("quiet.updates").getOrElse("")

android {
    namespace = "app.quiet.launcher"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "app.quiet.launcher"
        minSdk = 28          // Android TV 9
        targetSdk = 35          // keep 35: newer targets add TV restrictions we don't need
        versionCode = version.split('.').fold(0) { n, part -> n * 100 + part.toInt() } // 1.2.3 is 10203
        versionName = version
        buildConfigField("String", "UPDATES", "\"$updates\"")
    }

    signingConfigs {
        if (signing != null) create("own") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("own") ?: signingConfigs.getByName("debug")
        }
        debug { signingConfig = signingConfigs.findByName("own") ?: signingConfigs.getByName("debug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.systemProperty("roborazzi.test.record", "true"); it.maxParallelForks = 2 }
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(bom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.palette:palette:1.1.0") // Colour from what's on (DESIGN §8)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation(bom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.82.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

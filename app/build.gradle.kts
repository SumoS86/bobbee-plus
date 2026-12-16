import java.io.StringReader
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.baselineprofile)
}

/**
 * The release key: the file that `bobbeeSigning` in ~/.gradle/gradle.properties names, giving storeFile, storePassword,
 * keyAlias and keyPassword. Without that property, release builds are signed with the debug key, so they still install.
 */
val releaseKey: Properties? = providers.gradleProperty("bobbeeSigning").orNull?.let { path ->
    val file = File(path)
    require(file.isFile) { "bobbeeSigning names $path, which isn't a file" }
    Properties().apply { load(StringReader(providers.fileContents(layout.projectDirectory.file(file.absolutePath)).asText.get())) }
}

android {
    namespace = "app.bobbee.music"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.bobbee.music"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseKey != null) {
            create("release") {
                storeFile = file(releaseKey.getProperty("storeFile"))
                storePassword = releaseKey.getProperty("storePassword")
                keyAlias = releaseKey.getProperty("keyAlias")
                keyPassword = releaseKey.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The release key if one is set up (see releaseKey), otherwise the debug key.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // The dependency list Google Play reads is encrypted with Google's key; app stores such as F-Droid and
    // IzzyOnDroid reject APKs that carry it, and nobody else can read it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // The YouTube page's extractor uses java.nio APIs that Android only has from 13 (minSdk is 10).
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
}

ksp {
    arg("room.generateKotlin", "true")
}

dependencies {
    // Installs the baseline profile on sideloaded installs too, so Bobbee's own code starts compiled.
    implementation(libs.profileinstaller)
    // The profile is recorded by the :baselineprofile module (./gradlew :app:generateBaselineProfile).
    baselineProfile(project(":baselineprofile"))
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // TagLib (native) reads tags MediaStore drops: real multi-value artists and genres, composer, BPM, ReplayGain.
    implementation(libs.taglib)
    // The optional YouTube page: finds streams for Bobbee's own player. Only used while the page is switched on.
    implementation(libs.newpipe.extractor)
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
    // The JSON classes in android.jar are stubs in unit tests; use the real ones.
    testImplementation(libs.org.json)
    // Android's ICU (transliteration) is a stub in unit tests; ICU4J is the same library.
    testImplementation(libs.icu4j)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    // Home-screen widgets.
    implementation(libs.glance.appwidget)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.datastore.preferences)
    implementation(libs.coil.compose)
    implementation(libs.graphics.shapes)
    implementation(libs.palette)
    implementation(libs.color.utils)
    implementation(libs.reorderable)
    implementation(libs.jaudiotagger)
}

// Connected tests install over the app and uninstall it afterwards, which would erase a real phone's listens. They, and
// uninstall tasks, only ever run on one emulator, picked by name: ANDROID_SERIAL=emulator-5554 ./gradlew …
tasks.matching { it.name.startsWith("connected") || it.name.startsWith("uninstall") }.configureEach {
    doFirst {
        check(System.getenv("ANDROID_SERIAL").orEmpty().matches(Regex("emulator-\\d+"))) { "Set ANDROID_SERIAL to one emulator first: this can uninstall Bobbee." }
    }
}

// Bobbee+: its name, id, version and downloads. Not in Bobbee itself.
apply(from = "plus.gradle")

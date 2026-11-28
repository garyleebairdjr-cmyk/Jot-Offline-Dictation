import java.util.Properties

plugins {
    id("com.android.application")
}

// Release signing: the keystore and its passwords live outside the repo. Point Gradle at them with
// jotSigningProperties=/path/to/keystore.properties in ~/.gradle/gradle.properties; that file holds
// storeFile, storePassword, keyAlias and keyPassword. Without it a release build stops with an error.
val releaseSigning: Properties? = (findProperty("jotSigningProperties") as String?)
    ?.let { file(it) }
    ?.takeIf { it.isFile }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "com.jot.notes"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.jot.notes"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"
        // Real phones are ARM; x86_64 keeps the emulator working. 32-bit x86 is dropped (no devices to speak of).
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    packaging {
        // Compress the native speech and punctuation libraries in the APK (Android unpacks them on install).
        // Roughly halves the download; the libraries are ~100 MB uncompressed across ABIs.
        jniLibs.useLegacyPackaging = true
    }

    signingConfigs {
        if (releaseSigning != null) create("release") {
            storeFile = file(releaseSigning.getProperty("storeFile"))
            storePassword = releaseSigning.getProperty("storePassword")
            keyAlias = releaseSigning.getProperty("keyAlias")
            keyPassword = releaseSigning.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        // BuildConfig.DEBUG gates the silent test hooks (WAV input instead of the mic).
        buildConfig = true
    }

    androidResources {
        // Speech model files must stay uncompressed-friendly and must not be filtered out.
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.documentfile:documentfile:1.0.0")
    // Offline speech recognition. Runs entirely on the phone.
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    // Offline punctuation and capitals (sherpa-onnx + a small English model). Fetch with scripts/fetch-punctuation.sh.
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.1.aar"))

    testImplementation("junit:junit:4.13.2")
}

// Never fall back to the development key for a release build.
gradle.taskGraph.whenReady {
    if (releaseSigning == null && allTasks.any { it.name.contains("Release") && it.project == project }) {
        throw GradleException(
            "Release signing is not set up: add jotSigningProperties=/path/to/keystore.properties " +
                "to ~/.gradle/gradle.properties (see app/build.gradle.kts).",
        )
    }
}

plugins {
    id("com.android.application")
}

android {
    namespace = "com.jot.notes"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.jot.notes"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so a local release build installs; use your own key to distribute.
            signingConfig = signingConfigs.getByName("debug")
        }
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
}

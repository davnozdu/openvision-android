plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.davnozdu.openvision"
    compileSdk = 37
    ndkVersion = "29.0.14206865"
    buildFeatures { buildConfig = true; compose = true }

    defaultConfig {
        applicationId = "com.davnozdu.openvision"
        minSdk = 31
        targetSdk = 36
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1.$versionCode"
        ndk { abiFilters += "arm64-v8a" }
        // Change together with tools/models.sha256: the models are unpacked again.
        buildConfigField("String", "MODELS_VERSION", "\"1\"")
        manifestPlaceholders["mwdat_application_id"] = "0"
        manifestPlaceholders["mwdat_client_token"] = "0"
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    // One key for every build, or a new version could not be installed over the old one.
    val store = System.getenv("KEYSTORE_FILE")
    if (store != null) signingConfigs.create("own") {
        storeFile = file(store)
        storePassword = System.getenv("KEYSTORE_PASSWORD")
        keyAlias = "openvision"
        keyPassword = System.getenv("KEYSTORE_PASSWORD")
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (store != null) signingConfig = signingConfigs.getByName("own")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.video)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.mwdat.core)
    implementation(libs.mwdat.camera)
    implementation(libs.mwdat.motion)
    implementation(libs.mwdat.inputs)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}

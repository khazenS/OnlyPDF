plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.khazens.onlypdf"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    // Release CI passes -PappVersion=X.Y.Z (from the vX.Y.Z tag); local builds use the default.
    val appVersionName = (findProperty("appVersion") as String?) ?: "0.1.0"
    val (major, minor, patch) = appVersionName.split(".").map { it.toInt() }

    defaultConfig {
        applicationId = "io.github.khazens.onlypdf"
        minSdk = 26
        targetSdk = 36
        versionCode = major * 10000 + minor * 100 + patch
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    androidResources {
        localeFilters += listOf("en", "tr")
        generateLocaleConfig = true
    }

    // Release signing comes from environment variables (set by CI from GitHub Secrets).
    val keystorePath = System.getenv("ONLYPDF_KEYSTORE_FILE")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ONLYPDF_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ONLYPDF_KEY_ALIAS")
                keyPassword = System.getenv("ONLYPDF_KEY_PASSWORD")
            }
        }
    }

    // One APK per ABI plus a universal APK. All of them share the same versionCode:
    // users install exactly one of them, so they never need to differ.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    sourceSets {
        getByName("androidTest").assets.srcDir(rootProject.file("testdata"))
    }
    testOptions {
        // Lets Robolectric read the merged manifest (launch mode, application class).
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core:pdf"))
    implementation(project(":core:data"))
    implementation(project(":feature:library"))
    implementation(project(":feature:reader"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}

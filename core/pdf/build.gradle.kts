plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.khazens.onlypdf.core.pdf"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets {
        // Shared test PDFs from the repository root.
        getByName("androidTest").assets.srcDir(rootProject.file("testdata"))
    }
}

dependencies {
    api(libs.mupdf.fitz)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}

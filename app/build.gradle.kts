plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mich.facelessnative"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.mich.facelessnative"
        minSdk = 29
        targetSdk = 35
        ndk { abiFilters += "arm64-v8a" }
        versionCode = 23
        versionName = "2.2.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        jniLibs {
            // sherpa-onnx-static-link-onnxruntime statically links ORT for arm64-v8a/armeabi-v7a/x86_64,
            // so onnxruntime-android 1.28.0 supplies the matching libonnxruntime.so for OrtGetApiBase.
            // Exclude x86 copy only because mergeDebugNativeLibs runs before ABI filtering.
            excludes += setOf("lib/x86/libonnxruntime.so")
            // sherpa-onnx and onnxruntime-android both ship libonnxruntime.so; keep one copy.
            pickFirsts += setOf(
                "lib/arm64-v8a/libonnxruntime.so",
                "lib/armeabi-v7a/libonnxruntime.so",
                "lib/x86_64/libonnxruntime.so",
            )
        }
    }
}

dependencies {
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v2.0.4")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.28.0")
}

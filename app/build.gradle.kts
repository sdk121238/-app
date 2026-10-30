plugins {
    // Android 应用、Kotlin/Compose 编译与 Room 注解处理器。
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.example.vitiligo"
    compileSdk = 35

    // V1 面向 Android 8.0 及以上，Java/Kotlin 字节码统一使用 JDK 17。
    defaultConfig {
        applicationId = "com.example.vitiligo"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        // Gemini 215 官方 Android Wrapper 提供 arm64 原生库；只携带该 ABI 避免 APK 额外打包 32 位 SDK。
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // OpenCV 与 Orbbec JNI 都携带同名 C++ 运行时；APK 只保留一份 arm64 运行时库。
        jniLibs.pickFirsts += "lib/arm64-v8a/libc++_shared.so"
    }
    // 忽略无用的 32 位扩展和固件升级器资源；当前应用只启用 arm64 彩色采集，不包含升级功能。
    androidResources { ignoreAssetsPattern += ":!armeabi-v7a:!firmwareupdater" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Orbbec 相机是可选设备源；手机 CameraX 路径仍然保留为默认实现。
    implementation(project(":orbbec-sdk"))
    // Compose UI 与导航。
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    // CameraX 完成预览、拍照和生命周期绑定；OpenCV 提供 ArUco 检测与几何处理。
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    // Room 保存患者、病灶、采集记录和离线队列，KSP 生成数据库实现代码。
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("org.opencv:opencv:5.0.0.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    // 仅 JVM 测试使用：验证创建操作的并发提交和失败重试，不进入 APK。
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

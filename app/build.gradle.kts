import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.nio.file.Files
import java.util.zip.ZipFile
import com.android.build.api.artifact.SingleArtifact
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val banlanVersionName = "1.31.0"
val banlanVersionCode = 48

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
        versionCode = 20
        versionName = "1.15.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "BANLAN", "false")
        vectorDrawables.useSupportLibrary = true
        // 手机版本只携带 arm64 OpenCV，控制 APK 体积。
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        create("banlanDebug") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".banlan"
            matchingFallbacks += "debug"
            buildConfigField("boolean", "BANLAN", "true")
        }
    }
    // MateSpec 资源只进入斑斓变体，避免给普通随访版增加 DEX 与原生库体积。
    sourceSets.getByName("banlanDebug").assets.srcDir(layout.buildDirectory.dir("generated/matespec/assets"))
    sourceSets.getByName("banlanDebug").jniLibs.srcDir(layout.buildDirectory.dir("generated/matespec/jniLibs"))
    if (providers.gradleProperty("banlanTest").orNull == "true") testBuildType = "banlanDebug"

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// 从根目录的原 APK 取出 SDK DEX 与 ARM64 动态库，不复制厂商反编译源码。
val extractMateSpecRuntime = tasks.register("extractMateSpecRuntime") {
    val mateSpecApk = rootProject.file("MateSpecThumb-release.apk")
    val generatedRoot = layout.buildDirectory.dir("generated/matespec")
    inputs.file(mateSpecApk)
    outputs.dir(generatedRoot)
    doLast {
        check(mateSpecApk.isFile) { "缺少项目根目录 MateSpecThumb-release.apk，无法构建光谱相机版本" }
        val root = generatedRoot.get().asFile
        root.deleteRecursively()
        val assetDex = root.resolve("assets/matespec/dex").apply { mkdirs() }
        val jniRoot = root.resolve("jniLibs/arm64-v8a").apply { mkdirs() }
        ZipFile(mateSpecApk).use { zip ->
            val dexEntries = zip.entries().asSequence()
                .filter { it.name.matches(Regex("classes(\\d*)?\\.dex")) }
                .sortedBy { it.name }
                .toList()
            check(dexEntries.isNotEmpty()) { "MateSpec APK 中未找到 DEX" }
            dexEntries.forEach { entry ->
                zip.getInputStream(entry).use { input -> assetDex.resolve(entry.name).outputStream().use { output -> input.copyTo(output) } }
            }
            // OpenCV 已提供 libc++_shared.so，避免将第二份同名库交给打包器。
            val nativeEntries = zip.entries().asSequence()
                .filter { it.name.startsWith("lib/arm64-v8a/") && it.name.endsWith(".so") && !it.name.endsWith("libc++_shared.so") }
                .toList()
            check(nativeEntries.any { it.name.endsWith("libmatespecthumb_sdk.so") }) { "MateSpec APK 缺少光谱相机核心原生库" }
            nativeEntries.forEach { entry ->
                val destination = jniRoot.resolve(entry.name.substringAfterLast('/'))
                zip.getInputStream(entry).use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
            }
        }
    }
}

tasks.configureEach {
    if (name == "mergeBanlanDebugAssets" || name == "mergeBanlanDebugJniLibFolders") {
        dependsOn(extractMateSpecRuntime)
    }
}

dependencies {
    // Compose UI 与导航。
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    // 跨 Android 版本读取 JPEG/PNG/WebP 等图片方向，避免平台旧实现丢失镜像/旋转。
    implementation("androidx.exifinterface:exifinterface:1.4.2")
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
    // 轻量 JSON 适配：明确维护后端字段白名单，避免回传本地文件路径。
    implementation("com.google.code.gson:gson:2.11.0")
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

// 对每个 APK 构建变体自动归档，涵盖 Debug、Release 及后续新增变体。
// 不声明可复用输出：每次 assemble 都保存一份独立文件，复制禁止替换已有文件。
androidComponents.onVariants { variant ->
    val capitalized = variant.name.replaceFirstChar { it.uppercase() }
    val apkDirectory = variant.artifacts.get(SingleArtifact.APK)
    val banlan = variant.name == "banlanDebug"
    val version = if (banlan) banlanVersionName else android.defaultConfig.versionName
    if (banlan) variant.outputs.forEach { output ->
        output.versionName.set(banlanVersionName)
        output.versionCode.set(banlanVersionCode)
    }
    val archiveApk = tasks.register("archive${capitalized}Apk") {
        group = "distribution"
        description = "保存 ${variant.name} 的独立版本 APK"
        onlyIf {
            val packaging = tasks.findByName("package$capitalized")?.state
            packaging != null && packaging.executed && packaging.failure == null && !packaging.noSource
        }
        doLast {
            val sources = apkDirectory.get().asFile.walkTopDown().filter { it.isFile && it.extension == "apk" }.toList()
            check(sources.isNotEmpty()) { "没有找到本次构建的 APK" }
            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"))
            val directory = rootProject.layout.projectDirectory.dir("output").asFile.apply { mkdirs() }
            sources.forEachIndexed { index, source ->
                val unsigned = if (source.name.contains("unsigned")) "-unsigned" else ""
                val packageLabel = if (banlan) "banlan-m2" else "vitiligo"
                val name = "$packageLabel-v$version-phone-arm64-${variant.name}$unsigned-$stamp-${index+1}.apk"
                val destination = directory.resolve(name)
                Files.copy(source.toPath(), destination.toPath())
                logger.lifecycle("已保留版本安装包：${destination.absolutePath}")
            }
        }
    }
    tasks.matching { it.name == "assemble$capitalized" }.configureEach { finalizedBy(archiveApk) }
}

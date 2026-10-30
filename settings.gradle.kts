import org.gradle.api.initialization.resolve.RepositoriesMode

// 统一配置插件与依赖仓库，禁止子模块私自添加仓库以保持依赖来源一致。
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "VitiligoV1"
include(":app", ":orbbec-sdk")
// 直接复用下载的官方 Wrapper JNI 库模块，不把它自带的示例应用或签名工程纳入主工程。
project(":orbbec-sdk").projectDir = file(".orbbec-android-v2/obsensor_jni")

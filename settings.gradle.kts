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
include(":app")

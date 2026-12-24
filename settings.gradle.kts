pluginManagement {
    repositories {
        google()
        // 部分环境访问 repo1.maven.org 受限，Gradle Plugin Portal 会更稳
        maven("https://plugins.gradle.org/m2")
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://plugins.gradle.org/m2")
    }
}

rootProject.name = "CineBox"
include(":app")

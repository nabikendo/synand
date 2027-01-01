// Deixa o Gradle baixar o JetBrains Runtime sozinho para as tarefas de
// Hot Reload do desktop (hotRun/hotMcpServer), sem depender do JBR da IDE.
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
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
rootProject.name = "synand"
include(":core", ":app", ":desktop")

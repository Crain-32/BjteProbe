pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "bjteprobe"

// Engine modules, in dependency order.
listOf("core", "query", "code", "code-query", "code-classfile", "dataflow", "jackson", "servlet", "validation", "jpa", "spring-data", "spring", "testkit", "cli")
    .filter { file("$it/build.gradle.kts").exists() }
    .forEach { include(it) }

// Every directory under fixtures/ with a build file is one entry of the version matrix.
file("fixtures").listFiles()
    ?.filter { file("${it.path}/build.gradle.kts").exists() }
    ?.sortedBy { it.name }
    ?.forEach { include("fixtures:${it.name}") }

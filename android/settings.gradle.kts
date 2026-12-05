pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral(); maven("https://jitpack.io") { content { includeGroup("com.github.termux.termux-app") } } } }
rootProject.name = "PocketOfficeSystem"
include(":bridge")
project(":bridge").projectDir = file("../../pocket-office-core/android/bridge")
include(":system")
project(":system").projectDir = file("system")
include(":toolkit")
project(":toolkit").projectDir = file("../../pocket-office-toolkit/android/toolkit")

rootProject.children.forEach { module ->
    require(module.projectDir.resolve("build.gradle.kts").isFile) {
        "Missing Pocket Office component: ${module.projectDir}. Clone the sibling repositories listed in README.md."
    }
}

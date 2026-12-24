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
rootProject.name = "QuickLaunch"
include(":app")

// The emulator check's stand-in AI chat app (./gradlew -Ptestagent ...). Never part of a normal build.
if (providers.gradleProperty("testagent").isPresent) {
    include(":testagent")
    project(":testagent").projectDir = file(".github/testagent")
}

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

// The emulator check's stand-ins for an AI chat app and for One UI Home (./gradlew -Ptestagent ...). Never part
// of a normal build.
if (providers.gradleProperty("testagent").isPresent) {
    for (name in listOf("testagent", "testhome")) {
        include(":$name")
        project(":$name").projectDir = file(".github/$name")
    }
}

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.google\\.(testing|android)(\\..*)?")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.google\\.(testing|android)(\\..*)?")
            }
        }
        mavenCentral()
    }
}
rootProject.name = "UJSBox"
include(
    ":core:common",
    ":core:network",
    ":core:storage",
    ":core:ble",
    ":school-auth",
    ":feature:academic",
    ":feature:portal",
    ":feature:card",
    ":feature:volunteer",
    ":feature:mail",
    ":feature:pangguai",
    ":feature:quzhi",
    ":feature:bus",
    ":feature:library",
    ":feature:parcel",
    ":feature:feedback",
    ":shared-umbrella",
    ":androidApp",
)

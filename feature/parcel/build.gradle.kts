plugins {
    id("ujsbox.kmp.library")
    alias(libs.plugins.serialization)
}

kotlin.sourceSets {
    maybeCreate("androidHostTest").dependencies {
        implementation(libs.ktor.client.mock)
    }
    getByName("commonMain").dependencies {
        api(project(":core:common"))
        implementation(project(":core:network"))
        implementation(project(":core:storage"))
        implementation(libs.ktor.client.core)
        implementation(libs.serialization.json)
        implementation(libs.datetime)
        api(libs.lifecycle.viewmodel)
    }
}

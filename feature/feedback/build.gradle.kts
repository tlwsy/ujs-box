plugins {
    id("ujsbox.kmp.library")
    alias(libs.plugins.serialization)
}

kotlin.sourceSets {
    getByName("commonMain").dependencies {
        api(project(":core:common"))
        implementation(project(":core:network"))
        implementation(project(":core:storage"))
        implementation(libs.ktor.client.core)
        implementation(libs.serialization.json)
        api(libs.lifecycle.viewmodel)
    }
    maybeCreate("androidHostTest").dependencies {
        implementation(libs.sql.sqlite.driver)
        implementation(libs.ktor.client.mock)
    }
}

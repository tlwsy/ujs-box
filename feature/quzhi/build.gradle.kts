plugins {
    id("ujsbox.kmp.library")
    alias(libs.plugins.serialization)
}

kotlin.sourceSets {
    maybeCreate("androidHostTest").dependencies {
        implementation(libs.sql.sqlite.driver)
        implementation(libs.ktor.client.mock)
    }
    getByName("commonMain").dependencies {
        api(project(":core:common"))
        implementation(project(":core:network"))
        implementation(project(":core:storage"))
        api(libs.lifecycle.viewmodel)
        api(project(":core:ble"))
        implementation(libs.serialization.json)
    }
}

plugins {
    id("ujsbox.kmp.library")
    alias(libs.plugins.serialization)
}

kotlin.sourceSets {
    getByName("commonMain").dependencies {
        api(project(":core:common"))
        api(project(":core:storage"))
        implementation(libs.serialization.json)
        api(libs.ktor.client.core)
        implementation(libs.ktor.client.content.negotiation)
        implementation(libs.ktor.serialization.kotlinx.json)
    }
    getByName("androidMain").dependencies {
        implementation(libs.ktor.client.okhttp)
        // Ktor also requests OkHttp transitively. Keep its Android variant on API 36.
        implementation(libs.okhttp)
    }
    maybeCreate("iosMain").dependencies {
        implementation(libs.ktor.client.darwin)
    }
    getByName("commonTest").dependencies {
        implementation(libs.ktor.client.mock)
    }
}

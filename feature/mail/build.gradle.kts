plugins {
    alias(libs.plugins.serialization)
    id("ujsbox.kmp.library")
}

kotlin.sourceSets {
    getByName("commonTest").dependencies { implementation(libs.ktor.client.mock) }
    getByName("commonMain").dependencies {
        implementation(libs.serialization.json)
        api(project(":core:common"))
        implementation(project(":core:network"))
        implementation(project(":core:storage"))
        api(libs.lifecycle.viewmodel)
        api(project(":school-auth"))
    }
}

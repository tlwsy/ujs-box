plugins {
    id("ujsbox.kmp.library")
}

kotlin.sourceSets {
    getByName("commonTest").dependencies { implementation(libs.ktor.client.mock) }
    getByName("commonMain").dependencies {
        api(project(":core:common"))
        api(libs.lifecycle.viewmodel)
        implementation(libs.serialization.json)
        implementation(project(":core:network"))
        implementation(project(":core:storage"))
    }
}

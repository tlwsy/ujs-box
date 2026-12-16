plugins {
    id("ujsbox.kmp.library")
    alias(libs.plugins.serialization)
}

kotlin.sourceSets {
    getByName("commonMain").dependencies {
        api(project(":core:common"))
        implementation(project(":core:network"))
        api(project(":core:storage"))
        api(project(":school-auth"))
        api(libs.lifecycle.viewmodel)
        implementation(libs.serialization.json)
    }
}

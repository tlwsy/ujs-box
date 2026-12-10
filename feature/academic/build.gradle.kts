plugins {
    id("ujsbox.kmp.library")
    alias(libs.plugins.serialization)
}

kotlin.sourceSets {
    getByName("commonMain").dependencies {
        api(project(":core:common"))
        implementation(project(":core:network"))
        implementation(project(":core:storage"))
        implementation(libs.serialization.json)
        implementation(libs.datetime)
        api(libs.lifecycle.viewmodel)
        api(project(":school-auth"))
    }
}

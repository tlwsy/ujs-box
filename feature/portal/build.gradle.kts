plugins {
    id("ujsbox.kmp.library")
}

kotlin.sourceSets {
    getByName("commonMain").dependencies {
        api(project(":core:common"))
        implementation(project(":core:network"))
        implementation(project(":core:storage"))
        api(libs.lifecycle.viewmodel)
        implementation(project(":school-auth"))
    }
}

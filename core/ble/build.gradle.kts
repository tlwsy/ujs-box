plugins {
    id("ujsbox.kmp.library")
}

kotlin.sourceSets {
    getByName("commonMain").dependencies {
        implementation(libs.kable)
        api(libs.coroutines)
    }
}

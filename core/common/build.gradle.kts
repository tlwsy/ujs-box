plugins {
    id("ujsbox.kmp.library")
    alias(libs.plugins.serialization)
}

kotlin.sourceSets {
    getByName("commonMain").dependencies {
        api(libs.coroutines)
        implementation(libs.serialization.json)
        implementation(libs.datetime)
        implementation("io.ktor:ktor-http:${libs.versions.ktor.get()}")
    }
}

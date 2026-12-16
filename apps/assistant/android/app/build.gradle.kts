plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "org.aloha.assistant"
    compileSdk = 35
    defaultConfig {
        applicationId = "org.aloha.assistant"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-dev"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/pwaAssets"))
}
val syncAssistantWeb by tasks.registering(Sync::class) {
    val web = rootProject.file("../dist-android")
    from(web)
    into(layout.buildDirectory.dir("generated/pwaAssets"))
    doFirst {
        check(web.resolve("index.html").isFile) { "Build Assistant with vite.android.config.ts before building Android." }
    }
}
tasks.named("preBuild").configure { dependsOn(syncAssistantWeb) }

dependencies {
    implementation("androidx.webkit:webkit:1.12.1")
    testImplementation("junit:junit:4.13.2")
}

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
        versionCode = 11
        versionName = "0.10.1-dev"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/pwaAssets"))
}
val web = rootProject.file("../dist-android")
val verifyAssistantWeb by tasks.registering {
    doLast {
        check(web.resolve("index.html").isFile) { "Build Assistant with vite.android.config.ts before building Android." }
    }
}
val syncAssistantWeb by tasks.registering(Sync::class) {
    dependsOn(verifyAssistantWeb)
    from(web)
    into(layout.buildDirectory.dir("generated/pwaAssets"))
}
tasks.named("preBuild").configure { dependsOn(syncAssistantWeb) }

dependencies {
    implementation("androidx.webkit:webkit:1.12.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.panandafog.karting"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.panandafog.karting"
        minSdk = 28
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
        targetSdk = 37
        versionCode = providers.gradleProperty("kartingVersionCode").orNull?.toInt() ?: 1
        versionName = providers.gradleProperty("kartingVersion").getOrElse("0.1.0")
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

val swiftCore = tasks.register<Exec>("buildSwiftCore") {
    workingDir = rootDir
    commandLine("bash", "scripts/build-core.sh")
    inputs.files(rootProject.fileTree("core/Sources"), rootProject.fileTree("scripts") { include("*.sh") })
    inputs.files(rootProject.fileTree("../KartingCore/Sources") { include("**/*.swift") })
    outputs.dir(layout.buildDirectory.dir("generated/swiftBridge"))
}
android.sourceSets["main"].jniLibs.directories.add("build/generated/swiftBridge")
android.sourceSets["main"].assets.directories.add("../../KartingCore/Resources")
tasks.named("preBuild") { dependsOn(swiftCore) }

// Local fixtures exercise the same Swift bridge as the app. Network checks stay opt-in.
val hostCore = tasks.register<Exec>("buildHostCore") {
    workingDir = rootDir
    commandLine("bash", "scripts/build-host.sh")
}
val liveSmoke = providers.gradleProperty("liveSmoke").isPresent
tasks.withType<Test>().configureEach {
    dependsOn(hostCore)
    systemProperty("liveSmoke", liveSmoke.toString())
    systemProperty("java.library.path", rootProject.file("core/.build/debug").absolutePath)
    inputs.files(rootProject.fileTree("core/Sources"), rootProject.fileTree("../KartingCore/Sources"),
        rootProject.fileTree("../KartingCore/Resources"))
    if (liveSmoke) outputs.upToDateWhen { false }
}

import com.android.build.api.variant.HostTestBuilder

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.panandafog.karting"
    compileSdk = 37
    // Both sets of race announcements must be available offline regardless of the phone language.
    bundle { language { enableSplit = false } }
    defaultConfig {
        applicationId = "com.panandafog.karting"
        minSdk = 28
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
        targetSdk = 37
        buildConfigField("String", "RELEASES_URL", "\"https://github.com/panandafog/KartingSPb-Android/releases\"")
        versionCode = providers.gradleProperty("kartingVersionCode").get().toInt()
        versionName = providers.gradleProperty("kartingVersion").get()
    }
    buildTypes {
        create("updateDemo") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".updatetest"
            matchingFallbacks += "debug"
            buildConfigField("String", "RELEASES_URL", "\"http://127.0.0.1:18765/releases\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        // Verify the settings gesture with the actual Release BuildConfig.
        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.18.0")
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
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("org.json:json:20250517")
}

val kartingCore = rootProject.file("core/.build/checkouts/KartingCore")
val resolveKartingCore = tasks.register<Exec>("resolveKartingCore") {
    workingDir = rootDir
    commandLine("swift", "package", "--package-path", "core", "--force-resolved-versions", "resolve")
}
val swiftCore = tasks.register<Exec>("buildSwiftCore") {
    dependsOn(resolveKartingCore)
    workingDir = rootDir
    commandLine("bash", "scripts/build-core.sh")
    inputs.files(rootProject.fileTree("core/Sources"), rootProject.fileTree("scripts") { include("*.sh") })
    inputs.file(rootProject.file("core/Package.resolved"))
    inputs.files(fileTree(kartingCore.resolve("Sources")) { include("**/*.swift") })
    outputs.dir(layout.buildDirectory.dir("generated/swiftBridge"))
}
android.sourceSets["main"].jniLibs.directories.add("build/generated/swiftBridge")
android.sourceSets["main"].assets.directories.add("../core/.build/checkouts/KartingCore/Resources")
tasks.named("preBuild") { dependsOn(swiftCore) }

// Local fixtures exercise the same Swift bridge as the app. Network checks stay opt-in.
val hostCore = tasks.register<Exec>("buildHostCore") {
    dependsOn(resolveKartingCore)
    workingDir = rootDir
    commandLine("bash", "scripts/build-host.sh")
}
val liveSmoke = providers.gradleProperty("liveSmoke").isPresent
tasks.withType<Test>().configureEach {
    dependsOn(hostCore)
    systemProperty("liveSmoke", liveSmoke.toString())
    systemProperty("java.library.path", rootProject.file("core/.build/debug").absolutePath)
    inputs.files(rootProject.fileTree("core/Sources"), fileTree(kartingCore.resolve("Sources")),
        fileTree(kartingCore.resolve("Resources")), rootProject.file("core/Package.resolved"))
    if (liveSmoke) outputs.upToDateWhen { false }
}

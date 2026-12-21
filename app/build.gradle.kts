plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
val audiobookChannel=providers.gradleProperty("audiobookChannel").orElse("main").get()
require(audiobookChannel in listOf("main","preview","test")) { "Unknown Audiobook channel" }
val testChannel=audiobookChannel=="test"
// Universal remains the default; QA and device-specific builds may select one native ABI.
val torrentNativeAbis = linkedMapOf("armeabi-v7a" to "arm", "arm64-v8a" to "arm64", "x86" to "x86", "x86_64" to "x86_64")
val selectedNativeAbi = providers.gradleProperty("audiobookNativeAbi").orElse("universal").get()
require(selectedNativeAbi == "universal" || selectedNativeAbi in torrentNativeAbis) { "Unknown native ABI: $selectedNativeAbi" }
val nativeArtifacts = if (selectedNativeAbi == "universal") torrentNativeAbis.values.toList()
    else listOf(torrentNativeAbis.getValue(selectedNativeAbi))
android {
    if (providers.gradleProperty("verifyPrimaryRelease").orNull == "true") {
        require(!testChannel)
        testBuildType = "release"
        // Compile the file-system fixture into instrumentation only, never the app.
        sourceSets["androidTest"].java.srcDir("src/debug/java/com/audiobookdownloader/fixtures")
    }
    namespace="com.audiobookdownloader"
    compileSdk=36
    defaultConfig {
        applicationId=if(testChannel) "com.audiobookdownloader.test" else "com.audiobookdownloader.preview"
        minSdk=23;targetSdk=36
        if (selectedNativeAbi != "universal") {
            ndk { abiFilters.add(selectedNativeAbi) }
        }
        versionCode=100000+(System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName="4.2."+(System.getenv("GITHUB_RUN_NUMBER") ?: "local")
        buildConfigField("String","PRODUCT_NAME",if(testChannel) "\"Audiobook Test\"" else "\"Audiobook\"")
        buildConfigField("String","UPDATE_ORIGIN","\"https://github.com\"")
        buildConfigField("String","UPDATE_REPOSITORY","\"/smoc1983-web/AudioBook\"")
        buildConfigField("String","UPDATE_PREFIX",if(testChannel) "\"test-v\"" else "\"preview-v\"")
        buildConfigField("String","UPDATE_APK",if(testChannel) "\"Audiobook-Test.apk\"" else "\"Audiobook-Preview.apk\"")
        buildConfigField("String","UPDATE_METADATA",if(testChannel) "\"test-update.json\"" else "\"preview-update.json\"")
        resValue("string","app_name",if(testChannel) "Audiobook Test" else "Audiobook")
        buildConfigField("String","LIBRARY_DIRECTORY",if(testChannel) "\"AudioBooks-Test\"" else "\"AudioBooks-Preview\"")
        testInstrumentationRunner="androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose=true;buildConfig=true }
    signingConfigs {
        create("preview") {
            System.getenv("PREVIEW_KEYSTORE")?.let { storeFile=file(it) }
            storePassword="android";keyAlias="audiobook-preview";keyPassword="android"
        }
    }
    buildTypes {
        getByName("debug") { if(System.getenv("PREVIEW_KEYSTORE")!=null) signingConfig=signingConfigs.getByName("preview") }
        getByName("release") {
            isDebuggable=false
            if(System.getenv("PREVIEW_KEYSTORE")!=null) signingConfig=signingConfigs.getByName("preview")
        }
    }
    compileOptions {
        sourceCompatibility=JavaVersion.VERSION_17;targetCompatibility=JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled=true
    }
    sourceSets {
        getByName("main") { java.srcDirs("../current/app/src/main/java",layout.buildDirectory.dir("generated/currentSources"));res.srcDirs("../current/app/src/main/res") }
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

val syncCurrentSources by tasks.registering(Copy::class) {
    from("../current") { include("MainActivity.kt","PlaybackService.kt") }
    into(layout.buildDirectory.dir("generated/currentSources"))
}
tasks.named("preBuild").configure { dependsOn(syncCurrentSources) }
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    val libtorrentVersion = "2.1.0-39"
    implementation("org.libtorrent4j:libtorrent4j:$libtorrentVersion")
    for (abi in nativeArtifacts) {
        runtimeOnly("org.libtorrent4j:libtorrent4j-android-$abi:$libtorrentVersion")
    }
    implementation("org.jsoup:jsoup:1.23.2")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.09.03"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    // Espresso 3.7 uses the public InputManager service on API 37.
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.work:work-testing:2.10.1")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach { testLogging { showStandardStreams=true; events("passed","failed","skipped") } }

// Read-only audit inventory of the actual resolved runtime graph; never included in APK.
tasks.register("auditRuntimeDependencies") {
    doLast {
        val modules = configurations.getByName("releaseRuntimeClasspath").resolvedConfiguration.resolvedArtifacts
            .map { it.moduleVersion.id }
            .map { mapOf("name" to (it.group + ":" + it.name), "version" to it.version) }
            .distinct().sortedBy { it["name"] }
        val report = layout.buildDirectory.file("reports/security/runtime-dependencies.json").get().asFile
        report.parentFile.mkdirs()
        report.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(modules)) + "\n")
    }
}

// AGP 8.10.1 traces the release and instrumentation separately. Android loads
// the runner's j$ classes first. Include the app's DEX references when tracing
// the runner, or its DesugarCollections shadows synchronizedMap used by Room.
if (providers.gradleProperty("verifyPrimaryRelease").orNull == "true") {
    val applicationTasks = tasks
    gradle.projectsEvaluated {
        val appRuntime = applicationTasks.named<com.android.build.gradle.internal.tasks.L8DexDesugarLibTask>(
            "l8DexDesugarLibRelease"
        )
        applicationTasks.named<com.android.build.gradle.internal.tasks.L8DexDesugarLibTask>(
            "l8DexDesugarLibReleaseAndroidTest"
        ) {
            dexFiles.from(appRuntime.map { it.dexFiles })
        }
    }
}

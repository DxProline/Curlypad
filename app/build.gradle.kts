import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
// The upload key of Google Play. The file and the key never go to Git. Without it the package is not signed.
val uploadKey = rootProject.file("upload-key.properties").takeIf { it.isFile }?.let { file ->
    Properties().apply { file.inputStream().use(::load) }
}
android {
    namespace = "com.dxproline.editor"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.dxproline.editor"
        minSdk = 26
        targetSdk = 37
        versionCode = 36
        versionName = "2.1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (uploadKey != null) create("upload") {
            storeFile = rootProject.file(uploadKey.getProperty("storeFile"))
            storePassword = uploadKey.getProperty("storePassword")
            keyAlias = uploadKey.getProperty("keyAlias")
            keyPassword = uploadKey.getProperty("keyPassword")
        }
    }
    buildTypes {
        // Run in Android Studio installs this build. A debuggable app starts and scrolls more slowly,
        // because Android cannot fully optimize it. For breakpoints add dxDebuggable=true to gradle.properties.
        val debugging = providers.gradleProperty("dxDebuggable").orNull == "true"
        debug {
            isDebuggable = debugging
            // Only the tests talk to a server inside the phone.
            manifestPlaceholders["cleartext"] = debugging
            isMinifyEnabled = !debugging
            isShrinkResources = !debugging
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // For Google Play: gradlew bundleRelease
        release {
            manifestPlaceholders["cleartext"] = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload")
        }
    }
    buildFeatures { compose = true }
    // PatternsTest reads the regular expressions of the app from its sources. Only the test package has them.
    sourceSets.getByName("androidTest").assets.srcDir("src/main/java")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
/** Writes the time of the build for the About window, in the form Notepad++ uses. */
abstract class BuildTime : DefaultTask() {
    @get:OutputDirectory abstract val folder: DirectoryProperty
    @TaskAction fun write() = folder.file("build-time.txt").get().asFile.writeText(
        LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMM d yyyy - HH:mm:ss", Locale.ENGLISH)))
}
val buildTime = tasks.register<BuildTime>("buildTime") { outputs.upToDateWhen { false } }
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(buildTime, BuildTime::folder) }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    testImplementation("junit:junit:4.13.2")
    // UI tests only, nothing of this is in the app.
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.10.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}

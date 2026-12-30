import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

// The notifications need src/chromes/google-services.json, from the Firebase project. Without it the app builds, and never mentions them.
googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.IGNORE }

/** The key the store knows us by. mobile/release-android.sh asks for its password; without it the release is not signed. */
val uploadKey: String? = System.getenv("CHROMES_UPLOAD_KEY")

android {
    namespace = "xyz.chromedao.smartssi"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.16.1"
        ndk { abiFilters += "arm64-v8a" }
    }

    // Two apps in one project, like iOS's ChromesStore and SmartSSI targets: the companion, and the proof prototype,
    // which alone needs the Rust library (mobile/build-android.sh).
    flavorDimensions += "app"
    productFlavors {
        create("chromes") {
            dimension = "app"
            isDefault = true
            applicationId = "xyz.chromedao.chromes"
        }
        create("proofs") {
            dimension = "app"
            applicationId = "xyz.chromedao.smartssi.prototype"
            // Public identifier of the Chrome DAO GitHub OAuth app (device flow), the same as iOS. Not a secret.
            buildConfigField("String", "GITHUB_CLIENT_ID", "\"Ov23liCy3XyNiuJAZRsL\"")
        }
    }

    if (uploadKey != null) signingConfigs.create("upload") {
        storeFile = file(uploadKey)
        storePassword = System.getenv("CHROMES_UPLOAD_PASSWORD")
        keyAlias = "upload"
        keyPassword = storePassword
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("upload")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Filament maps the model straight from the package.
    androidResources { noCompress += "glb" }
}

// The sounds, the small pictures of the accessories and of the medals, the poses and the Ring's are the iPhone app's: one copy in the repository.
abstract class Share : DefaultTask() {
    @get:Internal abstract val phone: DirectoryProperty

    /** Folder of the package to the files that go there. */
    @get:Input abstract val files: MapProperty<String, List<String>>
    @get:InputFiles val from get() = files.get().values.flatten().map { find(it) }
    @get:OutputDirectory abstract val out: DirectoryProperty
    private fun find(what: String) = phone.get().asFileTree.matching { include(what) }

    /** Named after its folder when every folder has the same name in it. */
    private fun name(file: File) = if (file.name == "medal.png") file.parentFile.name.removePrefix("Medal-").removeSuffix(".imageset") + ".png" else file.name

    @TaskAction fun copy() {
        out.get().asFile.deleteRecursively()
        for ((folder, some) in files.get()) for (one in some) find(one).forEach { it.copyTo(File(out.get().dir(folder).asFile, name(it))) }
    }
}
val share = tasks.register<Share>("share") {
    phone.set(rootProject.file("../ios/SmartSSI"))
    files.put("sounds", listOf("Chrome/Voice/*.m4a", "Chrome/Thud.m4a", "Chrome/Pop.m4a"))
    files.put("traits", listOf("Chrome/Traits/fitting.json"))
    files.put("traits/pictures", listOf("Chrome/Traits/Pictures/*.webp"))
    files.put("gear", listOf("Chrome/Gear/Gear.json", "Chrome/Gear/*.webp", "Chrome/Gear/Wing*.png"))
    files.put("ring", listOf("Ring/*.m4a", "Ring/*.png"))
    // One picture for each skill of the game, all called medal.png on the iPhone.
    files.put("medals", listOf("bicycle", "freefall", "lighteater", "rockstar", "wingsuit").map { "Assets.xcassets/Medal-$it.imageset/medal.png" })
    out.set(layout.buildDirectory.dir("generated/share"))
}
androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(share, Share::out) }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.11.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
    // The 3D: Google's Filament, its glTF loader, and the filter that turns a picture into light.
    // 1.72 is the last line that does not ask for the Android 37 tools.
    val filament = "1.72.0"
    implementation("com.google.android.filament:filament-android:$filament")
    implementation("com.google.android.filament:gltfio-android:$filament")
    implementation("com.google.android.filament:filament-utils-android:$filament")
    // The sign-in pages open in a Custom Tab: the player's own browser, with its sessions and passwords.
    implementation("androidx.browser:browser:1.8.0")
    // The notifications go through Google's service: Android has no other. 25 is the last line for Kotlin 2.0.
    implementation("com.google.firebase:firebase-messaging:25.1.3")
    "proofsImplementation"("androidx.security:security-crypto:1.1.0-alpha06")
    // UniFFI's Kotlin bindings load the Rust library through JNA.
    "proofsImplementation"("net.java.dev.jna:jna:5.14.0@aar")
    testImplementation("junit:junit:4.13.2")
    // Android's own is an empty shell in unit tests.
    testImplementation("org.json:json:20240303")
}

import java.util.Properties

// The Android plugin's own compiler is older than the one foc-cache is built with.
buildscript {
    repositories { google(); mavenCentral() }
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}

plugins { id("com.android.application") version "9.3.3" }

val local = Properties().also { p -> file("local.properties").takeIf { it.exists() }?.inputStream()?.use(p::load) }
fun mine(name: String, usual: String = "") = local.getProperty(name)?.trim()?.ifEmpty { null } ?: usual

// `-Pabi=x86_64` (or a comma-separated list) builds one APK per ABI. Without it the APK is universal.
val requestedAbis = providers.gradleProperty("abi").orNull?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()

android {
    splits {
        abi {
            isEnable = requestedAbis != null
            isUniversalApk = false
            reset()
            requestedAbis?.let { include(*it.toTypedArray()) }
        }
    }

    namespace = "fingersonfire.app"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "app.fingersonfire"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        // Read by MainActivity from the manifest.
        manifestPlaceholders["walletProject"] = mine("wallet.projectId")
        manifestPlaceholders["indexUrl"] = mine("index.url", "https://rpc.rabdi.db-chain.testnet.arkiv.network")
        manifestPlaceholders["indexKey"] = mine("index.apiKey")
        manifestPlaceholders["reports"] = mine("report.address")
        manifestPlaceholders["unlockCanister"] = mine("unlock.canister", "3gzy3-kaaaa-aaaan-q6y6q-cai")
    }

    // The game itself is the core, taken as source: one module, no library in between.
    sourceSets["main"].kotlin.srcDir("../core/src/main/kotlin")

    val key = mine("release.store")
    if (key.isNotEmpty()) signingConfigs.create("release") { storeFile = file(key); storePassword = mine("release.storePassword"); keyAlias = mine("release.key"); keyPassword = mine("release.keyPassword") }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17; isCoreLibraryDesugaringEnabled = true }
    buildFeatures { buildConfig = false }
}

// One library and what it needs: published content is fetched and kept by foc-cache, and by nothing else.
dependencies {
    implementation("io.github.haven-hvn:foc-cache:0.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}

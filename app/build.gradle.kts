import org.gradle.api.GradleException
import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) {
        keystorePropsFile.inputStream().use(::load)
    }
}

fun signingValue(envName: String, propName: String, trim: Boolean): String? {
    val raw = System.getenv(envName)?.takeIf { it.isNotEmpty() }
        ?: keystoreProps.getProperty(propName)?.takeIf { it.isNotEmpty() }
        ?: return null
    return if (trim) raw.trim().takeIf { it.isNotEmpty() } else raw
}

val releaseStoreFilePath = signingValue("SIGNING_STORE_FILE", "storeFile", trim = true)
val releaseStorePassword = signingValue("SIGNING_STORE_PASSWORD", "storePassword", trim = false)
val releaseKeyAlias = signingValue("SIGNING_KEY_ALIAS", "keyAlias", trim = true)
val releaseKeyPassword = signingValue("SIGNING_KEY_PASSWORD", "keyPassword", trim = false)
val requireReleaseSigning = System.getenv("REQUIRE_RELEASE_SIGNING").equals("true", ignoreCase = true)

val providedSigningCount = listOf(
    releaseStoreFilePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).count { it != null }

if (providedSigningCount in 1..3) {
    throw GradleException(
        "Incomplete release signing configuration: provide all of " +
            "SIGNING_STORE_FILE/storeFile, SIGNING_STORE_PASSWORD/storePassword, " +
            "SIGNING_KEY_ALIAS/keyAlias, and SIGNING_KEY_PASSWORD/keyPassword."
    )
}

val resolvedReleaseStoreFile: File? = releaseStoreFilePath?.let { path ->
    val candidate = File(path)
    val resolved = if (candidate.isAbsolute) candidate else rootProject.file(path)
    if (!resolved.isFile) {
        throw GradleException("Release keystore file not found: ${resolved.absolutePath}")
    }
    resolved
}

if (requireReleaseSigning && resolvedReleaseStoreFile == null) {
    throw GradleException(
        "REQUIRE_RELEASE_SIGNING=true is set, but no release signing configuration was provided."
    )
}

android {
    namespace = "io.github.gitucc.edgenewbing"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.gitucc.edgenewbing"
        minSdk = 26
        targetSdk = 36
        versionCode = (project.findProperty("versionCodeOverride") as String?)?.let { raw ->
            raw.trim().toIntOrNull()?.takeIf { it > 0 }
                ?: throw GradleException("Invalid versionCodeOverride: must be a positive integer.")
        } ?: 1
        versionName = (project.findProperty("versionNameOverride") as String?)?.takeIf { it.isNotBlank() } ?: "1.0.0"
    }

    signingConfigs {
        if (resolvedReleaseStoreFile != null
            && releaseStorePassword != null
            && releaseKeyAlias != null
            && releaseKeyPassword != null
        ) {
            create("release") {
                storeFile = resolvedReleaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf("kotlin/**", "META-INF/*.kotlin_module", "META-INF/*.version")
        }
    }
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    testImplementation("junit:junit:4.13.2")
}

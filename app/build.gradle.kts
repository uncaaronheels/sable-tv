import java.security.KeyStore
import java.security.MessageDigest
import java.util.HexFormat

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val releaseKeystore = providers.environmentVariable("SABLE_RELEASE_KEYSTORE").orNull?.let { file(it) }
val releaseStorePassword = providers.environmentVariable("SABLE_RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("SABLE_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("SABLE_RELEASE_KEY_PASSWORD").orNull
val expectedReleaseCertificate = providers.environmentVariable("SABLE_RELEASE_CERT_SHA256").orNull
    ?.trim()?.replace(":", "")?.lowercase()

android {
    namespace = "com.aaron.nasmoviestv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aaron.sablesports"
        minSdk = 26          // Shield TV runs Android 11 (API 30); 26 keeps older boxes working too
        targetSdk = 36
        versionCode = 43
        versionName = "2.3.0"
        ndk {
            // NVIDIA Shield (2015/2017/2019) = ARM. Both ABIs keep every Shield model + other ARM TV boxes working.
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
            // For testing on an x86 Android TV emulator: ./gradlew assembleDebug -PextraAbi=x86
            (project.findProperty("extraAbi") as String?)?.let { abiFilters += it }
        }
    }

    signingConfigs {
        create("release") {
            storeFile = releaseKeystore
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }

    buildTypes {
        debug {
            // Signed with the standard Android debug key (~/.android/debug.keystore), created automatically.
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/BCKEY.*", "META-INF/INDEX.LIST",
            )
        }
        jniLibs { useLegacyPackaging = true }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

val verifyReleaseCertificate by tasks.registering {
    group = "verification"
    description = "Checks that an APK is signed with the expected Sable signing certificate."
    doLast {
        val keystore = releaseKeystore ?: throw GradleException("Set SABLE_RELEASE_KEYSTORE to the release keystore path.")
        val password = releaseStorePassword ?: throw GradleException("Set SABLE_RELEASE_STORE_PASSWORD.")
        val alias = releaseKeyAlias ?: throw GradleException("Set SABLE_RELEASE_KEY_ALIAS.")
        if (releaseKeyPassword == null) throw GradleException("Set SABLE_RELEASE_KEY_PASSWORD.")
        val expected = expectedReleaseCertificate?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
            ?: throw GradleException("Set SABLE_RELEASE_CERT_SHA256 to the SHA-256 fingerprint of the distributed Sable APK.")
        val store = KeyStore.getInstance(keystore, password.toCharArray())
        val certificate = store.getCertificate(alias)?.takeIf { store.isKeyEntry(alias) }
            ?: throw GradleException("The configured release alias has no signing key.")
        val actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))
        if (expected != actual) throw GradleException("Signing certificate mismatch. This APK would not update the expected Sable installation.")
    }
}

tasks.matching { it.name in setOf("validateSigningRelease", "packageRelease", "packageReleaseBundle", "signReleaseBundle") }
    .configureEach { dependsOn(verifyReleaseCertificate) }

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material.icons)
    implementation(libs.tv.material)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.security.crypto)
    implementation(libs.documentfile)
    implementation(libs.jcifs.ng)
    implementation(libs.libvlc)
    implementation(libs.nanohttpd)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kxml2)
}

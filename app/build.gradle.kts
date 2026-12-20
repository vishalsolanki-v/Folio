import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.aboutlibraries)
    alias(libs.plugins.licensee)
    alias(libs.plugins.baselineprofile)
}

/**
 * Removes mammoth's SimpleSax from its jar so our Android-compatible copy
 * (src/main/java/org/zwobble/mammoth/internal/xml/parsing/SimpleSax.java) is the only one on the classpath.
 * Every other jar passes through untouched.
 */
abstract class StripMammothSimpleSax : TransformAction<TransformParameters.None> {
    @get:InputArtifact
    abstract val input: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        val jar = input.get().asFile
        if (jar.isDirectory) {
            outputs.dir(input)
            return
        }
        if (!jar.name.startsWith("mammoth-")) {
            outputs.file(input)
            return
        }
        val stripped = "org/zwobble/mammoth/internal/xml/parsing/SimpleSax"
        ZipInputStream(jar.inputStream()).use { zin ->
            ZipOutputStream(outputs.file("folio-${jar.name}").outputStream()).use { zout ->
                generateSequence { zin.nextEntry }
                    .filterNot { it.name == "$stripped.class" || it.name.startsWith("$stripped$") }
                    .forEach { entry ->
                        zout.putNextEntry(ZipEntry(entry.name))
                        zin.copyTo(zout)
                        zout.closeEntry()
                    }
            }
        }
    }
}

val mammothPatched = Attribute.of("folio.mammothPatched", Boolean::class.javaObjectType)

dependencies {
    attributesSchema { attribute(mammothPatched) }
    artifactTypes.getByName("jar") { attributes.attribute(mammothPatched, false) }
    registerTransform(StripMammothSimpleSax::class) {
        from.attribute(mammothPatched, false).attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
        to.attribute(mammothPatched, true).attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
    }
}

configurations.configureEach {
    // Only dexed classpaths need the strip. Requesting it on JVM unit-test classpaths drops the app's own classes.
    if (isCanBeResolved && name.endsWith("RuntimeClasspath") && !name.contains("UnitTest")) {
        attributes.attribute(mammothPatched, true)
    }
}

android {
    namespace = "com.folio.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "online.vishalsolanki.folio"
        minSdk = 26
        targetSdk = 37
        versionCode = 4
        versionName = "1.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The release key lives outside git: keystore.properties (storeFile, storePassword, keyAlias, keyPassword).
    // An APK signed with any other key can't update installed copies, so without it the release build fails (see
    // the check below). -Pfolio.debugSignedRelease signs a local test build with the debug key instead.
    // -Pfolio.unsignedRelease builds it unsigned, for F-Droid to check it matches the published APK (docs/release.md).
    val debugSignedRelease = providers.gradleProperty("folio.debugSignedRelease").isPresent
    val unsignedRelease = providers.gradleProperty("folio.unsignedRelease").isPresent
    val keystoreProps = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use(::load) } }
    signingConfigs {
        if (keystoreProps != null) {
            create("upload") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Installs next to the released app, so testing (and the instrumented tests, which clear Recents) never
            // touches a real install or its data.
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = when {
                unsignedRelease -> null
                else -> signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug").takeIf { debugSignedRelease }
            }
            isMinifyEnabled = true
            isShrinkResources = true
            // Phones only: Intel (x86) phones ended at Android 6, below minSdk, and Intel Chromebooks translate ARM
            // apps. Leaving x86 out takes 9 MB off the APK; debug builds keep it for emulators.
            ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            // jcodings' tables for converting Big5, EUC, GBK and other old encodings: about 1 MB, and nothing in Folio
            // converts with them (TextMate highlighting only runs regular expressions on UTF-16 text).
            excludes += "tables/Transcoder_*"
        }
        // Package native libraries as the libraries ship them. Stripping would depend on whether, and which, NDK is
        // installed, and the APK must come out byte-for-byte the same on F-Droid's build server.
        jniLibs.keepDebugSymbols += "**/*.so"
    }

    // No Google-encrypted dependency report in the APK: it's opaque to users and F-Droid rejects it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// Fail fast rather than build a release APK that can't update anyone's install.
val releaseKeyMissing = !rootProject.file("keystore.properties").exists() &&
    !providers.gradleProperty("folio.debugSignedRelease").isPresent &&
    !providers.gradleProperty("folio.unsignedRelease").isPresent
tasks.named { it == "preReleaseBuild" }.configureEach {
    val missing = releaseKeyMissing
    doFirst {
        if (missing) {
            throw GradleException(
                "No release key: add keystore.properties (see docs/release.md), " +
                    "pass -Pfolio.debugSignedRelease to sign a local test build with the debug key, " +
                    "or -Pfolio.unsignedRelease to build it unsigned.",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

licensee {
    allow("Apache-2.0")
    allow("MIT")
    allow("BSD-2-Clause")
    allow("BSD-3-Clause")
    allow("Unlicense")
    // tm4e (used by Sora Editor's TextMate module, added in M1): weak per-file copyleft, used unmodified.
    allow("EPL-2.0")
    // Sora Editor is LGPL-2.1: used unmodified, credited, and kept un-obfuscated (see docs/plan.md §9).
    allowDependency("io.github.Rosemoe.sora-editor", "editor", "0.23.6")
    allowDependency("io.github.Rosemoe.sora-editor", "language-textmate", "0.23.6")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.aboutlibraries.compose.m3)
    implementation(libs.pdfium)
    // Fills form boxes and writes the result of Fill and sign. Bouncy Castle is only for PDFs locked to a certificate.
    implementation(libs.pdfbox) { exclude(group = "org.bouncycastle") }
    implementation(libs.pdfium.core) // already part of the library above; needed by name for PdfInternals
    implementation(libs.mammoth)
    implementation(platform(libs.sora.bom))
    implementation(libs.sora.editor)
    implementation(libs.sora.textmate)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.telephoto.zoomable.image.coil3)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.exifinterface)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation(libs.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kxml2) // XmlPullParser on the JVM for the XLSX/PPTX reader tests
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}

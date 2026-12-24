plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val buildNumber = (System.getenv("BUILD_NUMBER") ?: "1").toInt()

// La interfaz es la misma app web del repositorio (index.html y compañía): se copia dentro del APK
// para que abra al instante y sin internet. Así hay un solo código para la web y para Android.
val copyWeb by tasks.registering(Sync::class) {
    from(rootProject.projectDir.parentFile) {
        include("index.html", "firebase-config.js", "manifest.webmanifest", "vendor/**", "icons/**", "fonts/**", "sounds/**", "mee/**")
    }
    into(layout.buildDirectory.dir("generated/webassets/web"))
}

// Los sonidos de alarma de los workflows (sounds/alarm-NN.wav) también van como recursos de Android,
// porque el sistema solo puede sonar en una notificación algo que sea un recurso o un archivo del celular.
val copyAlarmSounds by tasks.registering(Sync::class) {
    from(File(rootProject.projectDir.parentFile, "sounds")) { include("alarm-*.wav") }
    rename("alarm-(\\d+)\\.wav", "alarm_$1.wav")
    into(layout.buildDirectory.dir("generated/alarmres/raw"))
}

android {
    namespace = "com.yooko.mitablero"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yooko.mitablero"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        // commit con el que se armó: si en GitHub hay uno más nuevo, la página se baja sola (Updater)
        buildConfigField("String", "WEB_SHA", "\"" + (System.getenv("GITHUB_SHA") ?: "") + "\"")
    }

    // La llave para firmar viene de los secretos del repositorio (ANDROID_KEYSTORE y SIGN_PASS), nunca del código.
    // Siempre debe ser la misma: así cada versión nueva se instala encima de la anterior sin borrar nada.
    val ks = System.getenv("KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (ks != null) create("release") {
            storeFile = ks
            storePassword = System.getenv("SIGN_PASS")
            keyAlias = "tablero"
            keyPassword = System.getenv("SIGN_PASS")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (ks != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/webassets"))
    sourceSets["main"].res.srcDir(layout.buildDirectory.dir("generated/alarmres"))

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

tasks.named("preBuild") { dependsOn(copyWeb, copyAlarmSounds) }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

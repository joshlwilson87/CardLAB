import java.net.URI

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
// Public SHA-256 certificate fingerprints, never signing secrets. Empty means no companion trust.
val companionPins = providers.gradleProperty("cardlabCompanionSignerSha256").orElse("").get()
require(companionPins.isEmpty() || companionPins.split(",").all { it.matches(Regex("[0-9a-f]{64}")) }) {
    "Companion signer pins must be comma-separated lowercase SHA-256 fingerprints."
}
val canvaGateway = providers.gradleProperty("cardlabCanvaGateway")
    .orElse("https://cardlab-canva.joshlwilson87.workers.dev").get()
val canvaGatewayUri = URI(canvaGateway)
require(canvaGatewayUri.scheme == "https" && canvaGatewayUri.host != null &&
    canvaGatewayUri.userInfo == null && canvaGatewayUri.query == null && canvaGatewayUri.fragment == null &&
    canvaGatewayUri.port == -1 && canvaGatewayUri.path in listOf("", "/")) {
    "cardlabCanvaGateway must be an HTTPS origin"
}
android {
 namespace = "com.cardlab.android"
 compileSdk = 35
 buildToolsVersion = "35.0.0"
 defaultConfig { applicationId = "com.cardlab.android"; minSdk = 30; targetSdk = 35; versionCode = 33; versionName = "0.2.15"; manifestPlaceholders["appAuthRedirectScheme"] = "com.cardlab.android" }
 buildFeatures { compose = true; aidl = true; buildConfig = true }
 defaultConfig {
     buildConfigField("String", "COMPANION_SIGNER_SHA256", "\"$companionPins\"")
     buildConfigField("String", "CANVA_GATEWAY", "\"$canvaGateway\"")
 }
 testOptions {
     unitTests.all {
         it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
     }
 }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget = "17" }
}
dependencies {
 implementation("androidx.core:core-ktx:1.15.0")
 implementation(platform("androidx.compose:compose-bom:2024.12.01"))
 implementation("androidx.compose.material3:material3")
 implementation("androidx.activity:activity-compose:1.9.3")
 implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
 implementation("net.openid:appauth:0.11.1")
 implementation("com.squareup.okhttp3:okhttp:4.12.0")
 implementation("io.coil-kt:coil-compose:2.7.0")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.robolectric:robolectric:4.16.1")
 testImplementation("org.json:json:20240303")
}

# Android consumer compatibility check

A standalone Gradle build (not part of the main build) with the baseline toolchain and dependency stack (D59)
— **Gradle 8.4, AGP 7.4.0, Kotlin 2.0.21, Java 8
bytecode, compileSdk 33, minSdk 31**, kotlinx-coroutines 1.7.3, kotlinx-serialization 1.7.3, kotlinx-datetime 0.6.0-RC.2, kotlinx-io 0.3.5,
KotlinCrypto hash 0.5.1, Ktor 2.1.3 (client, OkHttp engine), Koin 3.5.6, OkHttp 4.12.0 — that consumes the
Knotengruen artifacts like an external library: from the file repository `build/repo` of the main build
(`io.github.valtechmobility:knotengruen-*:<knotengruen.version>`, read from the main build's gradle.properties).

    samples/android-compat-consumer/verify.sh     # publish, then the checks below
    ./gradlew compatConsumerCheck                 # the same from the main build

`verify.sh` runs, in this order:

- `:app:verifyConsumerDependencies` — adding Knotengruen raises none of the pinned versions above nor any version of
  the library's own resolved stack (compared with `libraryOnlyRuntimeClasspath`, the stack without Knotengruen; Gradle
  picks the highest requested version, so a newer one in our POMs would silently upgrade the library), brings no Ktor 3 /
  OkHttp 5 / Kotlin stdlib newer than 2.0.21, keeps OkHttp 4.9.3 when the library asks for it (`okHttp49RuntimeClasspath`:
  the stack with `okhttp:4.9.3` instead of 4.12.0 plus `knotengruen-nodes-network`), no Knotengruen artifact
  depends on kotlinx-datetime (the library may move to 0.7+), and every class Knotengruen brings into the app (ours and our
  dependencies') is Java 8 bytecode (major ≤ 52);
- `checkDebugAarMetadata`, `checkReleaseAarMetadata` (our AARs declare `minCompileSdk` 33), debug APK, R8 release APK;
- `testDebugUnitTest`: a unit test with the published test support `knotengruen-runtime-embed-testing`
  (`testImplementation`; virtual time, `test` nodes, a named time zone). `verifyConsumerDependencies` also
  fails if it or `kotlinx-coroutines-test` reaches a non-test classpath.

Gradle 8.4 runs on JDK 11..20: `verify.sh` uses `KNOTENGRUEN_CONSUMER_JAVA_HOME` or `tools/gradle-jdk.sh` (a JDK
17/11). With compileSdk 33 AGP 7.4's own aapt2 is used (no `android.aapt2FromMavenOverride`).

AGP 7.4's `lintVitalRelease` (Kotlin 1.7 analysis) prints non-fatal `e: … incompatible version of Kotlin` lines for
every library with Kotlin 1.9+ metadata — kotlin-stdlib 2.0.21, Koin, kotlinx and Knotengruen alike; the build
succeeds. R8 reports only `org.slf4j.impl.StaticLoggerBinder` missing (from Ktor 2.1.3, the library's own).

The admin (`knotengruen-admin-embed`, Ktor 2.1.3) is not part of the check.

The app (`MainActivity`) starts Koin with a module providing **its own OkHttp 4.12 client**, uses it from a Ktor 2.1.3
client (`ktor2 statusCode=…`) and passes it to the http request node
(`NetworkNodes(transport = HttpTransports.okHttp(appClient))`, D27): bound to the active network (network socket
factory and DNS), with an application interceptor, a network interceptor that logs
`app interceptor: GET <url> tls=<version>`, and connection specs TLS 1.3 + cleartext. It embeds `Knotengruen` with
all node modules and deploys a flow with two http requests whose responses go to `host out` channels, logged under
the tag `KnotengruenConsumer`:

| channel     | request                | expected                                                                          |
|-------------|------------------------|-----------------------------------------------------------------------------------|
| `https`     | `https://example.com/` | `statusCode=200` (public CA, system trust store), `tls=TLSv1.3`                   |
| `cleartext` | `http://example.com/`  | `RequestError: CLEARTEXT communication to example.com not permitted by network security policy` |

On the project AVD:

    adb -s emulator-5584 install -r app/build/outputs/apk/release/app-release.apk
    adb -s emulator-5584 shell am start -n io.github.valtechmobility.knotengruen.compat.consumer/.MainActivity
    adb -s emulator-5584 logcat -d -s KnotengruenConsumer

# Building NVPocket on Windows

NVPocket is NVDA 2026.3.2 running inside an embedded Python 3.13 (Chaquopy), with a Kotlin layer
that provides the Android accessibility service, the touch exploration, the gestures and the audio
output. Everything is built with Gradle from Android Studio.

## What you need

- Windows 10 or 11.
- Android Studio. Any version that ships JDK 21 will do; Koala and later are known good.
- JDK 21. Android Studio bundles one, and the project is set to Java 17 source and target with a
  JVM toolchain of 21 for Gradle itself. In Android Studio: Settings, Build, Execution, Deployment,
  Build Tools, Gradle, Gradle JDK, choose the bundled JDK 21.
- Android SDK Platform 36 and Build-Tools 36.0.0, installed from the SDK Manager.
- Internet access on the first build. Chaquopy downloads its Python 3.13 runtime and the Python
  packages from Maven Central, and Gradle downloads the Android Gradle Plugin. Later builds use the
  cache.
- About 3 GB of disk for the build cache.

## First build

1. Put the signing key in place first. This is the step that decides whether a build of yours
   installs over the APK already on the phone. See "Signing" below.
2. Open the project folder in Android Studio and let it sync. It writes `local.properties` with
   your SDK path on the first sync.
3. Build the debug APK, which is the one that gets shipped:

   ```
   gradlew.bat :app:assembleDebug
   ```

   or in Android Studio: Build, Build Bundle(s) / APK(s), Build APK(s).

4. The APK lands at `app\build\outputs\apk\debug\app-debug.apk`, about 20.7 MB.

There is no separate "slim" task. The trimmed eSpeak data (English and Hindi only) and the
`useLegacyPackaging = true` setting that compresses the native libraries are part of the project,
so `:app:assembleDebug` produces exactly the APK that has been shipped.

`versionCode` and `versionName` are in `app/build.gradle.kts`. The application id is
`io.sp.nvpocket`.

## Signing

Every APK shipped so far is signed with one debug key, and Android refuses to install an APK signed
with a different key over one that is already installed. That key is **not in this repository**: a
signing key committed to git stays in every clone for good, so it is handed over separately as a
file called `talking-eye-debug.keystore`.

Put that file where the Android Gradle plugin looks for the debug key, before the first build:

```
mkdir "%USERPROFILE%\.android" 2>nul
copy talking-eye-debug.keystore "%USERPROFILE%\.android\debug.keystore"
```

If Android Studio has already generated its own debug keystore there, overwrite it. If you skip
this step the build still succeeds, but installing over the phone's copy fails with
`INSTALL_FAILED_UPDATE_INCOMPATIBLE`, which reads like a broken app rather than a signing mismatch.

The key uses the standard Android debug credentials, alias `androiddebugkey`, which is what the
debug build type uses by default, so there is nothing to type in and nothing to configure.

| What | Value |
| --- | --- |
| Key file | `talking-eye-debug.keystore`, delivered separately, placed at `%USERPROFILE%\.android\debug.keystore` |
| Alias | `androiddebugkey` |
| Certificate | `C=US, O=Android, CN=Android Debug` |
| Certificate SHA-256 | `102FD182C8EDD006406B2DD793C118037E5B86A1DA4D30F07ABD88D5D11CF317` |
| Valid until | 7 December 2056 |

To check that an APK you built is signed with the right key:

```
"%LOCALAPPDATA%\Android\Sdk\build-tools\36.0.0\apksigner.bat" verify --print-certs ^
    app\build\outputs\apk\debug\app-debug.apk
```

The SHA-256 line must match the table above.

## Python and Chaquopy

- Chaquopy compiles the Python sources into the APK. It does not need a Python installed on Windows
  to build, but it does need one to precompile the sources to `.pyc`. Without it the build prints
  `Failed to compile to .pyc format: Couldn't find Python 3.13` and the sources are compiled on the
  phone at first import instead, which costs a little on the first start.
- If you want the faster start, install Python 3.13 for Windows and point Chaquopy at it inside the
  `chaquopy { }` block:

  ```kotlin
  chaquopy {
      defaultConfig {
          version = "3.13"
          buildPython("C:/Users/<you>/AppData/Local/Programs/Python/Python313/python.exe")
      }
  }
  ```

- Only `arm64-v8a` is built. That is deliberate: it halves the download and every phone this is
  meant for is 64-bit ARM.

## What is not in the repository

- The signing key, as explained above. It is delivered separately.
- `espeak-data-full/` (31 MB) was the full eSpeak NG data set used to produce the trimmed one in
  `app/src/main/assets/espeak-ng-data`. The trimmed set is what ships and is committed.
- Build outputs, the Gradle cache, `local.properties` and the old build logs are ignored by
  `.gitignore`.

## Licences

The full text of the GNU General Public License version 2 is in `LICENSE` at the top of the
repository. `LICENCES/NOTICE.txt` lists what ships and under which licence: NVDA-derived code and NVDA's own
start and exit sounds under GPL v2, eSpeak NG and its data under GPL v3, and the Android-side code
of this port under the same GPL v2 as the NVDA-derived code it works with. Keep that file with any
copy you pass on.

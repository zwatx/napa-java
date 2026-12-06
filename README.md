# napa-java

Java bindings for [NAPA](https://github.com/zwatx/NAPA)'s AprilTag detector, packaged for PhotonVision the way
[mrcal-java](https://github.com/PhotonVision/mrcal-java) packages mrcal:

- `org.napa:photon-napa-java`: `org.photonvision.napa.NapaDetector`, a detector that reports tags the way upstream
  AprilTag does, and `NapaJNI`, the raw bindings under it.
- `org.napa:photon-napa-jni:<platform>`: the `napa_jni` library, one jar per platform (`linuxx86-64`,
  `linuxarm64`, `windowsx86-64`, `osxuniversal`).

NAPA is a git submodule pinned to a release, and its own CMakeLists builds it into `napa_jni`. Load the library (for
example with PhotonVision's `LoadJNI`) before using either.

## Building

Needs CMake 3.24+, a C/C++ compiler and JDK 25.

```bash
git submodule update --init
cmake -B cmake_build -DCMAKE_BUILD_TYPE=Release
cmake --build cmake_build
./gradlew build
```

`./gradlew build` packages the library CMake built and runs the tests against it. On Windows, configure as CI does,
with Ninja and Visual Studio's clang-cl (its C++ Clang tools, from a Developer PowerShell):
`-G Ninja -DCMAKE_C_COMPILER=clang-cl -DCMAKE_CXX_COMPILER=clang-cl`. On macOS, add
`-DCMAKE_OSX_ARCHITECTURES="arm64;x86_64"`.

To try a local build in PhotonVision, publish it with a version and point PhotonVision's `napaVersion` at it:

```bash
./gradlew -PversionString=dev-local publishToMavenLocal
```

## Updating NAPA

Check out the new release in the `NAPA` submodule, rebuild, and run the tests. `NapaJNI.java` and `napa_jni.cpp`
follow `NAPA/src/napa_vision/_native/napa_core.h`, and CMake generates the JNI header from `NapaJNI.java`.
`NapaDetector` holds NAPA's default detection settings.

## License

The bindings' own files are Zachary Wilson's (FRC 2468) under GPL-3.0-or-later; the napa_jni library includes NAPA and is
distributed under GPL-3.0-only (see [LICENSE](LICENSE) and [ExternalLicenses](ExternalLicenses)). The tag families'
codewords come from AprilTag under its BSD license.

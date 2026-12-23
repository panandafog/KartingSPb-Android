# Source from the project root.
export ANDROID_NDK_HOME="$PWD/.tools/android-ndk-r30"
swift_bin="$PWD/.tools/swift-dist/swift-6.4.4-RELEASE-osx-package.pkg/Payload/usr/bin"
export PATH="$swift_bin:$PATH"
sdk="$PWD/.tools/sdks/swift-6.4.4-RELEASE_android.artifactbundle/swift-android"
ndk="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64"

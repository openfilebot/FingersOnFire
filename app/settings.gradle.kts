// The Android app is a build of its own, so that the core builds and tests without the Android SDK.
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
// foc-cache may be taken from a local publish while its newest version is not yet on Maven Central.
dependencyResolutionManagement { repositories { mavenLocal { content { includeGroup("io.github.haven-hvn") } }; google(); mavenCentral() } }
rootProject.name = "fingersonfire-app"

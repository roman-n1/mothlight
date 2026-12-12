pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "mothlight"
include(":mothlight-core")
include(":mothlight-compose", ":mothlight-ktor", ":sample-desktop")
include(":mothlight-okhttp")
include(":mothlight-android", ":sample-android")

include(":mothlight-sqlite", ":mothlight-room", ":mothlight-room3")

include(":mothlight-memory", ":mothlight-leaks")

include(":mothlight-rxjava2", ":mothlight-rxjava3")

include(":mothlight-crash", ":sample-crash-desktop")

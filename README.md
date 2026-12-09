# Readest Kotlin Prototype

Web/Wasm and Windows desktop prototype built with Kotlin and Compose
Multiplatform.

## Requirements

- JDK 21
- Windows 10/11 for desktop packaging
- Node.js only for JavaScript reader tooling

## Build and run

```powershell
.\gradlew.bat wasmJsBrowserDevelopmentRun
.\gradlew.bat :composeApp:run
```

Builds:

```powershell
.\gradlew.bat :composeApp:wasmJsBrowserDevelopmentExecutableDistribution
.\gradlew.bat :composeApp:packageDistributionForCurrentOS
```


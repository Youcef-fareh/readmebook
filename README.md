# ReadBookMe Kotlin Prototype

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

## Diagnostics

Open **Settings → View Error Logs** in the app. Windows logs are also saved to
`%LOCALAPPDATA%\ReadBookMe\logs\app.log`; the web app stores logs in browser
local storage.


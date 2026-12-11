$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Push-Location $root
try {
    & python -m PyInstaller `
        --noconfirm `
        --clean `
        --windowed `
        --name ReadmeBook `
        --paths src `
        --add-data "src\readest_python\ui;readest_python\ui" `
        --collect-all PySide6.QtWebEngineCore `
        --collect-all PySide6.QtWebEngineWidgets `
        --collect-all PySide6.QtWebChannel `
        --hidden-import mobi `
        --hidden-import piper_tts `
        run_readest.py
    if ($LASTEXITCODE -ne 0) {
        throw "PyInstaller failed with exit code $LASTEXITCODE."
    }

    $archive = Join-Path $root "dist\ReadmeBook-Windows.zip"
    Compress-Archive -Path "dist\ReadmeBook\*" -DestinationPath $archive -Force
    Write-Output "Windows application bundle: $archive"
}
finally {
    Pop-Location
}

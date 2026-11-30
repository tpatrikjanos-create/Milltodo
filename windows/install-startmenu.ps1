# Start menü-bejegyzés létrehozása a MillToDo.exe-hez.
# Használat: a publish mappából futtasd (ugyanott legyen a MillToDo.exe és a web mappa):
#   powershell -ExecutionPolicy Bypass -File .\install-startmenu.ps1

$exe = Join-Path $PSScriptRoot "MillToDo.exe"
if (-not (Test-Path $exe)) {
    Write-Error "Nem találom a MillToDo.exe-t ebben a mappában: $PSScriptRoot"
    exit 1
}

$menu = [Environment]::GetFolderPath("Programs")
$lnk  = Join-Path $menu "MillToDo.lnk"

$shell = New-Object -ComObject WScript.Shell
$short = $shell.CreateShortcut($lnk)
$short.TargetPath       = $exe
$short.WorkingDirectory = $PSScriptRoot
$short.Description      = "MillToDo"
$short.Save()

Write-Host "Kész. A Start menüben most ott van: MillToDo"
Write-Host "Parancsikon: $lnk"

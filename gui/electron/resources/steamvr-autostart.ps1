# SlimeVR Mod : enregistre SlimeVR Mod comme application SteamVR, pour qu'il
# puisse se lancer tout seul au demarrage de SteamVR.
# Ensuite, dans SteamVR : Reglages > Demarrage/Arret > "Choisir les
# applications au demarrage" (startup overlay apps) > activer SlimeVR Mod.
param(
	[string]$Exe,
	[string]$Arguments = "",
	[string]$ManifestDir,
	[switch]$Remove
)
$ErrorActionPreference = "Stop"
# JSON sans BOM (SteamVR ne lit pas les fichiers avec BOM)
$utf8 = New-Object System.Text.UTF8Encoding($false)

# Dossier de Steam
$steam = (Get-ItemProperty -Path "HKCU:\Software\Valve\Steam" -ErrorAction SilentlyContinue).SteamPath
if (-not $steam) { Write-Host "Steam introuvable."; exit 1 }
$steam = $steam -replace "/", "\"
$appConfig = Join-Path $steam "config\appconfig.json"
$manifest = Join-Path $ManifestDir "bobvr-09.vrmanifest"

# Liste des manifestes deja enregistres dans SteamVR
$paths = @()
if (Test-Path $appConfig) {
	$json = Get-Content $appConfig -Raw | ConvertFrom-Json
	if ($json.manifest_paths) { $paths = @($json.manifest_paths) }
} else {
	$json = New-Object PSObject
}
$paths = @($paths | Where-Object { $_ -and ($_ -ne $manifest) })

if (-not $Remove) {
	New-Item -ItemType Directory -Force -Path $ManifestDir | Out-Null
	$app = [ordered]@{
		app_key = "dev.slimevr.bobvr09"
		launch_type = "binary"
		binary_path_windows = $Exe
		arguments = $Arguments
		is_dashboard_overlay = $true
		strings = @{ en_us = @{ name = "BOBvr 0.9"; description = "BOBvr 0.9 (SlimeVR Mod)" } }
	}
	$doc = [ordered]@{ source = "builtin"; applications = @($app) }
	[System.IO.File]::WriteAllText($manifest, ($doc | ConvertTo-Json -Depth 6), $utf8)
	$paths += $manifest
} elseif (Test-Path $manifest) {
	Remove-Item $manifest -Force
}

$json | Add-Member -NotePropertyName manifest_paths -NotePropertyValue $paths -Force
[System.IO.File]::WriteAllText($appConfig, ($json | ConvertTo-Json -Depth 6), $utf8)
# Le pilote range le role de chaque capteur (pied gauche...) sous son nom d'origine,
# slimevr, meme dans sa copie slimevr_09 : SteamVR ne savait pas quel capteur est
# quel pied. Un role deja choisi dans SteamVR n'est pas change.
$settingsFile = Join-Path $steam "config\steamvr.vrsettings"
if (-not $Remove -and (Test-Path $settingsFile)) {
	try {
		$settings = [System.IO.File]::ReadAllText($settingsFile, $utf8) | ConvertFrom-Json
		if (-not $settings.trackers) {
			$settings | Add-Member -NotePropertyName trackers -NotePropertyValue (New-Object PSObject) -Force
		}
		$added = 0
		foreach ($role in "Chest", "Waist", "LeftElbow", "RightElbow", "LeftKnee", "RightKnee", "LeftFoot", "RightFoot") {
			$device = "/devices/slimevr_09/human://" + ($role -creplace "(?<=[a-z])(?=[A-Z])", "_").ToUpper()
			if ($settings.trackers.PSObject.Properties[$device]) { continue }
			$settings.trackers | Add-Member -NotePropertyName $device -NotePropertyValue "TrackerRole_$role"
			$added++
		}
		if ($added) {
			Copy-Item $settingsFile "$settingsFile.avant-bobvr09" -Force
			[System.IO.File]::WriteAllText($settingsFile, ($settings | ConvertTo-Json -Depth 20), $utf8)
		}
		Write-Host "Roles des capteurs dans SteamVR : $added ajoutes."
	} catch {
		Write-Host "Roles des capteurs non ajoutes : $($_.Exception.Message)"
	}
}
if ($Remove) { Write-Host "SlimeVR Mod retire de SteamVR." } else { Write-Host "SlimeVR Mod enregistre dans SteamVR." }
exit 0

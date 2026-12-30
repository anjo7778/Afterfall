# Prepares and starts the ZCT playtest of docs/ALPHA3_PLAYTEST.md on your own computer. Run it from a separate worktree.
# It downloads three pinned mods into run\client\mods on the first start, checks their hashes and starts the game.
# It never touches your launcher, other game folders or other worlds.
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
$game = 'run\client'
$mods = @(
    @{ Name = 'tacz.jar'; Algorithm = 'SHA256'
       Hash = 'b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1'
       Url = 'https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar' },
    @{ Name = 'lrtactical.jar'; Algorithm = 'SHA512'
       Hash = 'f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a'
       Url = 'https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar' })
if (-not (Test-Path "$game\mods\zct_cities-0.58.0.jar")) {
    if (Test-Path $game) { throw "$game exists without ZCT Cities. Use a new worktree." }
    New-Item -ItemType Directory -Force 'build', 'run' | Out-Null
    python tools\alpha3\vehicle_profile.py build\no-jars $game --download --zct-only
    if ($LASTEXITCODE -ne 0) { throw 'ZCT Cities could not be downloaded or verified' }
}
foreach ($mod in $mods) {
    $file = "$game\mods\$($mod.Name)"
    if (-not (Test-Path $file)) { Invoke-WebRequest -UseBasicParsing $mod.Url -OutFile $file }
    if ((Get-FileHash $file -Algorithm $mod.Algorithm).Hash -ne $mod.Hash) {
        throw "$file does not have the expected hash. Delete it and start again."
    }
}
if (-not (Test-Path "$game\config\afterfall-common.toml")) {
    New-Item -ItemType Directory -Force "$game\config" | Out-Null
    Set-Content -Encoding ascii "$game\config\afterfall-common.toml" 'alpha3Worldgen = true'
}
$env:ORG_GRADLE_PROJECT_neo_version = '21.1.262'
.\gradlew.bat runClient -Palpha1Profile

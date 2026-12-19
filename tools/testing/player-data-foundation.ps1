$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$classes = Join-Path ([System.IO.Path]::GetTempPath()) ('utopia-player-foundation-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $classes | Out-Null
try {
    $src = @(Get-ChildItem (Join-Path $repo 'src/main/java/com/makar/utopia/persistence/player') -Filter '*.java' | ForEach-Object FullName)
    $probe = Join-Path $PSScriptRoot 'PlayerDataFoundationProbe.java'
    & javac --release 17 -encoding UTF-8 -d $classes @src $probe
    if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
    & java -cp $classes com.makar.utopia.persistence.player.PlayerDataFoundationProbe
    if ($LASTEXITCODE -ne 0) { throw 'PlayerDataFoundationProbe failed' }
} finally {
    Remove-Item -LiteralPath $classes -Recurse -Force
}

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$classes = Join-Path ([System.IO.Path]::GetTempPath()) ('utopia-migration04-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $classes | Out-Null
try {
    $src = @(Get-ChildItem (Join-Path $repo 'src/main/java/com/makar/utopia/persistence/player') -Filter '*.java' | ForEach-Object FullName)
    $probes = @('PlayerDataFoundationProbe', 'TransactionIntegrityProbe', 'IdentityAdministrationProbe', 'MigrationRegressionProbe')
    $probeFiles = @($probes | ForEach-Object { Join-Path $PSScriptRoot ($_ + '.java') })
    $candidate = Join-Path $repo 'tools/migration/MigrationCandidate.java'
    & javac --release 17 -encoding UTF-8 -d $classes @src $candidate @probeFiles
    if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
    foreach ($probe in $probes) {
        & java -cp $classes ('com.makar.utopia.persistence.player.' + $probe)
        if ($LASTEXITCODE -ne 0) { throw ($probe + ' failed') }
    }
    & python (Join-Path $PSScriptRoot 'bundle_regression.py') --classes $classes
    if ($LASTEXITCODE -ne 0) { throw 'bundle regression failed' }
} finally { Remove-Item -LiteralPath $classes -Recurse -Force }

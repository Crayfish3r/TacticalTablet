$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$classes = Join-Path ([System.IO.Path]::GetTempPath()) ('utopia-named062-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $classes | Out-Null
try {
    $src = @(Get-ChildItem (Join-Path $repo 'src/main/java/com/makar/utopia/persistence/player') -Filter '*.java' | ForEach-Object FullName)
    $probes = @('PlayerDataFoundationProbe', 'TransactionIntegrityProbe', 'IdentityAdministrationProbe', 'PlayerWalletIntegrationProbe', 'ParticipantScopeProbe', 'NamedRuntimeProbe')
    $probeFiles = @($probes | ForEach-Object { Join-Path $PSScriptRoot ($_ + '.java') })
    & javac --release 17 -encoding UTF-8 -d $classes @src @probeFiles
    if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
    foreach ($probe in $probes) {
        & java -cp $classes ('com.makar.utopia.persistence.player.' + $probe)
        if ($LASTEXITCODE -ne 0) { throw ($probe + ' failed') }
    }
} finally { Remove-Item -LiteralPath $classes -Recurse -Force }

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$shop = Join-Path $repo 'src\main\java\com\makar\utopia\shop'
$classes = Join-Path ([System.IO.Path]::GetTempPath()) ('utopia05-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $classes | Out-Null
try {
    & javac --release 17 -encoding UTF-8 -d $classes (Join-Path $shop 'UsedStock.java') (Join-Path $shop 'EconomyMath.java') (Join-Path $shop 'ShopReadIndex.java') (Join-Path $PSScriptRoot 'RuntimeOptimizationProbe.java')
    if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
    & java -cp $classes com.makar.utopia.shop.RuntimeOptimizationProbe
    if ($LASTEXITCODE -ne 0) { throw 'Runtime Optimization probe failed' }
} finally { Remove-Item -LiteralPath $classes -Recurse -Force }

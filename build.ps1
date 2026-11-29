param([string]$Keystore = '', [switch]$Sign)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$javaHome = (Get-ChildItem .tools/java -Directory | Select-Object -First 1).FullName
$sdk = Join-Path $PSScriptRoot '.tools/build-tools_r34-windows/android-14'
$dx = Join-Path $PSScriptRoot '.tools/build-tools_r28.0.3-windows/android-9/lib/dx.jar'
$androidJar = Join-Path $PSScriptRoot '.tools/platform-34-ext7_r03/android-34/android.jar'
$asm = ((Get-ChildItem .tools/asm*-9.7.jar).FullName -join ';')
$version = ConvertFrom-StringData (Get-Content version.properties -Raw)
function Run-Tool([string]$Tool, [string[]]$ToolArgs) {
    & $Tool @ToolArgs
    if ($LASTEXITCODE -ne 0) { throw "$Tool failed ($LASTEXITCODE)" }
}
if (Test-Path build) {
    $buildTarget = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot 'build'))
    if ($buildTarget -ne (Join-Path $PSScriptRoot 'build')) { throw 'Unexpected build path' }
    Remove-Item -LiteralPath $buildTarget -Recurse -Force
}
New-Item -ItemType Directory -Force -Path build/gen,build/classes,build/desugared,build/dex,build/tool | Out-Null
Run-Tool "$sdk/aapt2.exe" @('compile','--dir','res','-o','build/res.zip')
Run-Tool "$sdk/aapt2.exe" @('link','-o','build/unsigned.apk','-I',$androidJar,'--manifest','AndroidManifest.xml','-A','assets','--java','build/gen','--min-sdk-version','26','--target-sdk-version','34','--version-code',$version.VERSION_CODE,'--version-name',$version.VERSION_NAME,'build/res.zip')
$sources = (Get-ChildItem src,build/gen -Recurse -Filter *.java).FullName
$sourceArgs = $sources | ForEach-Object { '"' + $_.Replace('\','/') + '"' }
[IO.File]::WriteAllLines((Join-Path $PSScriptRoot 'build/sources.txt'), $sourceArgs, [Text.UTF8Encoding]::new($false))
Run-Tool "$javaHome/bin/javac.exe" @('-nowarn','-encoding','UTF-8','--release','8','-classpath',$androidJar,'-d','build/classes','@build/sources.txt')
Run-Tool "$javaHome/bin/javac.exe" @('-nowarn','-cp',$asm,'-d','build/tool','tools/desugar/Desugar.java','tools/desugar/Verify.java','tools/desugar/Resolve.java')
Run-Tool "$javaHome/bin/java.exe" @('-cp',"build/tool;$asm",'Desugar','build/classes','build/desugared')
Run-Tool "$javaHome/bin/java.exe" @('-cp',"build/tool;$asm",'Verify','build/desugared')
Run-Tool "$javaHome/bin/java.exe" @('-cp',"build/tool;$asm",'Resolve','build/desugared')
Run-Tool "$javaHome/bin/java.exe" @('-Xmx2g','-jar',$dx,'--dex','--min-sdk-version=26','--output=build/dex/classes.dex','build/desugared')
Copy-Item build/unsigned.apk build/base.apk
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apk = [IO.Compression.ZipFile]::Open((Join-Path $PSScriptRoot 'build/base.apk'),[IO.Compression.ZipArchiveMode]::Update)
try { [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apk,(Join-Path $PSScriptRoot 'build/dex/classes.dex'),'classes.dex') | Out-Null } finally { $apk.Dispose() }
Run-Tool "$sdk/zipalign.exe" @('-f','4','build/base.apk','build/TVHome-unsigned.apk')
$dexDump = & "$sdk/dexdump.exe" -d build/dex/classes.dex
if ($LASTEXITCODE -ne 0) { throw 'DEX inspection failed' }
if ($dexDump | Select-String 'invoke-custom') { throw 'Unresolved invoke-custom in DEX' }
Run-Tool "$sdk/aapt2.exe" @('dump','badging','build/TVHome-unsigned.apk')
if ($Sign) {
    if (!$Keystore -or !(Test-Path -LiteralPath $Keystore)) { throw 'Supply the original keystore path' }
    # apksigner prompts locally; passwords are never passed in command arguments.
    Run-Tool "$javaHome/bin/java.exe" @('-jar',"$sdk/lib/apksigner.jar",'sign','--ks',$Keystore,'--ks-key-alias','tvhome','--out','build/TVHome.apk','build/TVHome-unsigned.apk')
    Run-Tool "$javaHome/bin/java.exe" @('-jar',"$sdk/lib/apksigner.jar",'verify','--verbose','--print-certs','build/TVHome.apk')
}
Write-Output "Built $($version.VERSION_NAME) ($($version.VERSION_CODE)); unsigned APK: build/TVHome-unsigned.apk"

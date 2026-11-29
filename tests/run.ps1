$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot)
$jdk=(Get-ChildItem .tools/java -Directory | Select-Object -First 1).FullName
New-Item -ItemType Directory -Force build/tests | Out-Null
$files=@((Get-ChildItem tests/stubs -Recurse -Filter *.java).FullName)
$files+=@('src/com/pandxsah/tvhome/SettingsBackup.java','src/com/pandxsah/tvhome/VersionOrder.java','src/com/pandxsah/tvhome/SportsFeed.java','tests/BackupTests.java')
& "$jdk/bin/javac.exe" -encoding UTF-8 --release 8 -cp .tools/json.jar -d build/tests @files
if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed' }
& "$jdk/bin/java.exe" -cp 'build/tests;.tools/json.jar' com.pandxsah.tvhome.BackupTests
if ($LASTEXITCODE -ne 0) { throw 'Tests failed' }

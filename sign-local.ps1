param([Parameter(Mandatory=$true)][string]$Keystore)
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
if (!(Test-Path -LiteralPath $Keystore)) { throw 'Original keystore not found' }
if (!(Test-Path build/TVHome-unsigned.apk)) { throw 'Run build.ps1 first' }
$jdk=(Get-ChildItem .tools/java -Directory | Select-Object -First 1).FullName
$signer=Join-Path $PSScriptRoot '.tools/build-tools_r34-windows/android-14/lib/apksigner.jar'
Add-Type -AssemblyName PresentationFramework
$window=New-Object Windows.Window
$window.Title='Sign TV Home locally'
$window.Width=480; $window.Height=220; $window.WindowStartupLocation='CenterScreen'
$window.ResizeMode='NoResize'; $window.Topmost=$true
$panel=New-Object Windows.Controls.StackPanel
$panel.Margin='20'
$label=New-Object Windows.Controls.TextBlock
$label.Text='Enter your original TV Home keystore password. It stays on this PC and is not sent to chat.'
$label.TextWrapping='Wrap'; $panel.Children.Add($label) | Out-Null
$passwordBox=New-Object Windows.Controls.PasswordBox
$passwordBox.Margin='0,15,0,15'; $panel.Children.Add($passwordBox) | Out-Null
$button=New-Object Windows.Controls.Button
$button.Content='Sign APK'; $button.Height=32; $button.IsDefault=$true
$button.Add_Click({$window.DialogResult=$true; $window.Close()})
$panel.Children.Add($button) | Out-Null; $window.Content=$panel
if (!$window.ShowDialog()) { Write-Output 'Signing cancelled; unsigned APK retained.'; exit 0 }
try {
    $env:TVHOME_KEYSTORE_PASS=$passwordBox.Password
    $passwordBox.Clear()
    & "$jdk/bin/java.exe" -jar $signer sign --ks $Keystore --ks-key-alias tvhome --ks-pass env:TVHOME_KEYSTORE_PASS --key-pass env:TVHOME_KEYSTORE_PASS --out build/TVHome.apk build/TVHome-unsigned.apk
    if ($LASTEXITCODE -ne 0) { throw 'Signing failed. Check the password and original key.' }
    $verification=& "$jdk/bin/java.exe" -jar $signer verify --verbose --print-certs build/TVHome.apk
    if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed' }
    if (!($verification | Select-String 'f07a0e609b237d59ddac9b597ff05b19c77168ba427a7eb3095689691349a48b')) {
        Remove-Item -LiteralPath build/TVHome.apk -Force
        throw 'Signing certificate differs from v1.4.2. APK withheld.'
    }
    $verification | Set-Content build/signature-verification.txt
    $apkStream=[IO.File]::OpenRead((Join-Path $PSScriptRoot 'build/TVHome.apk'))
    try {
        $hasher=[Security.Cryptography.SHA256]::Create()
        try { $apkDigest=[BitConverter]::ToString($hasher.ComputeHash($apkStream)).Replace('-','').ToLowerInvariant() }
        finally { $hasher.Dispose() }
    } finally { $apkStream.Dispose() }
    Write-Output ('APK SHA-256: '+$apkDigest)
    Write-Output 'Signed build/TVHome.apk with the original v1.4.2 certificate.'
} finally { Remove-Item Env:TVHOME_KEYSTORE_PASS -ErrorAction SilentlyContinue }

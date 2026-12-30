# PowerShell 7. Run from the project root. Does not install or connect to a phone.
[CmdletBinding()]
param([string]$Jdk=$env:JAVA_HOME,[string]$Sdk=$env:ANDROID_HOME,[switch]$Test)
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
if (!$Jdk) { $Jdk=(Get-ChildItem -Path .work -Directory -Filter 'jdk17*' | Select-Object -First 1).FullName }
if (!$Sdk) { $Sdk=Join-Path $PSScriptRoot '.work\sdk' }
$bt=Join-Path $Sdk 'build-tools\36.0.0'
$android=Join-Path $Sdk 'platforms\android-36\android.jar'
$src=Join-Path $PSScriptRoot 'app\src\main'
$out=Join-Path $PSScriptRoot '.work\build'
$keys=Join-Path $PSScriptRoot '.work\keys'
$dist=Join-Path $PSScriptRoot 'dist'
$apk=Join-Path $dist '存储优化-1.2.0.apk'
function Invoke-BuildStep { param([string]$Exe, [string[]]$Params)
    & $Exe @Params
    if ($LASTEXITCODE) { throw "$Exe failed with $LASTEXITCODE" }
}
foreach($p in @("$Jdk\bin\javac.exe","$bt\aapt2.exe",$android)) { if (!(Test-Path -LiteralPath $p)){ throw "Missing $p" } }
if(Test-Path -LiteralPath $out) {
    $old=Get-Item -LiteralPath $out
    if ($old.FullName -ne "$PSScriptRoot\.work\build" -or $old.LinkType -or (Get-Item -LiteralPath .work).LinkType) {throw 'Unexpected build directory'}
    Remove-Item -LiteralPath $old.FullName -Recurse -Force
}
New-Item -ItemType Directory -Force -Path "$out\classes","$out\generated","$out\dex",$dist,$keys | Out-Null
# Keep the Android Studio manifest free of a package attribute.
$manifest=(Get-Content "$src\AndroidManifest.xml" -Raw).Replace('<manifest ', '<manifest package="cn.storage.keeper" ')
Set-Content "$out\AndroidManifest.xml" -Value $manifest -Encoding utf8NoBOM
$platformJar=[IO.Path]::GetRelativePath($PSScriptRoot,$android)
Invoke-BuildStep "$bt\aapt2.exe" @('compile','--dir','app\src\main\res','-o','.work\build\res.zip')
Invoke-BuildStep "$bt\aapt2.exe" @('link','-I',$platformJar,'--manifest','.work\build\AndroidManifest.xml','--min-sdk-version','26','--target-sdk-version','36','--version-code','5','--version-name','1.2.0','--java','.work\build\generated','-o','.work\build\app.apk','.work\build\res.zip')
$files=@(Get-ChildItem "$src\java","$out\generated" -Recurse -Filter '*.java' | ForEach-Object FullName)
Invoke-BuildStep "$Jdk\bin\javac.exe" (@('-encoding','UTF-8','-source','8','-target','8','-bootclasspath',"$android;$bt\core-lambda-stubs.jar",'-d',"$out\classes")+$files)
Invoke-BuildStep "$Jdk\bin\jar.exe" @('cf',"$out\app.jar",'-C',"$out\classes",'.')
Invoke-BuildStep "$Jdk\bin\java.exe" @('-cp',"$bt\lib\d8.jar",'com.android.tools.r8.D8','--release','--min-api','26','--lib',$android,'--output',"$out\dex","$out\app.jar")
Invoke-BuildStep "$Jdk\bin\jar.exe" @('uf',"$out\app.apk",'-C',"$out\dex",'classes.dex')
Invoke-BuildStep "$bt\zipalign.exe" @('-f','-p','4','.work\build\app.apk','.work\build\aligned.apk')
if (!(Test-Path "$keys\storage.p12")) {
    if (Test-Path "$keys\sign.pass") {throw 'Existing password with missing signing key'}
    [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)) | Set-Content "$keys\sign.pass" -Encoding ascii
    Invoke-BuildStep "$Jdk\bin\keytool.exe" @('-genkeypair','-alias','keeper','-keystore',"$keys\storage.p12",'-storetype','PKCS12','-storepass:file',"$keys\sign.pass",'-keyalg','RSA','-keysize','3072','-validity','11000','-dname','CN=Storage Keeper, O=Local Android Apps')
}
Invoke-BuildStep "$Jdk\bin\java.exe" @('-jar',"$bt\lib\apksigner.jar",'sign','--ks',"$keys\storage.p12",'--ks-pass',"file:$keys\sign.pass",'--v4-signing-enabled','false','--out',$apk,"$out\aligned.apk")
Invoke-BuildStep "$Jdk\bin\java.exe" @('-jar',"$bt\lib\apksigner.jar",'verify','--verbose','--print-certs',$apk)
Copy-Item -LiteralPath $apk -Destination '.work\build\verify.apk'
Invoke-BuildStep "$bt\zipalign.exe" @('-c','4','.work\build\verify.apk')
(Get-FileHash -LiteralPath $apk).Hash + '  ' + (Split-Path -Leaf $apk) | Set-Content "$dist\SHA256.txt" -Encoding utf8NoBOM
Get-Item -LiteralPath $apk | Select-Object FullName,Length
if ($Test) { & "$PSScriptRoot\tests\run.ps1" -Jdk $Jdk }

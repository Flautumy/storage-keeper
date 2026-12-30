# Isolated package for controlled growth tests on a disposable emulator.
param([string]$Jdk=$env:JAVA_HOME,[string]$Sdk=$env:ANDROID_HOME)
$ErrorActionPreference="Stop"
Set-Location (Split-Path -Parent $PSScriptRoot)
if(!$Jdk){$Jdk=(Get-ChildItem .work -Directory -Filter 'jdk17*'|Select-Object -First 1).FullName}
if(!$Sdk){$Sdk=Join-Path $PWD '.work\sdk'}
$bt=Join-Path $Sdk 'build-tools\36.0.0'
$android=[IO.Path]::GetRelativePath((Get-Location).Path,"$Sdk\platforms\android-36\android.jar")
New-Item -ItemType Directory -Path .work\fixture\classes -Force | Out-Null
@"
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="cn.keeper.fixture">
 <application android:label="空间样本" android:allowBackup="false">
  <activity android:name=".Fixture" android:exported="true"/>
 </application>
</manifest>
"@ | Set-Content .work\fixture\AndroidManifest.xml -Encoding utf8NoBOM
& "$bt\aapt2.exe" link -I $android --manifest .work\fixture\AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 36 -o .work\fixture\fixture.apk
& "$Jdk\bin\javac.exe" -source 8 -target 8 -encoding UTF-8 -bootclasspath "$android;$bt\core-lambda-stubs.jar" -d .work\fixture\classes tests\Fixture.java
& "$Jdk\bin\jar.exe" cf .work\fixture\app.jar -C .work\fixture\classes .
& "$Jdk\bin\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --min-api 26 --lib $android --output .work\fixture .work\fixture\app.jar
& "$Jdk\bin\jar.exe" uf .work\fixture\fixture.apk -C .work\fixture classes.dex
& "$bt\zipalign.exe" -f -p 4 .work\fixture\fixture.apk .work\fixture\aligned.apk
if(!(Test-Path .work\fixture\only-for-tests.p12)){
    & "$Jdk\bin\keytool.exe" -genkeypair -alias fixture -keystore .work\fixture\only-for-tests.p12 -storetype PKCS12 -storepass testfixture -keyalg RSA -keysize 2048 -validity 120 -dname 'CN=Fixture'
}
& "$Jdk\bin\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks .work\fixture\only-for-tests.p12 --ks-pass pass:testfixture --out .work\fixture\test.apk .work\fixture\aligned.apk
& "$Jdk\bin\java.exe" -jar "$bt\lib\apksigner.jar" verify .work\fixture\test.apk
if($LASTEXITCODE){throw 'Failed to create test APK'}

param([string]$Jdk=$env:JAVA_HOME)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
if(!$Jdk){$Jdk=(Get-ChildItem "$root\.work" -Directory -Filter 'jdk17*' | Select-Object -First 1).FullName}
$bin="$root\.work\tests"
New-Item -ItemType Directory -Path $bin -Force | Out-Null
$java="$root\app\src\main\java\cn\storage\keeper"
& "$Jdk\bin\javac.exe" -encoding UTF-8 -d $bin "$java\AppReview.java" "$PSScriptRoot\AppReviewTest.java" "$java\Packing.java" "$java\PackJournal.java" "$PSScriptRoot\JournalTest.java" "$java\FileGuard.java" "$java\Review.java" "$java\Vault.java" "$java\Fmt.java" "$java\GlideEvidence.java" "$java\QuickClean.java" "$PSScriptRoot\GlideTest.java" "$PSScriptRoot\QuickTest.java" "$PSScriptRoot\RulesTest.java"
if($LASTEXITCODE){throw 'Unit test compilation failed'}
& "$Jdk\bin\java.exe" '-Dfile.encoding=UTF-8' -cp $bin cn.storage.keeper.RulesTest $bin
if($LASTEXITCODE){throw 'Unit test failure'}


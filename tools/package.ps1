# PowerShell 7. Exports only project sources, public notices, tests and documentation.
$ErrorActionPreference="Stop"
$root=Split-Path -Parent $PSScriptRoot
Set-Location $root
$files=@()
foreach($dir in @('app\src\main','tests','docs','tools')){
    $files+=Get-ChildItem -LiteralPath $dir -File -Recurse | Where-Object {$_.Extension -in '.java','.md','.xml','.txt','.py','.cjs','.ps1'}
}
$files+=Get-Item -LiteralPath @('app\build.gradle','.gitignore','build.gradle','build.ps1','gradle.properties','settings.gradle','README.md')
foreach($shot in @('home','detail','settings','clean','preview','batch','cache','folders','residue','duplicates','packing','interrupted','wxoverview','wxcompare','appdelta','wxStage','tab120')){
    $files+=Get-Item -LiteralPath "docs\screens\$shot.png"
}
$zip=Join-Path $root 'dist\存储优化-1.2.0-源码与测试.zip'
$tmp=Join-Path $root ('.work\'+[Guid]::NewGuid().ToString()+'.zip')
$archive=[IO.Compression.ZipFile]::Open($tmp,'Create')
try{
    foreach($item in $files){
        $name=[IO.Path]::GetRelativePath($root,$item.FullName).Replace('\','/')
        if($item.LinkType -or $name -match '(^\.\.|\.work|\.pass|\.p12|\.jks|local\.properties|\.apk$|keystore)'){throw "Unexpected input $name"}
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive,$item.FullName,"StorageKeeper/$name") | Out-Null
    }
}finally{$archive.Dispose()}
$verify=[IO.Compression.ZipFile]::OpenRead($tmp)
try{
    if($verify.Entries.Count -ne $files.Length){throw 'Bad package count'}
    foreach($entry in $verify.Entries){
        $stream=$entry.Open()
        try{$hash=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($stream))}finally{$stream.Dispose()}
        $original=Join-Path $root $entry.FullName.Substring("StorageKeeper/".Length)
        if($hash -ne (Get-FileHash -LiteralPath $original).Hash){throw "Mismatch $original"}
    }
}finally{$verify.Dispose()}
Copy-Item -LiteralPath $tmp -Destination $zip -Force
Remove-Item -LiteralPath $tmp
Write-Host "Verified $($files.Count) entries"
Get-Item -LiteralPath $zip | Select-Object FullName,Length


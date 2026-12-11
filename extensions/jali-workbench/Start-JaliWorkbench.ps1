#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidateNotNullOrEmpty()]
    [string] $Jar,

    [Parameter(Mandatory)]
    [ValidateNotNullOrEmpty()]
    [string] $JaliHome,

    [switch] $ValidateOnly
)

$ErrorActionPreference = 'Stop'
$jarFile = Get-Item -LiteralPath $Jar
if ($jarFile -isnot [System.IO.FileInfo] -or $jarFile.Extension -ine '.jar') {
    throw 'Pass the path to a built Jali JAR with -Jar.'
}
$homeDirectory = Get-Item -LiteralPath $JaliHome
if ($homeDirectory -isnot [System.IO.DirectoryInfo]) {
    throw 'Pass an existing Jali home directory with -JaliHome.'
}

$separator = [System.IO.Path]::PathSeparator
$tempDirectory = Get-Item -LiteralPath ([System.IO.Path]::GetTempPath())
$tempPath = [System.IO.Path]::TrimEndingDirectorySeparator($tempDirectory.FullName)
if ($jarFile.FullName.Contains($separator) -or $tempPath.Contains($separator)) {
    throw 'The JAR and temporary directory paths cannot contain the Java classpath separator.'
}

$assetMap = [ordered] @{
    'assets/workbench/app.js' = @('workbench-addon.js', "`n;`n")
    'assets/workbench/styles.css' = @('workbench-addon.css', "`n`n")
    'assets/docs/jali-ecosystem.en.md' = @('handbook/jali-workbench-guide.en.md', "`n`n")
    'assets/docs/jali-ecosystem.fa.md' = @('handbook/jali-workbench-guide.fa.md', "`n`n")
}

function Copy-WorkbenchOverlay($Archive, [string] $OverlayPath) {
    if ($null -eq $Archive.GetEntry('io/jali/JaliApplication.class')) {
        throw 'The selected JAR does not contain io.jali.JaliApplication.'
    }

    foreach ($route in $assetMap.Keys) {
        $entry = $Archive.GetEntry($route)
        if ($null -eq $entry) {
            throw "The selected JAR does not contain $route."
        }
        $relativePath, $joinText = $assetMap[$route]
        $extensionFile = Get-Item -LiteralPath (Join-Path $PSScriptRoot $relativePath)
        if ($extensionFile -isnot [System.IO.FileInfo] -or $extensionFile.Length -eq 0) {
            throw "The Workbench extension asset is missing or empty: $relativePath."
        }

        $assetPath = Join-Path $OverlayPath $route
        [void] [System.IO.Directory]::CreateDirectory([System.IO.Path]::GetDirectoryName($assetPath))
        $overlayStream = [System.IO.File]::Open($assetPath, [System.IO.FileMode]::CreateNew)
        try {
            $originalStream = $entry.Open()
            try {
                $originalStream.CopyTo($overlayStream)
            } finally {
                $originalStream.Dispose()
            }

            $separatorBytes = [System.Text.Encoding]::UTF8.GetBytes($joinText)
            $overlayStream.Write($separatorBytes, 0, $separatorBytes.Length)
            $extensionStream = $extensionFile.OpenRead()
            try {
                $extensionStream.CopyTo($overlayStream)
            } finally {
                $extensionStream.Dispose()
            }
        } finally {
            $overlayStream.Dispose()
        }
    }
}

$overlayName = 'jali-workbench-' + [System.Guid]::NewGuid().ToString('N')
$overlayDirectory = New-Item -ItemType Directory -Path (Join-Path $tempPath $overlayName)
$javaExitCode = 0
try {
    $archive = [System.IO.Compression.ZipFile]::OpenRead($jarFile.FullName)
    try {
        Copy-WorkbenchOverlay $archive $overlayDirectory.FullName
    } finally {
        $archive.Dispose()
    }

    if ($ValidateOnly) {
        Write-Output 'Validated the Jali JAR and all four Workbench extension assets.'
    } else {
        $javaCommand = Get-Command java -CommandType Application | Select-Object -First 1
        $classPath = $overlayDirectory.FullName + $separator + $jarFile.FullName
        & $javaCommand.Source '-cp' $classPath 'io.jali.JaliApplication' '--home' $homeDirectory.FullName
        $javaExitCode = $LASTEXITCODE
    }
} finally {
    $cleanupDirectory = Get-Item -LiteralPath $overlayDirectory.FullName -Force -ErrorAction SilentlyContinue
    if ($cleanupDirectory -is [System.IO.DirectoryInfo] -and
        $cleanupDirectory.Name -ceq $overlayName -and
        $cleanupDirectory.Parent.FullName -ceq $tempPath -and
        -not ($cleanupDirectory.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $cleanupDirectory.FullName -Recurse -Force
    }
}

exit $javaExitCode

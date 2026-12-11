#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string] $BackupFile,

    [string] $BackupFolder = "$env:LOCALAPPDATA\JaliWebEcosystem\home\backups\jali-sql-backups"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if (!$IsWindows) {
    throw 'This drill uses Windows integrated authentication and the local JALI SQL Server instance.'
}

function Assert-RegularPath([IO.FileSystemInfo] $Item) {
    if ($Item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw 'The restore drill requires a managed backup with no symbolic links or directory junctions.'
    }
}

function Get-RestorePath([string] $Directory, [string] $Leaf) {
    if ($Directory -notmatch '^[a-zA-Z]:[\\/]' -or $Leaf -ne [IO.Path]::GetFileName($Leaf)) {
        throw 'SQL Server must report a local default directory for its database files.'
    }
    $root = [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetFullPath($Directory))
    $path = [IO.Path]::GetFullPath([IO.Path]::Combine($root, $Leaf))
    if (![string]::Equals([IO.Path]::GetDirectoryName($path), $root, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'A generated restore path left the SQL Server default directory.'
    }
    return $path
}

function ConvertTo-SqlUnicodeLiteral([string] $Value) {
    return "N'" + $Value.Replace("'", "''") + "'"
}

$backup = Get-Item -LiteralPath $BackupFile
$managedFolder = Get-Item -LiteralPath $BackupFolder
if ($backup -isnot [IO.FileInfo] -or $managedFolder -isnot [IO.DirectoryInfo] -or
    $managedFolder.Name -ne 'jali-sql-backups' -or
    ![string]::Equals($backup.DirectoryName, $managedFolder.FullName, [StringComparison]::OrdinalIgnoreCase) -or
    $backup.Name -notmatch '^jali-system-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\.bak$' -or
    $backup.Length -le 0 -or $backup.FullName -notmatch '^[a-zA-Z]:[\\/]') {
    throw 'Choose a regular nonempty Jali-generated backup directly inside the local jali-sql-backups folder.'
}
Assert-RegularPath $backup
for ($parent = $managedFolder; $null -ne $parent; $parent = $parent.Parent) {
    Assert-RegularPath $parent
}

$hashBefore = (Get-FileHash -LiteralPath $backup.FullName -Algorithm SHA256).Hash
$databaseName = 'JaliRestoreDrill_' + [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ') + '_' + [guid]::NewGuid().ToString('N').Substring(0, 12)
if ($databaseName -cnotmatch '^JaliRestoreDrill_[0-9]{8}T[0-9]{6}Z_[0-9a-f]{12}$') {
    throw 'Could not generate an isolated database name.'
}
$databaseIdentifier = '[' + $databaseName + ']'

$builder = [System.Data.SqlClient.SqlConnectionStringBuilder]::new()
$builder['Data Source'] = 'lpc:.\JALI'
$builder['Initial Catalog'] = 'master'
$builder['Integrated Security'] = $true
$builder['Connect Timeout'] = 12
$builder['Application Name'] = 'Jali offline restore drill'
$connection = [System.Data.SqlClient.SqlConnection]::new($builder.ConnectionString)

function Invoke-DrillSql([string] $Sql, [hashtable] $Parameters = @{}, [switch] $Read) {
    $command = $connection.CreateCommand()
    try {
        $command.CommandText = $Sql
        $command.CommandTimeout = 300
        foreach ($key in $Parameters.Keys) {
            $parameter = $command.Parameters.Add($key, [Data.SqlDbType]::NVarChar, 4000)
            $parameter.Value = $Parameters[$key]
        }
        if ($Read) {
            $rows = [Data.DataTable]::new()
            $rows.Load($command.ExecuteReader())
            return ,$rows
        }
        $null = $command.ExecuteNonQuery()
    } finally {
        $command.Dispose()
    }
}

$restoreStarted = $false
try {
    $connection.Open()
    $context = (Invoke-DrillSql -Read -Sql @'
SELECT CAST(SERVERPROPERTY(N'InstanceName') AS nvarchar(128)) AS InstanceName,
       CAST(SERVERPROPERTY(N'InstanceDefaultDataPath') AS nvarchar(4000)) AS DataPath,
       CAST(SERVERPROPERTY(N'InstanceDefaultLogPath') AS nvarchar(4000)) AS LogPath,
       IS_SRVROLEMEMBER(N'sysadmin') AS CanRestore,
       CONNECTIONPROPERTY(N'net_transport') AS Transport,
       DATABASEPROPERTYEX(N'JaliSystemDB', N'Status') AS SourceStatus,
       DB_ID(@target) AS TargetId;
'@ -Parameters @{ '@target' = $databaseName }).Rows[0]
    if ($context.InstanceName -ne 'JALI' -or $context.Transport -ne 'Shared memory' -or
        $context.CanRestore -ne 1 -or $context.SourceStatus -ne 'ONLINE' -or
        ![Convert]::IsDBNull($context.TargetId)) {
        throw 'Expected an online JaliSystemDB and an unused drill name on the local JALI instance, using its Windows maintenance account.'
    }

    $device = @{ '@device' = $backup.FullName }
    $headers = Invoke-DrillSql -Read -Sql 'RESTORE HEADERONLY FROM DISK = @device;' -Parameters $device
    if ($headers.Rows.Count -ne 1 -or $headers.Rows[0].DatabaseName -ne 'JaliSystemDB' -or
        $headers.Rows[0].BackupType -ne 1 -or $headers.Rows[0].Position -ne 1 -or
        !$headers.Rows[0].IsCopyOnly -or !$headers.Rows[0].HasBackupChecksums -or $headers.Rows[0].IsDamaged) {
        throw 'The file must contain one undamaged, checksummed, copy-only full backup of JaliSystemDB.'
    }
    Invoke-DrillSql -Sql 'RESTORE VERIFYONLY FROM DISK = @device WITH FILE = 1, CHECKSUM;' -Parameters $device

    $files = Invoke-DrillSql -Read -Sql 'RESTORE FILELISTONLY FROM DISK = @device WITH FILE = 1;' -Parameters $device
    $dataCount = 0
    $logCount = 0
    $moves = foreach ($file in $files.Rows) {
        if (!$file.IsPresent) {
            throw 'The backup contains an absent database file.'
        }
        switch ($file.Type) {
            'D' {
                $dataCount++
                $extension = if ($dataCount -eq 1) { 'mdf' } else { 'ndf' }
                $path = Get-RestorePath $context.DataPath "${databaseName}_data${dataCount}.$extension"
            }
            'L' {
                $logCount++
                $path = Get-RestorePath $context.LogPath "${databaseName}_log${logCount}.ldf"
            }
            default { throw 'The backup contains an unsupported SQL Server storage type.' }
        }
        $exists = (Invoke-DrillSql -Read -Sql @'
SELECT CAST(CASE WHEN EXISTS (SELECT 1 FROM sys.master_files WHERE physical_name = @path)
                      OR EXISTS (SELECT 1 FROM sys.dm_os_file_exists(@path) WHERE file_exists = 1 OR file_is_a_directory = 1)
                 THEN 1 ELSE 0 END AS bit) AS PathInUse;
'@ -Parameters @{ '@path' = $path }).Rows[0].PathInUse
        if ($exists) { throw 'A generated database file path is already in use.' }

        # RESTORE MOVE requires quoted literals. Escape both the logical name and the generated physical path.
        'MOVE ' + (ConvertTo-SqlUnicodeLiteral $file.LogicalName) + ' TO ' + (ConvertTo-SqlUnicodeLiteral $path)
    }
    if ($dataCount -lt 1 -or $logCount -lt 1) { throw 'The backup must contain a data file and a log file.' }

    $restoreStarted = $true
    $restoreSql = "RESTORE DATABASE $databaseIdentifier FROM DISK = @device WITH FILE = 1, CHECKSUM, RECOVERY, RESTRICTED_USER, " + ($moves -join ', ') + ';'
    Invoke-DrillSql -Sql $restoreSql -Parameters $device
    Invoke-DrillSql -Sql "DBCC CHECKDB ($databaseIdentifier) WITH NO_INFOMSGS, ALL_ERRORMSGS;"

    $migrations = Invoke-DrillSql -Read -Sql "SELECT COUNT_BIG(*) AS MigrationCount FROM $databaseIdentifier.[System].[SchemaMigrations];"
    $requiredTables = Invoke-DrillSql -Read -Sql @"
SELECT COUNT(*) AS Found
FROM $databaseIdentifier.sys.tables AS t
JOIN $databaseIdentifier.sys.schemas AS s ON s.schema_id = t.schema_id
WHERE (s.name = N'Auth' AND t.name IN (N'Users', N'UserTokens'))
   OR (s.name = N'Projects' AND t.name IN (N'Projects', N'Memberships'))
   OR (s.name = N'Artifacts' AND t.name = N'Versions')
   OR (s.name = N'Audit' AND t.name = N'Events');
"@
    if ($migrations.Rows[0].MigrationCount -lt 1 -or $requiredTables.Rows[0].Found -ne 6) {
        throw 'The restored database is missing required Jali tables or migration records.'
    }
    $hashAfter = (Get-FileHash -LiteralPath $backup.FullName -Algorithm SHA256).Hash
    if ($hashAfter -ne $hashBefore) { throw 'The source backup changed during the drill.' }
} finally {
    try {
        if ($restoreStarted) {
            Invoke-DrillSql -Sql "IF DATABASEPROPERTYEX(@target, N'Status') = 'ONLINE' ALTER DATABASE $databaseIdentifier SET OFFLINE WITH NO_WAIT;" -Parameters @{ '@target' = $databaseName }
            $status = (Invoke-DrillSql -Read -Sql @'
SELECT DATABASEPROPERTYEX(@target, N'Status') AS Restored,
       DATABASEPROPERTYEX(N'JaliSystemDB', N'Status') AS SourceStatus;
'@ -Parameters @{ '@target' = $databaseName }).Rows[0]
            if ((![Convert]::IsDBNull($status.Restored) -and $status.Restored -ne 'OFFLINE') -or
                $status.SourceStatus -ne 'ONLINE') {
                throw "Check the drill database $databaseName and the online status of JaliSystemDB. No database was dropped."
            }
        }
    } finally {
        $connection.Dispose()
    }
}

if ($status.Restored -ne 'OFFLINE') { throw 'The verified drill database is missing.' }

[pscustomobject]@{
    Database = $databaseName
    RestoredDatabaseStatus = $status.Restored
    SourceDatabaseStatus = $status.SourceStatus
    IntegrityCheck = 'passed'
    AppliedMigrations = $migrations.Rows[0].MigrationCount
    RequiredTables = $requiredTables.Rows[0].Found
    BackupSha256 = $hashAfter
}

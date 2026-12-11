# Jali backup and recovery

## Verify the System Database backup on Windows

Database Backup in Workbench Settings writes a checksummed, copy-only full backup of `JaliSystemDB`. It stores backups in the `jali-sql-backups` subdirectory of the configured folder. Configure the interval and retention for that directory, and use **Run backup now** to create a fresh backup on demand. Retention covers recorded Jali files in that managed directory. Keep a separate protected copy for recovery after local disk loss.

With PowerShell 7 or newer, run the following from the repository root using the Windows identity authorized to maintain the local `JALI` SQL Server instance. Set `$backupFile` to the particular backup to test. Pass `-BackupFolder` with the full `jali-sql-backups` path if using a custom managed folder.

```powershell
$backupFolder = Join-Path $env:LOCALAPPDATA 'JaliWebEcosystem\home\backups\jali-sql-backups'
$backupFile = Get-ChildItem -LiteralPath $backupFolder -File -Filter 'jali-system-*.bak' |
    Sort-Object LastWriteTimeUtc -Descending | Select-Object -First 1
if (!$backupFile) { throw 'Create a System Database backup before running the drill.' }
& .\JaliWebEcosystem\scripts\Test-JaliSystemRestore.ps1 -BackupFile $backupFile.FullName
```

The drill connects over Windows shared memory. It verifies the backup header and checksum, restores a new `JaliRestoreDrill_*` database with distinct files in the SQL Server default directories, then runs `DBCC CHECKDB` and checks the Jali tables and migration ledger. It confirms the source backup hash is unchanged and `JaliSystemDB` is still online. The restored copy is left offline. Record the generated name and verification results. Treat the copy and its files as sensitive and remove them through the DBA's normal cleanup procedure after reviewing the recorded name. Jali continues to use its original database.

## Build a complete recovery set

Schedule a quiet period or coordinate application-consistent snapshots. Record the Jali build, migration level, and the backup time. A complete recovery set includes each of the following.

| Data | Recovery source and checks |
| --- | --- |
| System Database | Store the SQL backup in a protected location. Test a restore into new database files. Check the migration ledger and the account, membership, artifact, and audit schemas. |
| Project Stage and Production databases | Back up both environments separately through SQL Server. Restore to distinct database names and verify each against the matching project and environment before starting the isolated engine. |
| Project artifact and writable files | Preserve permissions on the private Jali home's `projects` directory, including artifact versions, deployment material, and `writable` files. Verify that database artifact records and dependency pins refer to files in the recovered snapshot. |
| Private configuration and secrets | Preserve file ACLs and back up configuration and key material separately from Git. Verify that the intended Windows identity can recover DPAPI-protected material. Plan to re-provision secrets through an approved channel when changing host or service account. |
| Browser drafts | Keep needed drafts by committing them or downloading them from **Local drafts** before changing devices, browser profiles, or origins. Draft downloads are a manual recovery reference. The restored server and database do not restore IndexedDB. |

Portable Project Templates reconstruct the project skeleton. Use a recovery set for application data, writable uploads, credentials, permissions, logs, backups, and device-local drafts.

For a complete drill, restore the set in an isolated Jali installation, with published traffic disconnected. Verify sign-in, project membership, matching Stage and Production artifacts, and connectivity to the expected databases. Revoke restored sessions before serving users. Record the actual elapsed time and anything missing from the recovery set.

## Drafts on shared devices

Signing out clears the active session and the in-memory editor context. Saved drafts remain in IndexedDB for the same browser profile and origin. Workbench scopes draft access by account, project, permissions, and source version. Use separate browser profiles on shared machines. After exporting work you need, discard the draft or clear that site's browser data before handing over the profile.

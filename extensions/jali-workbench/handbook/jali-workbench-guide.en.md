# Workbench Guide

Use this guide to find a screen, understand what it changes, and check which permissions it requires. The Jali Ecosystem handbook also includes API examples for Pages, Web Services, and Java helpers.

## Getting started

1. Open the management address on the machine running Jali. The usual address is `http://127.0.0.1:9090/`. If the owner changed the management port, use the configured port.
2. If the installer opens, the local owner connects the System Database, applies the bundled migrations, and creates the local administrator. Use a dedicated System Database and retain private database settings outside the source tree.
3. Sign in with your Jali account. If Jali issued a temporary password, set a new one before opening project tools.
4. Select a project in the sidebar. Check its name and environment before opening a file, running SQL, or promoting a release.
5. Use the language switch in the header to change between English and Persian. Interface preferences that are saved by the browser apply to that profile.

## Finding your way around

| Area | How to use it |
| --- | --- |
| Header menus | Open File, Edit, View, Go, Run, or Help. A command may need a selected project or editor. |
| Activity bar | Use the icons for the Explorer, Search, Version Control, Stage and Production, Web Services, and Documentation. Hover or focus an icon to read its name. |
| Sidebar | Open the project selector, expand the relevant section group, and choose a screen. The visible links reflect your current project access. |
| Command Center | Search for a command or workspace item. Check the project and item type in the results before opening it. |
| Account menu | Check the signed-in identity, change your password, or sign out. |
| Status area | Check the selected project, current view, and sign-in status. Use Servers, Connections, or the service test when you need to verify a specific destination. |

### Documentation and Search

**Jali Ecosystem** explains the tools and terminology shared by all projects. Use its contents or search box to jump to a topic. **Project Documentation** builds a read-only description of the selected project from its visible database metadata and artifact history. It shows schemas, source purpose, versions, and dependencies. Refresh it after relevant changes.

**Search** finds visible workspace items such as Pages, SQL objects, source files, and documentation. A match points to an item. Its screen still checks your project access.

## Dashboard and Projects

**Dashboard** summarizes the selected project and links to its areas. Start here when switching projects. Check which project is selected and whether you mean to use Stage or Production.

**Projects** lists the projects available to your identity. Opening a project makes it the active workspace. The owner can create a project by providing its identifier and environment settings. SQL Server must permit the required provisioning operation. If a project is archived, the existing databases are preserved. Review the target and confirmation before archiving.

**Project Templates** lets the local administrator package the supported versioned structure of a project for reuse. Export from the intended project and inspect the package before sharing it. Import a trusted template into a new project with separate environment locations. A Jali template is a starting point for structure and artifacts. Plan data backup, identity transfer, and configuration separately.

## Working in Stage and Production

**Stage** is where you edit, activate, and test a version. The Stage preview follows the active committed versions. **Production** serves the separately promoted artifacts.

1. Open the existing artifact or create one of the appropriate type in Stage.
2. Review its purpose and dependencies. Make the change in the matching editor.
3. Commit with a short change summary and a purpose that explains the result. Jali records an artifact version and the dependency versions it uses.
4. Verify the active Stage version with the expected project user permissions.
5. In **Stage / Production**, choose the relevant artifact group, review differences and dependency warnings, and select the intended version. A user with the Production deployment grant can approve the promotion from Workbench.
6. Refresh and check the Production version, deployment history, and the actual Production route.

A promotion may apply supported schema definitions to the Production database. Table rows remain in their own environment. Project Git history, Jali artifact history, and Production promotion are separate workflows.

## Database

| View | Use |
| --- | --- |
| Object Explorer | Browse schemas, tables, views, procedures, and functions. Inspect columns, definitions, and dependencies. |
| Data grid | Browse rows in the selected database. Stage editing requires database write permission and a suitable table. Confirm the key and environment before saving a row. |
| Query Editor | Use a read-only query to inspect results. If you have access to Stage design operations, review the statement and scope before saving a database change. |
| Connections | Check the database and environment shown for the current project. |
| SQL History | Review database statements and changes according to your access. Use the project and environment labels to interpret earlier work. |

Start with a small read-only query, such as `SELECT 1 AS ready;`, to check the selected database. Keep parameters separate from SQL text when handling input in a project service. Use Stage for development changes. Treat Production database browsing as read-only.

## UI Builder

**Pages** contain HTML, CSS, and JavaScript for routes. A Page can be assigned a project context and can require a project user token or an authorization hook. Test both permitted and denied users in Stage before committing.

**Components** contain reusable source and assets. Use the source tree to open the correct file. Review dependency versions before changing a shared component. If a Page or Component provides an **Access code**, that project-level code is evaluated by the project authorization workflow. Workbench sign-in, project access codes, and MCP credentials serve different purposes.

Use the editor's available suggestion, indentation, and history commands. A committed version is the reliable record of a change. If your installed Workbench offers browser-local drafts, commit or download any important draft before changing browser profile or clearing its data.

## Web Services

- **Easy Web Services** expose a project operation built around a Stage stored procedure. Choose the method, path, input names and types, and authentication setting. Verify how the current environment maps the service.
- **Java Modules** implement a custom endpoint or request hook. Keep callers' data in the request context, declare inputs, and bind SQL parameters. Hook decisions determine whether a project request or page element is allowed.
- **Test** runs the selected service in Stage. Supply known test inputs and use a test project credential when a token is required. Inspect the status and result before making the endpoint available in Production.

Give versioned Java source and its dependencies a maintainer review. Project Java runs inside Jali's process in the base Workbench. Treat it as trusted code and use a dedicated environment for reviewing third-party material.

## Custom Packages & Libs

Use this area for reusable Java packages, JavaScript modules, and CSS. Keep each package focused and versioned. Select the dependency from the consuming Page, Component, or Java Module, then commit and test. Jali records the version selected by the consumer. Upgrading a library requires reviewing and updating the references that use it.

## Version Control

Use **Versions** to inspect immutable snapshots and identify the active version. Use **Dependencies** to see exact pinned versions and review which artifacts are affected by a change. Use **Code** to compare or inspect the stored source. When Jali flags a dirty or blocked dependency, inspect the relevant versions and test the change in Stage before proceeding.

Use Jali commits to track artifacts in Jali. Use your separate Git checkout and hosting account when the task calls for publishing changes to Jali's own source repository.

## File Explorer

Use the tree, breadcrumb, and file view to locate project files. Select a file to read or download it within your permissions. Use the project's `writable/` folder for permitted uploads, folders, renames, and deletions. Edit a versioned Page, Component, Web Service, or library through its own tool to keep history intact. Paths in the Workbench are project paths. They resolve within the selected project and environment.

## Users & Access

The local administrator manages the developer accounts. Developers receive access per project.

- **Developer accounts** lets the owner create users, edit account information, reset a password, deactivate an account, and review a user's projects. A password reset can require a change at the next sign-in.
- **Reusable role templates** groups common permissions. Built-in roles are read-only. The owner can define a custom template for repeated work.
- **Project access** applies a specific set of grants for a developer and project. Review the effective read, write, database, file, and deployment permissions. Assign each permission only where it is needed.

If access is missing, confirm the project, membership, and required permission with the owner. If an action is available only to the owner, use the owner account on the local machine.

## Security

| Topic | What it means |
| --- | --- |
| Authentication | Proves which person is signing in to Workbench. Project Pages and Web Services use the project's own token or authorization rules. |
| Authorization | Checks whether the authenticated account may perform an action. A project grant can permit a read while keeping every write or deployment restricted. |
| Rate limits | Slow down repeated login attempts. If Jali returns `429`, use the retry delay before trying again. The owner manages login thresholds in Engine Settings. |
| IP policy | Filters login attempts using the connection address. The owner uses the Workbench locally. Keep the management listener on loopback. |
| Session policy | Sets the lifetime for newly issued sessions. Sign out on shared machines. Cookies marked HttpOnly and SameSite limit how a browser uses the session. |
| Audit and logs | Diagnostic Server Logs can help explain startup, SQL, listener, or request problems. An audit trail records who requested a sensitive action and its result. A control marked planned or API pending requires a separate implementation. |
| TLS / HTTPS | TLS protects traffic between a client and server. Keep management local. Review the actual listener and network exposure before allowing people to connect to a published application. |

The Workbench browser policy restricts scripts, framing, and other content. Management writes check the browser origin. CORS defines whether a browser can read a response from a different origin. Published service authentication still applies independently. Use Engine Settings for the live login and session controls. Controls labeled planned or API pending are information about future work.

For routine maintenance, use distinct long passwords and limited project grants. Keep SQL passwords, session cookies, user tokens, and MCP policy credentials in approved private storage. Keep them out of URLs, project source, exported templates, and screenshots. Compare the installed controls with your deployment requirements before wider use.

### Additional controls in hardened builds

| Control | How to use it |
| --- | --- |
| Account Security | The local owner can enroll a time-based authenticator. Save the one-use recovery codes offline. Use Sessions to revoke a session you do not recognize. Idle and absolute expiry require sign-in again. |
| Fresh verification | Changes to grants, important settings, manual backups and Production promotion may ask you to reauthenticate. Review the action and its target before approving. Re-open the action if its verification expires. |
| Request checks and cooldowns | The engine limits request sizes and repeated traffic. For a 429 response, wait for the indicated time before retrying. Repeated sign-in failures can result in a cooldown for the direct network peer. |
| Browser and Web Service boundaries | Workbench cookies are protected from script access. Keep the management listener on loopback. Add complete trusted origins to the published-service CORS list and separately require any service identity and permissions. |
| Security Audit | Filter by time, category, or outcome. Use the correlation ID to match steps in an operation. Server Logs are for engine diagnostics. Set audit retention to match your obligations. |
| SQL credential protection and access | Windows DPAPI protects the stored SQL password in the private Jali home. Use dedicated SQL identities where configured. Bind query values as parameters. Give Stage SQL execution only to developers who need it. |
| Java trust | Review the exact version and its pinned packages before approving custom Java for an environment. Approved Java in the hardened local engine runs in its process. Give Java authoring and approval only to trusted users. |

### Database Backup

If the hardened engine exposes **Database Backup** under Settings, configure a private folder that the SQL Server service can write to. Set the schedule interval and the time to retain old managed backups. Use **Run backup now** for a manual System Database backup and check the recorded result. Verify recovery with a separate restore database. Also plan recovery for project databases, artifact files, private configuration, and browser-local drafts.

## Servers and Server Logs

**Servers** shows the management address, the selected Stage preview path, and the Production listener configured for that project. A configured address is a starting point for diagnosing a connection. Open the intended route or check listener startup in the logs to verify service availability. Use a unique Production port. Review its bind address before running anything on a shared network.

**Server Logs** provides diagnostic entries for authorized administrators. Use the filters to narrow down the period, severity, or message you need. Match the time and project to your action. Redact or omit sensitive values before sharing an excerpt. If an audit view is available in the installed release, use it for access, configuration, and publication events.

## Jali Engine Settings

| Tab | What to check |
| --- | --- |
| General | Find the management port and current bind address. Save an allowed port, restart if requested, and reconnect to the new local address. |
| Appearance | Configure the available theme, accent, font size, and sidebar placement for your browser. |
| Network & Ports | Review Production binding, port ownership, and allowed login address settings. Restart after a listener change when indicated. |
| Security | Review session lifetime and login rate settings. Changing session lifetime applies to newly issued sessions. |
| Storage | Review installation storage and server log retention. Plan database backups according to the SQL Server environment. |
| Localization | Choose the language and use right-to-left layout for Persian. |
| About | Identify the installed product or build information before asking for support. |

Check the save result. A label such as **Restart required** means the new value is saved and the running service still uses its startup value. Keep a database backup and the private installation configuration in a recovery plan. Test restoration into a disposable environment before relying on the plan.

## MCP and client access

The Model Context Protocol connects a compatible assistant to a directory of Jali tools. The Jali MCP module runs locally over standard input and output (stdio) and calls the existing Jali management APIs. The Jali account still needs the relevant Workbench permission.

### What the tool directory covers

| Area | Examples |
| --- | --- |
| Account and setup | Check the signed-in identity and installation state. |
| Projects and access | Review selected project details, the account's project permissions, and authorized role or membership information. |
| Database | Review object structure and inspect a bounded set of permitted application table rows. |
| Code and Version Control | Inspect artifacts, source text, version history, and pinned dependencies. |
| Web Services | Inspect endpoint and procedure metadata. |
| File Explorer | List and read permitted draft files. A separately enabled draft tool can save a new text file in `writable/mcp-drafts/`. |
| Stage and Production | Review deployment records and prepare exact Stage version details for a human to review before promotion. |
| Security, settings, logs, and help | Review the available settings or health information and open the handbook. |

Use Workbench for changing accounts, privileges, engine settings, and promoting a release. Execute database changes in the authorized Stage editor. Publish changes to Jali itself through your normal Git review workflow.

### Create a private policy profile

Start the module with a private folder and a file named for the client profile. For example, the `reviewer` profile comes from `reviewer.json` in the folder supplied to `--policy-dir`. Apply the folder's operating system permissions before storing the profile. Give each client or workload its own profile and Jali identity.

```json
{
  "baseUrl": "http://127.0.0.1:9090",
  "sessionTokenEnv": "JALI_MCP_SESSION",
  "allowedTools": [],
  "deniedTools": [],
  "allowedProjects": [],
  "allowWrites": false
}
```

1. Set `baseUrl` to the numeric IPv4 loopback address and actual Jali management port.
2. Set `sessionTokenEnv` to the name of the environment variable holding the authorized local Jali session token. Inject the credential through your approved private credential mechanism.
3. Add the exact tool names needed for this profile to `allowedTools`. The default is an empty directory. Add an explicit name to `deniedTools` to override an allow entry.
4. Add the exact project codes to `allowedProjects`. The default grants no project scope. Use the Jali account's own grants to enforce a second layer of access control.
5. Keep `allowWrites` false for review profiles. A write requires this flag, its own tool allow entry, the selected project scope, and the relevant Jali permission.
6. Start the client and check the tool directory it discovers before giving it a task. To revoke a capability, stop the bridge, update the policy file, and restart it. Use Jali session expiry or revocation when you also need to remove the underlying session.

Keep the raw token out of policy files, command arguments, source, prompts, and shared terminal logs. A client that can call a remote model may transfer tool results to that model. Choose the least project access needed for the task and apply your organization's data-sharing policy.

### Connect a client

Use a client version that supports MCP over stdio. In its MCP configuration, set the command to `java` and supply the following arguments with absolute paths suitable for that machine.

```text
-jar
<checkout>/extensions/jali-mcp/target/jali-mcp.jar
--policy-dir
<private-directory>
--profile
reviewer
```

Set up the configured environment variable within the launched process using the client's local credential mechanism. Enable the approved project and tool names in the private policy before connecting.

On Windows, the optional client launcher prompts for a dedicated Jali developer account and gives its session to the chosen client process. It signs out that session when the client exits. Configure the MCP server in the client before running the launcher.

```powershell
pwsh -File .\extensions\jali-mcp\Start-JaliMcpClient.ps1 -Client codex
```

Use `claude` or `qwen` for the corresponding client. Custom `sessionTokenEnv` names start with `JALI_MCP_` and must match the name passed to the launcher.

| Client | Where to configure it |
| --- | --- |
| Codex | Run `codex mcp add jali --` followed by the `java` command and its arguments. |
| Claude Code | Run `claude mcp add --transport stdio jali --` followed by the `java` command and its arguments. Keep machine-specific paths and credentials in a private scope. |
| Qwen Code | Register a local command in the host's MCP server settings. Confirm that your Qwen Code version supports stdio and process environment configuration. |
| DeepSeek | Select a host that supports both the DeepSeek model and MCP stdio servers. Register the same local command in that host. |

The model decides when to request a tool call. The host starts the local command, displays tool results, and manages approvals. Check the host's privacy and approval settings before connecting a project.

## Troubleshooting

| What you see | What to try |
| --- | --- |
| Workbench does not load | Check that Jali is running on the local machine and confirm its management port. |
| Section is missing or an action is denied | Select the right project and confirm your current grants. Account administration requires the owner. |
| Sign-in is throttled | Wait for the indicated retry delay, confirm your account and keyboard layout, and try again once. |
| Production still serves an earlier version | Review the promotion record and compare the exact Stage and Production artifact versions. |
| SQL results look wrong | Check Connections, the environment label, and the statement before trying a write. |
| Service cannot find an input or a package | Match the declared input name and type. Verify that the selected version contains the expected dependency. |
| A setting saved but still looks old | Check whether the setting requires restart and whether you are connected to the intended listener. |
| An MCP tool is missing or denied | Confirm the client's policy and the Jali account's project access. Reconnect after an authorized policy change. |

# Jali Web Ecosystem

**A self-hosted development, database, version-control and deployment workbench.**

Jali brings project development and Stage-to-Production management into one Java application. It provides a local management panel, project workspaces, SQL Server tooling, versioned UI and backend artifacts, Web Services, Java Modules, file management, documentation and controlled Production promotion.

> **Project status:** Jali is under active development. This README describes the current source baseline; it is not a guarantee that every item in the broader design roadmap is production-ready. Build and test against a disposable SQL Server environment before using Jali for important workloads.

---

## Contents

- [What Jali provides](#what-jali-provides)
- [Architecture](#architecture)
- [Technology stack](#technology-stack)
- [Requirements](#requirements)
- [Build and run](#build-and-run)
- [First-time setup](#first-time-setup)
- [Core development workflow](#core-development-workflow)
- [Jali helper libraries](#jali-helper-libraries)
- [Project templates](#project-templates)
- [Security model](#security-model)
- [Repository structure](#repository-structure)
- [Development notes](#development-notes)
- [Known limitations](#known-limitations)

## What Jali provides

### Project and environment management

- Multiple projects managed from one Workbench.
- Project-specific directories, contexts, artifact histories and database connections.
- Separate Stage and Production environments.
- Separate project databases: normally `<projectCode>DB` for Production and `stage_<projectCode>DB` for Stage.
- Configurable project ports and URL contexts. Different projects can share a listener port when their contexts do not collide.

### Version control and deployment

- Immutable, versioned artifacts stored on disk.
- Commit metadata including author, timestamp, message and required purpose.
- Version history and active Stage version selection.
- Dependency pins between artifacts and review states for changed or missing dependencies.
- Explicit Stage-to-Production promotion and deployment history.
- Production artifact replacement by the promoted version; Stage commits do not automatically change Production.

JaliVC covers the artifact types supported by the current source, including Pages, Components, SQL objects, Easy Web Services, Java Modules and shared source libraries.

### Database workbench

- SQL Server schema and object browsing.
- Table and column metadata inspection.
- Stage-oriented table design and structural changes.
- SQL execution and table data-grid operations.
- Versioned definitions for supported database objects.
- Read-only Production database inspection in the Workbench.

The System Database stores Jali's management data, identities and project metadata. Each project has its own Stage and Production application databases.

### UI development

- Page and reusable Component authoring.
- HTML, CSS and JavaScript source files.
- Browser-local drafts before commit.
- Versioned commits and Stage activation.
- JaliTML custom component tags, with declared parameters expanded by the runtime.

### Web Services and Java modules

- Declarative Easy Web Services that map HTTP request inputs to stored procedures.
- Request validation and JSON responses.
- Stage Web Service testing.
- Java Modules and project-scoped Java Packages.
- Request-scoped `JaliContext` and the `JaliModule` base class.
- Dependency tracking for Web Services and the procedure versions they use.

### Files and helper libraries

- Project File Explorer for the user-managed `writable/` area.
- Upload, download, read, create, update and delete operations within the writable boundary.
- Java `io.jali.utils.JaliUtils` helpers for request context, parameterized database access and writable files.
- Browser `JaliUtils` for generated Web Service callers, lightweight local storage, API calls and file operations.
- Automatic browser helper injection for project pages and components.

### Documentation and administration

- English and Persian developer handbooks.
- Project documentation generated from artifact purposes, commit history, dependencies and database metadata.
- Workspace search and command/navigation search.
- Appearance preferences: dark/light mode, accent colors, font scale, language and navigation position.
- Installation-level server settings.
- Server system-log viewer for startup records, messages and captured exceptions.
- Stage and Production project logs/audit views.

### Project templates

- Export a project template from Stage or Production.
- Import a template as a new project with fresh database environments.
- Preserve supported artifact source, version provenance, commit metadata and supported database schema definitions.
- Exclude live database rows, credentials, connection strings, user accounts, permissions, environment secrets, writable uploads, logs and runtime state.

Template import restores supported schema definitions, not arbitrary database contents or every possible SQL Server object type. Review the [known limitations](#known-limitations) before relying on templates for migrations.

## Architecture

Jali is a modular Java application packaged as an executable shaded JAR. Its subsystems share one Core lifecycle and HTTP transport. The Workbench is served as static HTML, CSS and JavaScript resources; backend APIs are implemented by Java subsystems.

```text
                      Developer browser
                             |
                             | HTTP / HTTPS
                             v
                Jali management panel (default :9090)
                             |
             +---------------+----------------+
             |               |                |
          Core / HTTP    Workbench UI     Management APIs
             |                                |
             +----------------+---------------+
                              |
                 +------------+------------+
                 |                         |
          Jali home directory          Microsoft SQL Server
          - config                     - Jali System Database
          - logs                       - <projectCode>DB
          - projects                   - stage_<projectCode>DB
          - artifact versions
          - writable files
                 |
          Project Stage / Production listeners
```

### Source of truth

- **Project artifact files and immutable version directories** hold committed source and artifact metadata.
- **The System Database** holds user identities, sessions, permissions, project records, audit data and searchable/version indexes.
- **Project databases** hold the application's own data, separated between Stage and Production.
- **Local configuration files** hold installation settings and the local main administrator configuration.

The default Jali home directory is `./jali-home`. It can be changed with `--home`.

## Technology stack

| Area | Technology |
|---|---|
| Backend | Java 17+ |
| Build | Apache Maven |
| HTTP transport | JDK HTTP/HTTPS server APIs |
| Database | Microsoft SQL Server |
| Database access | JDBC, Microsoft JDBC Driver, HikariCP |
| JSON | Jackson |
| Frontend | HTML, CSS and JavaScript |
| Runtime packaging | Maven Shade Plugin; executable `jali.jar` |

The current Maven build targets Java 17. SQL syntax and database migrations are SQL Server/T-SQL-specific.

## Requirements

- Java Development Kit (JDK) 17 or newer.
- Apache Maven.
- A reachable Microsoft SQL Server instance.
- A dedicated SQL Server database for Jali's system metadata (commonly named `JaliSystemDB`).
- A SQL Server login with permission to connect to the System Database and apply Jali's migrations. Project provisioning also requires the permissions needed to create and configure project databases.
- An available local management port. The default is `9090`.

The management panel binds to loopback by default. Production project listeners use their configured bind address and ports; configure network access intentionally.

## Build and run

Clone the repository, enter its root directory, and build the executable JAR:

```bash
git clone <repository-url>
cd <repository-directory>
mvn clean package
```

The Maven Shade Plugin produces:

```text
target/jali.jar
```

Start Jali with its default home directory:

```bash
java -jar target/jali.jar
```

Or choose a specific home directory:

```bash
java -jar target/jali.jar --home /path/to/jali-home
```

Open the management panel locally:

```text
http://127.0.0.1:9090/
```

The port can be changed in the Jali settings. Run `java -jar target/jali.jar --help` to display the supported command-line options.

## First-time setup

The first-run installer is intentionally restricted to loopback access.

1. Start Jali and open the panel from the machine running the Jali process.
2. Provide the Microsoft SQL Server JDBC URL and credentials for the System Database.
3. Test and save the connection.
4. Review and apply the pending Jali System Database migrations. Migrations are **not** silently applied at application startup.
5. Create the local main administrator.
6. Complete installation and sign in.
7. Create database-backed developer users, then assign project memberships and permissions.
8. Create a project and configure its Stage/Production ports, contexts, root page and database settings.

The local main administrator is stored in Jali's local configuration and is loopback-only. Developer accounts are stored in the System Database. Do not share `jali-home/config/` or publish its contents.

## Core development workflow

Jali is designed around a Stage-first workflow:

1. Select a project in the Workbench.
2. Create or open a Page, Component, SQL object, Web Service, Java Module or shared library.
3. Edit the working draft. UI drafts are kept in the browser until committed.
4. Provide a commit message and a meaningful purpose explaining why the artifact exists.
5. Commit to create a new immutable version in the project's Stage history.
6. Test the active Stage version and inspect its dependency pins in JaliVC.
7. Resolve or explicitly review dependency alerts before promotion.
8. Promote the reviewed version to Production through the deployment workflow.
9. Review the Production migration/deployment log.

A Stage commit does not publish to Production. Production changes only through an explicit promotion/deployment operation.

## Jali helper libraries

### Browser-side JavaScript

Jali injects the browser helper library into rendered project pages and components. Active, enabled Web Services expose generated caller functions using the `call_<WebServiceName>` naming convention.

```javascript
// Call an enabled active Web Service.
const users = await call_GetUsers({ id: 12 });

// A lightweight browser-local table store.
const store = JaliUtils.dataStore;
store.createTable('pendingCart');
store.insert('pendingCart', { productId: 7, quantity: 2 });
const cart = store.select('pendingCart', { productId: 7 });

// Upload a file and use it in an image.
await JaliUtils.uploadFile(file, 'products/photo.png');
const imageSrc = JaliUtils.imageUrl('products/photo.png');
```

The browser data store uses `localStorage`. It is not SQL Server, is not shared between users or devices, and is intended for small client-side data such as carts, drafts and temporary selections. File paths passed to browser file helpers are relative to the project's `writable/` directory. The current upload limit is 16 MiB.

### Java Modules

User-authored Java Modules extend `JaliModule`, receive a request-scoped `JaliContext`, and implement `execute`.

```java
package io.jali.project.modules;

import io.jali.utils.JaliContext;
import io.jali.utils.JaliModule;
import io.jali.utils.JaliUtils;

public final class GetCustomer extends JaliModule {
    // The Workbench generates and manages the Query block.
    public static final String Query =
        "SELECT CustomerId, DisplayName FROM dbo.Customers WHERE CustomerId = #customerId";

    public GetCustomer(JaliContext context) {
        super(context);
    }

    @Override
    public Object execute(JaliContext context) throws Exception {
        return JaliUtils.runQuery(Query);
    }
}
```

Declare inputs through the Workbench. Use `#inputName` for declared Jali inputs and `?` for positional parameters supplied to `runQuery` or `runUpdate`. Do not concatenate request values into SQL strings. See the in-app **Jali Ecosystem** handbook for the full Java and JavaScript helper reference.

## Project templates

Use **Project Templates** to export the current Stage or Production project as a portable ZIP, or import a template as a new project.

Templates are intended to recreate a project's development/deployment skeleton—not clone live customer data or server secrets. They include supported versioned artifacts and supported schema definitions. They deliberately exclude database rows, writable uploads, user accounts, permissions, passwords, JDBC URLs, environment values, private keys, logs and backups.

Before sharing a template, review user-authored source code for secrets. Automated checks catch common credential patterns but cannot identify every possible secret or custom configuration value.

## Security model

- The management panel binds to `127.0.0.1` by default and the first-run installer accepts loopback requests only.
- The local main administrator is configuration-backed and local-only.
- Developer identities are database-backed and receive project-scoped permissions.
- Workbench sessions use opaque tokens stored as hashes; Jali does not use JWT for these sessions.
- Authentication and authorization are separate checks. Hiding a tab in the browser is not a security boundary; backend APIs enforce permissions.
- Stage and Production database connections are selected explicitly and remain separate.
- Writable file operations are confined to the project's writable area. Do not use absolute host paths from project code.
- Use prepared SQL parameters. Never concatenate request data into SQL.
- Configure HTTPS, allowed IPs, rate limits and CORS deliberately before exposing project services to a network.

Jali's project Production listeners are distinct from the local management panel. Do not expose the management port directly to the public Internet as a substitute for configuring a secure deployment.

### Request firewall and rate limits

- The request firewall validates the HTTP method, target, headers, framing and body before dispatch. JSON parsing rejects duplicate fields and trailing values. Management and published listeners have separate bounded worker pools and traffic budgets.
- `rateLimit.global.requestsPerMinute` defaults to 600 per direct peer in each traffic group. Sign-in uses the existing account limit and also starts an IP cooldown after repeated failures across accounts. A cooldown returns HTTP 429 with `Retry-After`. The default sign-in settings allow five failures per account and 15 per peer within five minutes.
- Peer identity comes from the network connection. Clients behind a reverse proxy share the proxy's request budget. Configure any client-level controls for proxied published traffic at that proxy.

### Protecting local SQL credentials

- On Windows, run Jali under the same Windows account each time. Jali uses that account's DPAPI profile to protect database passwords. `panel.properties` keeps a `jali-secret:dpapi-v1:` envelope. Windows PowerShell uses private pipes to call the operating-system provider. The password is never a command-line argument.
- On POSIX systems, supply a 32-byte AES key via the absolute path in `JALI_SECRET_KEY_FILE`. Provision this key through your OS service credential mechanism and keep it outside the Jali home and Git checkout. The key file must be a regular, non-symlink file with permissions `0400` or `0600`. For example, systemd can use `LoadCredentialEncrypted=jali-secret-key:/etc/credstore.encrypted/jali-secret-key.cred` and `Environment=JALI_SECRET_KEY_FILE=%d/jali-secret-key`. The credential payload must be 32 random binary bytes. Jali uses authenticated encryption and binds each protected value to its purpose.
- On startup, Jali confirms the configured System Database connection, protects legacy passwords, checks that the same provider can open the protected values, then atomically replaces the configuration. If validation or protection fails, startup stops and the existing configuration is left available for repair. A new installation verifies the connection before saving its protected password.
- Keep `jali-home/config` restricted to the service account. Keep an authorized way to recover or rotate the original SQL credentials alongside your recovery procedure. DPAPI envelopes require the originating Windows profile. POSIX envelopes require the separately managed credential key. Both must be available before reusing a protected configuration after migration. Historical backups made before migration may contain old plaintext values and require access controls or credential rotation.
- Non-loopback SQL endpoints require encryption and certificate validation. Use `encrypt=true;trustServerCertificate=false` with the matching server certificate in the JVM trust store, or use the driver's strict mode. The loopback setup can use a development self-signed certificate. Configure SQL credentials separately from the JDBC URL.

### Dedicated SQL Server identities

The default `sql.identity.mode=local-compatible` preserves existing loopback installations. For a hardened installation, put `sql.identity.mode=separated` in the private `jali-home/config/panel.properties` file. Configure `systemDb.user` and `systemDb.pass` for the System Database runtime login. This login needs access to the System Database metadata and application tables, including read access to the migration history.

Configure `sql.identity.migrations.username` and `sql.identity.migrations.password` for an account that can apply the bundled schema migrations and write their history in the System Database. When Jali manages database creation, configure `sql.identity.provisioning.username` and `sql.identity.provisioning.password` for a separate account allowed to create and initialize the new databases. Jali opens short-lived connections for these operations. Review the included migration scripts when granting permissions to the migration account.

Assign distinct logins and passwords to each project environment. Replace `MY_PROJECT` in the private property names with the project's uppercase code.

```properties
sql.identity.project.MY_PROJECT.databaseMode=preprovisioned
sql.identity.project.MY_PROJECT.stage.username=jali_my_project_stage
sql.identity.project.MY_PROJECT.stage.password=<provide privately>
sql.identity.project.MY_PROJECT.production.username=jali_my_project_production
sql.identity.project.MY_PROJECT.production.password=<provide privately>
```

With `preprovisioned`, the SQL administrator creates both databases and maps each login only into its own database before the project is created in Jali. Jali validates the destination and refuses project logins with broad server permissions. Give each login the database-local permissions its workflows need. The Stage editor and Production deployment both need to modify their assigned databases. The live Production runtime uses the Production connection. Template imports require fresh, managed databases.

With `managed`, the SQL administrator creates the dedicated logins before project creation. Jali uses the provisioning login to create the two databases, initializes their reserved `security` schema, and grants each mapped user database-local reader, writer, DDL, and execute privileges. Jali applies no server-wide grants. Restart Jali after updating the private identity settings.

## Repository structure

```text
.
├── pom.xml
└── src/
    └── main/
        ├── java/io/jali/
        │   ├── artifacts/       # Artifact storage, version control, dependencies
        │   ├── authentication/  # Login and opaque session tokens
        │   ├── authorization/   # Roles, memberships and permissions
        │   ├── config/          # Local configuration and settings API
        │   ├── core/            # Core lifecycle and subsystem registry
        │   ├── database/        # JDBC, migrations, SQL workbench and schema tools
        │   ├── deployments/     # Stage-to-Production deployment operations
        │   ├── http/            # Shared HTTP/HTTPS transport and routing
        │   ├── installation/    # First-run installer
        │   ├── logging/         # System and audit logging
        │   ├── projects/        # Projects, project files and templates
        │   ├── runtime/         # Stage and Production request runtime
        │   ├── utils/           # JaliUtils, JaliContext and JaliModule
        │   ├── web/             # Static resources and Workbench resources
        │   └── webservices/     # Easy Web Services and Java Module runtime
        └── resources/assets/
            ├── docs/            # English and Persian developer handbooks
            ├── jali/            # Browser-side JaliUtils
            └── workbench/      # Workbench application and styles
```

## Development notes

- `JaliApplication` registers subsystems in dependency order. New subsystems should follow the existing `Core.Subsystem` lifecycle and share the Core-managed configuration, database and HTTP infrastructure.
- Keep backend modules separated by responsibility. Avoid coupling Workbench presentation code to database implementation details.
- Treat committed artifact directories and applied database migrations as immutable history. Add a new version or migration instead of editing an old one.
- Keep user-authored code and generated helper behavior documented in the in-app developer handbook.
- Test changes against a disposable SQL Server database and a non-production project before using them on a live installation.

## Known limitations

- Jali currently targets Microsoft SQL Server and T-SQL; other database engines are not supported by the current database layer.
- Project-template import restores supported versioned schema definitions. It does not import table data, and unsupported SQL Server objects or arbitrary SQL Editor scripts may require explicit migration work.
- Template secret scanning catches common patterns but is not a substitute for manual review before distributing an archive.
- The browser data store is local browser storage, not a transactional server database.
- Some configuration changes require a Jali restart before the running listener or subsystem uses the new value.

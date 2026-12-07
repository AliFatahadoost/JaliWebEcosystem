# Jali Ecosystem — Developer Handbook

> This handbook describes the current Jali implementation represented by this source tree. It is an engineering guide, not a promise that every planned subsystem is already shipped. The Workbench's Documentation tab is also the in-app reference for new developers.

## 1. What Jali is

Jali is a self-hosted application development and release workbench. It combines a management panel, project workspaces, database tooling, versioned UI artifacts, Web Services, Java modules, Stage execution, and controlled Production promotion.

A developer normally works in one selected project. Project-scoped screens and APIs operate only on that project. The main administrator can manage the whole installation; developer accounts receive project-scoped permissions.

### Core concepts

- **Jali home**: the installation directory containing configuration, logs, project directories and runtime data.
- **Management panel**: the local control plane. It is a Java HTTP application and serves the Workbench UI and protected management APIs.
- **Project**: an isolated application with its own code/artifacts, Stage database and Production database.
- **Stage**: the development environment. Commits and active-version changes are reflected here.
- **Production**: the deployed environment. It changes only through an explicit promotion/deployment workflow.
- **Artifact**: a versioned item such as a Page, Component, Table, Procedure, View, Easy Web Service, Java Module, Java Package, JavaScript library or CSS library.
- **Version**: an immutable snapshot of an artifact's files and metadata. A new commit creates another version; it does not overwrite the old one.
- **ACTIVE version**: the version currently selected for Stage for an artifact.
- **Purpose**: the required explanation of why an artifact exists and what it is responsible for.
- **Commit message**: the concise description of what changed in a particular version.
- **Dependency**: a pinned reference from one artifact version to another artifact version, for example a Page using a Component or an Easy Web Service using a stored Procedure.

## 2. First-time setup and sign-in

1. Start the Jali application with its configured home directory. The default management port is `9090`.
2. Open the management panel from the same machine using `http://127.0.0.1:9090/` (or the configured local port).
3. Connect the System Database in the installer. This is the Jali control-plane database; it is not the database of an application project.
4. Review and apply registered System Database migrations from the installer.
5. Create the local main administrator. The administrator credentials are stored in the local configuration files, not as a developer row in SQL Server.
6. Sign in. Create developer accounts and configure their project memberships and permissions from Users & Access.

The local administrator is restricted to loopback connections. A developer account is a separate database-backed identity. Do not copy the administrator password or database credentials into project code, browser storage or commit metadata.

## 3. Projects and environments

A project owns its contexts, directories, artifact history and databases. The project selector changes the active project for the Workbench.

### Stage and Production separation

- Development edits and commits target Stage.
- Stage uses the Stage database (normally `stage_<project>DB`).
- Production uses the Production database (normally `<project>DB`).
- Reading Production data is not the same as promoting code or applying a schema release.
- A developer should test the active Stage version before asking an administrator or deployment-authorized user to promote it.

### Contexts and paths

Jali resolves a request against the configured project context and environment. Use the context path shown in the Projects screen; do not hard-code an IP address or machine-specific port into reusable project code. Helpers such as `JaliUtils.imageUrl()` and `JaliUtils.getInfoFromApi()` are designed to work relative to the current project context.

## 4. Users, permissions and safe development

Jali uses opaque session tokens stored and validated by the server; it does not use JWTs for Workbench sessions. The browser receives a protected cookie. Authentication answers **who is signed in**. Authorization answers **which project and which action that identity may use**.

Project permissions are checked by the server APIs. Hiding a tab in the browser is only a usability measure; it is not a security boundary. A user who can read a project must not automatically be assumed to have write, execute, promote, user-management or source-code permissions.

Typical permission areas include database read/write/execute, component/page read/write, Web Service read/write, version-control metadata/source access, deployment/promotion and file read/write. Always handle `401` (no valid session) and `403` (the signed-in identity lacks permission) in API callers.

## 5. Artifact lifecycle and JaliVC

### Create → edit → commit → activate → promote

1. Create an artifact in its owning Workbench module.
2. Edit the working draft. Drafts are local to the browser/editor until committed.
3. Supply a commit message and a meaningful purpose. A commit without either should be treated as incomplete documentation.
4. Commit creates a new immutable version with author, timestamp, message, purpose, file list and dependency metadata.
5. The new committed version becomes the Stage ACTIVE version unless the operation explicitly selects another version later.
6. Inspect JaliVC history and dependencies. A version can be activated in Stage without changing Production.
7. Promote only after reviewing dependency alerts and verifying the Stage behavior.

### Why old versions remain

Historical versions make it possible to review the exact code that was committed, identify the person and reason for a change, compare changes and restore an earlier Stage version. Never modify a version folder manually. Treat committed version directories as immutable.

### Dependency alerts

A dependency edge records the version used when the dependent artifact was committed. When the target changes or disappears, JaliVC can mark the dependent artifact as dirty or blocked. This is a review alert, not an automatic assertion that the code is broken. Read the pinned version, the current version and the impact before acknowledging or updating the dependency. A blocked or unresolved artifact must not be promoted.

## 6. Database module

The Database module is connected to the selected project's database. Development operations are directed to Stage. Production database inspection is read-only in the Workbench.

### Schemas and objects

A schema is a namespace for SQL objects. Under a schema, Jali can show Tables, Views, Procedures and Functions. Use the schema/object explorer to inspect the live database metadata. For Tables and Views, the metadata endpoint reports column order, data type, maximum byte length, precision, scale, nullability, identity status and default definition.

### Data grid and SQL workbench

The table data grid is for examining and changing Stage rows through guarded operations. A table needs a stable key (normally a primary key) before safe inline update/delete is possible. Use the SQL Workbench for SQL statements and structural changes. Review the target database/environment indicator before running any statement.

Do not assume every `INSERT`, `UPDATE` or `DELETE` is a schema change. Data changes and schema/object definition changes have different versioning/audit behavior. Do not use the SQL Workbench to bypass permissions or to write to Production.

### Versioned SQL objects

Table and other supported SQL definitions can be committed as versioned artifacts. A committed definition records its source and purpose. Stored Procedures referenced by Web Services should be committed before those Web Services are configured to depend on them.

## 7. Pages and Components

The UI Builder contains Pages and reusable Components. A Page or Component version is a folder containing one HTML entry point and any associated CSS and JavaScript files. Use the built-in editor or the configured editor integration to edit source.

- HTML defines structure and Jali component tags.
- CSS defines presentation.
- JavaScript defines browser behavior.
- A browser draft is not a committed Stage version until Commit succeeds.
- Components should have a clear tag name, declared inputs and a documented purpose.

### JaliTML custom components

A Component can declare a custom tag, whether it is self-closing, parameters, required/optional status and defaults. The component's HTML uses parameter tokens such as `#src` or `#color`. A Page uses the custom tag with the declared parameter values. Jali expands the component when rendering Stage and compiles/expands it for the Production artifact, so the browser receives ordinary HTML rather than an unresolved Jali component declaration.

Keep component templates small, validate required values, and avoid using untrusted input as raw HTML. CSS and JavaScript imports should point to the correct file types.

## 8. Easy Web Services

Easy Web Services expose a declarative REST endpoint without requiring a Java class. The configuration describes:

- the HTTP method (GET, POST, PUT, PATCH or DELETE),
- the path/context of the endpoint,
- each request input's name, type, source (URL, BODY or DEFAULT), and required/default behavior,
- the stored Procedure that executes the business logic,
- whether the configured authentication hook must authorize the request.

The Web Service maps declared request inputs to the Procedure's declared parameters. The runtime validates the incoming request. An invalid request receives a `400` response with an error payload describing the expected input contract. A successful Procedure call returns the first result set as JSON (an array of objects).

The Web Service pins the Procedure version used by that service version. If the Procedure changes or is removed, review the dependency alert, update/retest the endpoint mapping and commit a new Web Service version when appropriate.

### Testing

Use the Web Services test panel against Stage. Supply the declared inputs, choose the authentication test setting, run the endpoint and inspect the response and execution details. A test does not publish the service to Production.

## 9. Java Modules and custom Java Packages

A Java Module is a user-authored Java class executed by Jali for a request. It extends `JaliModule` and implements `execute(JaliContext context)`. The runtime supplies the request-scoped context and inherited final fields:

- `JALI_CONTEXT`: the request context.
- `REQUEST_TOKEN`: the session token from the incoming request (empty when the request has no token).

The source editor/runtime supplies the required Jali imports and validates the module structure at commit time. Do not remove the required base-class contract. Java Modules should call `JaliUtils` rather than opening arbitrary database connections or writing directly to the host filesystem.

Custom Java Packages are project-scoped, versioned Java source libraries that Modules or hooks can import. Keep package declarations aligned with the package directory structure. Pin package versions through the module configuration rather than depending on whichever uncommitted source happens to be present.

### Required Java Module shape

The editor provides the required imports and class skeleton. The class name must match the Module name, the constructor must pass its `JaliContext` to `super(context)`, and `execute` is the runtime entry point. The inherited `REQUEST_TOKEN` and `JALI_CONTEXT` fields are final and request-scoped. A minimal shape is:

```java
package io.jali.project.modules;

import io.jali.utils.JaliContext;
import io.jali.utils.JaliModule;
import io.jali.utils.JaliUtils;

public final class GetCustomer extends JaliModule {
    // >>> JALI:GENERATED QUERY - DO NOT EDIT
    public static final String Query = "SELECT CustomerId, DisplayName FROM dbo.Customers WHERE CustomerId = #customerId";
    // <<< JALI:GENERATED QUERY

    public GetCustomer(JaliContext context) {
        super(context);
    }

    @Override
    public Object execute(JaliContext context) throws Exception {
        int customerId = context.inputInt("customerId");
        return JaliUtils.runQuery(Query);
    }
}
```

The `customerId` input must first be declared in the Module's input panel. The UI-generated Query block is a read-only contract: change the SQL in the UI query field rather than editing the generated block. The validator rejects removal of required imports/class structure and unsafe SQL construction.

### `JaliContext` request methods

`JaliContext` is provided to `execute`; it is not a long-lived application object. Its public request-facing methods are:

| Method | Purpose |
|---|---|
| `projectCode()` / `environment()` | Current project code and `STAGE` or `PRODUCTION`. |
| `requestMethod()` / `requestPath()` | HTTP method and endpoint path. |
| `requestToken()` | Caller token for the current request; prefer the inherited `REQUEST_TOKEN` field when convenient. |
| `hookName()` | Name of the hook being executed, when the request is a hook. |
| `input(name)` | Declared input as an object. |
| `inputString(name)` / `inputInt(name)` / `inputLong(name)` / `inputBoolean(name)` | Read a declared input as the specified Java type. A missing or malformed numeric value can throw a conversion exception. |
| `inputs()` | Read-only map of declared, validated inputs. |
| `body()` | Read-only JSON request body map. |
| `urlParameters()` | Read-only URL query map; each key maps to a list of values. |
| `rawBody()` | Copy of raw request bytes, useful for a binary upload endpoint. |
| `pageContext()` | Current page context for a page hook. |
| `applicationBasePath()` | Context-aware base path of the current application. |
| `pageHtml()` / `setPageHtml(html)` | Read or replace the HTML during a page authorization hook. |
| `disableElement(accessCode)` / `disabledAccessCodes()` | Mark an access-code element to be filtered from the current page response and inspect the codes marked in this request. |

`database()` and `writableDirectory()` are engine-internal package methods, not public user-module APIs. Use `JaliUtils.runQuery` / `runUpdate` and the writable file helpers instead. Do not retain a `JaliContext` or token in static fields or background jobs.

### Parameterized SQL rule

Use SQL placeholders, never string concatenation with values received from a request. `#inputName` is a declared named input placeholder. `?` is a positional placeholder supplied as a method argument. Jali binds values through a JDBC PreparedStatement path.

```java
String sql = "SELECT id, displayName FROM dbo.Users WHERE id = #id";
return JaliUtils.runQuery(sql);
```

```java
String sql = "UPDATE dbo.Users SET lastSeenAt = ? WHERE id = #id";
int updated = JaliUtils.runUpdate(sql, JaliUtils.now());
```

The declared `id` input is bound from the current `JaliContext`. Do not build SQL with `"..." + context.inputString("id") + "..."`. Never pass a request value directly into executable SQL text.

## 10. Java `JaliUtils` reference

Import: `io.jali.utils.JaliUtils`. The runtime binds a request-scoped context while a Module executes. Calling request-specific helpers outside an active Module/hook context is invalid.

### Request and endpoint helpers

| Method | Purpose |
|---|---|
| `bind(context)` | Engine-internal request scope that binds a `JaliContext` to the current thread and returns a closeable scope that clears/restores it. User modules should not call it. |
| `createEndpoint(method, path)` | Validates and returns a declarative endpoint descriptor. Route registration is still controlled by the Web Services panel. |
| `parseBody()` | Returns the current JSON request body as a map. |
| `parseUrl()` | Returns current URL query parameters as `Map<String, List<String>>`. |
| `isMethod(method)` | Tests the current HTTP method. |
| `requestMethod()` | Gets the current request method. |
| `requestPath()` | Gets the current request path. |
| `requestToken()` | Gets the current request session token. |
| `input(name)` | Gets a declared and runtime-validated input. |
| `pageContext()` | Gets the page context when executing a page authorization hook. |
| `pageHtml()` / `setPageHtml(html)` | Reads or replaces the HTML buffer in a page hook. |
| `disableElement(accessCode)` | Marks an access-code element to be removed from the current rendered response. |
| `now()` | Returns the current time as `java.sql.Timestamp`. |

### Database helpers

| Method | Return | Purpose |
|---|---|---|
| `runQuery(sql, parameters...)` | `List<Map<String,Object>>` | Executes a query or stored-procedure call and returns the first result set in the current request environment. |
| `runUpdate(sql, parameters...)` | `int` | Executes a parameterized data statement and returns the affected-row count. |

SQL binding supports positional `?` and named `#inputName` placeholders. Positional values must match the number of `?` markers. Named placeholders must refer to declared Jali inputs. SQL comments and quoted literals are handled by the binding scanner so marker-like text inside literals/comments is not treated as an input.

### Writable file helpers

All paths are relative to the project's current environment writable directory. Do not pass an absolute path, `..`, a leading slash or a symbolic-link path.

| Method | Purpose |
|---|---|
| `createFile(path, String)` / `createFile(path, byte[])` | Creates a new file; fails if it already exists. |
| `saveFile(path, String)` / `saveFile(path, byte[])` | Creates or replaces a file. |
| `modifyFile(path, String)` | Replaces the content of an existing regular file. |
| `readFile(path)` | Reads a file as bytes (maximum 16 MiB). |
| `readTextFile(path)` | Reads a file as UTF-8 text. |
| `createDirectory(path)` | Creates a writable directory and missing parents. |
| `fileExists(path)` | Checks whether a regular writable file exists. |
| `deleteFile(path)` | Deletes one regular file; it does not recursively delete directories. |
| `listFiles(path)` | Lists the direct children of a writable directory. |
| `fileSize(path)` | Returns the file size. |
| `saveRequestBodyAsFile(path)` | Saves the raw request body under `writable/`. |
| `storeUploadedFile(path)` | Saves the raw request body and returns the browser URL for the saved file. |
| `rawRequestBody()` | Returns a copy of the raw request body bytes. |
| `fileUrl(path)` / `getFileUrl(path)` | Returns a project-context URL for reading a writable file. |
| `imageUrl(path)` | Alias intended for image `src` values. |
| `downloadUrl(path)` | Returns a URL that requests the file as a download. |
| `applicationBasePath()` | Returns the current project/environment base path. |
| `projectCode()` | Returns the current project code. |
| `environment()` | Returns `STAGE` or `PRODUCTION` for the current request. |

### Image and upload example

A Java endpoint can receive a binary request body. Declare a URL input such as `fileName`, send the binary bytes as the request body, then store it under writable:

```java
String fileName = JALI_CONTEXT.inputString("fileName");
String publicUrl = JaliUtils.storeUploadedFile("products/" + fileName);
return Map.of("imageUrl", publicUrl);
```

The URL returned by `storeUploadedFile()` can be stored in a project record and used as an image source. Validate the file name/extension and business rules before storing it. The helper's path jail protects the host filesystem boundary; it does not decide whether a user is allowed to upload a particular business document.

## 11. Browser-side `JaliUtils` reference

The Jali browser runtime injects `/assets/jali/jali-utils.js` into the project page before the user's page scripts. It exposes `globalThis.JaliUtils`. Active enabled Web Services in the current environment also receive generated global caller functions.

### Automatic Web Service wrappers

For each enabled active service, Jali creates a function named `call_<ServiceName>` (invalid characters are normalized and collisions receive a numeric suffix). The caller accepts one object keyed by the service's declared input names and resolves to the parsed JSON response.

```javascript
const result = await call_GetCustomer({ customerId: 42 });
// result is the JSON object/array returned by the endpoint.
```

Alternative access:

```javascript
const result = await JaliUtils.callService('GetCustomer', { customerId: 42 });
const definitions = JaliUtils.webServiceDefinitions;
```

GET and DELETE values are passed as URL query parameters. POST, PUT and PATCH BODY values are sent as JSON. Required inputs are checked before the request. HTTP errors reject with `JaliApiError`, which includes `status` and the parsed `payload`.

Only enabled active endpoints in the current Stage/Production release are exposed. A draft or disabled service does not create a global caller.

### Lightweight browser data store

`JaliUtils.dataStore` is a small per-browser localStorage table facade. It is suitable for carts, saved filters, short-lived UI state and modest client-side lists. It is **not** SQL Server, is not shared across devices/users, has no relational constraints, and is subject to browser storage quotas.

```javascript
const db = JaliUtils.dataStore;
db.createTable('pendingCart');
db.insert('pendingCart', { productId: 7, quantity: 2 });
const rows = db.select('pendingCart', { productId: 7 });
db.update('pendingCart', { productId: 7 }, { quantity: 3 });
db.delete('pendingCart', { productId: 7 });
```

Methods: `createTable`, `tables`, `insert`, `select`, `update`, `delete`, `first`, `count`, `clearTable`, `dropTable`. `createTable` returns `false` when the table already exists. `insert` accepts one object or an array of objects, assigns an incremental `id` when one is not supplied, and returns the inserted row(s). `select`, `first`, `count`, `update` and `delete` accept an optional filter: no filter matches all rows, a primitive matches `id`, an object matches rows whose listed properties are strictly equal, and a function receives a cloned row and returns true/false. `update` merges the change object into every matching row and returns the number changed; `delete` returns the number removed; `clearTable` returns the old row count; `dropTable` returns whether the table existed. The same store is available through the aliases `JaliUtils.localDB` and `JaliUtils.dataStorage`.

### Browser API helpers

| Method | Purpose |
|---|---|
| `JaliUtils.getInfoFromApi(url, options)` | Calls a same-origin API using the current project context and returns parsed JSON. |
| `JaliUtils.callService(name, inputs)` | Calls an enabled Web Service by its configured name. |
| `JaliUtils.webServices` | Map of generated service callers by service name. |
| `JaliUtils.webServiceDefinitions` | Read-only metadata about the active service definitions and their inputs. |
| `JaliUtils.projectCode`, `environment`, `basePath` | Current project code, current runtime environment and the application base path. |
| `JaliUtils.JaliApiError` | Error class used by failed API calls; inspect `status` and `payload`. |

### Browser file helpers

Every file path is relative to the project's `writable/` folder. Do not include the `writable/` prefix.

```javascript
const upload = await JaliUtils.uploadFile(file, 'products/photo.png');
const imageSrc = JaliUtils.imageUrl('products/photo.png');
await JaliUtils.downloadFile('receipts/order-123.pdf');
const blob = await JaliUtils.retrieveFileByAddress('products/photo.png');
```

Available methods: `uploadFile(file, relativePath, options)`, `downloadFile(path, fileName)`, `retrieveFileByAddress(pathOrUrl)`, `getFileUrl(path)`, `fileUrl(path)`, `imageUrl(path)`, `downloadUrl(path)`, and `getInfoFromApi(url, options)`. `uploadFile` accepts a `File` or `Blob`; the optional `{ overwrite: true }` option replaces an existing path. The current upload limit is 16 MiB. `imageUrl()` returns a context-aware path suitable for `<img src="...">`; `downloadUrl()` requests an attachment response. `retrieveFileByAddress()` returns a Blob.

## 12. File Explorer and writable folders

The File Explorer shows project files and directories without exposing the server's absolute filesystem paths. The user-managed upload area is `writable/`. Create, upload, rename and delete operations are restricted to that writable area; system-managed project/artifact files are not editable through the explorer.

Use the browser helpers or the Java file helpers to access writable files. A path such as `products/photo.png` is resolved by Jali to the correct project and environment. Do not construct an OS path in browser code. Do not use Java `File`, `Files` or `Path` directly from a user module to bypass the helper boundary.

## 13. Request lifecycle and runtime behavior

A typical project page request follows this general path:

1. The HTTP listener resolves the project and environment context.
2. Jali locates the active page version and its dependencies.
3. Jali expands supported custom component tags and resolves project helper assets.
4. Page authorization hooks can inspect the request token and update the page HTML/access-code decisions.
5. Jali strips internal access-control attributes and removes denied elements before sending HTML.
6. Browser JavaScript runs with the injected Jali helper and service wrappers.
7. Browser calls to Jali endpoints are routed through the project's environment context.

Java Modules execute with a request-scoped `JaliContext` bound to `JaliUtils`. The context is cleared after execution; do not retain the current context or token in static fields or background threads.

## 14. Default pages, globals and configuration

Project-level default error page/message settings and project variables are separate from versioned Page/Component artifacts unless a specific module explicitly versions them. Use the project's configuration screens and preserve environment separation.

Global variable replacement is textual substitution. Use unique names, scope them narrowly where possible, and avoid placing secrets in values that can be substituted into browser-delivered HTML, CSS or JavaScript.

## 15. Workbench search, documentation and settings

The Workbench command/search bar is a navigation and workspace search entry point. Search should be used to find visible project artifacts, SQL object metadata, source text and documentation that the signed-in user is permitted to read. A search result never grants access; opening an item still goes through the normal permission-checked module/API.

The Documentation view has two parts:

1. **Jali Ecosystem**: this handbook, including helper references and workflows.
2. **Project Documentation**: generated from project metadata, database schema metadata and version history. It records object structure, artifact purpose, commit message, author, timestamp and dependency relationships. It is a read-only report; it does not change artifacts.

Jali Engine Settings change installation-level configuration only when the local main administrator is signed in. Browser appearance preferences (mode, accent, font scale, language and navigation side) are saved in that browser. Server configuration values are persisted to `config/panel.properties` or `config/security.properties`. A setting marked **restart required** is saved immediately but the running listener/worker keeps its current startup value until Jali is restarted. The management port cannot be changed to a port already used by an active project Stage or Production listener. Login rate limits are read dynamically; session lifetime applies to newly issued administrator and developer sessions.

## 16. Security and implementation rules

- Never put a secret in a URL, source file, commit message, purpose, browser localStorage or generated documentation.
- Use prepared SQL parameters. Do not concatenate request data into SQL.
- Use JaliUtils for project writable files. Never expose an absolute server path.
- Do not trust browser-only checks; backend authentication and authorization are mandatory.
- Keep Java request data request-scoped. Avoid static storage of context, tokens or user data.
- Validate upload names, sizes, file types and ownership at the application/business layer.
- Stage and Production use separate databases and writable folders. Make the current environment explicit when debugging.
- Treat commits as immutable snapshots and review dependency pins when a dependent version becomes dirty or blocked.
- Do not attempt to modify a committed artifact directory directly.

## 17. Recommended developer workflow

1. Read the project purpose and current Project Documentation before changing an unfamiliar area.
2. Search the workspace for the existing Page, Component, SQL object or Web Service before creating another one.
3. Inspect the active version and dependency list in JaliVC.
4. Make the smallest coherent change in Stage.
5. Test the Page/API/SQL behavior in Stage.
6. Commit with a clear message and a complete purpose statement.
7. Review changed dependencies and any red alerts.
8. Confirm the Stage result with the intended user permissions.
9. Promote only the reviewed versions, then inspect the Production migration/deployment log.

## 18. Troubleshooting

| Symptom | First checks |
|---|---|
| `401 Unauthorized` | Sign in again; confirm the session cookie has not expired or been revoked. |
| `403 Forbidden` | Confirm the user has membership and the required permission in the selected project. |
| Missing generated `call_*` wrapper | Confirm the service is committed, ACTIVE, enabled and present in the current environment. |
| Service rejects a request | Compare the request names/types/source with the declared input contract; check required inputs and HTTP method restrictions. |
| Java named input error | Check spelling and confirm that the input is declared in the module's UI configuration. |
| SQL parameter error | Match every positional `?` with a supplied parameter and every `#name` with a declared Jali input. |
| File helper rejects a path | Use a relative path under `writable/`; remove leading slash, `..` and backslash segments. |
| Image URL is broken | Confirm the file was uploaded to the same project/environment and use `JaliUtils.imageUrl('folder/name.ext')`. |
| A dependent artifact is red | Open its version history and inspect the exact dependency version it pinned. Update and retest, or acknowledge only after review. |
| Production does not show a Stage change | Confirm that the exact Stage version was promoted successfully. Stage commits do not automatically alter Production. |
| Settings show restart required | The new value is written to the configuration file; restart Jali before expecting the listener/bind address to change. |

## 19. Source map for maintainers

| Source area | Responsibility |
|---|---|
| `io.jali.JaliApplication` | Creates and registers the application subsystems. |
| `io.jali.core.Core` | Owns the shared HTTP listener, configuration and subsystem lifecycle. |
| `io.jali.config.Configuration` | Reads/writes local `panel.properties` and `security.properties`. |
| `io.jali.config.SettingsApi` | Exposes safe settings read/write operations to the local main administrator. |
| `io.jali.authentication.Authentication` | Login, session-token resolution and authentication middleware. |
| `io.jali.authorization.Authorization` | Project membership and permission decisions. |
| `io.jali.projects.Projects` | Project registry, contexts, project metadata and project storage resolution. |
| `io.jali.projects.ProjectFiles` | Project File Explorer APIs and writable-folder operations. |
| `io.jali.artifacts.ArtifactStore` | Immutable filesystem artifact versions and metadata. |
| `io.jali.artifacts.VersionControl` | JaliVC artifact/version HTTP API. |
| `io.jali.artifacts.DependencyGraph` | Dependency graph and review/conflict states. |
| `io.jali.database.ProjectDatabaseExplorer` | Stage/Production database schemas, objects and column metadata. |
| `io.jali.database.DatabaseWorkbench` | SQL execution and database workbench APIs. |
| `io.jali.database.DatabaseStageDesigner` | Stage SQL object design and versioned database object work. |
| `io.jali.webservices.WebServices` | Easy Web Services, Java Modules, hooks, service validation and runtime integration. |
| `io.jali.runtime.StageRuntime` | Stage/Production project request routing and page/runtime handling. |
| `io.jali.utils.JaliUtils` | Java request, SQL and writable-file helpers. |
| `io.jali.utils.JaliContext` | Immutable request-scoped inputs, body, URL parameters, database and writable context. |
| `io.jali.utils.JaliModule` | Base class for user-authored Java Modules. |
| `assets/jali/jali-utils.js` | Browser Web Service wrappers, local data store and file/API helpers. |
| `assets/workbench/app.js` | Workbench application shell and module views. |
| `assets/workbench/styles.css` | Workbench layout, themes and appearance. |

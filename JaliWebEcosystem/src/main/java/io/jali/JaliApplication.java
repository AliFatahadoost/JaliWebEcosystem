package io.jali;

import io.jali.artifacts.ArtifactIndex;
import io.jali.artifacts.ArtifactStore;
import io.jali.artifacts.DependencyGraph;
import io.jali.authentication.Authentication;
import io.jali.authentication.ConnectionPing;
import io.jali.authentication.StepUpAuthentication;
import io.jali.authorization.Authorization;
import io.jali.authorization.UserAccessManager;
import io.jali.core.Core;
import io.jali.config.DatabaseBackups;
import io.jali.database.Database;
import io.jali.database.DatabaseMigrations;
import io.jali.database.ProjectDatabaseExplorer;
import io.jali.database.DatabaseWorkbench;
import io.jali.database.DatabaseStageDesigner;
import io.jali.http.HTTP;
import io.jali.installation.Installation;
import io.jali.config.SettingsApi;
import io.jali.logging.AuditLog;
import io.jali.logging.SecurityAuditApi;
import io.jali.logging.Logging;
import io.jali.logging.SystemLogsApi;
import io.jali.projects.Projects;
import io.jali.projects.ProjectFiles;
import io.jali.projects.ProjectTemplates;
import io.jali.web.StaticResources;
import io.jali.web.WorkbenchResources;
import io.jali.artifacts.ArtifactIndexApi;
import io.jali.artifacts.VersionControl;
import io.jali.deployments.DeploymentManager;
import io.jali.runtime.StageRuntime;
import io.jali.webservices.WebServices;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Main entry point of the Jali Web Ecosystem.
 *
 * The application starts one shared Core instance and registers all
 * completed subsystems in dependency order. The first-run installer is
 * registered on the same HTTP service; it never creates another listener.
 *
 * Supported arguments:
 *   --home ./jali-home
 *   --home=/opt/jali-home
 *   --help
 *
 * Database migrations are never executed automatically at startup.
 * They are applied explicitly through the local installation workflow.
 */
public final class JaliApplication {

    private static final Logger LOGGER =
            Logger.getLogger(JaliApplication.class.getName());

    private JaliApplication() {
    }

    public static void main(String[] args) {
        LaunchOptions options;

        try {
            options = parseArguments(args);
        } catch (IllegalArgumentException exception) {
            System.err.println(exception.getMessage());
            printUsage();
            System.exit(2);
            return;
        }

        if (options.help()) {
            printUsage();
            return;
        }

        try {
            launch(options.home());
        } catch (Exception exception) {
            LOGGER.log(Level.SEVERE, "Jali application failed to start.", exception);
            System.exit(1);
        }
    }

    /**
     * Initializes Core, constructs and registers the service dependency
     * graph, registers the installer, project database explorer and browser landing page, then starts
     * the shared management listener.
     */
    private static void launch(Path requestedHome) throws Exception {
        Core core = Core.initialize(requestedHome);

        Logging logging = new Logging();
        Database database = new Database();
        DatabaseMigrations migrations = new DatabaseMigrations(database);
        Authentication authentication = new Authentication(database);
        Authorization authorization = new Authorization(database, authentication);
        Projects projects = new Projects(database, authentication, authorization);
        ProjectFiles projectFiles = new ProjectFiles(projects, authentication, authorization);
        ProjectDatabaseExplorer projectDatabaseExplorer =
                new ProjectDatabaseExplorer(
                        database,
                        authentication,
                        authorization,
                        projects
                );
        ArtifactStore artifactStore = new ArtifactStore(projects);
        DependencyGraph dependencyGraph = new DependencyGraph(
                artifactStore,
                projects,
                authentication,
                authorization
        );
        AuditLog auditLog = new AuditLog(database);
        WebServices webServices = new WebServices(
                database,
                projects,
                artifactStore,
                dependencyGraph,
                authentication,
                authorization,
                auditLog
        );
        StageRuntime stageRuntime = new StageRuntime(projects, artifactStore, webServices);
        ArtifactIndex artifactIndex = new ArtifactIndex(
                database,
                artifactStore,
                projects
        );
        
        ArtifactIndexApi artifactIndexApi = new ArtifactIndexApi(
                artifactIndex,
                authentication
        );
        
        VersionControl versionControl = new VersionControl(
                artifactStore,
                projects,
                authentication,
                authorization,
                webServices,
                artifactIndex,
                database
        );
        authentication.setAuditLog(auditLog);
        SecurityAuditApi securityAuditApi = new SecurityAuditApi(auditLog, authentication);
        DatabaseWorkbench databaseWorkbench = new DatabaseWorkbench(
                database,
                authentication,
                authorization,
                projects,
                auditLog
        );
        DatabaseStageDesigner databaseStageDesigner = new DatabaseStageDesigner(
                database,
                artifactStore,
                artifactIndex,
                authentication,
                authorization,
                auditLog
        );
        UserAccessManager userAccessManager = new UserAccessManager(
                database,
                authentication,
                authorization,
                projects,
                auditLog
        );
        DeploymentManager deploymentManager = new DeploymentManager(
                database,
                projects,
                artifactStore,
                dependencyGraph,
                artifactIndex,
                authentication,
                authorization,
                auditLog,
                webServices
        );
        Installation installation = new Installation(
                database,
                migrations,
                authentication
        );
        DatabaseBackups databaseBackups = new DatabaseBackups(database, auditLog);
        SettingsApi settingsApi = new SettingsApi(authentication, projects, databaseBackups, auditLog, stageRuntime);
        ProjectTemplates projectTemplates = new ProjectTemplates(
                projects, artifactStore, artifactIndex, database, authentication);
        SystemLogsApi systemLogsApi = new SystemLogsApi(logging, authentication);
        StaticResources staticResources = new StaticResources();
        ConnectionPing connectionPing = new ConnectionPing(authentication);
        WorkbenchResources workbenchResources = new WorkbenchResources(connectionPing);

        // Dependencies are registered before the services that consume them.
        core.registerSubsystem("logging", logging);
        core.registerSubsystem("database", database);
        core.registerSubsystem("database-migrations", migrations);
        core.registerSubsystem("authentication", authentication);
        core.registerSubsystem("authorization", authorization);
        core.registerSubsystem("projects", projects);
        core.registerSubsystem("project-files", projectFiles);
        core.registerSubsystem("project-database-explorer", projectDatabaseExplorer);
        core.registerSubsystem("artifact-store", artifactStore);
        core.registerSubsystem("dependency-graph", dependencyGraph);
        core.registerSubsystem("web-services", webServices);
        core.registerSubsystem("stage-runtime", stageRuntime);
        core.registerSubsystem("artifact-index", artifactIndex);
        core.registerSubsystem("project-templates", projectTemplates);
        core.registerSubsystem("system-logs-api", systemLogsApi);
        core.registerSubsystem("artifact-index-api", artifactIndexApi);
        core.registerSubsystem("audit-log", auditLog);
        core.registerSubsystem("security-audit-api", securityAuditApi);
        core.registerSubsystem("step-up-authentication", new StepUpAuthentication(authentication, authorization, auditLog));
        core.registerSubsystem("database-workbench", databaseWorkbench);
        core.registerSubsystem("database-stage-designer", databaseStageDesigner);
        core.registerSubsystem("user-access-manager", userAccessManager);
        core.registerSubsystem("deployment-manager", deploymentManager);

        // JaliVC requires Projects, ArtifactStore, Authentication and Authorization.
        core.registerSubsystem("version-control", versionControl);

        // Installer needs Database, DatabaseMigrations and Authentication running.
        core.registerSubsystem("installation", installation);
        core.registerSubsystem("database-backups", databaseBackups);
        core.registerSubsystem("settings-api", settingsApi);
        core.registerSubsystem("static-resources", staticResources);
        core.registerSubsystem("connection-ping", connectionPing);
        core.registerSubsystem("workbench-resources", workbenchResources);

        registerPanelRoutes(core);

        CountDownLatch shutdownSignal = new CountDownLatch(1);
        Thread shutdownHook = new Thread(() -> {
            try {
                core.close();
            } finally {
                shutdownSignal.countDown();
            }
        }, "jali-shutdown");

        Runtime.getRuntime().addShutdownHook(shutdownHook);

        try {
            core.start();

            int port = core.configuration().getPanelInt("port", 9090);
            LOGGER.info("Jali is running at http://127.0.0.1:" + port);
            LOGGER.info("Home directory: " + core.homeDirectory());
            LOGGER.info("Registered subsystems: " + core.getSubsystemIds());
            LOGGER.info("Project database explorer API is registered under /api/projects/{projectCode}/database/{environment}/...");
            LOGGER.info("Jali Workbench: http://127.0.0.1:" + port + "/");
            LOGGER.info("Database Explorer: http://127.0.0.1:" + port + "/database");
            LOGGER.info("Production HTTP listener ports: " + stageRuntime.productionPorts()
                    + " (configured per project; bindAddress="
                    + core.configuration().productionBindAddress() + ")");

            // Keep the main thread alive until the process is stopped.
            shutdownSignal.await();
        } finally {
            core.close();
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException ignored) {
                // JVM shutdown is already in progress.
            }
        }
    }

    /**
     * Registers the browser-based first-run page on Core's shared HTTP
     * service. The actual installer API routes are registered by the
     * Installation subsystem during Core startup.
     */
    private static void registerPanelRoutes(Core core) {
        // Preserve the earlier status URL as a compatibility alias. The
        // WorkbenchResources subsystem owns /, /index.html and /app.
        core.http().get("/api/installation/status", request -> {
            if (!isPanelRequest(core, request.localAddress().getPort())) {
                return HTTP.Response.json(404, Map.of("error", "not_found"));
            }
            return HTTP.Response.redirect("/api/installer/status");
        });
    }

    private static boolean isPanelRequest(Core core, int requestPort) {
        int panelPort = core.configuration().getPanelInt("port", 9090);
        return requestPort == panelPort;
    }

    /**
     * Initial installer UI. It deliberately talks only to the same-origin
     * installer and authentication APIs. Secrets are sent in request bodies,
     * never placed in URLs or written into browser storage.
     */
    private static String installerPage() {
        return """
                <!doctype html>
                <html lang="en" dir="ltr">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <meta name="color-scheme" content="dark">
                  <title>Jali Web Ecosystem · Setup</title>
                  <style>
                    :root {
                      color-scheme: dark;
                      font-family: Inter, ui-sans-serif, system-ui, sans-serif;
                      background: #0c1119;
                      color: #e8edf5;
                    }
                    * { box-sizing: border-box; }
                    body { margin: 0; min-height: 100vh; background:
                      radial-gradient(900px 500px at 10% -10%, #1d3655 0%, transparent 60%),
                      #0c1119; }
                    header { display:flex; align-items:center; justify-content:space-between;
                      gap:16px; padding:20px max(22px, calc((100vw - 1060px)/2));
                      border-bottom:1px solid #253247; background:#0c1119dd; }
                    .brand { display:flex; align-items:center; gap:12px; font-weight:700; }
                    .mark { width:34px; height:34px; border-radius:10px; display:grid;
                      place-items:center; background:#315c91; color:white; font-weight:800; }
                    button, input { font:inherit; }
                    button { border:1px solid #45658c; border-radius:9px; padding:10px 14px;
                      background:#24466f; color:#f4f7fb; cursor:pointer; }
                    button:hover { background:#315b8d; }
                    button:disabled { opacity:.45; cursor:not-allowed; }
                    .secondary { background:#182436; border-color:#34455e; }
                    main { width:min(1060px, calc(100% - 36px)); margin:38px auto 70px; }
                    .intro { margin-bottom:26px; }
                    .eyebrow { color:#8eb8ed; text-transform:uppercase; letter-spacing:.14em;
                      font-size:11px; font-weight:700; }
                    h1 { font-size:clamp(28px, 5vw, 42px); margin:10px 0; }
                    .muted { color:#aab8ca; line-height:1.6; }
                    .grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:16px; }
                    .card { padding:22px; background:#131d2a; border:1px solid #293a50;
                      border-radius:14px; box-shadow:0 12px 40px #0002; }
                    .card h2 { font-size:18px; margin:0 0 8px; }
                    .step { display:inline-grid; place-items:center; width:25px; height:25px;
                      margin-right:8px; border-radius:50%; background:#294b73; color:#cfe2ff;
                      font-size:12px; }
                    label { display:block; font-size:13px; color:#c6d1df; margin:15px 0 6px; }
                    input { display:block; width:100%; min-width:0; border:1px solid #35475f;
                      border-radius:8px; padding:11px 12px; color:#f2f5fa; background:#0d1520; }
                    input:focus { outline:2px solid #477bb6; border-color:transparent; }
                    .actions { display:flex; gap:9px; flex-wrap:wrap; margin-top:17px; }
                    .status { padding:13px 15px; border:1px solid #35465d; border-radius:10px;
                      background:#101a27; margin:15px 0 20px; color:#c5d2e3; }
                    .status strong { color:#a9d0ff; }
                    .message { min-height:20px; margin-top:12px; font-size:13px; color:#a9c7eb;
                      overflow-wrap:anywhere; }
                    .message.error { color:#ffaaa8; }
                    .message.success { color:#9de0b4; }
                    .full { grid-column:1 / -1; }
                    .fa { display:none; direction:rtl; text-align:right; }
                    html[lang="fa"] .en { display:none; }
                    html[lang="fa"] .fa { display:initial; }
                    html[lang="fa"] .card .fa { display:block; }
                    html[lang="fa"] .step { margin-right:0; margin-left:8px; }
                    footer { margin-top:22px; color:#7f91a8; font-size:12px; text-align:center; }
                    @media (max-width:760px) {
                      .grid { grid-template-columns:1fr; }
                      header { padding:16px 18px; }
                      main { margin-top:25px; }
                    }
                  </style>
                </head>
                <body>
                  <header>
                    <div class="brand"><div class="mark">J</div><span>Jali Web Ecosystem</span></div>
                    <button class="secondary" id="languageButton" type="button">فارسی</button>
                  </header>
                  <main>
                    <section class="intro">
                      <div class="eyebrow en">Local installation · Management plane</div>
                      <div class="eyebrow fa">نصب محلی · پنل مدیریت</div>
                      <h1 class="en">Set up your Jali environment</h1>
                      <h1 class="fa">راه‌اندازی محیط جالی</h1>
                      <p class="muted en">Configure the system database, apply the schema migrations, create the local administrator, and complete the initial setup.</p>
                      <p class="muted fa">پایگاه داده سیستم را پیکربندی کنید، مهاجرت‌های ساختار را اجرا کنید، مدیر محلی را بسازید و راه‌اندازی اولیه را تکمیل کنید.</p>
                      <div class="status" id="overallStatus">Checking installation status…</div>
                    </section>

                    <div class="grid">
                      <section class="card">
                        <h2><span class="step">1</span><span class="en">System database</span><span class="fa">پایگاه داده سیستم</span></h2>
                        <p class="muted en">Use a dedicated empty SQL Server database for Jali's control plane, for example JaliSystemDB.</p>
                        <p class="muted fa">برای اطلاعات مدیریتی جالی از یک پایگاه داده اختصاصی در SQL Server استفاده کنید؛ برای نمونه JaliSystemDB.</p>
                        <form id="databaseForm">
                          <label for="jdbcUrl">JDBC URL</label>
                          <input id="jdbcUrl" autocomplete="url" required value="jdbc:sqlserver://localhost:1433;encrypt=true;trustServerCertificate=true;databaseName=JaliSystemDB">
                          <label for="dbUsername"><span class="en">SQL Server username</span><span class="fa">نام کاربری SQL Server</span></label>
                          <input id="dbUsername" autocomplete="username" required>
                          <label for="dbPassword"><span class="en">SQL Server password</span><span class="fa">گذرواژه SQL Server</span></label>
                          <input id="dbPassword" type="password" autocomplete="new-password" required>
                          <div class="actions"><button type="submit"><span class="en">Test and save connection</span><span class="fa">بررسی و ذخیره اتصال</span></button></div>
                        </form>
                        <div class="message" id="databaseMessage" role="status"></div>
                      </section>

                      <section class="card">
                        <h2><span class="step">2</span><span class="en">Database migrations</span><span class="fa">مهاجرت‌های پایگاه داده</span></h2>
                        <p class="muted en">Review the migration state, then apply the registered schema migrations to the configured system database.</p>
                        <p class="muted fa">وضعیت مهاجرت‌ها را بررسی کنید و سپس ساختارهای ثبت‌شده را روی پایگاه داده سیستم اجرا کنید.</p>
                        <div class="status" id="migrationStatus">Database connection required.</div>
                        <div class="actions">
                          <button class="secondary" id="checkMigrations" type="button"><span class="en">Check migration status</span><span class="fa">بررسی وضعیت</span></button>
                          <button id="applyMigrations" type="button"><span class="en">Apply migrations</span><span class="fa">اجرای مهاجرت‌ها</span></button>
                        </div>
                        <div class="message" id="migrationMessage" role="status"></div>
                      </section>

                      <section class="card">
                        <h2><span class="step">3</span><span class="en">Local administrator</span><span class="fa">مدیر محلی</span></h2>
                        <p class="muted en">The main administrator is stored in local configuration and is not a developer account in SQL Server.</p>
                        <p class="muted fa">حساب مدیر اصلی در تنظیمات محلی ذخیره می‌شود و حساب توسعه‌دهنده در SQL Server نیست.</p>
                        <form id="administratorForm">
                          <label for="adminUsername"><span class="en">Administrator username</span><span class="fa">نام کاربری مدیر</span></label>
                          <input id="adminUsername" autocomplete="username" required minlength="3" maxlength="80" pattern="[A-Za-z0-9._-]+">
                          <label for="adminPassword"><span class="en">Password</span><span class="fa">گذرواژه</span></label>
                          <input id="adminPassword" type="password" autocomplete="new-password" required maxlength="__PASSWORD_MAX__" aria-describedby="adminPasswordHelp">
                          <p id="adminPasswordHelp" class="muted"><span class="en">Use at least __PASSWORD_MIN__ characters.</span><span class="fa">از دست‌کم __PASSWORD_MIN__ نویسه استفاده کنید.</span></p>
                          <label for="adminConfirm"><span class="en">Confirm password</span><span class="fa">تکرار گذرواژه</span></label>
                          <input id="adminConfirm" type="password" autocomplete="new-password" required maxlength="__PASSWORD_MAX__">
                          <div class="actions"><button type="submit"><span class="en">Create administrator</span><span class="fa">ایجاد مدیر</span></button></div>
                        </form>
                        <div class="message" id="administratorMessage" role="status"></div>
                      </section>

                      <section class="card">
                        <h2><span class="step">4</span><span class="en">Sign in and finish</span><span class="fa">ورود و تکمیل</span></h2>
                        <p class="muted en">Sign in with the local administrator to authorize the final installation step.</p>
                        <p class="muted fa">برای مجاز کردن مرحله نهایی نصب، با حساب مدیر محلی وارد شوید.</p>
                        <form id="loginForm">
                          <label for="loginUsername"><span class="en">Username</span><span class="fa">نام کاربری</span></label>
                          <input id="loginUsername" autocomplete="username" required>
                          <label for="loginPassword"><span class="en">Password</span><span class="fa">گذرواژه</span></label>
                          <input id="loginPassword" type="password" autocomplete="current-password" required>
                          <div class="actions"><button class="secondary" type="submit"><span class="en">Sign in</span><span class="fa">ورود</span></button></div>
                        </form>
                        <div class="actions"><button id="completeInstallation" type="button"><span class="en">Complete installation</span><span class="fa">تکمیل نصب</span></button></div>
                        <div class="message" id="loginMessage" role="status"></div>
                      </section>
                    </div>
                    <footer>Jali Web Ecosystem · Localhost-only first-run setup</footer>
                  </main>

                  <script>
                    const $ = (id) => document.getElementById(id);
                    let language = 'en';
                    let administratorCreated = false;
                    let signedIn = false;

                    function showMessage(id, message, kind = '') {
                      const element = $(id);
                      element.textContent = message || '';
                      element.className = 'message' + (kind ? ' ' + kind : '');
                    }

                    async function api(path, method = 'GET', body = undefined) {
                      const options = {
                        method,
                        credentials: 'same-origin',
                        headers: { 'Accept': 'application/json' }
                      };
                      if (body !== undefined) {
                        options.headers['Content-Type'] = 'application/json';
                        options.body = JSON.stringify(body);
                      }
                      const response = await fetch(path, options);
                      let payload;
                      try { payload = await response.json(); }
                      catch (_) { payload = { message: 'Unexpected server response.' }; }
                      if (!response.ok) {
                        const error = new Error(payload.message || payload.error || `HTTP ${response.status}`);
                        error.status = response.status;
                        error.payload = payload;
                        throw error;
                      }
                      return payload;
                    }

                    async function refreshStatus() {
                      try {
                        const status = await api('/api/installer/status');
                        $('overallStatus').textContent =
                          `State: ${status.nextStep} · Database: ${status.databaseReachable ? 'connected' : 'not connected'} · Administrator: ${status.administratorConfigured ? 'configured' : 'not configured'}`;
                        administratorCreated = !!status.administratorConfigured;
                        if (status.installationComplete) {
                        
                            $('overallStatus').textContent =
                                'Installation complete. Jali is ready for its next configuration stage.';
                        
                            // Lock installation-only operations.
                            document.querySelectorAll(
                                '#databaseForm input, ' +
                                '#databaseForm button, ' +
                                '#administratorForm input, ' +
                                '#administratorForm button, ' +
                                '#checkMigrations, ' +
                                '#applyMigrations, ' +
                                '#completeInstallation'
                            ).forEach(control => {
                                control.disabled = true;
                            });
                        
                            // Keep administrator login available.
                            document.querySelectorAll(
                                '#loginForm input, #loginForm button'
                            ).forEach(control => {
                                control.disabled = false;
                            });
                        
                            return;
                        }
                        if (status.databaseReachable) {
                          await refreshMigrations();
                        } else {
                          $('migrationStatus').textContent = 'Configure and connect the system database first.';
                        }
                        if (administratorCreated) {
                          $('adminUsername').value = '';
                          $('adminPassword').value = '';
                          $('adminConfirm').value = '';
                        }
                      } catch (error) {
                        $('overallStatus').textContent = 'Unable to read installer status: ' + error.message;
                      }
                    }

                    async function refreshMigrations() {
                      try {
                        const state = await api('/api/installer/migrations');
                        $('migrationStatus').textContent =
                          `Applied: ${state.appliedCount} · Pending: ${state.pendingCount} · Latest: ${state.latestAppliedVersion}/${state.latestAvailableVersion} · History valid: ${state.historyValid}`;
                      } catch (error) {
                        $('migrationStatus').textContent = error.message;
                      }
                    }

                    $('databaseForm').addEventListener('submit', async (event) => {
                      event.preventDefault();
                      showMessage('databaseMessage', 'Testing SQL Server connection…');
                      try {
                        const result = await api('/api/installer/database', 'POST', {
                          jdbcUrl: $('jdbcUrl').value.trim(),
                          username: $('dbUsername').value.trim(),
                          password: $('dbPassword').value
                        });
                        $('dbPassword').value = '';
                        showMessage('databaseMessage', result.message, 'success');
                        await refreshStatus();
                      } catch (error) {
                        showMessage('databaseMessage', error.message, 'error');
                      }
                    });

                    $('checkMigrations').addEventListener('click', async () => {
                      showMessage('migrationMessage', 'Checking migration history…');
                      try {
                        const result = await api('/api/installer/migrations');
                        $('migrationStatus').textContent =
                          `Applied: ${result.appliedCount} · Pending: ${result.pendingCount} · History valid: ${result.historyValid}`;
                        showMessage('migrationMessage', 'Migration history checked.', 'success');
                      } catch (error) {
                        showMessage('migrationMessage', error.message, 'error');
                      }
                    });

                    $('applyMigrations').addEventListener('click', async () => {
                      const warning = language === 'fa'
                        ? 'این عملیات ساختار پایگاه داده سیستم را ایجاد می‌کند. ادامه می‌دهید؟'
                        : 'This will create the Jali system database schema. Continue?';
                      if (!window.confirm(warning)) return;
                      showMessage('migrationMessage', 'Applying migrations…');
                      try {
                        const result = await api('/api/installer/migrations/apply', 'POST', {});
                        showMessage('migrationMessage',
                          `Applied ${result.newlyAppliedCount} new migrations; ${result.alreadyAppliedCount} were already applied.`, 'success');
                        await refreshStatus();
                      } catch (error) {
                        showMessage('migrationMessage', error.message, 'error');
                      }
                    });

                    $('administratorForm').addEventListener('submit', async (event) => {
                      event.preventDefault();
                        const password = $('adminPassword').value;
                        if (Array.from(password).length < __PASSWORD_MIN__) {
                          const message = language === 'fa'
                            ? 'دست‌کم __PASSWORD_MIN__ نویسه وارد کنید.'
                            : 'Enter at least __PASSWORD_MIN__ characters.';
                          showMessage('administratorMessage', message, 'error');
                          $('adminPassword').focus();
                          return;
                        }
                      showMessage('administratorMessage', 'Creating local administrator…');
                      try {
                        const username = $('adminUsername').value.trim();
                        const confirmPassword = $('adminConfirm').value;
                        const result = await api('/api/installer/administrator', 'POST', {
                          username, password, confirmPassword
                        });
                        $('adminPassword').value = '';
                        $('adminConfirm').value = '';
                        $('loginUsername').value = username;
                        showMessage('administratorMessage',
                          `Administrator ${result.username} created. Sign in in step 4.`, 'success');
                        await refreshStatus();
                      } catch (error) {
                        showMessage('administratorMessage', error.message, 'error');
                      }
                    });

                    $('loginForm').addEventListener('submit', async (event) => {
                      event.preventDefault();
                      showMessage('loginMessage', 'Signing in…');
                      try {
                        const result = await api('/api/auth/login', 'POST', {
                          username: $('loginUsername').value.trim(),
                          password: $('loginPassword').value
                        });
                        signedIn = true;
                        $('loginPassword').value = '';
                        showMessage('loginMessage',
                          `Signed in as ${(result.user && result.user.username) || $('loginUsername').value}.`, 'success');
                        await refreshMigrations();
                      } catch (error) {
                        signedIn = false;
                        showMessage('loginMessage', error.message, 'error');
                      }
                    });

                    $('completeInstallation').addEventListener('click', async () => {
                      if (!signedIn && !window.confirm('The server will verify your administrator session before completing setup. Continue?')) return;
                      showMessage('loginMessage', 'Verifying prerequisites…');
                      try {
                        const result = await api('/api/installer/complete', 'POST', {});
                        showMessage('loginMessage', result.message, 'success');
                        await refreshStatus();
                      } catch (error) {
                        showMessage('loginMessage', error.message, 'error');
                      }
                    });

                    $('languageButton').addEventListener('click', () => {
                      language = language === 'en' ? 'fa' : 'en';
                      document.documentElement.lang = language;
                      document.documentElement.dir = language === 'fa' ? 'rtl' : 'ltr';
                      $('languageButton').textContent = language === 'fa' ? 'English' : 'فارسی';
                    });

                    refreshStatus();
                  </script>
                </body>
                </html>
                """
                .replace("__PASSWORD_MIN__", Integer.toString(Authentication.MIN_NEW_PASSWORD_CODE_POINTS))
                .replace("__PASSWORD_MAX__", Integer.toString(Authentication.MAX_PASSWORD_CODE_UNITS));
    }

    private static LaunchOptions parseArguments(String[] args) {
        Path home = Path.of("jali-home");
        boolean help = false;

        for (int i = 0; i < args.length; i++) {
            String argument = args[i];

            if ("--help".equals(argument) || "-h".equals(argument)) {
                help = true;
            } else if ("--home".equals(argument)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("Missing directory after --home.");
                }
                home = Path.of(args[++i]);
            } else if (argument.startsWith("--home=")) {
                String value = argument.substring("--home=".length());
                if (value.isBlank()) {
                    throw new IllegalArgumentException("Jali home directory cannot be empty.");
                }
                home = Path.of(value);
            } else {
                throw new IllegalArgumentException("Unknown argument: " + argument);
            }
        }

        return new LaunchOptions(home, help);
    }

    private static void printUsage() {
        System.out.println("Jali Web Ecosystem");
        System.out.println("Usage: java -jar jali.jar [options]");
        System.out.println("  --home <directory>     Set Jali home directory");
        System.out.println("  --home=<directory>     Set Jali home directory");
        System.out.println("  --help                 Show this information");
    }

    private record LaunchOptions(Path home, boolean help) {
    }
}

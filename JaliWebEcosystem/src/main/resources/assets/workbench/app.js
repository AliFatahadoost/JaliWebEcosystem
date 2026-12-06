/* Jali Workbench — integrated browser application. Unimplemented modules are explicitly marked in their views. */
(() => {
  'use strict';

  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const esc = (v = '') => String(v).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
  const state = {
    view: 'login', previousView: 'dashboard', project: '', env: 'STAGE', dbEnv: 'STAGE', locale: localStorage.getItem('jali-locale') || 'en',
    theme: localStorage.getItem('jali-theme') === 'light' ? 'light' : 'dark', activeEditor: 'page', editorTab: 'Home.page', editorEditable: false, serviceEditable: false,
    activeDbTab: 'query', dbObjectFilter: 'all', serviceTab: 'easy', serviceKind: 'Easy Web Services',
    filePath: ['JALITEST', 'stage'], fileHistory: [], fileFuture: [], fileMode: 'grid', selectedFile: null,
    docsSection: 'overview', vcArtifact: 'Dashboard', user: 'mainadmin', bottomPanel: false,
    installed: true, suggestionsOpen: false, depSearch: '', depCandidate: null, pendingDepVersion: null,
    dependencies: [], queryCode: null, queryResult: null, queryError: '', queryRunning: false,
    dbQueryTabs: null, activeDbQueryTabId: '', nextDbQueryId: 1,
    dbQueryDiagnostic: null, dbQueryHistoryLimit: 120, pendingSqlScript: null,
    dbSelectedColumns: [], dbSelectedDefinition: null, dbObjectDefinitionText: '', dbSelectedDeleted: false,
    dbCodeEditable: false, dbCodeUndo: [], dbCodeRedo: [], dbCodeDiagnostic: null, dbObjectVersions: [], dbSelectedRows: null, dbRowsOffset: 0,
    dbRowsLimit: 50, dbRowsLoading: false, dbRowsError: '', dbDetailTab: 'columns', dbDesignerOriginal: null,
    authenticated: false, userInfo: null, installerStatus: null,
    installStep: 1, installMigrationStatus: null, installAdminUsername: '', projectInfo: null, dbSchemas: [], dbActualName: '', dbEnvironment: 'STAGE',
    dbSelectedObject: null, dependencyGraph: null, deployments: [],
    vcVersions: [], activeArtifact: null, activeFiles: {}, activeFilePaths: [],
    activeFilePath: null, builderKind: 'page', editorDirty: false,
    sourceLoaded: false, selectedServiceKind: 'ws.easy', serviceFiles: {},
    dbLoadError: null, liveError: null, projectPermissions: [],
    adminUsers: [], adminRoles: [], permissionCatalog: [], accessLoaded: false,
    accessTab: 'users', selectedAccessUser: null, signingOut: false, templateMode: 'template'
  };
  document.documentElement.dataset.theme = state.theme;

  const icons = {
    logo:'<path d="M4 4h16v16H4z"/><path d="M8 16V8l8 8V8"/>',
    explorer:'<path d="M3 6h7l2 2h9v11H3z"/><path d="M3 9h18"/>',
    search:'<circle cx="10.8" cy="10.8" r="6.4"/><path d="m16 16 5 5"/>',
    source:'<circle cx="6" cy="5" r="2"/><circle cx="18" cy="19" r="2"/><circle cx="18" cy="5" r="2"/><path d="M6 7v5a4 4 0 0 0 4 4h6M18 7v10"/>',
    run:'<path d="m8 5 11 7-11 7z"/>',
    db:'<ellipse cx="12" cy="5" rx="8" ry="3"/><path d="M4 5v14c0 1.7 3.6 3 8 3s8-1.3 8-3V5M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3"/>',
    code:'<path d="m8 5-6 7 6 7M16 5l6 7-6 7M14 3l-4 18"/>',
    web:'<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18"/>',
    deploy:'<path d="M12 3v12m-5-5 5 5 5-5M4 20h16"/>',
    folder:'<path d="M3 6h7l2 2h9v11H3z"/>',
    docs:'<path d="M6 3h9l4 4v14H6z"/><path d="M15 3v5h5M9 12h7M9 16h7"/>',
    users:'<circle cx="9" cy="8" r="3"/><path d="M3 20c0-3.3 2.7-5 6-5s6 1.7 6 5M16 5a3 3 0 0 1 0 6M18 15c2.3.5 3 2 3 4"/>',
    shield:'<path d="M12 3 20 6v5c0 5-3.4 8.5-8 10-4.6-1.5-8-5-8-10V6z"/><path d="m8.5 12 2.2 2.2 4.8-5"/>',
    server:'<rect x="3" y="4" width="18" height="7" rx="1"/><rect x="3" y="14" width="18" height="7" rx="1"/><path d="M7 7h.01M7 17h.01M11 7h6M11 17h6"/>',
    settings:'<circle cx="12" cy="12" r="3"/><path d="M19 13.5a7.5 7.5 0 0 0 0-3l2-1.5-2-3.5-2.4 1a8 8 0 0 0-2.6-1.5L13.5 2h-4L9 5a8 8 0 0 0-2.6 1.5l-2.4-1-2 3.5 2 1.5a7.5 7.5 0 0 0 0 3l-2 1.5 2 3.5 2.4-1A8 8 0 0 0 9 19l.5 3h4l.5-3a8 8 0 0 0 2.6-1.5l2.4 1 2-3.5z"/>',
    sun:'<circle cx="12" cy="12" r="4"/><path d="M12 2v2m0 16v2M4.9 4.9l1.4 1.4m11.4 11.4 1.4 1.4M2 12h2m16 0h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/>',
    moon:'<path d="M20.5 14.5A8.5 8.5 0 0 1 9.5 3.5 8.5 8.5 0 1 0 20.5 14.5z"/>',
    chevron:'<path d="m9 18 6-6-6-6"/>',
    back:'<path d="m14 5-7 7 7 7"/>',
    forward:'<path d="m10 5 7 7-7 7"/>',
    up:'<path d="m5 14 7-7 7 7"/>',
    refresh:'<path d="M20 7v5h-5M4 17v-5h5"/><path d="M5.5 9A7 7 0 0 1 18 6l2 6M4 12l2 6a7 7 0 0 0 12.5-3"/>',
    plus:'<path d="M12 5v14M5 12h14"/>',
    close:'<path d="m6 6 12 12M18 6 6 18"/>',
    more:'<circle cx="5" cy="12" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="19" cy="12" r="1"/>',
    terminal:'<path d="m4 6 6 6-6 6M12 18h8"/>',
    table:'<rect x="3" y="4" width="18" height="16" rx="1"/><path d="M3 9h18M9 4v16M15 4v16"/>',
    file:'<path d="M6 3h9l4 4v14H6z"/><path d="M15 3v5h5"/>',
    filter:'<path d="M3 5h18l-7 8v6l-4 2v-8z"/>',
    check:'<path d="m5 12 4 4L19 6"/>',
    alert:'<path d="M12 3 2 21h20z"/><path d="M12 9v5m0 3h.01"/>',
    eye:'<path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/>',
    edit:'<path d="m4 16-.8 4.8L8 20l12-12-4-4zM14 6l4 4"/>',
    copy:'<rect x="8" y="8" width="12" height="13" rx="1"/><path d="M16 8V4H4v13h4"/>',
    upload:'<path d="M12 16V4m-5 5 5-5 5 5M4 20h16"/>',
    download:'<path d="M12 4v12m-5-5 5 5 5-5M4 20h16"/>',
    grid:'<rect x="3" y="3" width="7" height="7"/><rect x="14" y="3" width="7" height="7"/><rect x="3" y="14" width="7" height="7"/><rect x="14" y="14" width="7" height="7"/>',
    list:'<path d="M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01"/>',
    book:'<path d="M4 4h7a3 3 0 0 1 3 3v14a3 3 0 0 0-3-3H4zM20 4h-6v17a3 3 0 0 1 3-3h3z"/>',
    clock:'<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
    branch:'<circle cx="6" cy="5" r="2"/><circle cx="18" cy="19" r="2"/><circle cx="18" cy="5" r="2"/><path d="M6 7v5a4 4 0 0 0 4 4h6M18 7v10"/>',
  };
  const ico = (name, size=16) => `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${icons[name] || icons.file}</svg>`;

  const fa = {
    dashboard:'داشبورد', projects:'پروژه‌ها', templates:'قالب‌های پروژه', database:'مدیریت پایگاه داده', ui:'صفحات و کامپوننت‌ها', vc:'کنترل نسخه', deploy:'مرحله و پروداکشن', files:'مدیریت فایل‌ها', services:'وب‌سرویس‌ها', docs:'مستندات', users:'کاربران و دسترسی‌ها', security:'امنیت', servers:'سرورها', settings:'تنظیمات Jali',
    workspace:'فضای کاری', project:'پروژه', stage:'مرحله', production:'پروداکشن', overview:'نمای کلی', objects:'اشیای پایگاه داده', query:'ویرایشگر Query', easy:'وب‌سرویس آسان', java:'ماژول‌های Java', pages:'صفحات', components:'کامپوننت‌ها', editor:'ویرایشگر کد', dependencies:'وابستگی‌ها', history:'تاریخچه', folders:'ساختار پوشه‌ها', documentation:'مستندات', appearance:'ظاهر', language:'زبان', theme:'پوسته', light:'روشن', dark:'تیره', save:'ذخیره', cancel:'لغو', connect:'اتصال', search:'جستجو', version:'نسخه', close:'بستن', open:'باز کردن', refresh:'بازخوانی', upload:'بارگذاری فایل', newFolder:'پوشه جدید', moveToProd:'انتقال به Production', moveStageToProd:'انتقال کل Stage به Production', takeStage:'باز کردن Stage', takeProd:'باز کردن Production', addDependency:'افزودن وابستگی', selected:'انتخاب‌شده', noResults:'موردی پیدا نشد', signIn:'ورود', username:'نام کاربری', password:'گذرواژه'
  };
  const tr = (key, en) => state.locale === 'fa' ? `<span class="fa-text" lang="fa">${esc(fa[key] || en || key)}</span>` : esc(en || key);
  const userInitials = () => String(state.userInfo?.displayName || state.userInfo?.username || 'JU').trim().split(/\s+/).slice(0,2).map(x=>x[0]||'').join('').toUpperCase() || 'JU';
  const text = (key, en) => state.locale === 'fa' ? (fa[key] || en || key) : (en || key);

  const nav = [
    {group:'WORKBENCH',groupFa:'محیط کار',items:[['dashboard','Dashboard','dashboard'],['projects','Projects','projects'],['templates','Project Templates','folder']]},
    {group:'DEVELOPMENT',groupFa:'توسعه',items:[['database','Database','database'],['ui','UI Builder','code'],['services','Web Services','web'],['vc','Version Control','source'],['deploy','Stage / Production','deploy'],['files','File Explorer','folder']]},
    {group:'REFERENCE',groupFa:'مستندات',items:[['docs','Documentation','docs']]},
    {group:'ADMINISTRATION',groupFa:'مدیریت',items:[['users','Users & Access','users'],['security','Security','shield'],['servers','Servers','server'],['settings','Jali Engine Settings','settings']]}
  ];

  const projects = [];
  const artifacts = [];
  const dependencyCatalog = [];

  const codeSamples = {
    page:`<!DOCTYPE html>\n<html lang="en">\n<head>\n  <meta charset="UTF-8">\n  <meta name="viewport" content="width=device-width, initial-scale=1">\n  <title>Dashboard</title>\n</head>\n<body>\n  <SiteHeader title="Dashboard" />\n  <main class="page-layout">\n    <h1>Welcome to Jali</h1>\n    <p>Your workspace is ready.</p>\n  </main>\n  <Footer />\n</body>\n</html>`,
    component:`export default function SiteHeader({ title = "Jali" }) {\n  return (\n    <header className="site-header">\n      <a className="brand" href="/">{title}</a>\n      <nav aria-label="Main navigation">\n        <a href="/dashboard">Dashboard</a>\n        <a href="/documentation">Docs</a>\n      </nav>\n    </header>\n  );\n}`, 
    sql:`-- Stage query · JALITESTDB\nSELECT\n    TABLE_SCHEMA,\n    TABLE_NAME,\n    TABLE_TYPE\nFROM INFORMATION_SCHEMA.TABLES\nWHERE TABLE_TYPE = 'BASE TABLE'\nORDER BY TABLE_SCHEMA, TABLE_NAME;`,
    easy:`{\n  "name": "GetCustomerSummary",\n  "method": "GET",\n  "route": "/api/customers/{customerId}/summary",\n  "authentication": "required",\n  "procedure": {\n    "schema": "dbo",\n    "name": "P_GET_CUSTOMER_SUMMARY",\n    "version": "v.0.0.0.0.4"\n  },\n  "response": {\n    "contentType": "application/json",\n    "status": 200\n  }\n}`,
    java:`package io.jali.modules;\n\nimport io.jali.JaliUtils;\nimport java.util.Map;\n\npublic final class CustomerSummary {\n\n    public Map<String, Object> execute(\n            JaliUtils.Context context,\n            Map<String, String> parameters\n    ) {\n        String customerId = parameters.get("customerId");\n        return context.database().queryOne(\n                "SELECT CustomerId, Name FROM dbo.Customer WHERE CustomerId = ?",\n                customerId\n        );\n    }\n}`,
    procedure:`CREATE OR ALTER PROCEDURE dbo.P_GET_CUSTOMER_SUMMARY\n    @CustomerId BIGINT\nAS\nBEGIN\n    SET NOCOUNT ON;\n\n    SELECT\n        CustomerId,\n        CustomerName,\n        CustomerType\n    FROM dbo.Customer\n    WHERE CustomerId = @CustomerId;\nEND;`,
  };

  const file = (size) => ({ type: 'file', size });
  const folder = (children) => ({ type: 'folder', children });
  const fs = {
    JALITEST: folder({
      stage: folder({
        artifacts: folder({
          pages: folder({ 'Home.page': file('4.2 KB'), 'Dashboard.page': file('5.1 KB') }),
          components: folder({ 'SiteHeader.component': file('2.8 KB'), 'Footer.component': file('1.4 KB') })
        }),
        db: folder({
          tables: folder({ 'Customer.sql': file('1.2 KB'), 'Order.sql': file('2.1 KB') }),
          procedures: folder({ 'P_GET_CUSTOMER_SUMMARY.sql': file('1.8 KB') })
        }),
        webservices: folder({
          easy: folder({ 'GetCustomerSummary.json': file('1.5 KB') }),
          java: folder({ 'CustomerSummary.java': file('1.9 KB') })
        }),
        writable: folder({ uploads: folder({ 'brand-guide.pdf': file('82 KB') }), 'robots.txt': file('120 B') }),
        releases: folder({ 'STG-20261205-211922-129936C4': folder({ 'deployment-manifest.json': file('9.1 KB') }) })
      }),
      production: folder({
        active: folder({
          pages: folder({ 'Home.page': file('4.0 KB') }),
          components: folder({ 'SiteHeader.component': file('2.6 KB') }),
          'deployment-manifest.json': file('8.9 KB')
        }),
        db: folder({ tables: folder({ 'Customer.sql': file('1.2 KB') }) })
      }),
      config: folder({ 'app.properties': file('2.0 KB'), 'globals.json': file('880 B') }),
      docs: folder({ 'README.md': file('8.4 KB'), 'architecture.md': file('5.2 KB') }),
      backups: folder({ 'backup-2026-12-05.zip': file('18 MB') }),
      'project.json': file('1.1 KB')
    })
  };

  const docs = [
    {id:'overview',title:'Jali Ecosystem Overview',category:'Jali Platform',kind:'platform',updated:'2026-12-06',body:'Jali is a self-hosted development and operations workbench. The management plane coordinates installation, projects, developer access, source artifacts, Stage deployments, database connections and runtime operations. The filesystem is authoritative for artifact content; SQL Server stores control-plane metadata and indexes.'},
    {id:'architecture',title:'Architecture & Lifecycle',category:'Jali Platform',kind:'platform',updated:'2026-12-06',body:'The current platform uses a shared Java HTTP server for the management panel, a Core subsystem lifecycle, SQL Server through JDBC, a configuration-backed local administrator and database-backed developer identities. Projects own separate Stage and Production filesystem trees and application databases. Stage releases are immutable snapshots addressed by deployment code.'},
    {id:'install',title:'Installation & Recovery',category:'Jali Platform',kind:'platform',updated:'2026-12-06',body:'Installation connects to a SQL Server instance, selects or creates JaliSystemDB, validates the control schema through migrations, creates the local main administrator and completes setup. When installed, the installer is closed and the browser enters the normal login flow. Recovery tools reconcile interrupted Stage deployments after verifying release integrity.'},
    {id:'rbac',title:'Users, Projects & RBAC',category:'Jali Platform',kind:'platform',updated:'2026-12-06',body:'Developer users are stored in SQL Server. Project membership and permission codes govern which project workspaces and actions a user can access. The browser may hide unavailable tabs for clarity, but every protected API must independently verify authentication, membership and permission.'},
    {id:'project-active',title:'JALITEST — Active Build Notes',category:'JALITEST',kind:'project',updated:'2026-12-06',body:'Current Stage release: STG-20261205-211922-129936C4. The captured snapshot contains SiteHeader component v.0.0.0.0.2, Dashboard page v.0.0.0.0.1 and Home page v.0.0.0.0.2. Integrity verification passed with 3 artifacts, 3 files, 931 bytes and zero issues.'},
    {id:'commits',title:'JALITEST — Commit History Summary',category:'JALITEST',kind:'project',updated:'2026-12-06',body:'The current sample project has Home versions 1 and 2, SiteHeader versions 1 and 2, and Dashboard version 1. Dashboard declares a pinned dependency on SiteHeader v.0.0.0.0.1. The dependency became dirty when SiteHeader v2 became active and was subsequently acknowledged.'},
    {id:'runtime',title:'Stage Runtime Security',category:'Jali Platform',kind:'platform',updated:'2026-12-06',body:'The Stage preview is served from the active immutable release. It verifies the manifest and content hashes before serving. It uses a restrictive Content Security Policy with sandbox isolation and connect-src none. This first runtime milestone does not execute Java modules, SQL or compile components.'}
  ];

  function renderLogin() {
    return `<div class="login-screen"><div class="login-brand">${ico('logo',30)}<div><b>JALI</b><small>ECOSYSTEM WORKBENCH</small></div></div><div class="login-window"><div class="login-tabs"><span class="active">${tr('signIn','Sign in')}</span><span class="quiet">Self-hosted development workspace</span></div><div class="login-content"><div class="login-heading"><div class="login-mark">J</div><div><h1>Welcome back</h1><p>Sign in to your Jali workspace.</p></div></div><label>${tr('username','Username')}<input id="login-user" value="" autocomplete="username"></label><label>${tr('password','Password')}<div class="password-wrap"><input id="login-pass" type="password" value="" autocomplete="current-password"><button class="icon-btn" data-action="toggle-password">${ico('eye')}</button></div></label><div class="login-options"><span class="login-hint">Your session is protected by the Jali session policy.</span><a href="#" data-action="forgot-password">Forgot password?</a></div><button class="primary wide" data-action="login">Sign in <span>↵</span></button><div class="login-footer"><span class="status-dot"></span> Jali control plane <b>Local</b><span>·</span><a href="#" data-action="installation">Installation</a></div></div></div><div class="login-foot">Jali Ecosystem <span>·</span> Self-hosted development platform <span>·</span> Workbench</div></div>`;
  }

  function renderInstall() {
    const steps=['SQL Server Connection','System Database & Migrations','Local Administrator','Finish'];
    const page=state.installStep || 1;
    const progress=Math.round(page/4*100);
    let body='';
    if(page===1) body=`<div class="eyebrow">PAGE 01 / 04</div><h1>Connect to SQL Server</h1><p class="lead">Connect Jali to the SQL Server instance that hosts the Jali control database.</p>
      <div class="form-grid"><label class="full">System database JDBC URL<input id="install-jdbc-url" value="jdbc:sqlserver://localhost:1433;encrypt=true;trustServerCertificate=true;databaseName=JaliSystemDB"></label><label>SQL Server username<input id="install-db-user" autocomplete="username"></label><label class="full">SQL Server password<input id="install-db-pass" type="password" autocomplete="new-password"></label></div>
      <div class="notice-line warning">Current installer behavior: Jali connects to an existing JaliSystemDB. Automatic creation of a missing system database is not yet implemented; create it in SQL Server first, then connect here.</div>
      <div class="install-actions"><button class="secondary" data-action="install-check-status">Check current status</button><span class="flex-spacer"></span><button class="primary" data-action="install-connect-db">Connect & continue ${ico('forward',14)}</button></div>`;
    if(page===2) {
      const m=state.installMigrationStatus;
      body=`<div class="eyebrow">PAGE 02 / 04</div><h1>Validate the Jali system database</h1><p class="lead">Jali checks the schema migration ledger, validates checksums and applies only pending migrations.</p>
        <div class="status"><strong>${m ? (m.upToDate?'Schema is up to date':'Migration work is required') : 'Migration status not checked'}</strong><p>${m ? `Applied: ${m.appliedCount ?? '—'} · Pending: ${m.pendingCount ?? '—'} · History valid: ${m.historyValid ? 'Yes':'No'}` : 'Check the migration state before continuing.'}</p></div>
        <div class="install-actions"><button class="secondary" data-action="install-check-migrations">Check migration status</button><span class="flex-spacer"></span><button class="primary" data-action="install-apply-migrations" ${m?.upToDate && m?.historyValid?'disabled':''}>Apply missing migrations</button></div>
        <div class="install-actions"><button class="text-btn" data-action="install-back">Back</button><span class="flex-spacer"></span><button class="primary" data-action="install-next-admin" ${!m?.upToDate || !m?.historyValid?'disabled':''}>Continue ${ico('forward',14)}</button></div>
        ${m?.missingDefinitions?.length || m?.checksumMismatches?.length || m?.versionGaps?.length ? `<pre class="file-preview">${esc(JSON.stringify(m,null,2))}</pre>` : ''}`;
    }
    if(page===3) body=`<div class="eyebrow">PAGE 03 / 04</div><h1>Create the local System Administrator</h1><p class="lead">This account is stored in the local Jali configuration, is limited to loopback access and is created only once.</p>
      <div class="form-grid"><label>Administrator username<input id="install-admin-user" value="mainadmin" autocomplete="username"></label><label>Administrator password<input id="install-admin-pass" type="password" minlength="6" autocomplete="new-password"></label><label class="full">Confirm password<input id="install-admin-confirm" type="password" minlength="6" autocomplete="new-password"></label></div>
      <div class="notice-line">Minimum password length: 6 characters. Use a unique password even though this account is local-only.</div>
      <div class="install-actions"><button class="text-btn" data-action="install-back">Back</button><span class="flex-spacer"></span><button class="primary" data-action="install-create-admin">Create administrator ${ico('forward',14)}</button></div>`;
    if(page===4) body=`<div class="eyebrow">PAGE 04 / 04</div><h1>Complete installation</h1><p class="lead">Sign in once with the local administrator so Jali can close the installer and mark setup as complete.</p>
      <div class="form-grid"><label>Administrator username<input id="install-finish-user" value="${esc(state.installAdminUsername || 'mainadmin')}" autocomplete="username"></label><label class="full">Administrator password<input id="install-finish-pass" type="password" autocomplete="current-password"></label></div>
      <div class="notice-line"><span class="status-dot"></span> The installer routes will be closed after completion. Future visits to the installation URL will return to Login.</div>
      <div class="install-actions"><button class="text-btn" data-action="install-back">Back</button><span class="flex-spacer"></span><button class="primary" data-action="install-complete">Finish installation</button></div>`;
    return `<div class="install-screen"><header class="install-top"><div class="login-brand">${ico('logo',26)}<div><b>JALI</b><small>ECOSYSTEM SETUP</small></div></div><span class="install-label">First-time setup wizard</span><button class="text-btn" data-action="login">Back to sign in</button></header>
      <div class="install-book"><aside class="install-pages"><small>INSTALLATION GUIDE</small>${steps.map((step,i)=>`<div class="install-step ${page===i+1?'active':''} ${page>i+1?'complete':''}"><span>${page>i+1?'✓':i+1}</span><div><b>${step}</b><small>${['Connect to Microsoft SQL Server','Validate schemas and migrations','Create local main administrator','Review and finish'][i]}</small></div></div>`).join('')}<div class="install-progress"><div><span>Setup progress</span><b>${page} of 4</b></div><i><span style="width:${progress}%"></span></i></div></aside><main class="install-page">${body}<div class="page-turn">${String(page).padStart(2,'0')} / 04 <span>Jali Ecosystem installation</span></div></main></div></div>`;
  }

  const viewPermission = {
    database:'db:read',
    ui:'component:read',
    services:'webservice:read',
    vc:'vc:read',
    deploy:'deploy:read',
    files:'config:read',
    docs:'config:read',
    servers:'server:read'
  };
  const adminOnlyViews = new Set(['templates','users','security','settings']);
  function artifactReadPermission(kind) {
    if (['page','component'].includes(String(kind).toLowerCase())) return 'component:read';
    if (['table','procedure','view'].includes(String(kind).toLowerCase())) return 'db:read';
    if (['ws.easy','ws.java'].includes(String(kind).toLowerCase())) return 'webservice:read';
    return null;
  }
  function permissionAllows(required) {
    if (state.userInfo?.administrator) return true;
    if (!required || !state.project) return false;
    const requirements = Array.isArray(required) ? required : [required];
    return requirements.every(permission => {
      const target = `proj:${state.project}:${permission}`.split(':');
      return (state.projectPermissions || []).some(grant => {
        if (grant === '*') return true;
        const parts = String(grant).split(':');
        if (parts.length !== target.length) return false;
        return parts.every((part, index) => part === '*' || part.toLowerCase() === target[index].toLowerCase());
      });
    });
  }
  function canOpenView(view) {
    if (state.userInfo?.administrator) return true;
    if (adminOnlyViews.has(view)) return false;
    if (view === 'dashboard' || view === 'projects' || view === 'search') return true;
    return permissionAllows(viewPermission[view]);
  }
  function renderNav() {
    const activity = [['explorer','projects','Explorer'],['search','search','Search'],['source','vc','Source Control'],['run','deploy','Run and Deploy'],['web','services','Web Services'],['docs','docs','Documentation']]
      .filter(([,view]) => canOpenView(view));
    const visibleGroups = nav.map(group => ({...group, items:group.items.filter(([id])=>canOpenView(id))})).filter(group=>group.items.length);
    return `<div class="activity-bar">${activity.map(([ic,v,l])=>`<button class="activity-item ${state.view===v?'active':''}" title="${l}" data-view="${v}">${ico(ic,19)}</button>`).join('')}<div class="activity-spacer"></div>${state.userInfo?.administrator?`<button class="activity-item" title="Settings" data-view="settings">${ico('settings',19)}</button>`:''}<button class="activity-user" data-action="profile">${esc(userInitials())}</button></div><aside class="side-panel"><div class="side-heading"><span>JALI WORKSPACE</span><button class="icon-btn tiny" data-action="side-more" title="More actions">${ico('more')}</button></div><div class="project-chooser"><div class="project-badge">J</div><div class="project-chooser-meta"><small>PROJECT</small><select id="project-select">${projects.map(p=>`<option value="${esc(p.code)}" ${state.project===p.code?'selected':''}>${esc(p.code)}</option>`).join('')}</select></div><span class="online-led"></span></div><div class="nav-scroll">${visibleGroups.map(group=>`<section class="nav-group"><div class="nav-group-title"><span>${state.locale==='fa'?`<span class="fa-text" lang="fa">${group.groupFa}</span>`:group.group}</span><button class="icon-btn tiny" data-action="nav-group">⌄</button></div>${group.items.map(([id,label,ic])=>`<button class="nav-link ${state.view===id?'active':''}" data-view="${id}">${ico(ic,16)}<span>${tr(id,label)}</span>${id==='vc' && ((state.dependencyGraph?.dirtyCount||0)+(state.dependencyGraph?.blockedCount||0)>0) ? `<i class="dirty-pill">${(state.dependencyGraph?.dirtyCount||0)+(state.dependencyGraph?.blockedCount||0)}</i>` : ''}</button>`).join('')}</section>`).join('')}</div><div class="side-bottom"><div class="avatar-mini">${esc(userInitials())}</div><div class="side-user"><b>${esc(state.userInfo?.displayName || state.userInfo?.username || 'Jali User')}</b><small>${state.userInfo?.administrator ? 'Local administrator' : 'Developer'}</small></div><button class="icon-btn" data-action="profile">${ico('more')}</button></div></aside>`;
  }

  function renderTopbar() {
    return `<header class="titlebar"><div class="titlebar-left"><span class="window-dot red"></span><span class="window-dot yellow"></span><span class="window-dot green"></span><nav class="menubar"><button data-action="menu-file">File</button><button data-action="menu-edit">Edit</button><button data-action="menu-view">View</button><button data-action="menu-go">Go</button><button data-action="menu-run">Run</button><button data-action="menu-help">Help</button></nav></div><div class="command-center"><span>⌕</span><input aria-label="Command Center" placeholder="Search files, commands, projects...  (Ctrl+P)" id="command-search"><kbd>Ctrl P</kbd></div><div class="titlebar-right"><span class="panel-live"><i></i> PANEL ONLINE</span><button class="icon-btn" data-action="theme" title="Toggle theme">${ico(state.theme==='dark'?'sun':'moon')}</button><button class="lang-toggle" data-action="language">${state.locale==='en'?'FA':'EN'}</button><button class="user-menu" data-action="profile"><span class="avatar-mini">${esc(userInitials())}</span><span>${esc(state.userInfo?.displayName || state.userInfo?.username || 'Jali User')}</span>⌄</button></div></header>`;
  }

  function renderStatus() {
    const projectLabel = state.project ? `Project: ${esc(state.project)}` : 'No project selected';
    const environmentLabel = state.view === 'deploy' || state.view === 'files'
      ? (state.env === 'PRODUCTION' ? 'Production view' : 'Stage workspace')
      : 'Management workspace';
    const sessionLabel = state.authenticated ? 'Session active' : 'Signed out';
    return `<footer class="statusbar" aria-label="Jali workspace status">
      <div class="status-left"><span class="status-brand">${ico('logo',12)} JALI</span><span class="status-connection"><i></i>${sessionLabel}</span></div>
      <div class="status-right"><span>${projectLabel}</span><span>${environmentLabel}</span></div>
    </footer>`;
  }

  const pageTitlesFa = {
    'Dashboard':'داشبورد', 'Projects':'پروژه‌ها', 'Database':'مدیریت پایگاه داده',
    'UI Builder':'طراحی صفحات و کامپوننت‌ها', 'Web Services':'وب‌سرویس‌ها',
    'Version Control':'کنترل نسخه', 'Stage / Production':'محیط Stage و Production',
    'File Explorer':'مدیریت فایل‌ها', 'Documentation':'مستندات', 'Users & Access':'کاربران و سطح دسترسی',
    'Security':'امنیت', 'Servers':'سرورها', 'Jali Engine Settings':'تنظیمات موتور Jali', 'Project Templates':'قالب‌های پروژه', 'Search':'جستجو'
  };
  const pageSubtitlesFa = {
    'Welcome back. Here is the current state of your workspace.':'وضعیت فعلی فضای کاری و پروژه‌های شما.',
    'Create and manage project workspaces, ports, contexts and user access.':'پروژه‌ها، پورت‌ها، Contextها و دسترسی کاربران را مدیریت کنید.',
    'Browse project schemas and work with the Stage database. Production is read-only.':'ساختار پایگاه داده پروژه را مشاهده و در محیط Stage ویرایش کنید. Production فقط خواندنی است.',
    'Create pages and reusable components. Artifacts and version manifests stay behind the scenes.':'صفحات و کامپوننت‌های قابل استفاده مجدد را ایجاد و ویرایش کنید.',
    'Build service endpoints and isolated Java modules for your project.':'Easy Web Services و Java Modules پروژه را مدیریت کنید.',
    'Browse your pages and components, inspect history and resolve dependency conflicts.':'تاریخچه نسخه‌ها و وابستگی‌های صفحات و کامپوننت‌ها را بررسی کنید.',
    'Review Stage releases and promote validated changes to Production.':'نسخه‌های Stage را بررسی و تغییرات تأییدشده را به Production منتقل کنید.',
    'Desktop-style filesystem navigation. Live listing and uploads require the protected filesystem API.':'فایل‌های پروژه را مانند فایل‌منیجر سیستم‌عامل مرور کنید؛ برای ورود به پوشه دوبار کلیک کنید.',
    'A living guide to Jali infrastructure and this project, built from active versions and user commits.':'راهنمای Jali و مستندات پروژه بر اساس نسخه‌های فعال و Commitها.',
    'Create database-backed developer accounts and assign project-scoped permissions.':'حساب توسعه‌دهندگان را ایجاد و دسترسی هر کاربر به پروژه‌ها و بخش‌ها را تعیین کنید.',
    'Security controls and policies for the Jali management plane.':'سیاست‌ها و کنترل‌های امنیتی Jali.',
    'Manage the Jali host and project runtime listeners.':'وضعیت سرور Jali و سرویس‌های اجرایی پروژه‌ها.',
    'Configure the management panel and Jali Engine itself.':'پورت، تنظیمات و رفتار خود Jali Engine را مدیریت کنید.'
  };
  function pageHead(title, subtitle, actions='') {
    const shownTitle = state.locale==='fa' ? `<span class="fa-text" lang="fa">${esc(pageTitlesFa[title] || title)}</span>` : esc(title);
    const shownSubtitle = state.locale==='fa' ? `<span class="fa-text" lang="fa">${esc(pageSubtitlesFa[subtitle] || subtitle)}</span>` : esc(subtitle);
    return `<div class="view-heading"><div><div class="breadcrumbs">Jali <span>/</span> ${shownTitle}</div><h1>${shownTitle}</h1><p>${shownSubtitle}</p></div><div class="view-actions">${actions}</div></div>`;
  }
  const btn = (label, action, cls='secondary', ic='') => `<button type="button" class="${cls}" data-action="${action}">${ic?ico(ic,14):''}${label}</button>`;
  const chip = (label, cls='') => `<span class="chip ${cls}">${label}</span>`;

  function renderDashboard() {
    const activeArtifacts=artifacts.filter(a=>a.activeVersion).length;
    const latestDeployment=state.deployments?.find(d=>d.status==='SUCCEEDED');
    const current=state.projectInfo || {};
    return `${pageHead('Dashboard','Welcome to your Jali development workspace.',state.userInfo?.administrator?btn('New project','new-project','primary','plus'):'')}
      <div class="dashboard-grid"><section class="welcome-strip"><div><div class="eyebrow">JALI WORKSPACE</div><h2>Welcome, ${esc(state.userInfo?.displayName || state.userInfo?.username || 'Developer')}.</h2><p>${state.project ? `Current project: ${esc(state.project)}` : 'Select or create a project to begin.'}</p><div class="welcome-actions"><button class="primary" data-view="projects">${ico('folder',14)}Open Project</button>${state.project ? btn('Open Stage','open-stage','secondary','run'):''}</div></div><div class="welcome-art"><div class="orbit orbit-a"></div><div class="orbit orbit-b"></div><div class="jali-glyph">J</div></div></section>
      <section class="metric-row"><div class="metric"><small>ACCESSIBLE PROJECTS</small><strong>${projects.length}</strong><span>Available to this account</span></div><div class="metric"><small>VERSIONED ARTIFACTS</small><strong>${artifacts.length}</strong><span>${activeArtifacts} with active versions</span></div><div class="metric"><small>DEPLOYMENTS</small><strong>${state.deployments?.length || 0}</strong><span>Current project history</span></div><div class="metric"><small>DEPENDENCY CONFLICTS</small><strong>${(state.dependencyGraph?.dirtyCount||0)+(state.dependencyGraph?.blockedCount||0)}</strong><span>${state.dependencyGraph?.acknowledgedCount||0} acknowledged</span></div></section>
      <div class="dashboard-columns"><section class="workbench-panel"><div class="panel-title"><div><b>Project workspace</b><small>Live project registry information</small></div>${chip(state.project?'CONNECTED':'NO PROJECT',state.project?'success':'warning')}</div><div class="health-list"><div><span class="health-icon">${ico('folder',15)}</span><span><b>${esc(current.name || state.project || 'No project selected')}</b><small>${esc(current.code || 'Select a project')}</small></span><em>${current.active?'REGISTERED':'—'}</em></div><div><span class="health-icon">${ico('db',15)}</span><span><b>Project databases</b><small>Stage and Production pools</small></span><em class="muted-text">METADATA API</em></div><div><span class="health-icon">${ico('deploy',15)}</span><span><b>Latest successful deployment</b><small>${esc(latestDeployment?.deploymentCode || 'No successful deployment found')}</small></span><em class="muted-text">${esc(latestDeployment?.status || '—')}</em></div></div></section>
      <section class="workbench-panel"><div class="panel-title"><div><b>Quick access</b><small>Continue in a Jali module</small></div></div><div class="recent-list"><button data-view="ui"><span class="file-type html">&lt;/&gt;</span><span><b>Pages & Components</b><small>Source folders and code editor</small></span></button><button data-view="database"><span class="file-type sql">DB</span><span><b>Database Manager</b><small>Project object metadata</small></span></button><button data-view="vc"><span class="file-type java">VC</span><span><b>Version Control</b><small>Artifact versions and dependencies</small></span></button></div></section></div>
      <section class="workbench-panel activity-panel"><div class="panel-title"><div><b>System state</b><small>Current connection and module availability</small></div>${chip('LIVE API DATA','success')}</div><div class="activity-table"><div><time>AUTH</time><b>${esc(state.userInfo?.username || 'Not signed in')}</b><span>${state.userInfo?.administrator?'Local administrator':'Developer session'}</span>${chip('AUTHENTICATED','success')}</div><div><time>PROJECT</time><b>${esc(state.project || 'None')}</b><span>${esc(current.stageContext || '')}</span>${chip(current.active?'REGISTERED':'UNAVAILABLE',current.active?'success':'warning')}</div><div><time>ARTIFACTS</time><b>${artifacts.length} artifacts</b><span>Live JaliVC listing</span>${chip('CONNECTED','success')}</div></div></section></div>`;
  }

  function renderProjects() {
    const rows = projects.map(p => `
      <tr>
        <td><button class="project-cell" data-action="select-project" data-code="${esc(p.code)}">
          <span class="project-icon">${esc((p.code||'J')[0])}</span>
          <span><b>${esc(p.name)}</b><small>${esc(p.stageContext || p.context || '')}</small></span>
        </button></td>
        <td class="mono">${esc(p.code)}</td>
        <td>${chip(p.active ? '● Registered' : 'Inactive', p.active ? 'success':'muted')}</td>
        <td>${chip(p.prodStatus || 'Not deployed','muted')}</td>
        <td class="mono">${esc(p.stagePort)} / ${esc(p.prodPort)}</td>
        <td>${p.memberCount == null ? '—' : esc(p.memberCount)}</td>
        <td><button class="icon-btn" data-action="select-project" data-code="${esc(p.code)}">${ico('chevron')}</button>${state.userInfo?.administrator?` <button class="tool-btn danger" data-action="archive-project" data-code="${esc(p.code)}" title="Archive project; databases are preserved">Archive</button>`:''}</td>
      </tr>`).join('');
    const selected = projects.find(p => p.code === state.project);
    return `${pageHead('Projects','Create and manage project workspaces, ports, contexts and user access.',state.userInfo?.administrator?btn('Create project','new-project','primary','plus'):'')}
      <section class="workbench-panel table-panel">
        <div class="table-toolbar"><div class="segmented"><button class="selected">Projects <small>${projects.length}</small></button></div>
        <div class="toolbar-right"><input class="compact-search" id="project-search" placeholder="Filter projects...">${btn('Refresh','refresh-projects','secondary','refresh')}</div></div>
        <table class="data-table"><thead><tr><th>PROJECT</th><th>CODE</th><th>REGISTRY</th><th>PRODUCTION</th><th>STAGE / PROD PORT</th><th>MEMBERS</th><th></th></tr></thead>
        <tbody>${rows || '<tr><td colspan="7">No accessible projects are registered for this account.</td></tr>'}</tbody></table>
      </section>
      ${selected ? `<div class="project-detail-strip"><div><small>SELECTED PROJECT</small><b>${esc(selected.code)}</b></div><div><small>STAGE CONTEXT</small><b>${esc(selected.stageContext)}</b></div><div><small>STAGE PORT</small><b>${esc(selected.stagePort)}</b></div><div><small>PRODUCTION PORT</small><b>${esc(selected.prodPort)}</b></div><button class="secondary" data-action="project-workspace">Open workspace ${ico('chevron',13)}</button></div>` : ''}`;
  }

  function currentDatabaseLabel() {
    if (state.dbActualName) return state.dbActualName;
    const configured = state.projectInfo?.databaseName || state.projectInfo?.dbName || state.projectInfo?.DbName || state.project + 'DB';
    return state.dbEnv === 'STAGE' ? `stage_${configured}` : configured;
  }

  function applyTheme(theme) {
    state.theme = theme === 'light' ? 'light' : 'dark';
    localStorage.setItem('jali-theme', state.theme);
    document.documentElement.dataset.theme = state.theme;
    document.documentElement.style.colorScheme = state.theme === 'light' ? 'light' : 'dark';
    const themeButton = $('[data-action="theme"]');
    if (themeButton) themeButton.innerHTML = ico(state.theme === 'dark' ? 'sun' : 'moon');
    $$('[data-action="set-theme"]').forEach(button => button.classList.toggle('selected', button.dataset.theme === state.theme));
  }

  function objectExplorer() {
    if (!['objects','query','connections','history'].includes(state.dbObjectTab)) state.dbObjectTab = 'objects';
    const schemas = state.dbSchemas || [];
    const objectRows = schemas.flatMap(s=>s.items.map(i=>({schema:s.name,type:i[0],name:i[1]})))
      .filter(o=>state.dbObjectFilter==='all'||o.type===state.dbObjectFilter);
    const sidebar = schemas.map(schema=>{
      const items=schema.items.filter(o=>state.dbObjectFilter==='all'||o[0]===state.dbObjectFilter);
      if(!items.length && state.dbObjectFilter!=='all') return '';
      return `<div class="schema-entry"><div class="schema-name">${ico('folder',14)} <b>${esc(schema.name)}</b><small>${items.length}</small></div>${items.map(o=>`<button class="object-entry ${state.dbSelectedObject?.schema===schema.name&&state.dbSelectedObject?.name===o[1]?'selected':''}" data-action="open-db-object" data-kind="${esc(o[0])}" data-schema="${esc(schema.name)}" data-name="${esc(o[1])}"><span class="object-symbol ${esc(o[0])}">${o[0]==='table'?'▦':o[0]==='procedure'?'ƒ':o[0]==='function'?'ƒ':'◫'}</span><span>${esc(o[1])}</span></button>`).join('') || '<div class="schema-empty">No objects in this schema yet.</div>'}</div>`;
    }).join('');
    const databaseLabel=currentDatabaseLabel();
    return `<div class="database-workspace">
      <div class="module-tabs">
        <button type="button" class="${state.dbObjectTab==='objects'?'active':''}" data-db-workspace-tab="objects">Object Explorer</button>
        <button type="button" class="${state.dbObjectTab==='query'?'active':''}" data-db-workspace-tab="query">Query Editor</button>
        <button type="button" class="${state.dbObjectTab==='connections'?'active':''}" data-db-workspace-tab="connections">Connections</button>
        <button type="button" class="${state.dbObjectTab==='history'?'active':''}" data-db-workspace-tab="history">SQL History</button>
      </div>
      <div class="db-main">
        <aside class="object-sidebar">
          <div class="object-sidebar-head"><b>OBJECT EXPLORER</b><div class="object-sidebar-actions">${state.dbEnv==='STAGE'&&permissionAllows('db:write')&&permissionAllows('db:execute')?`<button type="button" class="tool-btn" data-action="add-db-schema">+ Add schema</button>`:''}<button type="button" class="icon-btn tiny" data-action="db-refresh" title="Refresh">${ico('refresh',13)}</button></div></div>
          <div class="db-connection"><span class="db-led"></span><div><b title="Resolved project database">${esc(databaseLabel)}</b><small>${esc(state.project || 'No project')} · SQL Server · ${esc(state.dbEnv)}</small></div><span class="db-connection-state">${state.dbActualName?'LIVE':'CHECK'}</span></div>
          <div class="object-filter"><input placeholder="Filter schemas and objects..." id="object-filter"><button class="icon-btn tiny" title="Refresh">${ico('filter',13)}</button></div>
          <div class="schema-list">${sidebar || '<div class="muted-note">No objects match this filter.</div>'}</div>
        </aside>
        <section class="db-content">
          <div class="db-toolbar">
            <div class="env-switch">
              <button class="${state.dbEnv==='STAGE'?'selected':''}" data-action="db-env" data-env="STAGE">Stage ${state.dbEnv==='STAGE'?'<i></i>':''}</button>
              <button class="${state.dbEnv==='PRODUCTION'?'selected':''}" data-action="db-env" data-env="PRODUCTION">Production <span class="lock">⌑</span></button>
            </div>
            <div class="toolbar-right"><span class="db-target-name">${esc(databaseLabel)}</span>${btn('Open Query Editor','db-open-query','secondary','code')}${btn('Refresh','db-refresh','secondary','refresh')}</div>
          </div>
          ${state.dbObjectTab==='objects'?renderDbObjectDetails():state.dbObjectTab==='query'?renderQueryEditor():state.dbObjectTab==='history'?renderDatabaseHistory():renderDatabaseConnections()}
        </section>
      </div>
    </div>`;
  }

  async function refreshDatabaseHistory() {
    if (!state.project) { state.dbHistory = []; return []; }
    try {
      const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/history?limit=250`);
      state.dbHistory = Array.isArray(result.items) ? result.items : [];
      return state.dbHistory;
    } catch (error) {
      state.dbHistory = [];
      if (error.status !== 403) console.warn('Database SQL history unavailable:', error);
      throw error;
    }
  }

  async function inspectDatabaseHistory(kind, artifactName, version) {
    try {
      const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/history/${encodeURIComponent(kind)}/${encodeURIComponent(artifactName)}/${encodeURIComponent(version)}`);
      const meta = result.metadata || {};
      const title = `${meta.schema ? meta.schema + '.' : ''}${meta.objectName || artifactName} · ${version}`;
      openModal(title,
        `<div class="db-version-source"><div class="db-version-context"><b>${esc(meta.operation || kind)}</b><span>${esc(meta.schema ? meta.schema + '.' : '')}${esc(meta.objectName || artifactName)}</span><p>${esc(meta.message || '')}</p><small>${esc(meta.purpose || '')}</small></div><pre>${esc(result.source || '(No SQL source was stored for this version)')}</pre></div>`,
        btn('Close','close-modal','secondary'));
    } catch (error) {
      toast('Could not inspect database version: ' + error.message, 'error');
    }
  }

  function renderDatabaseHistory() {
    const items = state.dbHistory || [];
    const rows = items.map(item => {
      const kind = String(item.kind || '').toUpperCase();
      const name = item.schema ? `${item.schema}.${item.objectName}` : (item.objectName || item.artifactName);
      const stateChip = item.deleted
        ? chip('CURRENT STATE · DROPPED','warning')
        : (item.active ? chip('ACTIVE','success') : '');
      return `<tr>
        <td><span class="object-symbol ${esc(String(item.kind||'').replace(/[^a-z]/gi,''))}">${esc(kind)}</span></td>
        <td><b>${esc(name)}</b>${item.deleted ? ` ${chip('DROPPED','warning')}` : ''}<small>${esc(item.operation || '')}</small><div class="db-history-commit">${esc(item.message || '')}</div><small>${esc(item.purpose || '')}</small></td>
        <td><b>${esc(item.version)}</b>${stateChip}</td>
        <td>${esc(item.authorName || 'Unknown')}</td>
        <td>${esc(item.createdAt || '')}</td>
        <td><button class="tool-btn" data-action="inspect-database-history" data-kind="${esc(item.kind)}" data-artifact-name="${esc(item.artifactName)}" data-version="${esc(item.version)}">Inspect SQL</button></td>
      </tr>`;
    }).join('');
    return `<div class="database-history-page">
      <div class="connection-page-head"><div><h2>Database Version History</h2><p>Immutable history for Stage database structure changes. Data-row operations and EXEC calls are audited, not committed as schema versions.</p></div><button class="secondary" data-action="refresh-database-history">↻ Refresh</button></div>
      <div class="notice-line">Tables, Procedures, Views, Functions and other persistent database DDL are tracked here. Production is never modified by this history view.</div>
      <div class="db-grid-wrap"><table class="data-table"><thead><tr><th>TYPE</th><th>DATABASE OBJECT</th><th>VERSION</th><th>AUTHOR</th><th>CREATED</th><th></th></tr></thead><tbody>${rows || '<tr><td colspan="6" class="empty-grid">No database structure versions have been recorded yet.</td></tr>'}</tbody></table></div>
      <div class="db-history-footer">Showing ${items.length} recent database version record(s).</div>
    </div>`;
  }

  function renderDbObjectDetails() {
    const obj=state.dbSelectedObject;
    if(!obj) return `<div class="object-detail"><div class="empty-object"><div class="empty-icon">${ico('table',27)}</div><h2>Select a database object</h2><p>Choose a table, view, procedure or function inside its schema folder. All database schema and object changes are written and executed in Query Editor; successful Stage changes are versioned automatically.</p>${state.dbEnv==='STAGE'&&permissionAllows('db:execute')?btn('Open Query Editor','db-open-query','primary','code'):''}</div></div>`;
    const table=obj.kind==='table';
    const columns=state.dbSelectedColumns||[];
    const deleted=state.dbSelectedDeleted===true;
    const tab=deleted?'history':(state.dbDetailTab||'columns');
    const writable=state.dbEnv==='STAGE'&&permissionAllows('db:write');
    const canDdl=writable&&permissionAllows('db:execute');
    let body='';
    if(tab==='columns') {
      body=`<div class="db-object-columns"><table class="data-table"><thead><tr><th>#</th><th>COLUMN</th><th>TYPE</th><th>NULL</th><th>IDENTITY</th></tr></thead><tbody>${columns.map(c=>`<tr><td>${esc(readField(c,'OrdinalPosition'))}</td><td><b>${esc(readField(c,'ColumnName'))}</b></td><td>${esc(dbColumnTypeLabel(c))}</td><td>${Boolean(Number(readField(c,'IsNullable')))||readField(c,'IsNullable')===true?'YES':'NO'}</td><td>${Boolean(Number(readField(c,'IsIdentity')))||readField(c,'IsIdentity')===true?'YES':'NO'}</td></tr>`).join('')||'<tr><td colspan="5">No column metadata is available.</td></tr>'}</tbody></table></div>`;
    } else if(tab==='data' && table) {
      const data=state.dbSelectedRows;
      if(state.dbRowsLoading) body='<div class="db-load-state">Loading table rows…</div>';
      else if(state.dbRowsError) body=`<div class="notice-box error">${esc(state.dbRowsError)}</div>`;
      else if(!data) body=`<div class="db-load-state">${btn('Load table data','db-browse-data','primary','run')}</div>`;
      else {
        const cols=data.columns||[];
        const pk=new Set(data.primaryKey||[]);
        const hasPrimaryKey=pk.size>0;
        const canEditRows=writable&&hasPrimaryKey;
        const meta=data.columnMetadata||[];
        const rows=(data.rows||[]).map((row,i)=>`<tr data-row-index="${i}"><td class="row-number">${data.offset+i+1}</td>${cols.map(c=>{
          const value=readField(row,c); const columnMeta=meta.find(x=>String(readField(x,'ColumnName')).toLowerCase()===String(c).toLowerCase());
          const readonly=!canEditRows||pk.has(c)||Boolean(readField(columnMeta||{},'IsIdentity'))||Boolean(readField(columnMeta||{},'IsComputed'));
          return `<td>${readonly?`<span class="db-cell-readonly">${esc(formatDbValue(value))}</span>`:`<input class="db-cell-editor" data-row-column="${esc(c)}" value="${esc(value===null||value===undefined?'':String(value))}" aria-label="${esc(c)}">`}</td>`;
        }).join('')}<td class="db-row-actions">${canEditRows?`<button class="tool-btn" data-action="save-db-row" data-row-index="${i}">Save</button><button class="tool-btn danger" data-action="delete-db-row" data-row-index="${i}">Delete</button>`:writable?'<span class="muted-note">Primary key required</span>':'<span class="muted-note">Read only</span>'}</td></tr>`).join('');
        body=`<div class="db-data-toolbar"><div><b>${data.totalRows} rows</b><small>${hasPrimaryKey?'Primary-key ordered':'No primary key; row editing is disabled to prevent ambiguous updates'}</small></div><span class="flex-spacer"></span>${writable?btn('Insert row','insert-db-row','primary','plus'):chip('READ ONLY','warning')}${btn('Refresh','db-browse-data','secondary','refresh')}</div><div class="db-grid-wrap"><table class="db-result-table editable-db-grid"><thead><tr><th class="row-number">#</th>${cols.map(c=>`<th>${esc(c)}</th>`).join('')}<th>ACTIONS</th></tr></thead><tbody>${rows||`<tr><td colspan="${cols.length+2}" class="empty-grid">No rows returned.</td></tr>`}</tbody></table></div><div class="db-grid-footer"><span>${data.totalRows} total · Page size ${data.limit} · ${data.stablePaging?'Stable primary-key paging':'Unstable row order'}</span><div>${btn('Previous','db-page-prev','secondary') }<span> ${data.totalRows===0?0:data.offset+1}–${Math.min(data.offset+(data.rows||[]).length,data.totalRows)} of ${data.totalRows} </span>${btn('Next','db-page-next','secondary')}</div></div>${!hasPrimaryKey&&writable?'<div class="notice-line warning">Add a primary key in Query Editor to enable safe inline row updates and deletes. Insert remains available.</div>':''}${data.notice?`<div class="notice-line warning">${esc(data.notice)}</div>`:''}`;
      }
    } else if(tab==='definition') {
      const definition=state.dbSelectedDefinition;
      body=definition?.definitionAvailable
        ? `<div class="db-definition-toolbar"><span>${esc(definition.objectType||'SQL DEFINITION')} · READ ONLY</span><span>Live SQL Server definition</span></div><pre class="db-definition-code">${esc(state.dbObjectDefinitionText||definition.definition||'')}</pre>`
        : `<div class="db-load-state">${definition?.message?esc(definition.message):'This object does not expose a SQL definition through SQL Server metadata.'}</div>`;
      if(['procedure','view','function'].includes(obj.kind)) body+=`<div class="db-definition-actions">${btn('Open in Query Editor','open-db-definition-in-query','primary','code')}${btn('Version history','db-object-history','secondary','history')}</div>`;
    } else if(tab==='history') {
      body=`<div class="db-history-list">${(state.dbObjectVersions||[]).map(v=>`<div class="db-history-row"><div><b>${esc(v.version)} ${v.active?chip('ACTIVE','success'):''}</b><small>${esc(v.createdAt||'')} · ${esc(v.authorName||'Unknown author')}</small><p>${esc(v.message||'')}</p><small>${esc(v.purpose||'')}</small></div><button class="tool-btn" data-action="inspect-db-version" data-version="${esc(v.version)}">Inspect</button></div>`).join('')||'<div class="dep-empty">No committed database object versions were found yet.</div>'}</div>`;
    }
    const tabs=deleted
      ? `<div class="db-object-tabs"><button class="active" data-action="db-object-tab" data-tab="history">Versions</button></div>`
      : `<div class="db-object-tabs"><button class="${tab==='columns'?'active':''}" data-action="db-object-tab" data-tab="columns">${table?'Columns':'Overview'}</button>${table?`<button class="${tab==='data'?'active':''}" data-action="db-object-tab" data-tab="data">Data</button>`:`<button class="${tab==='definition'?'active':''}" data-action="db-object-tab" data-tab="definition">SQL Definition</button>`}<button class="${tab==='history'?'active':''}" data-action="db-object-tab" data-tab="history">Versions</button></div>`;
    const permissionNote=deleted?chip('DELETED IN STAGE · HISTORY RETAINED','warning'):(state.dbEnv==='PRODUCTION'?chip('PRODUCTION · READ ONLY','warning'):chip('STAGE DATABASE','success'));
    const actions=deleted?'':table?btn('Browse data','db-browse-data','secondary','table'):'';
    return `<div class="db-object-workspace"><div class="db-object-heading"><div><div class="eyebrow">${esc(obj.kind.toUpperCase())} · ${esc(obj.schema)}</div><h2>${esc(obj.name)}</h2><p>${esc(state.project)} · ${deleted?'deleted from Stage; immutable history remains available':`${esc(state.dbEnv)} · live SQL Server metadata`}</p></div><div class="db-object-actions">${permissionNote}${actions}</div></div>${tabs}<div class="db-object-body">${body}</div></div>`;
  }

  function dbColumnTypeLabel(column) {
    const type=String(readField(column,'DataType')||'').toUpperCase();
    const bytes=Number(readField(column,'MaxLengthBytes'));
    if(!type)return 'UNKNOWN';
    if(['NVARCHAR','VARCHAR','NCHAR','CHAR','VARBINARY','BINARY'].includes(type)) {
      if(bytes===-1)return `${type}(MAX)`;
      const length=type.startsWith('N')?Math.floor(bytes/2):bytes;
      return `${type}(${length})`;
    }
    if(['DECIMAL','NUMERIC'].includes(type))return `${type}(${readField(column,'NumericPrecision')},${readField(column,'NumericScale')})`;
    if(['DATETIME2','DATETIMEOFFSET','TIME'].includes(type))return `${type}(${readField(column,'NumericScale')})`;
    return type;
  }

  function formatDbValue(value) {
    if(value===null || value===undefined) return 'NULL';
    if(value instanceof Uint8Array) return `[binary ${value.length} bytes]`;
    if(typeof value==='object') return JSON.stringify(value);
    return String(value);
  }

  function queryTabsStorageKey() {
    return `jali-db-query-tabs:${state.project||'none'}:${state.dbEnv||'STAGE'}`;
  }
  function normalizeQueryTab(tab,index) {
    const id=String(tab?.id||`q${index+1}`);
    return {
      id, name:String(tab?.name||`Query-${String(index+1).padStart(2,'0')}.sql`),
      sql:String(tab?.sql||''), result:tab?.result||null, error:String(tab?.error||''),
      diagnosticLine:Number(tab?.diagnosticLine)||0, diagnosticColumn:Number(tab?.diagnosticColumn)||0,
      validating:false, syntaxMessage:String(tab?.syntaxMessage||''), running:false,
      undo:Array.isArray(tab?.undo)?tab.undo:[], redo:Array.isArray(tab?.redo)?tab.redo:[]
    };
  }
  function ensureQueryTabs() {
    if(Array.isArray(state.dbQueryTabs)&&state.dbQueryTabs.length) {
      // Preserve object identity: in-flight query requests update their tab object.
      state.dbQueryTabs.forEach((tab,index)=>{
        if(!tab.id)tab.id=`q${index+1}`;
        if(!tab.name)tab.name=`Query-${String(index+1).padStart(2,'0')}.sql`;
        if(typeof tab.sql!=='string')tab.sql='';
        if(!Array.isArray(tab.undo))tab.undo=[];
        if(!Array.isArray(tab.redo))tab.redo=[];
        if(typeof tab.running!=='boolean')tab.running=false;
        if(typeof tab.validating!=='boolean')tab.validating=false;
        if(typeof tab.syntaxMessage!=='string')tab.syntaxMessage='';
      });
      if(!state.dbQueryTabs.some(t=>t.id===state.activeDbQueryTabId)) state.activeDbQueryTabId=state.dbQueryTabs[0].id;
      return;
    }
    const key=queryTabsStorageKey();
    try {
      const saved=JSON.parse(localStorage.getItem(key)||'null');
      if(Array.isArray(saved)&&saved.length) {
        state.dbQueryTabs=saved.map(normalizeQueryTab);
        const activeId=localStorage.getItem(`${key}:active`);
        state.activeDbQueryTabId=state.dbQueryTabs.some(t=>t.id===activeId)?activeId:state.dbQueryTabs[0].id;
        state.nextDbQueryId=Math.max(2,...state.dbQueryTabs.map(t=>Number(String(t.id).replace(/\D/g,''))+1||2));
      }
    } catch(_) { }
    if(!Array.isArray(state.dbQueryTabs)||!state.dbQueryTabs.length) {
      state.dbQueryTabs=[normalizeQueryTab({id:'q1',name:'Query-01.sql',sql:state.queryCode||codeSamples.sql,result:null,error:'',undo:[],redo:[]},0)];
      state.activeDbQueryTabId='q1'; state.nextDbQueryId=2;
    }
    syncActiveQueryState();
  }
  function activeQueryTab() {
    ensureQueryTabs();
    return state.dbQueryTabs.find(t=>t.id===state.activeDbQueryTabId)||state.dbQueryTabs[0];
  }
  function syncActiveQueryState() {
    const tab=state.dbQueryTabs?.find(t=>t.id===state.activeDbQueryTabId)||state.dbQueryTabs?.[0];
    if(!tab)return;
    state.activeDbQueryTabId=tab.id; state.queryCode=tab.sql; state.queryResult=tab.result;
    state.queryError=tab.error||''; state.dbQueryDiagnostic=tab.diagnosticLine?{line:tab.diagnosticLine,message:tab.error||''}:null;
  }
  function persistQueryTabs() {
    const key=queryTabsStorageKey();
    // Persist drafts and local undo history, but keep result payloads in memory.
    // SQL result grids can be large and should not exhaust browser localStorage.
    const drafts=(state.dbQueryTabs||[]).map(tab=>({
      id:tab.id, name:tab.name, sql:tab.sql,
      undo:Array.isArray(tab.undo)?tab.undo.slice(-state.dbQueryHistoryLimit):[],
      redo:Array.isArray(tab.redo)?tab.redo.slice(-state.dbQueryHistoryLimit):[]
    }));
    try {
      localStorage.setItem(key,JSON.stringify(drafts));
      localStorage.setItem(`${key}:active`,state.activeDbQueryTabId||'');
    } catch(_) { toast('Query drafts could not be fully saved to browser storage.','warning'); }
  }
  function newQueryTab() {
    ensureQueryTabs();
    if(state.dbQueryTabs.length>=24){toast('A maximum of 24 query tabs can be open at once.','warning');return;}
    saveActiveQueryDraft();
    const n=state.nextDbQueryId++;
    const tab=normalizeQueryTab({id:`q${n}`,name:`Query-${String(n).padStart(2,'0')}.sql`,sql:'',result:null,error:'',undo:[],redo:[]},n-1);
    state.dbQueryTabs.push(tab); state.activeDbQueryTabId=tab.id; syncActiveQueryState(); persistQueryTabs(); render(); $('#code-input')?.focus();
  }
  function selectQueryTab(id) {
    sqlValidationSequence++;
    saveActiveQueryDraft();
    if(!state.dbQueryTabs?.some(t=>t.id===id))return;
    state.activeDbQueryTabId=id; syncActiveQueryState(); persistQueryTabs(); render(); $('#code-input')?.focus();
  }
  function closeQueryTab(id) {
    sqlValidationSequence++;
    const tabs=state.dbQueryTabs||[]; const index=tabs.findIndex(t=>t.id===id); if(index<0)return;
    if(tabs[index].running){toast('Wait for this query to finish before closing its tab.','warning');return;}
    if(tabs.length===1){tabs[0].sql='';tabs[0].result=null;tabs[0].error='';tabs[0].diagnosticLine=0;tabs[0].diagnosticColumn=0;tabs[0].undo=[];tabs[0].redo=[];tabs[0].syntaxMessage='';syncActiveQueryState();persistQueryTabs();render();$('#code-input')?.focus();return;}
    tabs.splice(index,1); if(state.activeDbQueryTabId===id) state.activeDbQueryTabId=tabs[Math.max(0,index-1)].id;
    syncActiveQueryState();persistQueryTabs();render();
  }
  function saveActiveQueryDraft() {
    const tab=activeQueryTab(); const input=$('#code-input'); if(!tab||!input||state.view!=='database'||state.dbObjectTab!=='query')return;
    tab.sql=input.value; state.queryCode=tab.sql; persistQueryTabs();
  }
  function renderQueryEditor() {
    ensureQueryTabs();
    const tab=activeQueryTab(); syncActiveQueryState();
    const canRead=permissionAllows('db:read');
    const dbName=currentDatabaseLabel();
    const result=tab.result;
    let output='';
    if(tab.running) output='<div class="db-query-message">Executing SQL against the selected project database…</div>';
    else if(tab.error) output=`<div class="db-query-error">${ico('alert',15)} ${esc(tab.error)} ${tab.diagnosticLine?`<small>SQL Server reported an error near line ${tab.diagnosticLine}, column ${tab.diagnosticColumn||1}; the editor line is underlined.</small>`:''}</div>`;
    else if(!result) output='<div class="db-query-message">Run SQL against the selected project database. Stage data operations execute directly; schema/object changes are versioned. Production is read-only.</div>';
    else if (Array.isArray(result.resultSets)) {
      const sets = result.resultSets;
      output = sets.map((set, index) => {
        const cols = set.columns || [];
        return `<div class="db-result-meta"><span>Result set ${index + 1} · ${set.rowCount ?? (set.rows || []).length} row(s)</span><span>${set.truncated ? 'Display capped at 500 rows' : 'Complete result set'}</span></div><div class="db-grid-wrap query-results-grid"><table class="db-result-table"><thead><tr>${cols.map(c=>`<th>${esc(c)}</th>`).join('')}</tr></thead><tbody>${(set.rows||[]).map(row=>`<tr>${cols.map(c=>`<td title="${esc(formatDbValue(readField(row,c)))}">${esc(formatDbValue(readField(row,c)))}</td>`).join('')}</tr>`).join('')||`<tr><td colspan="${Math.max(cols.length,1)}" class="empty-grid">No rows returned.</td></tr>`}</tbody></table></div>`;
      }).join('');
      if (result.updateCounts?.length) output += `<div class="db-result-meta"><span>Statement update counts</span><span>${result.updateCounts.map((count, i) => `#${i + 1}: ${count}`).join(' · ')}</span></div>`;
      output += `<div class="notice-line success">${esc(result.message || (result.versioned ? 'Stage SQL completed and was versioned.' : 'SQL execution completed.'))}${result.version ? ` · Version ${esc(result.version)}` : ''}${Array.isArray(result.versions) && result.versions.length>1 ? ` · ${result.versions.length} object versions` : ''}</div>`;
    } else {
      const cols=result.columns||[];
      output=`<div class="db-result-meta"><span>${result.rowCount} row(s) · ${result.elapsedMs} ms</span><span>${result.truncated?'Result capped at '+result.maxRows+' rows':'Query completed'}</span></div><div class="db-grid-wrap query-results-grid"><table class="db-result-table"><thead><tr>${cols.map(c=>`<th>${esc(c)}</th>`).join('')}</tr></thead><tbody>${(result.rows||[]).map(row=>`<tr>${cols.map(c=>`<td title="${esc(formatDbValue(readField(row,c)))}">${esc(formatDbValue(readField(row,c)))}</td>`).join('')}</tr>`).join('')||`<tr><td colspan="${Math.max(cols.length,1)}" class="empty-grid">No rows returned.</td></tr>`}</tbody></table></div>`;
    }
    const tabs=state.dbQueryTabs.map(t=>`<div class="db-query-tab ${t.id===tab.id?'active':''} ${t.sql!==''?'has-content':''} ${t.error||t.diagnosticLine?'has-error':''}"><button class="db-query-tab-select" data-action="select-query-tab" data-id="${esc(t.id)}"><span class="sql-dot">▦</span>${esc(t.name)}${t.error||t.diagnosticLine?' <i class="query-tab-error"></i>':''}${t.running?' <i class="query-tab-running"></i>':''}</button><button class="db-query-tab-close" data-action="close-query-tab" data-id="${esc(t.id)}" title="Close tab" ${t.running?'disabled':''}>×</button></div>`).join('');
    const diagnostic=tab.diagnosticLine?`<span class="db-error-indicator" title="${esc(tab.syntaxMessage||tab.error||'SQL syntax error')}">● ${esc(tab.syntaxMessage||'SQL error')} · line ${tab.diagnosticLine}${tab.diagnosticColumn?`, column ${tab.diagnosticColumn}`:''}</span>`:(tab.validating?'<span class="db-validating">◌ Checking SQL syntax…</span>':'<span class="db-editor-ready">● SQL editor ready</span>');
    return `<div class="editor-workspace db-query"><div class="editor-top-tabs db-query-tabs"><div class="db-query-tab-strip">${tabs}</div><button class="db-query-new" data-action="new-query-tab" title="New query tab · Ctrl+N">${ico('plus',13)} New query</button><span class="flex-spacer"></span><span class="editor-connect-label"><i></i> ${esc(dbName)} · ${esc(state.dbEnv)}</span></div><div class="editor-tools"><button data-action="run-query" class="run-query" ${!canRead||tab.running?'disabled':''} title="Run SQL. Data operations execute directly; schema/object changes ask for a commit and create versions.">▶ Run SQL <kbd>Ctrl+Enter</kbd></button><button data-action="undo-query" title="Undo · Ctrl+Z" ${tab.undo?.length?'':'disabled'}>↶ Undo</button><button data-action="redo-query" title="Redo · Ctrl+Y" ${tab.redo?.length?'':'disabled'}>↷ Redo</button><button data-action="format-sql">Format SQL</button><button data-action="show-suggestions">IntelliSense <kbd>Ctrl Space</kbd></button><button data-action="validate-sql">Check syntax</button><span class="flex-spacer"></span><span class="editor-muted">${state.dbEnv==='PRODUCTION'?'Production · READ ONLY':'Stage · SQL execution · DDL versioning'}</span></div>${editorSurface('sql','query')}<div class="db-editor-feedback">${diagnostic}<span class="flex-spacer"></span><span>${esc(state.project)} · ${esc(state.dbEnv)} · ${esc(tab.name)} · SQL Server</span></div><div class="query-output"><div class="query-output-head"><span>RESULTS / MESSAGES</span><span>${result?`${result.elapsedMs} ms`:tab.running?'Running':'Ready'}</span></div><div class="query-output-content">${output}</div></div></div>`;
  }

  function renderDatabaseConnections() {
    const configured = state.projectInfo?.databaseName || state.projectInfo?.dbName || state.projectInfo?.DbName || `${state.project || 'Project'}DB`;
    const stageName = state.dbEnv === 'STAGE' ? currentDatabaseLabel() : `stage_${configured}`;
    const productionName = state.dbEnv === 'PRODUCTION' ? currentDatabaseLabel() : configured;
    return `<div class="connection-page">
      <div class="connection-page-head"><div><h2>Database Connections</h2><p>Project-scoped database pools resolved by Jali. Credentials and raw JDBC secrets are never sent to the browser.</p></div>${chip('PROJECT SCOPED','info')}</div>
      <div class="connection-grid">
        <section class="connection-card"><div class="connection-card-head"><b>Stage</b>${chip('STAGE TARGET','success')}</div><span class="mono">${esc(stageName)}</span><p>Project: <strong>${esc(state.project || 'No project selected')}</strong></p><p>Stage is the development database. Schema and data changes are versioned or audited.</p></section>
        <section class="connection-card"><div class="connection-card-head"><b>Production</b>${chip('READ ONLY','warning')}</div><span class="mono">${esc(productionName)}</span><p>Project: <strong>${esc(state.project || 'No project selected')}</strong></p><p>Production is inspected here only. Writes require the separate promotion workflow.</p></section>
      </div>
      <div class="notice-box warning">Connection editing is not enabled yet. JDBC URL, username and password changes will be added through a protected project-configuration API; saved credentials are intentionally never displayed.</div>
      <div class="connection-actions"><button type="button" class="secondary" data-db-workspace-tab="objects">Open Object Explorer</button><button type="button" class="secondary" data-db-workspace-tab="query">Open Query Editor</button></div>
    </div>`;
  }

  async function switchDatabaseWorkspaceTab(next) {
    if (!['objects','query','connections','history'].includes(next)) return;
    saveActiveQueryDraft();
    state.dbObjectTab = next === 'startup' ? 'objects' : next;
    if (next === 'query') ensureQueryTabs();
    if (next === 'history' && state.project) await refreshDatabaseHistory();
    if (state.project && (!state.dbActualName || !Array.isArray(state.dbSchemas) || state.dbSchemas.length === 0)) {
      try { await refreshDatabaseMetadata(); }
      catch (error) { console.warn('Database metadata could not be refreshed:', error); }
    } else if (next === 'objects' && state.project) {
      try { await refreshDatabaseMetadata(); }
      catch (error) { console.warn('Database metadata could not be refreshed:', error); }
    }
    render();
    if (next === 'query') $('#code-input')?.focus();
  }

  function renderDatabase() {
    const badge = `<span class="env-label ${state.dbEnv==='STAGE'?'stage-label':'prod-label'}">● ${state.dbEnv}${state.dbEnv==='PRODUCTION'?' · READ ONLY':''}</span><button type="button" class="secondary" data-db-workspace-tab="connections">${ico('db',14)}Open connections</button>`;
    const loadError = state.dbLoadError ? `<div class="notice-box error db-load-error">Database metadata could not be loaded: ${esc(state.dbLoadError)} <button type="button" class="tool-btn" data-action="db-refresh">Retry</button></div>` : '';
    return `${pageHead('Database','Browse project schemas and work with the Stage database. Production is read-only.',badge)}${loadError}${objectExplorer()}`;
  }

  function editorSurface(kind='page',view='ui') {
    const key = kind==='sql'?'sql':kind;
    const sample = (view==='ui' || view==='services') ? (state.activeFiles?.[state.activeFilePath] ?? '')
      : view==='db-code' ? (state.dbObjectDefinitionText || '')
      : (key==='sql' && state.queryCode ? state.queryCode : (codeSamples[key] || codeSamples.page));
    const moduleWritePermission = view==='ui' ? 'component:write' : view==='services' ? 'webservice:write' : null;
    const lacksModuleWrite = moduleWritePermission && !permissionAllows(moduleWritePermission);
    const readOnly = (view==='ui' && (!state.editorEditable || lacksModuleWrite))
      || (view==='services' && (!state.serviceEditable || lacksModuleWrite))
      || (view==='db-code' && (!state.dbCodeEditable || state.dbEnv!=='STAGE' || !permissionAllows('db:write') || !permissionAllows('db:execute')));
    return `<div class="editor-canvas" data-kind="${kind}"><div class="line-gutter" id="editor-gutter"></div><pre class="syntax-layer" id="syntax-layer" aria-hidden="true"></pre><textarea id="code-input" ${readOnly?'readonly':''} spellcheck="false" autocapitalize="off" autocomplete="off" autocorrect="off" aria-label="Code editor">${esc(sample)}</textarea><div id="suggestion-list" class="suggestion-list hidden"></div></div>`;
  }

  function renderDependencyPanel(readOnly=false) {
    const composer = readOnly
      ? `<div class="notice-box">This access profile can inspect pinned dependencies but cannot change them.</div>`
      : `<div class="dep-search-box">${ico('search',14)}<input id="dep-search" placeholder="Search pages & components..." value="${esc(state.depSearch)}"><kbd>⌘ K</kbd></div><div class="dep-search-results" id="dep-results"><small class="list-caption">AVAILABLE ARTIFACTS</small>${renderDepResults()}</div><div class="dep-version-pick" id="dep-version-pick">${state.depCandidate?renderVersionPicker():`<div class="dep-empty">Select an artifact to choose its version.</div>`}</div>`;
    return `<aside class="dependency-panel"><div class="dep-panel-head"><div><b>DEPENDENCIES</b><small>Pin exact artifact versions</small></div><button class="icon-btn tiny" data-action="close-deps">×</button></div>${composer}<div class="dep-pinned"><div class="dep-pinned-head"><b>PINNED IN THIS PAGE</b><span>${state.dependencies.length}</span></div>${state.dependencies.map((d,i)=>`<div class="pinned-item"><span class="type-mini">${d.kind==='component'?'C':'P'}</span><span><b>${esc(d.name)}</b><small>${esc(d.version)}</small></span>${readOnly?'':`<button class="icon-btn tiny" data-action="remove-dep" data-index="${i}">×</button>`}</div>`).join('') || '<div class="dep-empty">No dependencies selected.</div>'}</div><div class="dep-footer"><span>Dependency manifest generated by Jali</span></div></aside>`;
  }
  function renderDepResults() {
    const q=state.depSearch.toLowerCase(); const items=dependencyCatalog.filter(d=>d.name.toLowerCase().includes(q));
    return items.length?items.map(d=>`<button class="dep-result ${state.depCandidate?.name===d.name?'selected':''}" data-action="choose-dep" data-kind="${d.kind}" data-name="${d.name}"><span class="type-mini">${d.kind==='component'?'C':'P'}</span><span><b>${d.name}</b><small>${d.kind} · ${d.versions.length} versions</small></span>${ico('chevron',13)}</button>`).join(''):'<div class="dep-empty">No matching artifacts found.</div>';
  }
  function renderVersionPicker() {
    const d=state.depCandidate; if(!d)return '';
    return `<div class="version-picker"><div><b>${d.name}</b><small>${d.kind}</small></div><label>Choose version<select id="dep-version">${d.versions.map(v=>`<option>${v}</option>`).join('')}</select></label><button class="primary wide" data-action="pin-dep">${ico('plus',13)} Add dependency</button></div>`;
  }

  function renderUiBuilder() {
    const kind = state.builderKind || 'page';
    const canWrite = permissionAllows('component:write');
    const editing = canWrite && state.editorEditable;
    const selected = (state.activeArtifact?.kind === kind ? state.activeArtifact : null) || artifacts.find(a => a.kind === kind && a.name === state.vcArtifact) || artifacts.find(a => a.kind === kind);
    const kindItems = artifacts.filter(a => a.kind === kind);
    const paths = state.activeFilePaths || [];
    const html = paths.filter(p => p.toLowerCase().endsWith('.html'));
    const css = paths.filter(p => p.toLowerCase().endsWith('.css'));
    const js = paths.filter(p => p.toLowerCase().endsWith('.js'));
    const other = paths.filter(p => !/\.(html|css|js)$/i.test(p));
    const activePath = state.activeFilePath || html[0] || paths[0] || '';
    const fileButton = (path, ext) => `<button class="builder-file ${activePath===path?'active':''}" data-action="select-source-file" data-path="${esc(path)}"><span class="file-ext ${ext}">${ext==='html'?'H':ext==='css'?'{}':ext==='js'?'JS':'•'}</span>${esc(path)}</button>`;
    return `${pageHead('UI Builder','Each Page or Component is a source folder with one HTML entry point and referenced CSS / JavaScript files.',
      `<span class="env-label stage-label">● STAGE SOURCE</span>${canWrite?btn('New '+(kind==='page'?'page':'component'),'new-artifact','primary','plus'):chip('READ ONLY','muted')}`)}
      <div class="builder-layout">
        <aside class="builder-explorer">
          <div class="builder-explorer-head"><b>${esc(state.project)}</b><button class="icon-btn tiny" data-action="builder-refresh">${ico('refresh',13)}</button></div>
          <div class="builder-tabs"><button class="${kind==='page'?'active':''}" data-action="builder-kind" data-kind="page">Pages</button><button class="${kind==='component'?'active':''}" data-action="builder-kind" data-kind="component">Components</button></div>
          <div class="builder-explorer-section"><span>${kind==='page'?'PAGES':'COMPONENTS'} · ${kindItems.length}</span>
            ${kindItems.map(a=>`<button class="builder-folder-entry ${selected?.name===a.name?'active':''}" data-action="open-artifact" data-kind="${esc(a.kind)}" data-name="${esc(a.name)}">${ico('folder',14)} <span>${esc(a.name)}</span><small>${esc(a.activeVersion || 'No active version')}</small></button>`).join('') || '<div class="dep-empty">No artifacts of this type yet.</div>'}
          </div>
          <div class="builder-explorer-section file-groups"><span>${selected ? esc(selected.name) + ' FILES' : 'SOURCE FILES'}</span>
            ${html.length ? `<small class="file-group-label">HTML · ENTRY POINT</small>${html.map(p=>fileButton(p,'html')).join('')}` : ''}
            ${css.length ? `<small class="file-group-label">CSS</small>${css.map(p=>fileButton(p,'css')).join('')}` : ''}
            ${js.length ? `<small class="file-group-label">JAVASCRIPT</small>${js.map(p=>fileButton(p,'js')).join('')}` : ''}
            ${other.length ? `<small class="file-group-label">OTHER</small>${other.map(p=>fileButton(p,'other')).join('')}` : ''}
            ${selected && canWrite ? `<button class="tool-btn" data-action="new-source-file" data-ext="css">Add CSS file</button><button class="tool-btn" data-action="new-source-file" data-ext="js">Add JS file</button>` : ''}
          </div>
          <div class="builder-explorer-foot"><span>ARTIFACT FOLDER</span><span>${paths.length} source file(s)</span></div>
        </aside>
        <section class="builder-main">
          <div class="builder-tabs"><button class="${kind==='page'?'active':''}" data-action="builder-kind" data-kind="page">Pages</button><button class="${kind==='component'?'active':''}" data-action="builder-kind" data-kind="component">Components</button><span class="flex-spacer"></span>${selected&&canWrite?btn('Dependencies','open-deps','secondary','branch'):''}${selected ? (editing ? btn('Discard','discard-artifact','secondary','close')+btn('Commit','commit-artifact','primary','check') : (canWrite ? btn('Edit Code','edit-artifact','primary','edit') : chip('READ ONLY','muted'))) : ''}</div>
          <div class="editor-tabs-row"><div class="open-file-tab active"><span class="file-ext ${activePath.endsWith('.html')?'html':activePath.endsWith('.css')?'css':'js'}">${activePath.endsWith('.html')?'H':activePath.endsWith('.css')?'{}':'JS'}</span>${esc(activePath || 'No file selected')}<span class="tab-unsaved">${state.editorDirty&&editing?'●':''}</span></div><div class="editor-crumbs">${esc(state.project)} <span>›</span> ${kind==='page'?'pages':'components'} <span>›</span> ${esc(selected?.name || '—')} <span>›</span> ${esc(activePath)}</div></div>
          <div class="editor-toolbar"><span class="file-title"><b>${esc(selected?.name || 'Select a Page or Component')}</b><small>${kind.toUpperCase()} FOLDER · ${esc(state.project)} · STAGE</small></span><div class="toolbar-right">${btn('Suggestions','show-suggestions','tool-btn')}${btn('Format','format-code','tool-btn')}${editing?chip('EDITING','warning'):chip('READ ONLY','muted')}<span class="editor-lock-label">${editing?'● EDITING':'⌑ READ ONLY'}</span></div></div>
          <div class="main-editor-area">${selected && activePath ? editorSurface(activePath.endsWith('.css')?'component':activePath.endsWith('.js')?'component':'page','ui') : `<div class="empty-object"><div class="empty-icon">${ico('code',28)}</div><h2>Select a source folder</h2><p>Choose a Page or Component. Each folder contains exactly one HTML entry point and may contain multiple CSS and JavaScript files.</p></div>`}</div>
          ${selected && html.length!==1 ? `<div class="notice-box warning">This source folder currently has ${html.length} HTML files. Jali Pages and Components require exactly one HTML entry point before a new version can be committed.</div>` : ''}<div class="editor-bottom-meta"><span class="success-text">${state.editorDirty&&editing?'● Unsaved changes':'● Source loaded'}</span><span>One HTML entry point · Multiple referenced CSS / JS files</span><span class="flex-spacer"></span><span>UTF-8</span></div>
        </section>${state.showDeps?renderDependencyPanel(!canWrite):''}
      </div>`;
  }

  function renderServices() {
    const kind = state.serviceTab === 'easy' ? 'ws.easy' : 'ws.java';
    const canWrite = permissionAllows('webservice:write');
    const editing = canWrite && state.serviceEditable;
    const services = artifacts.filter(a => a.kind === kind);
    const selected = state.activeArtifact?.kind === kind ? state.activeArtifact : null;
    return `${pageHead('Web Services','Manage Easy Web Services and Java Modules as versioned source folders.',canWrite?btn(state.serviceTab==='easy'?'New Easy Web Service':'New Java Module','new-service','primary','plus'):chip('READ ONLY','muted'))}
      <div class="services-workspace"><aside class="service-list"><div class="service-tabs"><button class="${state.serviceTab==='easy'?'active':''}" data-service-tab="easy">Easy Web Services</button><button class="${state.serviceTab==='java'?'active':''}" data-service-tab="java">Java Modules</button></div>
        <div class="service-search"><input placeholder="Search ${state.serviceTab==='easy'?'Easy Web Services':'Java Modules'}..." id="service-search"></div><div class="service-list-title">${state.serviceTab==='easy'?'EASY SERVICES':'JAVA MODULES'}</div>
        ${services.map(a=>`<button class="service-entry ${selected?.name===a.name?'active':''}" data-action="open-service-artifact" data-kind="${kind}" data-name="${esc(a.name)}"><span class="service-glyph ${state.serviceTab}">${state.serviceTab==='easy'?'⇄':'J'}</span><span><b>${esc(a.name)}</b><small>${esc(a.activeVersion || 'No active version')}</small></span></button>`).join('') || '<div class="dep-empty">No Web Service artifacts have been created in this project.</div>'}
        <div class="service-list-foot">${chip('VERSIONED SOURCE','info')} <span>Runtime execution is not enabled yet.</span></div>
      </aside><section class="service-editor"><div class="service-editor-header"><div class="service-title"><span class="service-glyph large ${state.serviceTab}">${state.serviceTab==='easy'?'⇄':'J'}</span><div><h2>${esc(selected?.name || 'Select a service')}</h2><small>${state.serviceTab==='easy'?'Easy Web Services':'Java Modules'} · ${esc(state.project)}</small></div></div><div class="toolbar-right">${selected ? (editing ? btn('Discard','discard-service','secondary','close')+btn('Commit','commit-service','primary','check') : (canWrite ? btn('Edit Code','edit-service','primary','edit') : chip('READ ONLY','muted'))) : ''}</div></div>
        <div class="editor-tabs-row"><div class="open-file-tab active">${state.serviceTab==='easy'?'{}':'J'} ${esc(state.activeFilePath || 'No file selected')}</div></div>
        <div class="main-editor-area service-code">${selected && state.activeFilePath ? editorSurface(state.serviceTab==='easy'?'easy':'java','services') : `<div class="empty-object"><h2>Select a ${state.serviceTab==='easy'?'service':'module'}</h2><p>Source is stored as a versioned artifact. Runtime invocation will be connected in a later milestone.</p></div>`}</div>
        <div class="service-bottom"><span>Source: <b class="success-text">${selected?'Loaded':'Waiting'}</b></span><span>Service runtime and test runner are not connected in this build.</span></div>
      </section></div>`;
  }

  function renderVc() {
    const active = artifacts.find(a => a.kind === state.activeArtifact?.kind && a.name === state.activeArtifact?.name) || artifacts.find(a => a.name === state.vcArtifact) || artifacts[0];
    const versions = state.vcVersions || [];
    const graph = state.dependencyGraph;
    const canActivate = permissionAllows('vc:activate');
    const canReadActiveSource = active ? permissionAllows(artifactReadPermission(active.kind)) : false;
    const canOpenActiveInUi = active && ['page','component'].includes(active.kind) && canReadActiveSource;
    const dirty = graph?.dirtyCount || 0;
    const blocked = graph?.blockedCount || 0;
    const ack = graph?.acknowledgedCount || 0;
    return `${pageHead('Version Control','Browse Pages and Components, inspect history and resolve dependency conflicts.',btn('Refresh','refresh-artifacts','secondary','refresh'))}
      <div class="vc-layout"><aside class="vc-tree"><div class="vc-tree-head"><b>${esc(state.project)}</b><span>STAGE</span></div>
        <div class="vc-tree-group"><div class="vc-tree-label">PAGES</div>${artifacts.filter(a=>a.kind==='page').map(a=>`<button class="vc-tree-item ${state.vcArtifact===a.name?'active':''}" data-action="select-vc-artifact" data-kind="page" data-name="${esc(a.name)}"><span class="file-ext html">H</span>${esc(a.name)} <small>${esc(a.activeVersion||'—')}</small></button>`).join('')}</div>
        <div class="vc-tree-group"><div class="vc-tree-label">COMPONENTS</div>${artifacts.filter(a=>a.kind==='component').map(a=>`<button class="vc-tree-item ${state.vcArtifact===a.name?'active':''}" data-action="select-vc-artifact" data-kind="component" data-name="${esc(a.name)}"><span class="file-ext js">JS</span>${esc(a.name)} <small>${esc(a.activeVersion||'—')}</small></button>`).join('')}</div>
        <div class="vc-tree-group"><div class="vc-tree-label">DEPENDENCY STATUS</div><div class="vc-dep-status"><i class="warning-dot"></i><span>${dirty} dirty · ${blocked} blocked · ${ack} acknowledged</span></div><button class="tool-btn" data-action="show-dependency-graph">Open dependency guidance</button></div>
      </aside><section class="vc-detail">${active ? `<div class="vc-detail-header"><div><div class="breadcrumbs">${esc(state.project)} <span>/</span> ${active.kind}s <span>/</span> ${esc(active.name)}</div><h2>${esc(active.name)}.${esc(active.kind)}</h2><p>Active Stage version ${esc(active.activeVersion || 'No active version')}</p></div><div class="toolbar-right">${canOpenActiveInUi?btn('Open in UI Builder','open-vc-source','secondary','code'):''}</div></div>${!canReadActiveSource?'<div class="notice-box">Version metadata is available through Version Control. Reading source files requires the corresponding Database, UI Builder or Web Services read permission.</div>':''}
        <div class="vc-subtabs"><button class="active">Versions</button><button data-action="show-dependency-graph">Dependencies</button><button data-action="ack-log">Acknowledgements</button></div>
        <div class="version-list">${versions.map((v,i)=>`<div class="version-row ${v.active?'current':''}"><div class="version-marker">${v.active?ico('check',13):ico('clock',13)}</div><div class="version-info"><b>${esc(v.version)} ${v.active?chip('ACTIVE','success'):''}</b><small>${esc(v.createdAt || '')} · ${esc(v.authorName || v.authorId || 'Unknown author')}</small><p>${esc(v.message || '')}</p></div><div class="version-actions">${btn('Inspect','inspect-version','tool-btn')}${!v.active&&canActivate?btn('Activate in Stage','activate-stage-version','tool-btn'):''}</div></div>`).join('') || '<div class="dep-empty">No version history is available for this artifact.</div>'}</div>
        <div class="vc-dependency-card"><div><b>Dependencies</b><small>Exact version references declared by this artifact</small></div>${(active.dependencies || []).map(d=>`<div class="dependency-row"><span class="type-mini">${esc(d.kind)}</span><span><b>${esc(d.name)}</b><small>${esc(d.version)}</small></span></div>`).join('') || '<div class="dep-empty">No dependencies are declared.</div>'}</div>` : '<div class="empty-object"><h2>No versioned Pages or Components</h2><p>Create your first source folder in UI Builder.</p></div>'}</section></div>`;
  }

  function renderDeploy() {
    const rows = (state.deployments || []).map(d => `<tr><td class="mono">${esc(d.deploymentCode)}</td><td>${esc(d.targetEnvironment || 'STAGE')}</td><td>${chip(d.status || 'UNKNOWN', d.status==='SUCCEEDED'?'success':d.status==='FAILED'?'danger':'warning')}</td><td>${esc(d.targetVersion || '—')}</td><td>${esc(d.requestedAt || d.createdAt || '—')}</td><td>${String(d.status||'').toUpperCase()==='PENDING'?(permissionAllows('deploy:stage')?`<button class="primary small" data-action="execute-stage-deployment" data-code="${esc(d.deploymentCode)}">Execute Stage</button>`:''):`<button class="tool-btn" data-action="verify-deployment" data-code="${esc(d.deploymentCode)}">Verify</button>`}</td></tr>`).join('');
    const project = state.projectInfo || {};
    return `${pageHead('Stage / Production','Review Stage deployments. Production promotion is not yet enabled by the current deployment API.',permissionAllows('deploy:stage')?btn('Plan Stage deployment','stage-plan','primary','plus'):chip('READ ONLY','muted'))}
      <div class="environment-cards"><section class="environment-card stage-env"><div class="environment-head"><div><span class="env-label stage-label">● STAGE</span><h2>Development environment</h2><p>${esc(state.project)} · Port ${esc(project.stagePort || '—')} · ${esc(project.stageContext || '/stage/'+state.project)}</p></div><div class="env-actions">${btn('Take me to Stage','open-stage','secondary','eye')}</div></div><div class="env-stats"><div><small>ACTIVE RELEASE</small><b class="mono">${esc(state.deployments?.find(d=>d.status==='SUCCEEDED')?.targetVersion || 'Not available')}</b></div><div><small>DEPLOYMENTS</small><b>${state.deployments?.length || 0}</b></div><div><small>STATUS</small><b class="success-text">Managed by Jali</b></div></div></section>
      <section class="environment-card prod-env"><div class="environment-head"><div><span class="env-label prod-label">● PRODUCTION</span><h2>Live environment</h2><p>${esc(state.project)} · Port ${esc(project.prodPort || '—')} · ${esc(project.prodContext || '—')}</p></div><div class="env-actions">${btn('Take me to Production','open-prod','secondary','eye')}</div></div><div class="env-stats"><div><small>ACTIVE RELEASE</small><b>Production promotion API not connected</b></div><div><small>MODE</small><b class="muted-text">Read-only</b></div><div><small>STATUS</small><b class="muted-text">Not modified</b></div></div></section></div>
      <section class="workbench-panel table-panel"><div class="table-toolbar"><div><b>Deployment history</b><small>Live deployment records for ${esc(state.project)}</small></div>${btn('Refresh','refresh-deployments','secondary','refresh')}</div><table class="data-table"><thead><tr><th>DEPLOYMENT</th><th>ENV</th><th>STATUS</th><th>VERSION</th><th>REQUESTED</th><th></th></tr></thead><tbody>${rows || '<tr><td colspan="6">No deployments found for the selected project.</td></tr>'}</tbody></table></section>
      <div class="notice-box warning">Stage planning, execution and integrity verification are connected. Moving an individual artifact or a complete Stage release to Production requires a dedicated, separately authorized Production deployment service and is not enabled yet.</div>`;
  }

  function resolveFs(pathParts) {
    let node = fs;
    for (const part of (Array.isArray(pathParts) ? pathParts : [])) {
      node = node?.[part] || node?.children?.[part] || null;
      if (!node) return null;
    }
    return node;
  }

  function renderFiles() {
    const node=resolveFs(state.filePath) || fs.JALITEST;
    const entries=Object.entries(node.children||{});
    const fullPath=state.filePath.join('/');
    const writableFolder = state.env==='STAGE' && state.filePath.includes('writable');
    const fileActions = `<div class="env-switch"><button class="${state.env==='STAGE'?'selected':''}" data-action="file-env" data-env="STAGE">Stage</button><button class="${state.env==='PRODUCTION'?'selected':''}" data-action="file-env" data-env="PRODUCTION">Production</button></div>${chip('FILESYSTEM API PENDING','warning')}`;
    return `${pageHead('File Explorer','Desktop-style folder navigation for the selected project. Live filesystem access and uploads are awaiting the protected filesystem API.',fileActions)}<div class="notice-box warning">Preview data only — the current backend does not expose a project filesystem browsing or writable upload API. No file operation in this view changes the project filesystem.</div><div class="file-manager"><div class="file-manager-toolbar"><div class="file-nav-buttons"><button class="icon-btn" data-action="file-back" title="Back">${ico('back')}</button><button class="icon-btn" data-action="file-forward" title="Forward">${ico('forward')}</button><button class="icon-btn" data-action="file-up" title="Parent folder">${ico('up')}</button><button class="icon-btn" data-action="file-refresh" title="Refresh">${ico('refresh')}</button></div><div class="file-address">${state.filePath.map((p,i)=>`<button data-action="file-breadcrumb" data-index="${i}">${esc(p)}</button>${i<state.filePath.length-1?'<span>›</span>':''}`).join('')}</div><div class="file-layout-toggle"><button class="icon-btn ${state.fileMode==='grid'?'active':''}" data-action="file-mode" data-mode="grid">${ico('grid')}</button><button class="icon-btn ${state.fileMode==='list'?'active':''}" data-action="file-mode" data-mode="list">${ico('list')}</button></div><input class="file-search" id="file-search" placeholder="Search this folder..."></div><div class="file-manager-body"><div class="file-content"><div class="file-content-head"><b>${esc(state.filePath[state.filePath.length-1])}</b><span>${entries.length} items · ${state.env==='STAGE'?'Writable workspace':'Read-only snapshot'}</span></div><div class="file-items ${state.fileMode==='list'?'as-list':''}" id="file-items">${entries.map(([name,item])=>`<button class="file-item ${state.selectedFile===name?'selected':''}" data-action="file-select" data-name="${esc(name)}" data-type="${item.type}" data-size="${item.size||''}" data-double="${item.type==='folder'?'folder':'file'}"><span class="file-item-icon ${item.type==='folder'?'folder-icon':'file-icon'}">${item.type==='folder'?ico('folder',26):ico('file',25)}</span><span class="file-item-name">${esc(name)}</span><small>${item.type==='folder'?'Folder':item.size||'File'}</small></button>`).join('')||'<div class="file-empty">This folder is empty.</div>'}</div></div><aside class="file-info"><div class="file-info-head">DETAILS</div>${state.selectedFile&&node.children?.[state.selectedFile]?`<div class="file-info-icon">${ico(node.children[state.selectedFile].type==='folder'?'folder':'file',34)}</div><h3>${esc(state.selectedFile)}</h3><span>${node.children[state.selectedFile].type==='folder'?'Folder':node.children[state.selectedFile].size}</span><div class="file-info-rule"></div><p>${state.env==='STAGE'?'Stage workspace':'Production snapshot'}</p><p>${node.children[state.selectedFile].type==='folder'?'Double-click to open this folder.':'Double-click to preview this file.'}</p>${btn('Open','file-open-selected','secondary','eye')}`:`<div class="file-info-empty"><div>${ico('file',30)}</div><b>No item selected</b><span>Select a file or folder to see its details.</span></div>`}</aside></div><div class="file-manager-status"><span>${fullPath}</span><span>${state.env==='STAGE'?'Writable area':'Read only'}</span></div></div>`;
  }

  function renderTemplates() {
    const selectedProject=projects.find(project=>project.code===state.project);
    const selectedName=selectedProject?.name || state.project || 'No project selected';
    const mode=state.templateMode || 'template';
    return `${pageHead('Project Templates','Create a reusable Production template or preserve the full Stage development state.',chip('ARCHIVE API NOT CONNECTED','warning'))}
      <div class="template-page">
        <section class="template-context-bar">
          <div class="template-context-icon">${ico('folder',18)}</div>
          <div class="template-context-copy"><small>ACTIVE SOURCE PROJECT</small><b>${esc(selectedName)}</b><span>${esc(state.project||'Select a project first')}</span></div>
          <span class="flex-spacer"></span>${chip(state.project?'PROJECT SELECTED':'NO PROJECT','info')}
        </section>

        <div class="template-workspace">
          <section class="template-card export-template-card">
            <div class="template-card-top"><div class="template-icon export-icon">${ico('download',22)}</div><span class="template-step-number">01 · EXPORT</span></div>
            <div class="template-card-heading"><div><h2>Export project</h2><p>Choose what the archive should preserve.</p></div><span class="template-status">ZIP ARCHIVE</span></div>
            <div class="template-mode-options">
              <label class="template-mode-option ${mode==='template'?'selected':''}">
                <input type="radio" name="template-export-mode" value="template" ${mode==='template'?'checked':''}>
                <span><b>Production template</b><small>Published versions only, Production configuration and database schema. Best for cloning a proven project.</small></span>
              </label>
              <label class="template-mode-option ${mode==='development'?'selected':''}">
                <input type="radio" name="template-export-mode" value="development" ${mode==='development'?'checked':''}>
                <span><b>Development backup</b><small>Complete Stage history, project configuration, writable files, manifests and version metadata. Best for protecting ongoing work.</small></span>
              </label>
            </div>
            <div class="template-includes">
              <span>ARCHIVE CONTENTS</span>
              ${mode==='template'
                ? '<div><i>✓</i> Active Production Pages and Components</div><div><i>✓</i> Published database definitions</div><div><i>✓</i> Production Web Service definitions</div><div><i>✓</i> Project settings and documentation metadata</div>'
                : '<div><i>✓</i> All Stage versions and commit history</div><div><i>✓</i> Pages, Components and Web Services</div><div><i>✓</i> Stage database definitions and configuration</div><div><i>✓</i> Writable files and project documentation</div>'}
              <div class="template-exclusion"><i>${ico('shield',12)}</i> Passwords, tokens and connection secrets are excluded</div>
            </div>
            <div class="template-card-actions">
              <button class="primary" data-action="template-export" disabled ${!state.project?'title="Select a project first"':'title="Export API is not implemented yet"'}>${ico('download',14)} Export ${mode==='template'?'Production template':'Development backup'}</button>
              <small>Export remains disabled until the archive service is integrated. Selecting a mode only changes the planned archive scope.</small>
            </div>
          </section>

          <section class="template-card import-template-card">
            <div class="template-card-top"><div class="template-icon import-icon">${ico('upload',22)}</div><span class="template-step-number">02 · IMPORT</span></div>
            <div class="template-card-heading"><div><h2>Import project</h2><p>Validate an archive and create a new project from it.</p></div><span class="template-status">SAFE RESTORE</span></div>
            <div class="template-dropzone is-disabled" aria-disabled="true">
              <div class="template-drop-icon">${ico('archive',28)}</div>
              <b>Choose a Jali archive</b>
              <span>Development backup or Production template · .zip</span>
              <button class="secondary" disabled title="Archive inspection API is not implemented yet">Browse archives</button>
            </div>
            <div class="template-import-fields">
              <label>New project code<input type="text" placeholder="NEW_PROJECT" disabled></label>
              <label>New project name<input type="text" placeholder="Project name" disabled></label>
            </div>
            <div class="template-card-actions">
              <button class="primary" data-action="template-import" disabled title="Import API is not implemented yet">${ico('upload',14)} Validate and create project</button>
              <small>Imports create a new project. Existing projects are never overwritten silently.</small>
            </div>
          </section>
        </div>
        <div class="template-safety-footer"><span class="template-safety-icon">${ico('shield',16)}</span><div><b>Archive safety checks</b><p>Before enabling archive operations, Jali will validate the manifest and checksums, reject traversal paths and symlinks, exclude credentials, provision the new project's Stage and Production databases, and audit the result.</p></div></div>
      </div>`;
  }

  function renderDocs() {
    const doc=docs.find(d=>d.id===state.docsSection)||docs[0];
    return `${pageHead('Documentation','A living guide to Jali infrastructure and this project, built from active versions and user commits.',`<button class="secondary" disabled title="Documentation generation API is not implemented yet">Generate project docs · API pending</button>`)}<div class="docs-workspace"><aside class="docs-nav"><div class="docs-nav-head">DOCUMENTATION</div><div class="docs-category">JALI PLATFORM</div>${docs.filter(d=>d.kind==='platform').map(d=>`<button class="docs-nav-item ${doc.id===d.id?'active':''}" data-action="select-doc" data-id="${d.id}">${d.title}</button>`).join('')}<div class="docs-category">${state.project}</div>${docs.filter(d=>d.kind==='project').map(d=>`<button class="docs-nav-item ${doc.id===d.id?'active':''}" data-action="select-doc" data-id="${d.id}">${d.title.replace('JALITEST — ','')}</button>`).join('')}</aside><article class="docs-article"><div class="docs-breadcrumb">Jali / Documentation / ${doc.category}</div><div class="eyebrow">${doc.kind==='platform'?'PLATFORM DOCUMENTATION':'PROJECT DOCUMENTATION'} · CONTENT PREVIEW</div><h1>${doc.title}</h1><div class="docs-meta"><span>Generated from Jali project state</span><span>Updated ${doc.updated}</span>${chip('VERSION AWARE','info')}</div><div class="docs-source-note">${ico('book',15)} This page references the active Stage release, artifact versions and recorded commit metadata where applicable.</div><div class="docs-body"><p>${doc.body}</p><h2>Related workspace information</h2><ul><li>Project: <b>${state.project}</b></li><li>Environment: <b>Stage</b></li><li>Active deployment: <code>${esc(state.deployments?.find(d=>d.status==='SUCCEEDED')?.deploymentCode || 'No verified deployment loaded')}</code></li><li>Documentation source: project artifacts, deployment manifests, commit messages and Jali platform notes.</li></ul><h2>Version and change policy</h2><p>Documentation should identify which artifact versions and deployment snapshot it describes. A new commit or activation can mark project documentation as needing regeneration. Historical documentation snapshots remain readable.</p><div class="docs-callout"><b>Generated content</b><span>The current platform guide is maintained as UI content. Automatic version-aware project documentation and commit-to-document generation are not connected yet.</span></div></div></article></div>`;
  }

  function renderUsers() {
    if(!state.userInfo?.administrator) return `${pageHead('Users & Access','This section is restricted to the local main administrator.',chip('ADMINISTRATOR ONLY','warning'))}<div class="notice-box warning">Developer accounts cannot administer other identities.</div>`;
    const tabs=`<div class="segmented access-tabs"><button class="${state.accessTab==='users'?'selected':''}" data-action="access-tab" data-tab="users">Developer accounts <small>${state.adminUsers.length}</small></button><button class="${state.accessTab==='roles'?'selected':''}" data-action="access-tab" data-tab="roles">Reusable role templates <small>${state.adminRoles.length}</small></button></div>`;
    if(!state.accessLoaded) return `${pageHead('Users & Access','Manage database-backed developer identities and project-scoped permissions.',btn('Load access data','load-admin-access','primary','refresh'))}<div class="notice-box">User management uses the existing Auth.Users, Auth.Roles, Auth.Permissions, Auth.RolePermissions and Projects.Memberships tables.</div>`;
    if(state.accessTab==='roles') {
      const rows=state.adminRoles.map(role=>{
        const system=Boolean(readField(role,'IsSystemRole'));
        const grants=role.permissions||[];
        return `<tr><td><b>${esc(readField(role,'RoleName'))}</b><small>${esc(readField(role,'Description')||'')}</small></td><td>${system?chip('BUILT-IN','muted'):chip('CUSTOM','info')}</td><td>${grants.length}</td><td><div class="permission-code-list">${grants.slice(0,4).map(p=>`<code>${esc(p)}</code>`).join('')}${grants.length>4?`<small>+${grants.length-4} more</small>`:''}</div></td><td>${system?'<span class="muted-note">Read only</span>':`<button class="tool-btn" data-action="edit-custom-role" data-role-id="${esc(readField(role,'RoleId'))}">Edit grants</button>`}</td></tr>`;
      }).join('');
      return `${pageHead('Users & Access','Reusable permission templates. For exact per-project access, configure each project from a developer account.',btn('Create role','new-custom-role','primary','plus'))}${tabs}<section class="workbench-panel table-panel"><div class="table-toolbar"><div><b>Reusable role templates</b><small>Optional presets. A developer can have a different permission profile in every project.</small></div><span class="flex-spacer"></span>${btn('Refresh','refresh-admin-access','secondary','refresh')}</div><table class="data-table"><thead><tr><th>ROLE</th><th>TYPE</th><th>PERMISSIONS</th><th>GRANTS</th><th></th></tr></thead><tbody>${rows||'<tr><td colspan="5">No roles are registered. Check the system database migrations.</td></tr>'}</tbody></table></section><div class="notice-box">Built-in roles are read-only. Reusable templates are convenient starting points; project-specific access is configured separately for each user and project from the Developer accounts tab.</div>`;
    }
    const rows=state.adminUsers.map(user=>{
      const active=Boolean(readField(user,'IsActive'));
      const mustChange=Boolean(readField(user,'MustChangePassword'));
      return `<tr><td><div class="user-cell"><span class="avatar-mini">${esc(String(readField(user,'Username')||'U').slice(0,2).toUpperCase())}</span><span><b>${esc(readField(user,'Username'))}</b><small>${esc(readField(user,'DisplayName')||'')}</small></span></div></td><td>${active?chip('ACTIVE','success'):chip('INACTIVE','warning')}</td><td>${esc(readField(user,'ProjectCount')??0)}</td><td>${esc(readField(user,'ActiveSessionCount')??0)}</td><td>${mustChange?chip('PASSWORD CHANGE REQUIRED','warning'):chip('READY','muted')}</td><td><div class="row-actions"><button class="tool-btn" data-action="manage-user-access" data-user-id="${esc(readField(user,'UserId'))}">Project access</button><button class="tool-btn" data-action="edit-dev-user" data-user-id="${esc(readField(user,'UserId'))}">Edit</button><button class="tool-btn" data-action="reset-dev-password" data-user-id="${esc(readField(user,'UserId'))}">Reset password</button></div></td></tr>`;
    }).join('');
    return `${pageHead('Users & Access','Manage developer identities separately from the local main administrator.',btn('Create developer','new-dev-user','primary','plus'))}${tabs}<section class="workbench-panel table-panel"><div class="table-toolbar"><div><b>Developer accounts</b><small>The main administrator is stored locally and is not listed here.</small></div><span class="flex-spacer"></span><input id="users-search" class="compact-search" placeholder="Filter developer accounts...">${btn('Refresh','refresh-admin-access','secondary','refresh')}</div><div class="table-scroll"><table class="data-table"><thead><tr><th>DEVELOPER</th><th>STATUS</th><th>PROJECTS</th><th>ACTIVE SESSIONS</th><th>ACCOUNT STATE</th><th>ACTIONS</th></tr></thead><tbody>${rows||'<tr><td colspan="6">No developer accounts have been created yet.</td></tr>'}</tbody></table></div></section><div class="notice-box">Deactivation immediately revokes the developer's active sessions. Accounts are retained rather than physically deleted so audit and deployment history remain attributable.</div>`;
  }

  function renderSecurity() {
    return `${pageHead('Security','Security controls and policies for the Jali management plane.',chip('SECURITY ADMIN API PENDING','warning'))}<div class="settings-layout"><aside class="settings-nav">${['Authentication','Rate limits','IP allow list','Session policy','Audit log','TLS / HTTPS'].map((x,i)=>`<button class="${i===0?'active':''}">${x}</button>`).join('')}</aside><section class="settings-content"><h2>Authentication & Session Policy</h2><p>Review access policies. Controls that are not implemented yet remain clearly marked as planned.</p><div class="settings-row"><div><b>Developer session lifetime</b><small>Configured default: 3 hours</small></div><select disabled><option>3 hours</option></select></div><div class="settings-row"><div><b>Login rate limit</b><small>Prevent repeated credential guessing.</small></div>${chip('PLANNED','warning')}</div><div class="settings-row"><div><b>Allowed client IP ranges</b><small>Remote management access is not enabled in this build.</small></div>${chip('PLANNED','warning')}</div><div class="settings-row"><div><b>Audit trail</b><small>Review authentication and sensitive configuration events.</small></div><button class="secondary" disabled>Open audit log · API pending</button></div></section></div>`;
  }

  function renderServers() {
    return `${pageHead('Servers','Manage the Jali host and project runtime listeners.',`<button class="secondary" disabled title="Server registry API is not implemented yet">Add server · API pending</button>`)}<section class="workbench-panel table-panel"><div class="panel-title"><div><b>Registered servers</b><small>Local development environment</small></div>${chip('LOCAL HOST','info')}</div><table class="data-table"><thead><tr><th>SERVER</th><th>ADDRESS</th><th>ROLE</th><th>STATUS</th><th>HEALTH</th></tr></thead><tbody><tr><td><b>Jali Management</b></td><td class="mono">127.0.0.1:9090</td><td>Control plane</td><td>${chip('ONLINE','success')}</td><td>Healthy</td></tr><tr><td><b>${esc(state.project || 'Selected project')} Stage</b></td><td class="mono">127.0.0.1:9090/stage/${esc(state.project || '')}</td><td>Shared-listener Stage runtime</td><td>${chip('ROUTE ACTIVE','success')}</td><td>Active deployment verified on request</td></tr></tbody></table></section><div class="notice-box warning">Production project listeners, external HTTPS, process supervision and detailed server metrics are planned infrastructure work. This page is a UI scaffold only.</div>`;
  }

  function renderSettings() {
    return `${pageHead('Jali Engine Settings','Configure the management panel and Jali Engine itself.',`<button class="secondary" disabled title="Controlled restart API is not implemented yet">Restart Jali · API pending</button>`)}<div class="settings-layout"><aside class="settings-nav">${['General','Appearance','Network & Ports','Configuration','Storage','Localization','About'].map((x,i)=>`<button class="${i===0?'active':''}" data-action="setting-section" data-name="${x}">${x}</button>`).join('')}</aside><section class="settings-content"><h2>General</h2><p>Panel runtime, default workspace behavior and local configuration.</p><div class="notice-box warning">Engine configuration read/write, port changes and controlled restart are not connected yet. Appearance and language preferences are active and saved in this browser.</div><div class="settings-row"><div><b>Management panel port</b><small>Restart required after changing the port.</small></div><input value="9090" class="setting-input mono" disabled></div><div class="settings-row"><div><b>Default project</b><small>Project selected when the workbench opens.</small></div><select disabled><option>${esc(state.project || 'No project selected')}</option></select></div><div class="settings-row"><div><b>Session lifetime</b><small>Developer token validity requested to be three hours.</small></div><select disabled><option>3 hours</option></select></div><h2 class="settings-section-heading">Appearance</h2><p>Choose a theme. The workbench layout remains the same in both modes.</p><div class="theme-options"><button class="theme-option ${state.theme==='dark'?'selected':''}" data-action="set-theme" data-theme="dark"><span class="theme-preview dark-preview"></span><b>Dark</b></button><button class="theme-option ${state.theme==='light'?'selected':''}" data-action="set-theme" data-theme="light"><span class="theme-preview light-preview"></span><b>Light</b></button></div><div class="settings-row"><div><b>Interface language</b><small>Persian translates user-facing labels while keeping layout and code direction unchanged.</small></div><select id="settings-language"><option value="en" ${state.locale==='en'?'selected':''}>English</option><option value="fa" ${state.locale==='fa'?'selected':''}>فارسی</option></select></div>${btn('Save preferences','save-preferences','primary','check')}</section></div>`;
  }

  function renderSearch() {
    return `${pageHead('Search','Search files and artifacts in the selected project.',`<input class="compact-search" placeholder="Search across workspace...">`)}<section class="workbench-panel"><div class="search-intro">${ico('search',28)}<h2>Find in workspace</h2><p>Search pages, components, SQL objects, Web Services, Java modules and documentation.</p></div><div class="search-categories">${['Pages','Components','Database objects','Easy Web Services','Java Modules','Documentation'].map(x=>`<button>${x}</button>`).join('')}</div></section>`;
  }

  function renderView() {
    state.showDeps = !!state.showDeps;
    switch(state.view){
      case 'dashboard':return renderDashboard(); case 'projects':return renderProjects(); case 'templates':return renderTemplates(); case 'database':return renderDatabase(); case 'ui':return renderUiBuilder(); case 'services':return renderServices(); case 'vc':return renderVc(); case 'deploy':return renderDeploy(); case 'files':return renderFiles(); case 'docs':return renderDocs(); case 'users':return renderUsers(); case 'security':return renderSecurity(); case 'servers':return renderServers(); case 'settings':return renderSettings(); case 'search':return renderSearch();
      default:return renderDashboard();
    }
  }

  function renderShell() {
    $('#app').innerHTML = `<div class="workbench">${renderTopbar()}<div class="workbench-body">${renderNav()}<main class="editor-group"><div class="editor-group-tabs"><div class="workspace-tab active">${ico('logo',13)} ${state.view==='ui'?esc(state.editorTab):state.view==='services'?(state.serviceTab==='easy'?'GetCustomerSummary.json':'CustomerSummary.java'):state.view==='database'?'Database':state.view==='files'?'JALITEST':state.view==='docs'?'Documentation':state.view[0].toUpperCase()+state.view.slice(1)} <button>×</button></div><span class="flex-spacer"></span><button class="icon-btn tiny">${ico('more',13)}</button></div><div class="workspace-view" id="workspace-view">${renderView()}</div></main></div>${renderStatus()}</div>`;
    bindEditor();
  }

  function render() {
    document.documentElement.dataset.theme=state.theme;
    document.documentElement.lang=state.locale;
    if(state.view==='login') { $('#app').innerHTML=renderLogin(); return; }
    if(state.view==='installation') { $('#app').innerHTML=renderInstall(); return; }
    renderShell();
  }
  function openExternalTarget(url, label) {
    const link = document.createElement('a');
    link.href = url;
    link.target = '_blank';
    link.rel = 'noopener noreferrer';
    link.style.display = 'none';
    document.body.appendChild(link);
    link.click();
    link.remove();
    toast(`${label} opened in a new tab.`, 'success');
  }

  function openStageInNewTab() {
    if (!state.project) { toast('Select a project before opening Stage.','warning'); return; }
    // FILE049 serves Stage from the existing panel listener under this route.
    const configured = String(state.projectInfo?.stageContext || '').trim();
    const path = configured.startsWith('/stage/')
      ? configured.replace(/\/+$/, '')
      : `/stage/${encodeURIComponent(state.project)}`;
    openExternalTarget(new URL(path, window.location.origin).toString(), 'Stage');
  }

  function openProductionInNewTab() {
    if (!state.project) { toast('Select a project before opening Production.','warning'); return; }
    const project = state.projectInfo || projects.find(item => item.code === state.project) || {};
    const port = Number(project.prodPort ?? project.ProdPort ?? 0);
    if (!Number.isInteger(port) || port < 1 || port > 65535) {
      toast('This project has no valid Production port configured. Open Projects → Settings to configure it.','warning');
      return;
    }
    let context = String(project.prodContext ?? project.ProdContext ?? '/').trim() || '/';
    if (!context.startsWith('/')) context = `/${context}`;
    const url = `${window.location.protocol}//${window.location.hostname}:${port}${context}`;
    openExternalTarget(url, 'Production');
    toast('Production runtime listener is a separate pending milestone; the configured address has been opened.', 'warning');
  }

  async function setView(view) {
    if (!view || !canOpenView(view)) {
      toast('Your current project role does not grant access to this module.','warning');
      return;
    }

    state.view = view;
    state.showDeps = false;
    render();

    try {
      if (view === 'users') {
        await loadAdminAccess();
      } else if (view === 'database') {
        if (state.project) await refreshDatabaseMetadata();
        render();
      } else if (view === 'deploy') {
        if (state.project) await refreshDeployments();
        render();
      } else if (view === 'ui') {
        const page = state.activeArtifact?.kind === state.builderKind
          ? state.activeArtifact
          : artifacts.find(a => a.kind === state.builderKind && a.activeVersion) || null;
        if (page && (!state.sourceLoaded || state.activeArtifact?.kind !== page.kind || state.activeArtifact?.name !== page.name)) {
          await openArtifactInBuilder(page.kind, page.name);
        }
      } else if (view === 'services') {
        const kind = state.serviceTab === 'easy' ? 'ws.easy' : 'ws.java';
        const service = artifacts.find(a => a.kind === kind && a.activeVersion) || null;
        if (service && (state.activeArtifact?.kind !== kind || state.activeArtifact?.name !== service.name)) {
          await openServiceInEditor(kind, service.name);
        }
      } else if (view === 'vc') {
        const item = artifacts.find(a => a.kind === state.activeArtifact?.kind && a.name === state.activeArtifact?.name)
          || artifacts.find(a => a.kind === 'page')
          || artifacts.find(a => a.kind === 'component');
        if (item && (!state.vcVersions.length || state.vcArtifact !== item.name)) {
          await selectVcArtifact(item.kind, item.name);
        }
      }
    } catch (error) {
      console.error(`Could not open Jali module: ${view}`, error);
      toast(`Could not open ${view}: ${error.message || 'module initialization failed'}`, 'error');
    }
  }
  function toast(message,kind='info') { const root=$('#toast-root'); const el=document.createElement('div'); el.className=`toast ${kind}`; el.innerHTML=`<span>${kind==='success'?'✓':kind==='error'?'!':'●'}</span>${esc(message)}`; root.appendChild(el); setTimeout(()=>el.classList.add('show'),10); setTimeout(()=>{el.classList.remove('show');setTimeout(()=>el.remove(),250)},2600); }

  function openModal(title,body,actions='') {
    const root=$('#modal-root');
    if(!root) return;
    root.innerHTML=`<div class="modal-backdrop" data-action="backdrop-close"><section class="modal-window" role="dialog" aria-modal="true" aria-label="${esc(title)}"><div class="modal-head"><b>${title}</b><button type="button" class="icon-btn" data-modal-close data-action="close-modal" aria-label="Close dialog">×</button></div><div class="modal-body">${body}</div><div class="modal-actions">${actions||btn('Close','close-modal','secondary')}</div></section></div>`;
    document.body.classList.add('jali-modal-open');
    queueMicrotask(() => root.querySelector('.modal-window input:not([type=hidden]), .modal-window select, .modal-window textarea')?.focus());
  }
  function closeModal(force = false) {
    const root = $('#modal-root');
    if (!force && root?.querySelector('.mandatory-password-backdrop')) return false;
    if (root) root.replaceChildren();
    document.body.classList.remove('jali-modal-open');
    state.pendingSqlScript = null;
    return true;
  }
  function projectModal() { openModal('Create project',`<label>Project name<input id="new-project-name" placeholder="My Application"></label><label>Project code<input id="new-project-code" placeholder="MYAPP"></label><div class="two-fields"><label>Stage port<input id="new-project-stage-port" value="8081"></label><label>Production port<input id="new-project-prod-port" value="8082"></label></div><label>Stage context<input id="new-project-stage-context" value="/stage/MYAPP/"></label><label>Production context<input id="new-project-prod-context" value="/myapp/"></label><p class="muted-note">Jali creates the project registry and project filesystem. Database provisioning is handled by the project service.</p>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="new-project-confirm">Create project</button>`); }
  function simpleModal(title,fields='') { openModal(title,fields||'<p>This action is represented in the visual prototype. It is not connected to the live Jali backend.</p>',`${btn('Cancel','close-modal','secondary')}${btn('Continue','mock-action','primary')}`); }

  function bindEditor() {
    const input=$('#code-input'),pre=$('#syntax-layer'),gutter=$('#editor-gutter'); if(!input||!pre||!gutter)return;
    const renderSyntax=()=>{
      const val=input.value; pre.innerHTML=highlightWithDiagnostic(val);
      const queryLine=state.view==='database'&&state.dbObjectTab==='query'?(activeQueryTab()?.diagnosticLine||0):0;
      const codeLine=state.view==='database'&&state.dbDetailTab==='definition'&&state.dbCodeEditable&&state.dbCodeDiagnostic?.valid===false?(Number(state.dbCodeDiagnostic.line)||1):0;
      const line=queryLine||codeLine; const count=Math.max(1,val.split('\n').length);
      gutter.innerHTML=Array.from({length:count},(_,i)=>`<span class="${line===i+1?'error-line-number':''}">${i+1}</span>`).join('');
    };
    input.addEventListener('input',()=>{
      renderSyntax(); maybeSuggest(input);
      if(state.view==='database' && state.dbObjectTab==='query'){
        const tab=activeQueryTab();
        if(tab.sql!==input.value){if(!tab.restoring){tab.undo=tab.undo||[];tab.redo=tab.redo||[];tab.undo.push(tab.sql||'');if(tab.undo.length>state.dbQueryHistoryLimit)tab.undo.shift();tab.redo=[];}tab.sql=input.value;tab.result=null;tab.error='';tab.diagnosticLine=0;}
        state.queryCode=input.value;state.queryResult=null;state.queryError='';persistQueryTabs();
      }
      if(state.view==='database' && state.dbDetailTab==='definition' && state.dbCodeEditable){
        if(state.dbObjectDefinitionText!==input.value){state.dbCodeUndo.push(state.dbObjectDefinitionText||'');if(state.dbCodeUndo.length>120)state.dbCodeUndo.shift();state.dbCodeRedo=[];}
        state.dbObjectDefinitionText=input.value; state.dbCodeDiagnostic=null; scheduleSqlValidation();
      }
      if(state.view==='database' && state.dbObjectTab==='query') { scheduleSqlValidation(); refreshSqlEditorControls(); }
      if(state.view==='database' && state.dbDetailTab==='definition' && state.dbCodeEditable) refreshSqlEditorControls();
      if(['ui','services'].includes(state.view) && state.activeFilePath){state.activeFiles[state.activeFilePath]=input.value;state.editorDirty=true;const marker=$('.tab-unsaved');if(marker)marker.textContent='●';}
    });
    input.addEventListener('scroll',()=>{pre.scrollTop=input.scrollTop;pre.scrollLeft=input.scrollLeft;gutter.scrollTop=input.scrollTop;});
    input.addEventListener('keydown',e=>{
      if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='z'){
        if(state.view==='database'&&state.dbObjectTab==='query'){e.preventDefault();restoreQueryHistory(e.shiftKey?'redo':'undo');return;}
        if(state.view==='database'&&state.dbDetailTab==='definition'&&state.dbCodeEditable){e.preventDefault();restoreDbCodeHistory(e.shiftKey?'redo':'undo');return;}
      }
      if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='n'&&state.view==='database'&&state.dbObjectTab==='query'){e.preventDefault();newQueryTab();return;}
      if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='w'&&state.view==='database'&&state.dbObjectTab==='query'){e.preventDefault();closeQueryTab(activeQueryTab()?.id);return;}
      if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='y'){
        if(state.view==='database'&&state.dbObjectTab==='query'){e.preventDefault();restoreQueryHistory('redo');return;}
        if(state.view==='database'&&state.dbDetailTab==='definition'&&state.dbCodeEditable){e.preventDefault();restoreDbCodeHistory('redo');return;}
      }
      if((e.ctrlKey||e.metaKey)&&e.key==='Enter'&&state.view==='database'&&state.dbObjectTab==='query'){e.preventDefault();runDatabaseQuery();return;}
      if(e.key==='Tab'){
        const box=$('#suggestion-list');
        if(box&&!box.classList.contains('hidden')){
          e.preventDefault();
          const selected=$('.suggestion-list button.selected')||$('.suggestion-list button');
          if(selected)insertSuggestion(selected.dataset.value);
        } else {
          e.preventDefault(); const a=input.selectionStart,b=input.selectionEnd;
          input.setRangeText('    ',a,b,'end'); input.dispatchEvent(new Event('input',{bubbles:true}));
        }
      }
      if(e.ctrlKey&&e.code==='Space'){e.preventDefault(); showSuggestions(input,true);}
      if(e.key==='ArrowDown'||e.key==='ArrowUp'){
        const box=$('#suggestion-list');
        if(box&&!box.classList.contains('hidden')){
          e.preventDefault(); const items=$$('.suggestion-list button');
          let idx=items.findIndex(x=>x.classList.contains('selected'));
          idx=(idx+(e.key==='ArrowDown'?1:-1)+items.length)%items.length;
          items.forEach((x,i)=>{x.classList.toggle('selected',i===idx);x.classList.toggle('user-selected',i===idx);});
        }
      }
      if(e.key==='Enter'){
        const box=$('#suggestion-list');
        if(box&&!box.classList.contains('hidden')){
          const selected=$('.suggestion-list button.selected.user-selected');
          if(selected){e.preventDefault();insertSuggestion(selected.dataset.value);}
          // Otherwise preserve normal Enter/newline. Tab accepts the first suggestion.
        }
      }
      if(e.key==='Escape') hideSuggestions();
    });
    renderSyntax(); refreshSqlEditorControls();
  }
  function refreshSqlEditorControls() {
    const mode=activeSqlEditorMode();
    if(mode==='query') {
      const tab=activeQueryTab();
      const undo=$('[data-action=\"undo-query\"]'),redo=$('[data-action=\"redo-query\"]');
      if(undo)undo.disabled=!(tab.undo&&tab.undo.length);
      if(redo)redo.disabled=!(tab.redo&&tab.redo.length);
      const run=$('[data-action=\"run-query\"]');if(run)run.disabled=!permissionAllows('db:read')||!!tab.running;
    } else if(mode==='db-code') {
      const undo=$('[data-action=\"undo-db-code\"]'),redo=$('[data-action=\"redo-db-code\"]');
      if(undo)undo.disabled=!state.dbCodeUndo.length;
      if(redo)redo.disabled=!state.dbCodeRedo.length;
    }
  }
  function highlight(src) {
    let safe=esc(src);
    const rules=[
      {re:/(\/\/[^\n]*|--[^\n]*)/g,c:'tok-comment'},
      {re:/(&quot;.*?&quot;|&#39;.*?&#39;|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')/g,c:'tok-string'},
      {re:/(&lt;\/?[A-Za-z][\w-]*)/g,c:'tok-tag'},
      {re:/\b(const|let|var|function|return|class|public|private|final|new|if|else|throw|try|catch|async|await|export|default|import|from|package|extends|implements|void|int|String|Map|SELECT|FROM|WHERE|ORDER|BY|CREATE|ALTER|PROCEDURE|BEGIN|END|AS|JOIN|ON|AND|OR|NULL|NOT|INSERT|UPDATE|DELETE|INTO|VALUES|SET)\b/g,c:'tok-keyword'},
      {re:/\b(true|false|null|undefined|this|super|static|NOCOUNT)\b/g,c:'tok-literal'},
      {re:/\b\d+(?:\.\d+)?\b/g,c:'tok-number'},
      {re:/\b([A-Z][A-Za-z0-9_]+)(?=\s*\()/g,c:'tok-function'}
    ];
    const tokens=[]; rules.forEach((rule,order)=>{for(const m of safe.matchAll(rule.re))tokens.push({start:m.index,end:m.index+m[0].length,text:m[0],c:rule.c,order});});
    tokens.sort((a,b)=>a.start-b.start||a.order-b.order);
    let out='',pos=0; for(const t of tokens){if(t.start<pos)continue;out+=safe.slice(pos,t.start)+`<span class="${t.c}">${t.text}</span>`;pos=t.end;} out+=safe.slice(pos); return out+'\n';
  }
  function highlightWithDiagnostic(src) {
    let line=0;
    if(state.view==='database'&&state.dbObjectTab==='query') line=activeQueryTab()?.diagnosticLine||0;
    else if(state.view==='database'&&state.dbDetailTab==='definition'&&state.dbCodeEditable&&state.dbCodeDiagnostic?.valid===false) line=Number(state.dbCodeDiagnostic.line)||1;
    if(!line)return highlight(src);
    return src.split('\n').map((part,index)=>{const rendered=highlight(part).replace(/\n$/,'');return index+1===line?`<span class="sql-line-error">${rendered||' '}</span>`:rendered;}).join('\n')+'\n';
  }
  function restoreQueryHistory(direction) {
    const tab=activeQueryTab(),input=$('#code-input');if(!tab||!input)return;
    const source=direction==='undo'?tab.undo:tab.redo;const target=direction==='undo'?tab.redo:tab.undo;
    if(!source?.length)return;
    target.push(tab.sql||'');tab.restoring=true;tab.sql=source.pop();tab.result=null;tab.error='';tab.diagnosticLine=0;
    state.queryCode=tab.sql;state.queryResult=null;state.queryError='';persistQueryTabs();render();
    const next=$('#code-input');if(next){next.focus();next.setSelectionRange(next.value.length,next.value.length);next.dispatchEvent(new Event('input',{bubbles:true}));}
    tab.restoring=false;
  }
  let suggestionRequestSequence = 0;
  function sqlTokenBeforeCursor(input) {
    const before=input.value.slice(0,input.selectionStart);
    const match=before.match(/[A-Za-z_][A-Za-z0-9_$#@]*$/);
    return {before,token:match?.[0]||''};
  }
  function maybeSuggest(input) {
    if(!activeSqlEditorMode()) {
      const before=input.value.slice(0,input.selectionStart);
      if(/[.\w]$/.test(before)&&/\b(jali|context|database|query|select|from|JaliUtils\.)$/i.test(before))showSuggestions(input,false);else hideSuggestions();
      return;
    }
    const {before,token}=sqlTokenBeforeCursor(input);
    const afterClause=/\b(?:FROM|JOIN|INTO|UPDATE|TABLE|EXEC|PROCEDURE|FUNCTION|VIEW|WHERE|ON|BY)\s+$/i.test(before);
    const afterQualifier=/[A-Za-z_][A-Za-z0-9_$#@]*\.\s*$/.test(before);
    if(token.length>=1)showSuggestions(input,false);
    else if(afterClause||afterQualifier)showSuggestions(input,true);
    else hideSuggestions();
  }

  function sqlSuggestionCatalog() {
    const keywords=['SELECT','FROM','WHERE','JOIN','INNER JOIN','LEFT JOIN','RIGHT JOIN','FULL OUTER JOIN','ON','GROUP BY','ORDER BY','HAVING','DISTINCT','TOP','OFFSET','FETCH NEXT','AS','AND','OR','NOT','NULL','IS NULL','IS NOT NULL','IN','LIKE','BETWEEN','CASE','WHEN','THEN','ELSE','END','WITH','COUNT','COUNT_BIG','SUM','AVG','MIN','MAX','GETDATE','SYSDATETIMEOFFSET','SYSUTCDATETIME','COALESCE','ISNULL','CONVERT','CAST','ROW_NUMBER','OVER','PARTITION BY','CREATE OR ALTER PROCEDURE','CREATE OR ALTER VIEW','CREATE OR ALTER FUNCTION','BEGIN','END'];
    const objects=(state.dbSchemas||[]).flatMap(schema=>(schema.items||[]).map(item=>({label:`${schema.name}.${item[1]}`,detail:item[2]||item[0],kind:'object',insertText:`[${schema.name}].[${item[1]}]`})));
    const columns=(state.dbSelectedColumns||[]).map(col=>String(readField(col,'ColumnName')||'')).filter(Boolean).map(name=>({label:name,detail:'Selected table column',kind:'column',insertText:`[${name}]`}));
    return [...keywords.map(label=>({label,detail:'SQL keyword / function',kind:'keyword',insertText:label})),...objects,...columns];
  }

  async function showSuggestions(input,force) {
    const box=$('#suggestion-list'); if(!box)return;
    const mode=activeSqlEditorMode();
    const {before,token}=sqlTokenBeforeCursor(input);
    const local=mode?sqlSuggestionCatalog():['JaliUtils.','JaliUtils.navigate()','context.database()','context.project()','fetch()','async function','const result ='].map(label=>({label,detail:'Completion',kind:'completion',insertText:label}));
    const prefix=token.toLowerCase();
    const filterItems=items=>items.filter(item=>force||!token||item.label.toLowerCase().includes(prefix)||item.label.toLowerCase().startsWith(prefix)).slice(0,20);
    renderSuggestionItems(box,filterItems(local),mode);
    if(mode && state.project && (token.length>=1 || force)) {
      if(suggestionTimer)clearTimeout(suggestionTimer);
      const sequence=++suggestionRequestSequence;
      const inputText=input.value; const project=state.project; const env=state.dbEnv;
      suggestionTimer=setTimeout(async()=>{
        try {
          const qualifierBeforeCursor=before.match(/\b(?:FROM|JOIN|UPDATE|INTO)\s+(?:\[([^\]]+)\]|([A-Za-z_][A-Za-z0-9_$#@]*))\s*\.\s*$/i);
          const tableReferences=[...before.matchAll(/\b(?:FROM|JOIN|UPDATE|INTO)\s+(?:\[([^\]]+)\]|([A-Za-z_][A-Za-z0-9_$#@]*))(?:\s*\.\s*(?:\[([^\]]+)\]|([A-Za-z_][A-Za-z0-9_$#@]*)))?/gi)];
          const tableMatch=tableReferences.length?tableReferences[tableReferences.length-1]:null;
          const first=tableMatch?(tableMatch[1]||tableMatch[2]||''):'';
          const second=tableMatch?(tableMatch[3]||tableMatch[4]||''):'';
          const schema=qualifierBeforeCursor?(qualifierBeforeCursor[1]||qualifierBeforeCursor[2]):(second?first:(first?(state.dbSelectedObject?.schema||'dbo'):(state.dbSelectedObject?.schema||'')));
          const table=qualifierBeforeCursor?'':(second||first||(state.dbSelectedObject?.kind==='table'?state.dbSelectedObject.name:''));
          const searchTerm=token.split('.').pop().replace(/[\[\]]/g,'');
          const query=new URLSearchParams({term:searchTerm,schema,table});
          const result=await jaliApi(`/api/projects/${encodeURIComponent(project)}/database/${env}/suggestions?${query}`);
          if(sequence!==suggestionRequestSequence || $('#code-input')!==input || document.activeElement!==input || input.value!==inputText || state.project!==project || state.dbEnv!==env)return;
          const dynamic=(result.items||[]).map(item=>({label:item.label,detail:item.detail,kind:item.kind,insertText:item.insertText}));
          const merged=[...dynamic,...local].filter((item,index,array)=>array.findIndex(x=>String(x.insertText).toLowerCase()===String(item.insertText).toLowerCase())===index);
          renderSuggestionItems(box,filterItems(merged),mode);
        } catch(error) { /* Local completion remains available if metadata lookup is unavailable. */ }
      },150);
    }
  }

  function renderSuggestionItems(box,items,mode) {
    if(!items.length){hideSuggestions();return;}
    box.innerHTML=`<div class="suggestion-head">${mode?'SQL SERVER INTELLISENSE':'JALI / JAVASCRIPT SUGGESTIONS'} <kbd>↑↓</kbd><kbd>TAB</kbd><small>Enter accepts after selection</small></div>${items.map((item,i)=>`<button data-action="insert-suggestion" data-value="${esc(item.insertText)}" class="${i===0?'selected':''}"><span class="suggestion-kind">${item.kind==='object'?'▦':item.kind==='column'?'C':item.kind==='keyword'?'SQL':'ƒ'}</span><b>${esc(item.label)}</b><small>${esc(item.detail||item.kind||'Completion')}</small></button>`).join('')}`;
    box.classList.remove('hidden');
  }

  function hideSuggestions(){const b=$('#suggestion-list'); if(b)b.classList.add('hidden');}
  function insertSuggestion(value){const input=$('#code-input');if(!input)return;const pos=input.selectionStart;const before=input.value.slice(0,pos);const m=before.match(/[\w.$#@\[\]]+$/);const start=m?pos-m[0].length:pos;input.setRangeText(value,start,pos,'end');input.focus();input.dispatchEvent(new Event('input',{bubbles:true}));hideSuggestions();}

  document.addEventListener('dblclick',e=>{
    const item=e.target.closest('.file-item'); if(!item)return;
    openFileItem(item);
  });
  document.addEventListener('input',e=>{
    if(e.target.id==='dep-search'){state.depSearch=e.target.value;const box=$('#dep-results');if(box)box.innerHTML=`<small class="list-caption">AVAILABLE ARTIFACTS</small>${renderDepResults()}`;}
    if(e.target.id==='object-filter'){const q=e.target.value.toLowerCase();$$('.object-entry').forEach(x=>x.hidden=!x.textContent.toLowerCase().includes(q));}
    if(e.target.id==='file-search'){const q=e.target.value.toLowerCase();$$('.file-item').forEach(x=>x.hidden=!x.textContent.toLowerCase().includes(q));}
    if(e.target.id==='command-search'&&e.target.value.length>1){const q=e.target.value.toLowerCase();const found=nav.flatMap(g=>g.items).find(([id,label])=>id.includes(q)||label.toLowerCase().includes(q));if(found){/* visible command hint only */}}
  });
  document.addEventListener('change',e=>{
    if(e.target.id==='project-select'){/* live capture handler updates project context and reloads its data */}
    if(e.target.id==='settings-language'){state.locale=e.target.value;localStorage.setItem('jali-locale',state.locale);render();}
    if(e.target.name==='template-export-mode'){state.templateMode=e.target.value==='development'?'development':'template';render();}
  });
  function openFileItem(item){const name=item.dataset.name;const type=item.dataset.type;if(type==='folder'){state.fileHistory.push([...state.filePath]);state.fileFuture=[];state.filePath.push(name);state.selectedFile=null;render();}else{openModal(name,`<div class="file-preview-meta">${chip('READ ONLY','info')} <span>Preview of ${esc(name)}</span></div><pre class="file-preview">${esc(name.endsWith('.txt')?'User-agent: *\nDisallow: /admin':name.endsWith('.md')?'# '+name+'\n\nProject documentation preview.':'// File preview\n// The production filesystem is read-only.')}</pre>`,btn('Close','close-modal','secondary'));}}
  function renderFileInfoOnly(){const old=$('.file-info');if(!old)return;const node=resolveFs(state.filePath),item=node?.children?.[state.selectedFile];if(!item)return;old.innerHTML=`<div class="file-info-head">DETAILS</div><div class="file-info-icon">${ico(item.type==='folder'?'folder':'file',34)}</div><h3>${esc(state.selectedFile)}</h3><span>${item.type==='folder'?'Folder':item.size}</span><div class="file-info-rule"></div><p>${state.env==='STAGE'?'Stage workspace':'Production snapshot'}</p><p>${item.type==='folder'?'Double-click to open this folder.':'Double-click to preview this file.'}</p>${btn('Open','file-open-selected','secondary','eye')}`;}

  window.addEventListener('keydown',e=>{
    if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='p'){e.preventDefault();$('#command-search')?.focus();}
    if((e.ctrlKey||e.metaKey)&&e.code==='Space'){const ed=$('#code-input');if(ed){e.preventDefault();showSuggestions(ed,true);}}
  });

  // ============================================================
  // LIVE JALI API INTEGRATION
  // ============================================================

  class JaliApiError extends Error {
    constructor(message, status, payload) { super(message); this.status=status; this.payload=payload; }
  }

  async function jaliApi(url, options = {}) {
    const headers = new Headers(options.headers || {});
    if (options.body && !headers.has('Content-Type')) headers.set('Content-Type','application/json');
    if (!headers.has('Accept')) headers.set('Accept','application/json');
    const response = await fetch(url, { ...options, headers, credentials:'same-origin' });
    const raw = await response.text();
    let payload = raw;
    try { payload = raw ? JSON.parse(raw) : null; } catch (_) { }
    if (!response.ok) {
      const message = payload?.message || payload?.error || `Jali API returned HTTP ${response.status}`;
      throw new JaliApiError(message, response.status, payload);
    }
    return payload;
  }

  function setSessionUser(user) {
    state.userInfo = user || null;
    state.user = user?.username || 'Jali User';
    state.authenticated = !!user;
  }

  async function refreshInstallerStatus() {
    state.installerStatus = await jaliApi('/api/installer/status');
    return state.installerStatus;
  }

  async function refreshProjects(keepCurrent = true) {
    const result = await jaliApi('/api/projects');
    const rows = Array.isArray(result?.projects) ? result.projects : [];
    projects.splice(0, projects.length, ...rows.map(p => ({
      code:p.code, name:p.name, active:p.active, prodPort:p.prodPort, stagePort:p.stagePort,
      prodContext:p.prodContext, stageContext:p.stageContext, rootPage:p.rootPage,
      databaseName:p.databaseName, port:p.stagePort, context:p.stageContext,
      stage:p.active?'Registered':'Inactive', prod:'Not deployed', raw:p
    })));
    let selected = keepCurrent ? projects.find(p=>p.code===state.project) : null;
    if (!selected) selected = projects[0] || null;
    if (selected) {
      state.project = selected.code;
      state.projectInfo = selected;
    } else {
      state.project = '';
      state.projectInfo = null;
    }
    return rows;
  }

  async function refreshArtifacts() {
    if (!state.project) { artifacts.splice(0); dependencyCatalog.splice(0); return []; }
    let result;
    try { result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/vc/artifacts?limit=200`); }
    catch (error) { artifacts.splice(0); dependencyCatalog.splice(0); state.activeArtifact=null; state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null; throw error; }
    const rows = Array.isArray(result?.artifacts) ? result.artifacts : [];
    artifacts.splice(0, artifacts.length, ...rows.map(a=>({
      kind:a.kind, name:a.name, activeVersion:a.activeVersion || a.active?.version || null,
      versionCount:a.versionCount || 0, active:a.active || null, dependencies:a.active?.dependencies || [],
      version:a.activeVersion || a.active?.version || '—', dirty:false
    })));
    dependencyCatalog.splice(0, dependencyCatalog.length,
      ...artifacts.filter(a=>['page','component'].includes(a.kind)).map(a=>({
        kind:a.kind,name:a.name,versions:[],activeVersion:a.activeVersion
      })));
    return rows;
  }

  async function refreshDependencyGraph() {
    if (!state.project) return null;
    try {
      const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/dependencies`);
      state.dependencyGraph = result?.graph || result;
      return state.dependencyGraph;
    } catch (error) {
      if (error.status !== 403) console.warn('Dependency graph unavailable:', error);
      state.dependencyGraph = null;
      return null;
    }
  }

  async function refreshDeployments() {
    if (!state.project) { state.deployments=[]; return []; }
    try {
      const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/deployments`);
      state.deployments = Array.isArray(result?.deployments) ? result.deployments : (Array.isArray(result) ? result : []);
      return state.deployments;
    } catch (error) {
      state.deployments=[];
      if (error.status !== 403) console.warn('Deployment history unavailable:', error);
      return [];
    }
  }

  function readField(row, ...names) {
    for (const name of names) {
      if (row && Object.prototype.hasOwnProperty.call(row,name)) return row[name];
      const key = Object.keys(row || {}).find(k=>k.toLowerCase()===name.toLowerCase());
      if (key) return row[key];
    }
    return null;
  }

  async function refreshDatabaseMetadata() {
    if (!state.project) return [];
    const env = state.dbEnvironment || state.dbEnv || 'STAGE';
    try {
      const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/${env}/schemas`);
      const schemaRows = result?.schemas || [];
      state.dbActualName = String(result?.databaseName || '').trim();
      const built = await Promise.all(schemaRows.map(async schema => {
        const name = readField(schema,'SchemaName','name');
        const objectsResult = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/${env}/objects?schema=${encodeURIComponent(name)}&type=ALL`);
        const items = (objectsResult?.objects || []).map(obj => {
          const type = String(readField(obj,'ObjectType','type') || '').toUpperCase();
          const kind = type === 'TABLE' ? 'table' : type === 'VIEW' ? 'view' : type === 'PROCEDURE' ? 'procedure' : type.includes('FUNCTION') ? 'function' : 'other';
          return [kind, readField(obj,'ObjectName','name'), readField(obj,'ObjectType','type')];
        });
        return {name, items};
      }));
      state.dbSchemas = built;
      state.dbLoadError = null;
      return built;
    } catch (error) {
      state.dbSchemas = [];
      state.dbActualName = '';
      state.dbLoadError = error.message;
      throw error;
    }
  }

  async function refreshProjectPermissions() {
    if (state.userInfo?.administrator) { state.projectPermissions=['*']; return state.projectPermissions; }
    if (!state.project) { state.projectPermissions=[]; return state.projectPermissions; }
    try {
      const result = await jaliApi(`/api/authorization/projects/${encodeURIComponent(state.project)}/permissions`);
      state.projectPermissions = Array.isArray(result?.permissions) ? result.permissions : [];
    } catch (error) {
      state.projectPermissions=[];
      if (error.status !== 403) console.warn('Project permissions could not be loaded:', error);
    }
    return state.projectPermissions;
  }

  async function refreshWorkspace() {
    await refreshProjects(true);
    await refreshProjectPermissions();
    if (!state.project) { state.activeArtifact=null; state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null; state.projectPermissions=[]; return; }
    await Promise.allSettled([
      refreshArtifacts(), refreshDependencyGraph(), refreshDeployments(), refreshDatabaseMetadata()
    ]);
    const currentMatches = state.activeArtifact && artifacts.some(a=>a.kind===state.activeArtifact.kind && a.name===state.activeArtifact.name);
    if (!currentMatches) {
      state.activeArtifact=null; state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null;
      const firstPage=artifacts.find(a=>a.kind==='page' && a.activeVersion);
      if (firstPage) { try { await loadArtifactSource('page',firstPage.name); } catch (error) { console.warn('Initial Page source could not be loaded:',error); } }
    }
  }

  async function loadAdminAccess(force=false) {
    if (!state.userInfo?.administrator) {
      toast('User and role administration is available to the local main administrator only.','warning');
      return;
    }
    if (state.accessLoaded && !force) return;
    try {
      const [userResult, roleResult] = await Promise.all([
        jaliApi('/api/admin/users'),
        jaliApi('/api/admin/access/roles')
      ]);
      state.adminUsers = userResult?.users || [];
      state.adminRoles = roleResult?.roles || [];
      state.permissionCatalog = roleResult?.permissions || [];
      state.accessLoaded = true;
      render();
    } catch (error) {
      state.accessLoaded = false;
      toast('Could not load User & Access data: '+error.message,'error');
    }
  }

  async function loadUserAccessDetail(userId) {
    const result = await jaliApi(`/api/admin/users/${encodeURIComponent(userId)}`);
    state.selectedAccessUser = {user:result.user, memberships:result.memberships || []};
    return state.selectedAccessUser;
  }

  const projectPermissionGroups = [
    {id:'db',title:'Database',description:'Browse Stage database objects and perform permitted database operations.',actions:[['read','Read objects'],['write','Change schema and data'],['execute','Execute Stage queries']]},
    {id:'component',title:'UI Builder',description:'Read and edit Page and Component source folders.',actions:[['read','View pages and components'],['write','Edit and commit UI source']]},
    {id:'webservice',title:'Web Services',description:'Manage Easy Web Services and Java Module definitions.',actions:[['read','View service definitions'],['write','Edit and commit services']]},
    {id:'vc',title:'Version Control',description:'Review cross-module history, activate Stage versions and resolve dependency alerts. Source commits are granted by the owning module.',actions:[['read','Read history and versions'],['activate','Change active Stage version'],['acknowledge','Acknowledge dependency changes'],['manage','Manage version-control operations']]},
    {id:'deploy',title:'Stage / Production',description:'Deployment permissions are independent from source editing.',actions:[['read','View deployment history'],['stage','Create and execute Stage deployments'],['production','Promote to Production'],['rollback','Rollback Stage deployments'],['approve','Approve deployment operations']]},
    {id:'config',title:'Project Configuration & Files',description:'Project configuration and writable-folder management.',actions:[['read','Read project configuration'],['write','Modify project configuration']]},
    {id:'server',title:'Project Servers',description:'View or manage project runtime bindings.',actions:[['read','View server information'],['manage','Manage project server bindings']]},
    {id:'members',title:'Project Membership',description:'View and manage access within this project.',actions:[['read','View project memberships'],['manage','Manage project memberships']]}
  ];
  const permissionActionLabels = {read:'Read',write:'Write',execute:'Execute',commit:'Commit',activate:'Activate',acknowledge:'Acknowledge',manage:'Manage',stage:'Stage deploy',production:'Production deploy',rollback:'Rollback',approve:'Approve'};

  function projectPermissionCodesForSelection(codes) {
    // Each project stores an independent permission profile. Do not silently
    // grant Version Control just because an editor uses the shared version API;
    // the backend checks component/db/webservice permissions directly.
    return [...new Set(codes)].sort();
  }

  function projectAccessSummary(permissionCodes) {
    const grants = new Set(permissionCodes || []);
    const visible = [
      ['db','Database'],['component','UI Builder'],['webservice','Web Services'],
      ['vc','Version Control'],['deploy','Deployments'],['config','Files & Config'],
      ['server','Servers'],['members','Project Access']
    ];
    return visible.filter(([module]) =>
      [...grants].some(code => code.split(':')[2] === module)
    ).map(([,label]) => label);
  }

  function renderUserAccessModal() {
    const detail=state.selectedAccessUser;
    if(!detail) return;
    const user=detail.user;
    const memberships=detail.memberships||[];
    const table=projects.map(project=>{
      const membership=memberships.find(m=>String(readField(m,'ProjectCode')).toLowerCase()===String(project.code).toLowerCase());
      const permissions=membership?.permissions || [];
      const modules=projectAccessSummary(permissions);
      const active=membership?Boolean(readField(membership,'IsActive')):false;
      const accessCell=membership
        ? (modules.length ? modules.map(name=>`<span class="access-module-chip">${esc(name)}</span>`).join('') : '<span class="muted-note">No module grants</span>')
        : '<span class="muted-note">No access assigned</span>';
      return `<tr>
        <td><div class="project-access-name"><b>${esc(project.name)}</b><small class="mono">${esc(project.code)}</small></div></td>
        <td><div class="access-module-list">${accessCell}</div></td>
        <td>${membership?(active?chip('ACTIVE','success'):chip('INACTIVE','warning')):chip('NOT ASSIGNED','muted')}</td>
        <td><button class="tool-btn" data-action="edit-project-permissions" data-user-id="${esc(readField(user,'UserId'))}" data-project="${esc(project.code)}">${membership?'Configure access':'Assign access'}</button></td>
      </tr>`;
    }).join('');
    openModal(`Project access · ${esc(readField(user,'Username'))}`,
      `<div class="project-access-intro"><p>Configure this developer independently in every project. Choose the exact modules and actions they need; changes to JALITEST do not change IFMS.</p><div class="project-access-legend"><span><i class="access-dot active"></i> Active membership</span><span><i class="access-dot inactive"></i> No access / inactive</span></div></div><div class="table-scroll project-access-table-wrap"><table class="data-table project-access-table"><thead><tr><th>PROJECT</th><th>ALLOWED MODULES</th><th>STATUS</th><th></th></tr></thead><tbody>${table||'<tr><td colspan="4">No active projects are available.</td></tr>'}</tbody></table></div>`,
      btn('Close','close-modal','secondary'));
  }

  function openProjectPermissionEditor(userId, projectCode) {
    const detail=state.selectedAccessUser;
    if(!detail) return;
    const user=detail.user;
    const membership=(detail.memberships||[]).find(m=>String(readField(m,'ProjectCode')).toLowerCase()===String(projectCode).toLowerCase());
    const current=new Set(membership?.permissions || []);
    const active=membership ? Boolean(readField(membership,'IsActive')) : true;
    const catalog=new Set((state.permissionCatalog||[]).map(item=>String(readField(item,'Code')||'')));
    const groups=projectPermissionGroups.map(group=>{
      const controls=group.actions.map(([action,label])=>{
        const code=`proj:*:${group.id}:${action}`;
        if(!catalog.has(code)) return '';
        const checked=current.has(code);
        return `<label class="project-permission-option"><input type="checkbox" data-project-permission="${esc(code)}" ${checked?'checked':''}><span><b>${esc(label)}</b><small>${esc(readField((state.permissionCatalog||[]).find(item=>String(readField(item,'Code'))===code)||{},'Description')||'')}</small></span></label>`;
      }).filter(Boolean).join('');
      return controls ? `<section class="project-permission-group"><header><b>${esc(group.title)}</b><p>${esc(group.description)}</p></header><div class="project-permission-options">${controls}</div></section>` : '';
    }).join('');
    const body=`<div class="project-permission-editor-head"><div><span class="eyebrow">PROJECT-SCOPED ACCESS</span><h3>${esc(projectCode)}</h3><p>${esc(readField(user,'DisplayName')||readField(user,'Username'))} · ${esc(readField(user,'Username'))}</p></div><label class="permission-toggle project-membership-toggle"><input id="member-access-active" type="checkbox" ${active?'checked':''}><span>Membership active</span></label></div>
      <div class="notice-box project-permission-note">Each project has its own access profile. UI Builder, Database and Web Services use their own module permissions. Version Control has a separate navigation grant, and artifact contents are additionally filtered by the matching module's read permission.</div>
      <div class="project-permission-grid">${groups || '<div class="notice-box warning">The permission catalog is empty. Run the Jali database migrations before configuring access.</div>'}</div>
      <p class="muted-note project-permission-footnote">Permissions are enforced by the Java APIs. Hiding a tab in the browser is only a usability feature, not the security boundary.</p>`;
    openModal(`Configure ${esc(projectCode)} access`,body,
      `${btn('Back to projects','back-to-project-access','secondary')}<button class="primary" data-action="save-user-project-access" data-user-id="${esc(userId)}" data-project="${esc(projectCode)}">Save project permissions</button>`);
  }

  function openRoleEditor(role=null) {
    const editing=!!role;
    const current=new Set(role?.permissions||[]);
    const groups=new Map();
    state.permissionCatalog.forEach(item=>{
      const code=String(readField(item,'Code')||'');
      const module=code.split(':')[2]||'other';
      if(!groups.has(module))groups.set(module,[]);
      groups.get(module).push(item);
    });
    const permissions=[...groups.entries()].map(([group,items])=>`<div class="role-permission-group"><h4>${esc(group.toUpperCase())}</h4>${items.map(item=>{const code=String(readField(item,'Code')||'');return `<label class="role-permission"><input type="checkbox" data-role-permission="${esc(code)}" ${current.has(code)?'checked':''}><span><b>${esc(code)}</b><small>${esc(readField(item,'Description')||'')}</small></span></label>`;}).join('')}</div>`).join('');
    openModal(editing?'Edit custom role':'Create project role',`<label>Role name<input id="role-name" value="${esc(role?.RoleName||'')}" maxlength="80" placeholder="DevOpsUser"></label><label>Description<input id="role-description" value="${esc(role?.Description||'')}" maxlength="500" placeholder="Describe this role"></label><div class="role-permission-list"><div class="panel-title"><div><b>Permission grants</b><small>These grants are enforced by Jali APIs, not just by navigation visibility.</small></div></div>${permissions||'<div class="notice-box warning">No permission catalog is available. Apply the system migrations first.</div>'}</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="${editing?'save-custom-role':'create-custom-role'}" data-role-id="${editing?esc(readField(role,'RoleId')):''}">${editing?'Save role':'Create role'}</button>`);
  }

  function openCreateDeveloperDialog() {
    openModal('Create developer account', `
      <p class="muted-note">Developer accounts are stored in JaliSystemDB. Assign project memberships after creating the account.</p>
      <label>Username<input id="dev-username" maxlength="80" autocomplete="off" placeholder="devops.user"></label>
      <label>Display name<input id="dev-display-name" maxlength="120" placeholder="DevOps User"></label>
      <label>Initial password<input id="dev-password" type="password" minlength="6" autocomplete="new-password" placeholder="At least 6 characters"></label>
      <label class="permission-toggle"><input id="dev-must-change" type="checkbox" checked><span>Require password change at first sign-in</span></label>
    `, `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-dev-user">Create account</button>`);
  }

  function openEditDeveloperDialog(userId) {
    const user=state.adminUsers.find(x=>String(readField(x,'UserId'))===String(userId));
    if(!user) { toast('Developer account was not found. Refresh the list.','warning'); return; }
    const active=Boolean(readField(user,'IsActive'));
    openModal('Edit developer account', `
      <p class="muted-note"><b>${esc(readField(user,'Username'))}</b> · User ID ${esc(userId)}</p>
      <label>Display name<input id="edit-dev-display-name" maxlength="120" value="${esc(readField(user,'DisplayName')||'')}"></label>
      <label class="permission-toggle"><input id="edit-dev-active" type="checkbox" ${active?'checked':''}><span>Account active</span></label>
      <div class="notice-box warning">Deactivating an account revokes all active developer sessions. Existing audit and deployment history is retained.</div>
    `, `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="save-dev-user" data-user-id="${esc(userId)}">Save changes</button>`);
  }

  function openResetDeveloperPasswordDialog(userId) {
    const user=state.adminUsers.find(x=>String(readField(x,'UserId'))===String(userId));
    if(!user) { toast('Developer account was not found. Refresh the list.','warning'); return; }
    openModal('Reset developer password', `
      <p class="muted-note">Reset password for <b>${esc(readField(user,'Username'))}</b>. All existing sessions will be revoked.</p>
      <label>New password<input id="reset-dev-password" type="password" minlength="6" autocomplete="new-password" placeholder="At least 6 characters"></label>
      <label class="permission-toggle"><input id="reset-dev-must-change" type="checkbox" checked><span>Require password change at next sign-in</span></label>
    `, `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="save-dev-password" data-user-id="${esc(userId)}">Reset password</button>`);
  }

  function openOwnPasswordDialog(mandatory=false) {
    const title=mandatory?'Password change required':'Change password';
    const body=`
      <p class="muted-note">${mandatory?'Your administrator requires a password change before you can access project tools.':'Use at least 6 characters. Your current password is required to make this change.'}</p>
      <label>Current password<input id="own-current-password" type="password" autocomplete="current-password"></label>
      <label>New password<input id="own-new-password" type="password" minlength="6" autocomplete="new-password"></label>
      <label>Confirm new password<input id="own-confirm-password" type="password" minlength="6" autocomplete="new-password"></label>`;
    if(mandatory) {
      $('#modal-root').innerHTML=`<div class="modal-backdrop mandatory-password-backdrop"><div class="modal-window" role="dialog" aria-modal="true" aria-labelledby="mandatory-password-title"><div class="modal-head"><b id="mandatory-password-title">${title}</b></div><div class="modal-body">${body}</div><div class="modal-actions"><button class="primary" data-action="save-own-password">Change password and continue</button></div></div></div>`;
    } else {
      openModal(title,body,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="save-own-password">Change password</button>`);
    }
  }

  async function saveUserProjectAccess(action) {
    const userId=action.dataset.userId;
    const projectCode=action.dataset.project;
    const existing=state.selectedAccessUser?.memberships?.find(m=>String(readField(m,'ProjectCode')).toLowerCase()===String(projectCode).toLowerCase());
    const url=`/api/admin/projects/${encodeURIComponent(projectCode)}/members/${encodeURIComponent(userId)}`;
    const selected=[...new Set($$('[data-project-permission]:checked').map(input=>input.dataset.projectPermission))];
    const permissionCodes=projectPermissionCodesForSelection(selected);
    const active=$('#member-access-active')?.checked ?? true;

    if(permissionCodes.length===0) {
      if(existing) await jaliApi(url,{method:'DELETE'});
      else { toast('Select at least one permission to grant project access.','warning'); return; }
    } else {
      await jaliApi(url,{method:'PUT',body:JSON.stringify({permissionCodes,isActive:active})});
    }

    await loadUserAccessDetail(userId);
    await loadAdminAccess(true);
    renderUserAccessModal();
    toast(`Project permissions saved for ${projectCode}.`,'success');
  }

  async function submitDeveloperAccount() {
    const username=$('#dev-username')?.value?.trim()||'';
    const displayName=$('#dev-display-name')?.value?.trim()||'';
    const password=$('#dev-password')?.value||'';
    const mustChangePassword=$('#dev-must-change')?.checked ?? true;
    if(password.length<6) { toast('Password must contain at least 6 characters.','warning'); return; }
    await jaliApi('/api/admin/users',{method:'POST',body:JSON.stringify({username,displayName,password,mustChangePassword})});
    closeModal(true);
    await loadAdminAccess(true);
    toast(`Developer account ${username} created. Assign project access before the developer begins work.`,'success');
  }

  async function saveDeveloperAccount(userId) {
    const displayName=$('#edit-dev-display-name')?.value?.trim()||'';
    const isActive=$('#edit-dev-active')?.checked ?? false;
    await jaliApi(`/api/admin/users/${encodeURIComponent(userId)}`,{method:'PUT',body:JSON.stringify({displayName,isActive})});
    closeModal(true);
    await loadAdminAccess(true);
    toast(isActive?'Developer account updated.':'Developer account deactivated; active sessions revoked.','success');
  }

  async function saveDeveloperPassword(userId) {
    const password=$('#reset-dev-password')?.value||'';
    const mustChangePassword=$('#reset-dev-must-change')?.checked ?? true;
    if(password.length<6) { toast('Password must contain at least 6 characters.','warning'); return; }
    await jaliApi(`/api/admin/users/${encodeURIComponent(userId)}/password`,{method:'POST',body:JSON.stringify({password,mustChangePassword})});
    closeModal(true);
    await loadAdminAccess(true);
    toast('Password reset and all active sessions revoked.','success');
  }

  async function saveCustomRole(roleId=null) {
    const roleName=$('#role-name')?.value?.trim()||'';
    const description=$('#role-description')?.value?.trim()||'';
    const permissionCodes=$$('[data-role-permission]:checked').map(input=>input.dataset.rolePermission);
    const body=JSON.stringify({roleName,description,permissionCodes});
    if(roleId) await jaliApi(`/api/admin/access/roles/${encodeURIComponent(roleId)}`,{method:'PUT',body});
    else await jaliApi('/api/admin/access/roles',{method:'POST',body});
    closeModal(true);
    await loadAdminAccess(true);
    toast(roleId?'Custom role updated.':'Custom project role created.','success');
  }

  async function saveOwnPassword() {
    const currentPassword=$('#own-current-password')?.value||'';
    const newPassword=$('#own-new-password')?.value||'';
    const confirmPassword=$('#own-confirm-password')?.value||'';
    if(newPassword.length<6) { toast('New password must contain at least 6 characters.','warning'); return; }
    if(newPassword!==confirmPassword) { toast('Password confirmation does not match.','warning'); return; }
    const result=await jaliApi('/api/auth/change-password',{method:'POST',body:JSON.stringify({currentPassword,newPassword,confirmPassword})});
    closeModal(true);
    if(result?.reloginRequired) {
      setSessionUser(null);
      state.projectPermissions=[];
      state.view='login';
      render();
      toast('Password changed. Sign in again with your new password.','success');
    } else {
      toast('Your password has been changed.','success');
    }
  }

  async function bootWorkbench() {
    render();
    try {
      const install = await refreshInstallerStatus();
      if (!install?.installationComplete) {
        state.view = 'installation';
        render();
        return;
      }
      try {
        const auth = await jaliApi('/api/auth/me');
        if (auth?.authenticated && auth.user) {
          setSessionUser(auth.user);
          state.view = 'dashboard';
          if (auth.user.mustChangePassword) {
            render();
            openOwnPasswordDialog(true);
          } else {
            await refreshWorkspace();
            render();
          }
          return;
        }
      } catch (error) {
        if (error.status !== 401) console.warn('Session lookup:',error);
      }
      setSessionUser(null);
      state.view = 'login';
      render();
    } catch (error) {
      console.error('Jali startup check failed:',error);
      setSessionUser(null);
      state.view = 'login';
      render();
      toast('Could not read Jali installation status: '+error.message,'error');
    }
  }

  async function signInFromForm() {
    const username = $('#login-user')?.value?.trim() || '';
    const password = $('#login-pass')?.value || '';
    if (!username || !password) { toast('Enter your username and password.','warning'); return; }
    try {
      const result = await jaliApi('/api/auth/login',{method:'POST',body:JSON.stringify({username,password})});
      if (!result?.success) throw new Error('Authentication was not successful.');
      setSessionUser(result.user || {username,displayName:username,administrator:username==='mainadmin'});
      state.view='dashboard';
      if(state.userInfo?.mustChangePassword) {
        render();
        openOwnPasswordDialog(true);
        toast('A password change is required before accessing the workspace.','warning');
        return;
      }
      await refreshWorkspace();
      render();
      toast('Signed in successfully.','success');
    } catch (error) {
      toast(error.message || 'Sign in failed.','error');
    }
  }

  async function signOutFromWorkbench() {
    if (state.signingOut) return;
    state.signingOut = true;

    // Close the overlay and render Login before waiting for the network.
    // The modal root is outside #app, so both layers must be reset explicitly.
    closeModal(true);
    document.body.classList.remove('jali-modal-open');
    hideSuggestions();
    state.pendingSqlScript = null;
    setSessionUser(null);
    state.projectPermissions = [];
    state.selectedAccessUser = null;
    state.view = 'login';
    render();

    // The browser keeps the HttpOnly cookie until the server confirms logout.
    // The UI transition is immediate, while the request is still completed.
    try {
      await Promise.race([
        jaliApi('/api/auth/logout', {method:'POST', body:'{}'}),
        new Promise((_, reject) => setTimeout(() => reject(new Error('Logout request timed out.')), 5000))
      ]);
    } catch (error) {
      console.warn('Server logout could not be confirmed:', error);
      toast('Login screen opened, but the server did not confirm logout. Refresh and retry if the previous session returns.', 'warning');
    } finally {
      state.signingOut = false;
    }
  }

  async function loadArtifactSource(kind,name,version) {
    const key = `${kind}:${name}`;
    const artifact = artifacts.find(a=>a.kind===kind && a.name===name) || {kind,name,activeVersion:version};
    const ver = version || artifact.activeVersion;
    if (!ver) throw new Error('This artifact does not have an active version.');
    const base = `/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions/${encodeURIComponent(ver)}`;
    const listing = await jaliApi(`${base}/files`);
    const paths = listing?.files || [];
    const contents = {};
    await Promise.all(paths.map(async path=>{
      const response = await fetch(`${base}/file?path=${encodeURIComponent(path)}`,{credentials:'same-origin',headers:{Accept:'text/plain'}});
      const content = await response.text();
      if (!response.ok) throw new Error(content || `Could not read ${path}`);
      contents[path]=content;
    }));
    const detail = await jaliApi(base);
    state.activeArtifact = {kind,name,activeVersion:ver,version:detail?.version?.version || ver,dependencies:detail?.version?.dependencies || []};
    state.activeFiles = contents;
    state.activeFilePaths = paths;
    state.activeFilePath = paths.find(p=>p.toLowerCase().endsWith('.html')) || paths[0] || null;
    state.dependencies = (detail?.version?.dependencies || []).map(d=>({kind:String(d.kind).toLowerCase().replace('easy_webservice','ws.easy').replace('java_module','ws.java'),name:d.name,version:d.version}));
    state.editorTab = name;
    state.editorDirty = false;
    state.sourceLoaded = true;
    return contents;
  }

  async function loadVersionHistory(kind,name) {
    const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions?limit=200`);
    state.vcVersions = result?.versions || [];
    return state.vcVersions;
  }

  async function openArtifactInBuilder(kind,name) {
    state.builderKind = kind;
    state.vcArtifact = name;
    state.editorEditable = false;
    state.view = 'ui';
    state.showDeps = false;
    render();
    try {
      await loadArtifactSource(kind,name);
      render();
    } catch (error) {
      state.activeArtifact = artifacts.find(a=>a.kind===kind&&a.name===name) || null;
      state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null;
      render();
      toast('Could not load artifact source: '+error.message,'error');
    }
  }

  async function openServiceInEditor(kind,name) {
    state.serviceTab = kind === 'ws.easy' ? 'easy' : 'java';
    state.serviceEditable = false;
    state.view='services'; render();
    try { await loadArtifactSource(kind,name); render(); }
    catch (error) { toast('Could not load service source: '+error.message,'error'); }
  }

  async function createArtifactFolder() {
    if (!permissionAllows('component:write')) { toast('Your project access profile does not allow UI source changes.','error'); return; }
    const kind = state.builderKind || 'page';
    const name = $('#new-artifact-name')?.value?.trim() || '';
    const purpose = $('#new-artifact-purpose')?.value?.trim() || '';
    if (!/^[A-Za-z][A-Za-z0-9_-]{1,63}$/.test(name)) { toast('Use a name beginning with a letter, followed by letters, numbers, underscores or hyphens.','warning'); return; }
    if (!purpose) { toast('Describe the purpose of this Page or Component.','warning'); return; }
    const html = `<!doctype html>\n<html lang="en">\n<head>\n  <meta charset="utf-8">\n  <meta name="viewport" content="width=device-width, initial-scale=1">\n  <title>${esc(name)}</title>\n  <link rel="stylesheet" href="css/main.css">\n  <script src="js/main.js" defer></script>\n</head>\n<body>\n  <main>\n    <h1>${esc(name)}</h1>\n  </main>\n</body>\n</html>\n`;
    state.activeArtifact={kind,name,activeVersion:null,dependencies:[]};
    state.activeFiles={'index.html':html,'css/main.css':'/* Styles for '+name+' */\n','js/main.js':'// Behavior for '+name+'\n'};
    state.activeFilePaths=Object.keys(state.activeFiles);
    state.activeFilePath='index.html';
    state.dependencies=[];
    state.editorDirty=true;
    state.editorEditable=true;
    state.view='ui';
    closeModal(true);
    render();
    state.pendingArtifactPurpose=purpose;
    toast('Source folder created locally. Commit it to create the first immutable version.','success');
  }

  function createServiceFolder() {
    if (!permissionAllows('webservice:write')) { toast('Your project access profile does not allow Web Service changes.','error'); return; }
    const easy = state.serviceTab === 'easy';
    const kind = easy ? 'ws.easy' : 'ws.java';
    const name = $('#new-service-name')?.value?.trim() || '';
    const purpose = $('#new-service-purpose')?.value?.trim() || '';
    const route = $('#new-service-route')?.value?.trim() || '/api/example';
    const method = $('#new-service-method')?.value || 'GET';
    if (!/^[A-Za-z][A-Za-z0-9_-]{1,63}$/.test(name)) {
      toast('Use a name beginning with a letter, followed by letters, numbers, underscores or hyphens.','warning');
      return;
    }
    if (!purpose) { toast('Describe the purpose of this service/module.','warning'); return; }
    if (easy && (!route.startsWith('/') || route.includes(' ') || route.includes('..'))) {
      toast('Enter a valid absolute HTTP route beginning with /.','warning');
      return;
    }
    if (artifacts.some(a=>a.kind===kind && a.name.toLowerCase()===name.toLowerCase())) {
      toast('A source folder with this name already exists.','warning');
      return;
    }
    let files;
    let firstPath;
    if (easy) {
      firstPath = 'service.json';
      files = {
        [firstPath]: JSON.stringify({
          name,
          purpose,
          method,
          route,
          authentication: 'required',
          handler: { type: 'procedure', schema: 'dbo', name: '' },
          response: { contentType: 'application/json', successStatus: 200 }
        }, null, 2) + '\n'
      };
    } else {
      firstPath = `src/${name}.java`;
      files = {
        [firstPath]: `package io.jali.project.modules;\n\nimport java.util.Map;\n\n/**\n * ${purpose.replace(/\*\//g, '* /')}\n * Jali source module: ${name}\n * Runtime integration is not enabled yet.\n */\npublic final class ${name} {\n\n    public Map<String, Object> execute(Map<String, String> parameters) {\n        throw new UnsupportedOperationException(\"Jali Java module runtime is not enabled yet.\");\n    }\n}\n`
      };
    }
    state.activeArtifact = {kind, name, activeVersion:null, dependencies:[]};
    state.activeFiles = files;
    state.activeFilePaths = Object.keys(files);
    state.activeFilePath = firstPath;
    state.dependencies = [];
    state.editorDirty = true;
    state.serviceEditable = true;
    state.editorEditable = false;
    state.sourceLoaded = false;
    state.pendingArtifactPurpose = purpose;
    closeModal(true);
    render();
    toast('Service source folder created. Commit it to create its first immutable version.','success');
  }

  async function commitCurrentArtifact() {
    const art = state.activeArtifact;
    if (!art) { toast('Select a Page, Component or Web Service first.','warning'); return; }
    const requiredWrite = ['page','component'].includes(art.kind) ? 'component:write' : ['ws.easy','ws.java'].includes(art.kind) ? 'webservice:write' : null;
    if (!requiredWrite || !permissionAllows(requiredWrite)) { toast('Your project access profile does not allow committing this source type.','error'); return; }
    if (['page','component'].includes(art.kind)) {
      const htmlPaths = Object.keys(state.activeFiles).filter(p=>p.toLowerCase().endsWith('.html'));
      if (htmlPaths.length !== 1) { toast('A Page or Component folder must contain exactly one HTML entry point.','error'); return; }
      // Keep references synchronized with every CSS and JS file in the source folder.
      const htmlPath = htmlPaths[0];
      let html = state.activeFiles[htmlPath] || '';
      for (const path of Object.keys(state.activeFiles)) {
        if (path.toLowerCase().endsWith('.css')) {
          const href = path.replace(/\\/g,'/');
          if (!html.includes(`href="${href}"`) && !html.includes(`href='${href}'`)) html = html.replace('</head>', `  <link rel="stylesheet" href="${href}">\n</head>`);
        }
        if (path.toLowerCase().endsWith('.js')) {
          const src = path.replace(/\\/g,'/');
          if (!html.includes(`src="${src}"`) && !html.includes(`src='${src}'`)) html = html.replace('</body>', `  <script src="${src}" defer></script>\n</body>`);
        }
      }
      state.activeFiles[htmlPath] = html;
    }
    const message = $('#commit-message')?.value?.trim() || '';
    const purpose = $('#commit-purpose')?.value?.trim() || state.pendingArtifactPurpose || 'Project Page or Component source';
    if (!message) { toast('Enter a commit message.','warning'); return; }
    const payload={message,purpose,files:state.activeFiles,dependencies:state.dependencies.map(d=>({kind:d.kind,name:d.name,version:d.version}))};
    try {
      const result=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/${encodeURIComponent(art.kind)}/${encodeURIComponent(art.name)}/commit`,{method:'POST',body:JSON.stringify(payload)});
      closeModal(true);
      state.editorEditable=false; state.serviceEditable=false; state.editorDirty=false; state.pendingArtifactPurpose='';
      await refreshArtifacts(); await refreshDependencyGraph();
      await loadArtifactSource(art.kind,art.name,result?.version?.version);
      render();
      toast(`Committed ${art.name} ${result?.version?.version || ''}`,'success');
    } catch(error) { toast('Commit failed: '+error.message,'error'); }
  }

  async function loadDependencyCandidate(name, kind) {
    const artifact=artifacts.find(a=>a.name===name && (!kind || a.kind===kind) && ['page','component'].includes(a.kind));
    if (!artifact) return;
    try {
      const result=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/${encodeURIComponent(artifact.kind)}/${encodeURIComponent(artifact.name)}/versions?limit=200`);
      state.depCandidate={kind:artifact.kind,name:artifact.name,versions:(result?.versions||[]).map(v=>v.version)};
      render();
    } catch(error) { toast('Could not list dependency versions: '+error.message,'error'); }
  }

  function addNewSourceFile() {
    if (!permissionAllows('component:write')) { toast('Your project access profile does not allow UI source changes.','error'); return; }
    const ext = $('#new-source-ext')?.value || 'css';
    const base = $('#new-source-name')?.value?.trim() || '';
    if (!base || base.includes('/') || base.includes('\\') || base.includes('..')) { toast('Enter a simple file name without path separators.','warning'); return; }
    const fileName = base.toLowerCase().endsWith('.'+ext) ? base : `${base}.${ext}`;
    const path = `${ext === 'css' ? 'css' : 'js'}/${fileName}`;
    if (state.activeFiles[path]) { toast('That file already exists.','warning'); return; }
    state.activeFiles[path] = ext === 'css' ? `/* ${fileName} */\n` : `// ${fileName}\n`;
    state.activeFilePaths = Object.keys(state.activeFiles);
    state.activeFilePath = path;
    state.editorDirty = true;
    closeModal(true);
    render();
    toast('File added and will be referenced by the HTML entry point on commit.','success');
  }

  function openDbDefinitionInQuery() {
    const obj=state.dbSelectedObject;
    const sql=String(state.dbObjectDefinitionText||state.dbSelectedDefinition?.definition||'').trim();
    if(!obj||!sql){toast('No live SQL definition is available for this object.','warning');return;}
    saveActiveQueryDraft();
    ensureQueryTabs();
    let tab=activeQueryTab();
    if(tab && (tab.sql.trim() || tab.running)) {
      if(state.dbQueryTabs.length>=24){toast('A maximum of 24 query tabs can be open at once.','warning');return;}
      const n=state.nextDbQueryId++;
      tab=normalizeQueryTab({id:`q${n}`,name:`Query-${String(n).padStart(2,'0')}.sql`,sql:'',result:null,error:'',undo:[],redo:[]},n-1);
      state.dbQueryTabs.push(tab);
      state.activeDbQueryTabId=tab.id;
    }
    tab.sql=sql;
    tab.result=null; tab.error=''; tab.diagnosticLine=0; tab.diagnosticColumn=0;
    tab.syntaxMessage=''; tab.undo=[]; tab.redo=[];
    state.dbObjectTab='query';
    syncActiveQueryState(); persistQueryTabs(); render();
    $('#code-input')?.focus();
    toast(`Loaded ${obj.schema}.${obj.name} into Query Editor. Use CREATE OR ALTER to change and version it.`, 'success');
  }

  async function openDatabaseObject(kind,name,schema) {
    schema=schema||'dbo'; const env=state.dbEnv||'STAGE';
    state.dbSelectedObject={kind,name,schema}; state.dbSelectedDeleted=false; state.dbDetailTab=kind==='table'?'columns':'definition';
    state.dbSelectedRows=null; state.dbRowsError=''; state.dbSelectedDefinition=null;
    state.dbObjectDefinitionText=''; state.dbCodeEditable=false; state.dbCodeUndo=[]; state.dbCodeRedo=[]; state.dbCodeDiagnostic=null; state.dbObjectVersions=[]; state.dbSelectedColumns=[];
    render();
    try {
      const route=`/api/projects/${encodeURIComponent(state.project)}/database/${env}/objects/${encodeURIComponent(schema)}/${encodeURIComponent(name)}`;
      if(kind==='table'||kind==='view') { const result=await jaliApi(`${route}/columns`); state.dbSelectedColumns=result?.columns||[]; }
      if(kind==='procedure'||kind==='function'||kind==='view') {
        try { state.dbSelectedDefinition=await jaliApi(`${route}/definition`); state.dbObjectDefinitionText=state.dbSelectedDefinition?.definition||''; }
        catch(error) { state.dbSelectedDefinition={definitionAvailable:false,message:error.message}; }
      } else state.dbSelectedDefinition={definitionAvailable:false,message:'Table structure is inspected here and changed through the SQL Query Editor.'};
      render();
    } catch(error) { toast('Could not inspect object: '+error.message,'error'); }
  }

  async function loadDatabaseRows(offset=0) {
    const obj=state.dbSelectedObject; if(!obj||obj.kind!=='table')return;
    state.dbRowsLoading=true; state.dbRowsError=''; render();
    try {
      const query=new URLSearchParams({offset:String(Math.max(0,offset)),limit:String(state.dbRowsLimit||50)});
      state.dbSelectedRows=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/${state.dbEnv}/tables/${encodeURIComponent(obj.schema)}/${encodeURIComponent(obj.name)}/rows?${query}`);
      state.dbRowsOffset=state.dbSelectedRows.offset||0;
    } catch(error) { state.dbSelectedRows=null; state.dbRowsError=error.message; }
    finally { state.dbRowsLoading=false; render(); }
  }

  let sqlValidationTimer = null;
  let suggestionTimer = null;

  function activeSqlEditorMode() {
    if(state.view!=='database') return null;
    if(state.dbObjectTab==='query') return 'query';
    if(state.dbDetailTab==='definition' && state.dbCodeEditable) return 'db-code';
    return null;
  }

  function sqlDiagnosticLine(message, payload) {
    const explicit=Number(payload?.line||payload?.details?.line||0);
    if(Number.isFinite(explicit)&&explicit>0)return explicit;
    const match=String(message||'').match(/(?:line|row)\s+(\d+)/i);
    return match?Math.max(1,Number(match[1])):0;
  }

  function applySqlDiagnostic(mode, diagnostic, input=$('#code-input')) {
    if(mode==='query') {
      const tab=activeQueryTab(); if(!tab)return;
      tab.diagnosticLine=diagnostic?.valid?0:(Number(diagnostic?.line)||1);
      tab.diagnosticColumn=diagnostic?.valid?0:(Number(diagnostic?.column)||1);
      tab.validating=false;
      tab.syntaxMessage=diagnostic?.valid?'':String(diagnostic?.message||'SQL syntax is invalid.');
      state.dbQueryDiagnostic=diagnostic||null;
      persistQueryTabs();
    } else {
      state.dbCodeDiagnostic=diagnostic||null;
    }
    if(input) {
      const pre=$('#syntax-layer'),gutter=$('#editor-gutter');
      if(pre)pre.innerHTML=highlightWithDiagnostic(input.value);
      if(gutter) {
        const line=mode==='query'?(activeQueryTab()?.diagnosticLine||0):(state.dbCodeDiagnostic?.valid===false?Number(state.dbCodeDiagnostic.line)||1:0);
        const count=Math.max(1,input.value.split('\n').length);
        gutter.innerHTML=Array.from({length:count},(_,i)=>`<span class="${line===i+1?'error-line-number':''}">${i+1}</span>`).join('');
      }
    }
    const feedback=$('.db-editor-feedback');
    if(feedback) {
      const isError=diagnostic?.valid===false;
      feedback.innerHTML=`${isError?`<span class="db-error-indicator">● ${esc(diagnostic.message||'SQL syntax error')} · line ${Number(diagnostic.line)||1}, column ${Number(diagnostic.column)||1}</span>`:diagnostic?.valid?'<span class="db-editor-ready">● Syntax valid</span>':'<span class="db-editor-ready">● Ready</span>'}<span class="flex-spacer"></span><span>UTF-8 · SQL Server</span>`;
    }
  }

  let sqlValidationSequence = 0;
  async function validateSqlEditorNow() {
    const mode=activeSqlEditorMode();const input=$('#code-input');if(!mode||!input)return null;
    const sql=input.value;
    const project=state.project,env=mode==='query'?state.dbEnv:'STAGE';
    const tabId=mode==='query'?activeQueryTab()?.id:null;
    const objectKey=mode==='db-code'&&state.dbSelectedObject?`${state.dbSelectedObject.kind}:${state.dbSelectedObject.schema}:${state.dbSelectedObject.name}`:'';
    const sequence=++sqlValidationSequence;
    const stillCurrent=()=>sequence===sqlValidationSequence && $('#code-input')===input && input.value===sql && state.project===project && (mode==='db-code'||state.dbEnv===env) && activeSqlEditorMode()===mode && (mode!=='query'||activeQueryTab()?.id===tabId) && (mode!=='db-code'||(state.dbSelectedObject&&`${state.dbSelectedObject.kind}:${state.dbSelectedObject.schema}:${state.dbSelectedObject.name}`===objectKey));
    if(!sql.trim()) {if(stillCurrent())applySqlDiagnostic(mode,{valid:true,message:'Empty editor.'},input);return {valid:true};}
    if(mode==='query') {const tab=activeQueryTab();if(tab){tab.validating=true;persistQueryTabs();}}
    const feedback=$('.db-editor-feedback');if(feedback)feedback.innerHTML='<span class="db-validating">◌ Checking SQL syntax…</span><span class="flex-spacer"></span><span>SQL Server parser · no execution</span>';
    try {
      const result=await jaliApi(`/api/projects/${encodeURIComponent(project)}/database/${env}/validate`,{method:'POST',body:JSON.stringify({sql})});
      if(!stillCurrent())return result;
      applySqlDiagnostic(mode,{valid:result.valid!==false,message:result.message,line:result.line,column:result.column},input);
      return result;
    } catch(error) {
      if(!stillCurrent())return null;
      const payload=error.payload||{};
      const diagnostic={valid:false,message:payload.message||error.message,line:Number(payload.line)||sqlDiagnosticLine(error.message,payload)||1,column:Number(payload.column)||1};
      applySqlDiagnostic(mode,diagnostic,input);
      return diagnostic;
    }
  }

  function scheduleSqlValidation() {
    if(sqlValidationTimer)clearTimeout(sqlValidationTimer);
    const mode=activeSqlEditorMode();
    const input=$('#code-input');
    const tabId=mode==='query'?activeQueryTab()?.id:null;
    const objectKey=mode==='db-code'&&state.dbSelectedObject?`${state.dbSelectedObject.kind}:${state.dbSelectedObject.schema}:${state.dbSelectedObject.name}`:'';
    if(mode==='query') {const tab=activeQueryTab();if(tab){tab.validating=true;persistQueryTabs();}}
    const feedback=$('.db-editor-feedback');
    if(feedback)feedback.innerHTML='<span class="db-validating">◌ Checking SQL syntax…</span><span class="flex-spacer"></span><span>SQL Server parser · no execution</span>';
    sqlValidationTimer=setTimeout(()=>{
      const sameEditor=$('#code-input')===input && activeSqlEditorMode()===mode && (mode!=='query'||activeQueryTab()?.id===tabId) && (mode!=='db-code'||(state.dbSelectedObject&&`${state.dbSelectedObject.kind}:${state.dbSelectedObject.schema}:${state.dbSelectedObject.name}`===objectKey));
      if(sameEditor)validateSqlEditorNow().catch(error=>console.warn('SQL validation failed:',error));
    },480);
  }

  function stripLeadingSqlComments(sql) {
    let value = String(sql || '').trimStart();
    let previous;
    do {
      previous = value;
      value = value.replace(/^--[^\r\n]*(?:\r?\n|$)\s*/, '');
      value = value.replace(/^\/\*[\s\S]*?\*\/\s*/, '');
    } while (value !== previous);
    return value;
  }

  function sqlCodeForClassification(sql) {
    const source = stripLeadingSqlComments(String(sql || ''));
    let out = '', single = false, double = false, bracket = false, line = false, block = 0;
    for (let i = 0; i < source.length; i++) {
      const c = source[i], n = source[i + 1] || '';
      if (line) { out += (c === '\n' || c === '\r') ? c : ' '; if (c === '\n' || c === '\r') line = false; continue; }
      if (block) { if (c === '*' && n === '/') { out += '  '; i++; block--; } else if (c === '/' && n === '*') { out += '  '; i++; block++; } else { out += (c === '\n' || c === '\r') ? c : ' '; } continue; }
      if (single) { out += (c === '\n' || c === '\r') ? c : ' '; if (c === "'" && n === "'") { out += ' '; i++; } else if (c === "'") single = false; continue; }
      if (double) { out += ' '; if (c === '"' && n === '"') { out += ' '; i++; } else if (c === '"') double = false; continue; }
      if (bracket) { out += ' '; if (c === ']' && n === ']') { out += ' '; i++; } else if (c === ']') bracket = false; continue; }
      if (c === '-' && n === '-') { line = true; out += '  '; i++; continue; }
      if (c === '/' && n === '*') { block = 1; out += '  '; i++; continue; }
      if (c === "'") { single = true; out += ' '; continue; }
      if (c === '"') { double = true; out += ' '; continue; }
      if (c === '[') { bracket = true; out += ' '; continue; }
      out += c;
    }
    return out;
  }

  function isReadOnlySql(sql) {
    const source = stripLeadingSqlComments(String(sql || ''));
    if (!/^(SELECT|WITH)\b/i.test(source)) return false;
    const code = sqlCodeForClassification(source);
    if (/\b(?:INTO|INSERT|UPDATE|DELETE|MERGE|EXEC(?:UTE)?|CREATE|ALTER|DROP|TRUNCATE|USE|GRANT|REVOKE|DENY|BACKUP|RESTORE|DBCC)\b/i.test(code)) return false;

    // The bounded read-query endpoint intentionally accepts one statement.
    // Multi-statement scripts use the Stage execution route; data operations
    // are audited but do not require a Jali source commit.
    if (/^\s*GO(?:\s+\d+)?\s*$/im.test(code)) return false;
    const withoutTrailingTerminator = code.trim().replace(/;\s*$/, '').trim();
    if (withoutTrailingTerminator.includes(';')) return false;
    return true;
  }

  function isDatabaseStructureChangeSql(sql, dynamicDepth = 0) {
    const raw = String(sql || '');
    let code = sqlCodeForClassification(raw);
    // Session-local temporary tables are not part of the project's durable schema.
    code = code.replace(/\b(?:CREATE|ALTER|DROP)\s+TABLE\s+(?:IF\s+EXISTS\s+)?##?[A-Za-z0-9_#$@]+\b/gi, ' ');
    const direct = /\b(?:CREATE\s+(?:OR\s+ALTER\s+)?|ALTER\s+|DROP\s+)(?:TABLE|PROCEDURE|PROC|VIEW|FUNCTION|SCHEMA|(?:(?:UNIQUE\s+)?(?:CLUSTERED|NONCLUSTERED)\s+|UNIQUE\s+)?INDEX|TRIGGER|TYPE|SEQUENCE|SYNONYM|USER|ROLE|DEFAULT|RULE|ASSEMBLY|AGGREGATE|APPLICATION\s+ROLE|CERTIFICATE|CONTRACT|MESSAGE\s+TYPE|QUEUE|ROUTE|REMOTE\s+SERVICE\s+BINDING|SERVICE|SYMMETRIC\s+KEY|ASYMMETRIC\s+KEY|MASTER\s+KEY|XML\s+SCHEMA\s+COLLECTION|PARTITION\s+(?:FUNCTION|SCHEME)|SECURITY\s+POLICY|FULLTEXT\s+(?:CATALOG|INDEX|STOPLIST)|SEARCH\s+PROPERTY\s+LIST|STATISTICS)\b/i.test(code)
      || /\b(?:GRANT|REVOKE|DENY)\b/i.test(code)
      || (/\bSELECT\b/i.test(code) && /\bINTO\s+(?!#)/i.test(code));
    if (direct || dynamicDepth >= 4) return direct;

    // Constant dynamic SQL is inspectable by the server, so classify it here
    // as well; otherwise the UI would skip the message/purpose prompt while
    // the backend correctly requires a version for the nested DDL.
    const literalPatterns = [
      /\bEXEC(?:UTE)?\s*\(\s*N?'((?:''|[^'])*)'\s*\)/gi,
      /\bEXEC(?:UTE)?\s+(?:(?:SYS|DBO)\.)?SP_EXECUTESQL\s+N?'((?:''|[^'])*)'/gi
    ];
    for (const pattern of literalPatterns) {
      let match;
      while ((match = pattern.exec(raw)) !== null) {
        const nestedSql = match[1].replace(/''/g, "'");
        if (isDatabaseStructureChangeSql(nestedSql, dynamicDepth + 1)) return true;
      }
    }
    return false;
  }

  function openSqlCommitDialog(sql, tabId) {
    state.pendingSqlScript = { sql, tabId };
    openModal('Commit Stage SQL',
      `<p class="muted-note">Jali executes this script against the selected Stage project database. Only database structure/object changes are committed to immutable history. INSERT, UPDATE, DELETE, MERGE, EXEC and ordinary query scripts execute without a Jali commit.</p><label>Commit message<input id="sql-commit-message" maxlength="180" placeholder="Describe this database change"></label><label>Purpose / documentation<textarea id="sql-commit-purpose" rows="3" maxlength="2000" placeholder="Explain why this SQL script is needed."></textarea></label><div class="notice-line warning">This script changes database structure. Data changes and procedure execution do not require a commit. Database creation, deletion, context switching and server administration remain restricted. Production remains read-only.</div>`,
      `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="commit-sql-script">Execute & Commit Version</button>`);
    $('#sql-commit-message')?.focus();
  }

  async function executeStageSqlScript(sql, tabId, commit = null) {
    const tab = (state.dbQueryTabs || []).find(item => item.id === tabId);
    if (!tab) return;
    if (state.dbEnv !== 'STAGE') { toast('Production is read-only.','error'); return; }
    if (!permissionAllows('db:write') || !permissionAllows('db:execute')) {
      toast('Your project access profile needs Database Write and Execute permissions for Stage SQL scripts.','error');
      return;
    }

    const project = state.project;
    tab.running = true; tab.sql = sql; tab.error = ''; tab.result = null; tab.diagnosticLine = 0;
    syncActiveQueryState(); persistQueryTabs(); render();
    try {
      const body = { sql };
      if (commit) {
        body.message = commit.message;
        body.purpose = commit.purpose;
      }
      const result = await jaliApi(`/api/projects/${encodeURIComponent(project)}/database/STAGE/script`, {
        method: 'POST', body: JSON.stringify(body)
      });
      tab.result = {
        success: true,
        versioned: result.versioned === true,
        versions: Array.isArray(result.versions) ? result.versions : [],
        resultSets: Array.isArray(result.resultSets) ? result.resultSets : [],
        updateCounts: Array.isArray(result.updateCounts) ? result.updateCounts : [],
        version: result.version || '',
        message: result.message || (result.versioned
          ? 'SQL executed and database changes were versioned.'
          : 'SQL executed. No database schema version was required.'),
        rowCount: (result.resultSets || []).reduce((total, set) => total + Number(set.rowCount || 0), 0),
        elapsedMs: Number(result.elapsedMs || 0),
        truncated: (result.resultSets || []).some(set => set.truncated)
      };
      tab.error = ''; tab.diagnosticLine = 0; tab.diagnosticColumn = 0; tab.syntaxMessage = '';

      if (result.versioned) {
        try {
          await refreshDatabaseMetadata();
          await refreshDatabaseHistory();
          await refreshArtifacts();
          const firstObject = (result.versions || []).find(v => ['table','procedure','view','function'].includes(String(v.kind||'').toLowerCase()));
          if (firstObject && firstObject.deleted !== true && (result.versions || []).length === 1) {
            state.dbObjectTab = 'objects';
            await openDatabaseObject(String(firstObject.kind).toLowerCase(), firstObject.objectName, firstObject.schema || 'dbo');
            state.dbDetailTab = 'history';
            await loadDbObjectVersions();
          } else if (result.versions?.length) {
            state.dbObjectTab = 'history';
          }
        } catch (refreshError) {
          console.warn('SQL succeeded, but Database history/metadata refresh failed:', refreshError);
          toast('SQL succeeded. Refresh the Database workspace to reload metadata and version history.', 'warning');
        }
        if (result.versions?.length) {
          toast(`SQL succeeded. ${result.versions.length} immutable database version(s) recorded.`, 'success');
        } else {
          toast('SQL succeeded and was recorded in Database Script history.', 'success');
        }
      } else {
        // DML, EXEC, temporary-table work and ordinary queries are execution
        // operations, not source commits. They are audited by the server.
        if (state.dbSelectedObject?.kind === 'table' && state.dbDetailTab === 'data') {
          await loadDatabaseRows(state.dbRowsOffset || 0);
        }
        toast('SQL executed successfully. No commit was required.', 'success');
      }
    } catch (error) {
      const payload = error.payload || {};
      tab.result = null;
      tab.error = payload.message || error.message;
      tab.diagnosticLine = sqlDiagnosticLine(tab.error, payload);
      tab.diagnosticColumn = Number(payload.column) || 1;
      tab.syntaxMessage = tab.error;
    } finally {
      tab.running = false;
      state.queryRunning = (state.dbQueryTabs || []).some(item => item.running);
      syncActiveQueryState(); persistQueryTabs(); render();
    }
  }

  async function executeVersionedSqlScript() {
    const pending = state.pendingSqlScript;
    if (!pending) return;
    const message = $('#sql-commit-message')?.value?.trim() || '';
    const purpose = $('#sql-commit-purpose')?.value?.trim() || '';
    if (!message || !purpose) { toast('Enter a commit message and purpose for this database structure change.','warning'); return; }
    const tab = (state.dbQueryTabs || []).find(item => item.id === pending.tabId);
    if (!tab) { state.pendingSqlScript = null; closeModal(); return; }
    state.pendingSqlScript = null;
    closeModal();
    await executeStageSqlScript(pending.sql, pending.tabId, { message, purpose });
  }

  async function executeUnversionedSqlScript(sql, tabId) {
    await executeStageSqlScript(sql, tabId, null);
  }

  async function runDatabaseQuery() {
    if (!permissionAllows('db:read')) { toast('Your project access profile does not allow database reads.','error'); return; }
    const tab = activeQueryTab();
    const sql = $('#code-input')?.value ?? tab?.sql ?? '';
    if (!tab || !sql.trim()) { toast('Enter a SQL statement first.','warning'); return; }
    if (tab.running) return;

    if (!isReadOnlySql(sql)) {
      if (state.dbEnv !== 'STAGE') { toast('Production accepts read-only SELECT / CTE queries only.','error'); return; }
      if (!permissionAllows('db:write') || !permissionAllows('db:execute')) {
        toast('Your project access profile needs Database Write and Execute permissions for Stage SQL scripts.','error');
        return;
      }
      if (isDatabaseStructureChangeSql(sql)) {
        openSqlCommitDialog(sql, tab.id);
      } else {
        await executeUnversionedSqlScript(sql, tab.id);
      }
      return;
    }

    tab.sql = sql; state.queryCode = sql; tab.error = ''; tab.diagnosticLine = 0; tab.diagnosticColumn = 0;
    tab.validating = false; tab.result = null; tab.running = true; tab.syntaxMessage = '';
    state.queryRunning = true; state.queryError = ''; state.queryResult = null; state.dbQueryDiagnostic = null;
    persistQueryTabs(); render();
    try {
      const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/${state.dbEnv}/query`, {
        method: 'POST', body: JSON.stringify({ sql, maxRows: 250 })
      });
      tab.result = result; tab.error = ''; tab.diagnosticLine = 0; tab.diagnosticColumn = 0;
    } catch (error) {
      const payload = error.payload || {};
      tab.result = null; tab.error = payload.message || error.message;
      tab.diagnosticLine = sqlDiagnosticLine(tab.error, payload);
      tab.diagnosticColumn = Number(payload.column) || 1; tab.syntaxMessage = tab.error;
    } finally {
      tab.running = false; state.queryRunning = (state.dbQueryTabs || []).some(item => item.running);
      syncActiveQueryState(); persistQueryTabs(); render();
    }
  }

  function restoreDbCodeHistory(direction) {
    const input=$('#code-input');if(!input)return;
    const source=direction==='undo'?state.dbCodeUndo:state.dbCodeRedo;
    const target=direction==='undo'?state.dbCodeRedo:state.dbCodeUndo;
    if(!source.length)return;
    target.push(state.dbObjectDefinitionText||input.value);state.dbObjectDefinitionText=source.pop();
    state.dbCodeDiagnostic=null;render();const next=$('#code-input');if(next){next.focus();next.setSelectionRange(next.value.length,next.value.length);next.dispatchEvent(new Event('input',{bubbles:true}));}
  }

  function openSchemaSqlDraft() {
    if (!state.project) { toast('Select a project first.','warning'); return; }
    if (state.dbEnv !== 'STAGE' || !permissionAllows('db:write') || !permissionAllows('db:execute')) {
      toast('Stage Database Write and Execute permissions are required to create a schema.','warning');
      return;
    }
    const schema = window.prompt('New SQL Server schema name:', 'reporting');
    if (schema === null) return;
    const trimmed = schema.trim();
    if (!/^[A-Za-z_][A-Za-z0-9_]{0,127}$/.test(trimmed)) {
      toast('Use a schema name beginning with a letter or underscore, followed by letters, numbers or underscores.','warning');
      return;
    }
    if (['dbo','sys','guest','information_schema'].includes(trimmed.toLowerCase())) {
      toast('That schema name is reserved by SQL Server and cannot be created as a project schema.','warning');
      return;
    }
    ensureQueryTabs();
    saveActiveQueryDraft();
    let tab = activeQueryTab();
    if (tab && tab.sql.trim()) {
      if ((state.dbQueryTabs || []).length >= 24) {
        toast('Close a query tab before creating a schema draft.','warning');
        return;
      }
      const n = state.nextDbQueryId++;
      tab = normalizeQueryTab({id:`q${n}`,name:`Query-${String(n).padStart(2,'0')}.sql`,sql:''}, n-1);
      state.dbQueryTabs.push(tab);
      state.activeDbQueryTabId = tab.id;
    }
    tab.sql = `CREATE SCHEMA [${trimmed.replace(/]/g, ']]')}] AUTHORIZATION [dbo];`;
    tab.result = null; tab.error = ''; tab.syntaxMessage = ''; tab.diagnosticLine = 0; tab.diagnosticColumn = 0;
    tab.undo = []; tab.redo = [];
    state.dbObjectTab = 'query';
    state.view = 'database';
    syncActiveQueryState(); persistQueryTabs(); render();
    requestAnimationFrame(() => $('#code-input')?.focus());
    toast(`CREATE SCHEMA script prepared for ${trimmed}. Review it, then Run SQL to apply and version it.`, 'success');
  }

  async function loadDbObjectVersions() {
    const obj=state.dbSelectedObject;if(!obj)return;
    try{state.dbObjectVersions=(await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/objects/${obj.kind}/${encodeURIComponent(obj.schema)}/${encodeURIComponent(obj.name)}/versions`)).versions||[];}
    catch(error){state.dbObjectVersions=[];toast('Could not load DB object history: '+error.message,'error');}
  }

  async function showDbObjectHistory() {
    await loadDbObjectVersions();state.dbDetailTab='history';render();
  }

  function openInsertRowDialog() {
    const obj=state.dbSelectedObject,data=state.dbSelectedRows;if(!obj||!data)return;
    const meta=data.columnMetadata||[];
    const fields=meta.filter(c=>!Boolean(readField(c,'IsIdentity'))&&!Boolean(readField(c,'IsComputed'))).map(c=>{
      const name=readField(c,'ColumnName');const nullable=Boolean(readField(c,'IsNullable'));
      return `<label>${esc(name)}<input data-insert-column="${esc(name)}" placeholder="${nullable?'NULL or value':'Required'}"></label>`;
    }).join('');
    openModal(`Insert row · ${obj.schema}.${obj.name}`,`<div class="db-insert-grid">${fields}</div><div class="notice-line">Leave a nullable/defaulted field empty to use NULL or the database default. Identity columns are generated by SQL Server.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="save-db-insert">Insert row</button>`);
  }

  async function showDbVersionSource(version) {
    const obj=state.dbSelectedObject;if(!obj)return;
    try{
      const result=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/objects/${obj.kind}/${encodeURIComponent(obj.schema)}/${encodeURIComponent(obj.name)}/versions/${encodeURIComponent(version)}`);
      openModal(`Database version ${version}`,`<div class="db-version-source"><div class="db-version-context"><b>${esc(result.message||'Immutable source version')}</b><p>${esc(result.purpose||'')}</p><small>${esc(result.authorName||'')} · ${esc(result.createdAt||'')}</small></div><pre>${esc(result.definition||'(No SQL definition in this version)')}</pre></div>`,btn('Close','close-modal','secondary'));
    }catch(error){toast(error.message,'error');}
  }

  function formatSqlText(sql) {
    const tokens=['SELECT','FROM','WHERE','LEFT JOIN','RIGHT JOIN','INNER JOIN','FULL JOIN','ON','GROUP BY','ORDER BY','HAVING','UNION','UNION ALL','OFFSET','FETCH NEXT','VALUES','SET','AND','OR'];
    let output=String(sql||'').trim();
    for(const token of tokens){const re=new RegExp('\\s+\\b'+token.replace(/ /g,'\\s+')+'\\b','gi');output=output.replace(re,'\\n'+token);}
    return output.replace(/,\\s*/g,',\\n    ').replace(/\\n{3,}/g,'\\n\\n')+'\\n';
  }

  async function selectVcArtifact(kind,name) {
    state.vcArtifact=name;
    state.activeArtifact=artifacts.find(a=>a.kind===kind&&a.name===name)||null;
    try { await loadVersionHistory(kind,name); } catch(error) { state.vcVersions=[]; toast(error.message,'error'); }
    render();
  }


  async function showDependencyGuidance() {
    if (!state.dependencyGraph) await refreshDependencyGraph();
    const graph=state.dependencyGraph || {};
    const conflicts=Array.isArray(graph.conflicts)?graph.conflicts:[];
    const acknowledged=(Array.isArray(graph.edges)?graph.edges:[]).filter(e=>String(e.status||'').toUpperCase()==='ACKNOWLEDGED');
    const card=e=>`<div class="dependency-guidance-card"><div><b>${esc(e.sourceName)} <span class="muted-text">${esc(e.sourceVersion)}</span></b><small>depends on ${esc(e.targetKind)} / ${esc(e.targetName)}</small><p>Pinned: <code>${esc(e.pinnedVersion)}</code> · Active: <code>${esc(e.observedActiveVersion || 'missing')}</code></p><p class="muted-note">${esc(e.reason || e.status || 'Dependency version mismatch')}</p></div><div class="dependency-guidance-actions"><button class="tool-btn" data-action="open-artifact" data-kind="${esc(String(e.sourceKind).toLowerCase())}" data-name="${esc(e.sourceName)}">Open source</button>${String(e.status||'').toUpperCase()==='BLOCKED'?'':`<button class="secondary" data-action="acknowledge-dependency" data-source-kind="${esc(String(e.sourceKind).toLowerCase())}" data-source-name="${esc(e.sourceName)}" data-source-version="${esc(e.sourceVersion)}" data-target-kind="${esc(String(e.targetKind).toLowerCase())}" data-target-name="${esc(e.targetName)}" data-pinned-version="${esc(e.pinnedVersion)}">Acknowledge</button>`}</div></div>`;
    const body=`<p>Resolve or explicitly acknowledge each dependency conflict. Acknowledgements are recorded by Jali with your identity, timestamp and justification.</p><h3>Unresolved conflicts (${conflicts.length})</h3>${conflicts.map(card).join('') || '<div class="dep-empty">No unresolved dependency conflicts.</div>'}<h3>Acknowledged dependencies (${acknowledged.length})</h3>${acknowledged.map(e=>`<div class="dependency-guidance-card"><div><b>${esc(e.sourceName)} → ${esc(e.targetName)}</b><small>${esc(e.pinnedVersion)} pinned · ${esc(e.observedActiveVersion||'')}</small><p>${esc(e.acknowledgement?.justification || 'Acknowledgement recorded.')}</p><small>${esc(e.acknowledgement?.acknowledgedByName || '')} · ${esc(e.acknowledgement?.acknowledgedAt || '')}</small></div></div>`).join('') || '<div class="dep-empty">No acknowledgements recorded.</div>'}`;
    openModal('Dependency guidance',body,btn('Close','close-modal','secondary'));
  }

  async function acknowledgeDependency(action) {
    const justification=window.prompt('Explain why this pinned dependency version is intentionally retained (at least 10 characters):','Reviewed this dependency change and intentionally retain the pinned version.');
    if (justification===null) return;
    if (justification.trim().length<10) { toast('The justification must contain at least 10 characters.','warning'); return; }
    const body={
      sourceKind:action.dataset.sourceKind, sourceName:action.dataset.sourceName,
      sourceVersion:action.dataset.sourceVersion, targetKind:action.dataset.targetKind,
      targetName:action.dataset.targetName, pinnedVersion:action.dataset.pinnedVersion,
      justification:justification.trim()
    };
    await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/dependencies/acknowledge`,{method:'POST',body:JSON.stringify(body)});
    await refreshDependencyGraph();
    await showDependencyGuidance();
    render();
    toast('Dependency acknowledgement recorded.','success');
  }

  async function verifyDeployment(code) {
    try {
      const result=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/deployments/${encodeURIComponent(code)}/verify`);
      openModal('Deployment integrity',`<p><b>${esc(code)}</b></p><p>Intact: ${result.intact ? 'Yes' : 'No'} · Content: ${result.contentIntact ? 'Valid' : 'Invalid'} · Issues: ${esc(result.issueCount ?? result.issues?.length ?? 0)}</p><pre class="file-preview">${esc(JSON.stringify(result,null,2))}</pre>`,btn('Close','close-modal','secondary'));
    } catch(error) { toast('Verification failed: '+error.message,'error'); }
  }

  async function checkMigrationStatus() {
    state.installMigrationStatus=await jaliApi('/api/installer/migrations');
    render();
  }

  async function handleInstallerAction(action) {
    switch(action) {
      case 'install-back': state.installStep=Math.max(1,state.installStep-1);render();return true;
      case 'install-check-status': {
        const status=await refreshInstallerStatus();
        toast(`Next setup step: ${status.nextStep}`,'info');
        if(status.databaseReachable) { state.installStep=2; await checkMigrationStatus(); }
        else render();
        return true;
      }
      case 'install-connect-db': {
        const jdbcUrl=$('#install-jdbc-url')?.value?.trim()||'';
        const username=$('#install-db-user')?.value?.trim()||'';
        const password=$('#install-db-pass')?.value||'';
        if(!jdbcUrl||!username||!password){toast('Enter the JDBC URL, SQL Server username and password.','warning');return true;}
        await jaliApi('/api/installer/database',{method:'POST',body:JSON.stringify({jdbcUrl,username,password})});
        await refreshInstallerStatus();
        state.installStep=2; await checkMigrationStatus();
        toast('SQL Server connection saved and tested.','success');
        return true;
      }
      case 'install-check-migrations': await checkMigrationStatus();toast('Migration status refreshed.','success');return true;
      case 'install-apply-migrations': {
        const result=await jaliApi('/api/installer/migrations/apply',{method:'POST',body:'{}'});
        await checkMigrationStatus();
        toast(`Migration operation finished. Applied ${result.newlyAppliedCount ?? 0} new migration(s).`,'success');
        return true;
      }
      case 'install-next-admin':
        if(!state.installMigrationStatus?.upToDate || !state.installMigrationStatus?.historyValid){toast('Apply and validate all migrations before creating the administrator.','warning');return true;}
        state.installStep=3;render();return true;
      case 'install-create-admin': {
        const username=$('#install-admin-user')?.value?.trim()||'';
        const password=$('#install-admin-pass')?.value||'';
        const confirmPassword=$('#install-admin-confirm')?.value||'';
        if(password.length<6){toast('Use a password of at least 6 characters.','warning');return true;}
        if(password!==confirmPassword){toast('The password confirmation does not match.','warning');return true;}
        await jaliApi('/api/installer/administrator',{method:'POST',body:JSON.stringify({username,password,confirmPassword})});
        state.installAdminUsername=username;state.installStep=4;render();
        toast('Local administrator created.','success');return true;
      }
      case 'install-complete': {
        const username=$('#install-finish-user')?.value?.trim()||'';
        const password=$('#install-finish-pass')?.value||'';
        const login=await jaliApi('/api/auth/login',{method:'POST',body:JSON.stringify({username,password})});
        if(!login?.success) throw new Error('Administrator sign-in failed.');
        await jaliApi('/api/installer/complete',{method:'POST',body:'{}'});
        await jaliApi('/api/auth/logout',{method:'POST',body:'{}'});
        await refreshInstallerStatus();
        setSessionUser(null);state.view='login';render();
        toast('Jali installation is complete. Sign in to continue.','success');return true;
      }
    }
    return false;
  }

  // FILE057 stabilization: handle modal, theme and Database workspace controls
  // in one isolated capture listener. These controls must not depend on the
  // larger module action dispatcher or the delegated legacy handlers.
  document.addEventListener('click', e => {
    const target = e.target && e.target.closest ? e.target : null;
    if (!target) return;

    const modalRoot = $('#modal-root');
    const modalLogout = target.closest('#modal-root [data-action="logout"]');
    if (modalLogout) {
      e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
      signOutFromWorkbench().catch(error => { console.error('Sign out failed:', error); toast(error.message || 'Sign out failed.', 'error'); });
      return;
    }

    const closeControl = target.closest('[data-modal-close], [data-action="close-modal"]');
    if (closeControl && modalRoot && modalRoot.contains(closeControl)) {
      e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
      closeModal(true);
      return;
    }

    const backdrop = target.closest('.modal-backdrop');
    if (backdrop && target === backdrop && modalRoot?.contains(backdrop)
        && !backdrop.classList.contains('mandatory-password-backdrop')) {
      e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
      closeModal(true);
      return;
    }

    const themeAction = target.closest('[data-action="theme"], [data-action="set-theme"]');
    if (themeAction) {
      e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
      const requested = themeAction.dataset.theme;
      applyTheme(themeAction.dataset.action === 'theme'
        ? (state.theme === 'dark' ? 'light' : 'dark')
        : requested);
      return;
    }

    const languageAction = target.closest('[data-action="language"]');
    if (languageAction) {
      e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
      state.locale = state.locale === 'en' ? 'fa' : 'en';
      localStorage.setItem('jali-locale', state.locale);
      render();
      return;
    }

    const dbTab = target.closest('[data-db-workspace-tab]');
    if (dbTab && $('#app')?.contains(dbTab)) {
      e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
      switchDatabaseWorkspaceTab(dbTab.dataset.dbWorkspaceTab)
        .catch(error => { console.error('Database workspace navigation failed:', error); toast(error.message || 'Could not open Database workspace.', 'error'); });
    }
  }, true);

  document.addEventListener('keydown', e => {
    if (e.key !== 'Escape') return;
    const modalRoot = $('#modal-root');
    if (modalRoot?.querySelector('.modal-backdrop:not(.mandatory-password-backdrop)')) {
      e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
      closeModal(true);
    }
  }, true);

  // Capture these actions before the legacy visual-prototype handlers run.
  document.addEventListener('click', async e => {
    const action=e.target.closest('[data-action]');
    if (!action) return;
    const a=action.dataset.action;
    const intercept=new Set(['save-preferences','setting-section','open-db-definition-in-query','commit-sql-script','login','logout','installation','profile','change-password','save-own-password','load-admin-access','refresh-admin-access','access-tab','new-dev-user','create-dev-user','edit-dev-user','save-dev-user','manage-user-access','edit-project-permissions','back-to-project-access','save-user-project-access','reset-dev-password','save-dev-password','new-custom-role','edit-custom-role','create-custom-role','save-custom-role','ack-log','new-service','create-service-folder','create-artifact-folder','create-source-file','confirm-source-commit','archive-project','select-project','project-workspace','refresh-projects','db-refresh','db-env','builder-refresh','open-artifact','open-service-artifact','select-source-file','new-artifact','new-source-file','commit-artifact','commit-service','choose-dep','pin-dep','select-vc-artifact','refresh-artifacts','activate-stage-version','stage-plan','execute-stage-deployment','refresh-deployments','verify-deployment','open-vc-source','open-db-object','new-project-confirm','template-import','template-export','builder-kind','install-back','install-connect-db','install-check-status','install-check-migrations','install-apply-migrations','install-next-admin','install-create-admin','install-complete','install-finish-login','discard-artifact','discard-service','show-dependency-graph','acknowledge-dependency','db-object-tab','db-browse-data','db-page-prev','db-page-next','run-query','show-suggestions','insert-suggestion','validate-sql','new-query-tab','select-query-tab','close-query-tab','undo-query','redo-query','undo-db-code','redo-db-code','format-sql','add-db-schema','db-open-query','insert-db-row','save-db-insert','save-db-row','delete-db-row','db-object-history','inspect-db-version','refresh-database-history','inspect-database-history','open-stage','open-prod','file-select','file-open-selected','file-back','file-forward','file-up','file-breadcrumb','file-refresh','file-mode','file-env']);
    if (!intercept.has(a)) return;
    e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
    try {
      switch(a) {
        case 'save-preferences': localStorage.setItem('jali-theme',state.theme); localStorage.setItem('jali-locale',state.locale); toast('Preferences saved.','success'); break;
        case 'setting-section': { const section=action.dataset.name||'General'; $$('.settings-nav button').forEach(button=>button.classList.toggle('active',button.dataset.name===section)); const content=$('.settings-content'); if(content && section!=='Appearance') { const notice=content.querySelector('.notice-box'); if(notice) notice.textContent=section+' settings are not connected to a server-side configuration API yet.'; } break; }
        case 'commit-sql-script': await executeVersionedSqlScript(); break;
        case 'open-db-definition-in-query': openDbDefinitionInQuery(); break;
        case 'install-back': case 'install-check-status': case 'install-connect-db': case 'install-check-migrations': case 'install-apply-migrations': case 'install-next-admin': case 'install-create-admin': case 'install-complete': await handleInstallerAction(a); break;
        case 'login': await signInFromForm(); break;
        case 'logout': await signOutFromWorkbench(); break;
        case 'profile':
          openModal('Jali User',`<div class="profile-card"><span class="avatar-mini">${esc(userInitials())}</span><div><b>${esc(state.userInfo?.displayName||state.userInfo?.username||'')}</b><small>${state.userInfo?.administrator?'Local main administrator':'Developer account'}</small></div></div><div class="notice-box">${state.userInfo?.administrator?'This administrator identity is stored in the local Jali configuration.':'This developer identity is stored in JaliSystemDB.'}</div><div class="profile-actions"><button data-action="change-password">Change password</button><button data-action="logout">Sign out</button></div>`,btn('Close','close-modal','secondary'));
          break;
        case 'change-password': openOwnPasswordDialog(); break;
        case 'save-own-password': await saveOwnPassword(); break;
        case 'load-admin-access': await loadAdminAccess(true); break;
        case 'refresh-admin-access': await loadAdminAccess(true); break;
        case 'access-tab': state.accessTab=action.dataset.tab==='roles'?'roles':'users'; render(); break;
        case 'new-dev-user': openCreateDeveloperDialog(); break;
        case 'create-dev-user': await submitDeveloperAccount(); break;
        case 'edit-dev-user': openEditDeveloperDialog(action.dataset.userId); break;
        case 'save-dev-user': await saveDeveloperAccount(action.dataset.userId); break;
        case 'manage-user-access': await loadUserAccessDetail(action.dataset.userId); renderUserAccessModal(); break;
        case 'edit-project-permissions': openProjectPermissionEditor(action.dataset.userId, action.dataset.project); break;
        case 'back-to-project-access': renderUserAccessModal(); break;
        case 'save-user-project-access': await saveUserProjectAccess(action); break;
        case 'reset-dev-password': openResetDeveloperPasswordDialog(action.dataset.userId); break;
        case 'save-dev-password': await saveDeveloperPassword(action.dataset.userId); break;
        case 'new-custom-role': openRoleEditor(null); break;
        case 'edit-custom-role': {
          const role=state.adminRoles.find(x=>String(readField(x,'RoleId'))===String(action.dataset.roleId));
          if(role) openRoleEditor(role); else toast('Role was not found. Refresh the role list.','warning');
          break;
        }
        case 'create-custom-role': await saveCustomRole(null); break;
        case 'save-custom-role': await saveCustomRole(action.dataset.roleId); break;
        case 'installation':
          if (state.installerStatus?.installationComplete) { state.view='login'; render(); toast('Jali is already installed. Sign in to continue.','info'); }
          else { state.view='installation'; render(); }
          break;
        case 'archive-project': {
          const code=action.dataset.code;
          if (!state.userInfo?.administrator) { toast('Only the local administrator can archive projects.','error'); break; }
          if (!window.confirm(`Archive project ${code}? Its SQL databases will be preserved.`)) break;
          await jaliApi(`/api/projects/${encodeURIComponent(code)}`,{method:'DELETE'});
          if (state.project===code) { state.activeArtifact=null;state.activeFiles={};state.activeFilePaths=[];state.activeFilePath=null;state.vcVersions=[];state.dependencies=[]; }
          await refreshWorkspace();render();toast(`Project ${code} archived. Its SQL databases were not deleted.`,'success');break;
        }
        case 'select-project':
          saveActiveQueryDraft();
          state.project=action.dataset.code; state.dbActualName=''; state.activeArtifact=null; state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null; state.vcVersions=[]; state.dependencies=[]; state.dbSelectedObject=null; state.dbSelectedDeleted=false; state.dbSelectedColumns=[]; state.dbSelectedRows=null; state.queryResult=null; state.queryError='';
          state.dbQueryTabs=null; state.activeDbQueryTabId=null; state.nextDbQueryId=2; ensureQueryTabs();
          state.filePath=[state.project,state.env==='STAGE'?'stage':'production'];
          await refreshWorkspace(); if(!canOpenView(state.view)) state.view='dashboard'; render(); toast(`Project context changed to ${state.project}`,'success'); break;
        case 'project-workspace': state.view='ui'; await refreshWorkspace(); render(); break;
        case 'refresh-projects': await refreshProjects(true); render(); toast('Project list refreshed.','success'); break;
        case 'db-refresh': await refreshDatabaseMetadata(); render(); toast('Database metadata refreshed.','success'); break;
        case 'db-env': saveActiveQueryDraft(); state.dbEnvironment=action.dataset.env; state.dbEnv=state.dbEnvironment; state.dbActualName=''; state.dbSelectedObject=null; state.dbSelectedDeleted=false; state.dbSelectedColumns=[]; state.dbSelectedRows=null; state.dbSelectedDefinition=null; state.dbObjectDefinitionText='';state.dbCodeEditable=false;await refreshDatabaseMetadata(); state.dbObjectTab='objects'; state.dbQueryTabs=null;ensureQueryTabs(); render(); break;
        case 'builder-refresh': await refreshArtifacts(); render(); break;
        case 'builder-kind': { state.builderKind=action.dataset.kind; state.activeArtifact=null; state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null; state.sourceLoaded=false; state.editorEditable=false; await refreshArtifacts(); const first=artifacts.find(a=>a.kind===state.builderKind && a.activeVersion); if(first) await openArtifactInBuilder(first.kind,first.name); else render(); break; }
        case 'open-artifact': await openArtifactInBuilder(action.dataset.kind,action.dataset.name); break;
        case 'open-service-artifact': await openServiceInEditor(action.dataset.kind,action.dataset.name); break;
        case 'select-source-file': state.activeFilePath=action.dataset.path; render(); break;
        case 'new-artifact':
          if (!permissionAllows('component:write')) { toast('Your project access profile does not allow UI source changes.','error'); break; }
          openModal(`Create ${state.builderKind==='component'?'Component':'Page'}`,`<label>Name<input id="new-artifact-name" placeholder="${state.builderKind==='component'?'SiteHeader':'Dashboard'}"></label><label>Purpose<input id="new-artifact-purpose" placeholder="Describe the responsibility of this source folder"></label><div class="notice-line">Jali will create one index.html, css/main.css and js/main.js. The HTML will reference both assets automatically.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-artifact-folder">Create folder</button>`); break;
        case 'new-source-file':
          if (!permissionAllows('component:write')) { toast('Your project access profile does not allow UI source changes.','error'); break; }
          openModal('Add source file',`<label>File type<select id="new-source-ext"><option value="css" ${action.dataset.ext!=='js'?'selected':''}>CSS</option><option value="js" ${action.dataset.ext==='js'?'selected':''}>JavaScript</option></select></label><label>File name<input id="new-source-name" placeholder="layout or interactions"></label><div class="notice-line">The file will be placed in its CSS or JavaScript folder and automatically referenced from the single HTML entry point when committed.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-source-file">Add file</button>`); break;
        case 'commit-artifact': case 'commit-service':
          if (!permissionAllows(state.activeArtifact && ['page','component'].includes(state.activeArtifact.kind) ? 'component:write' : 'webservice:write')) { toast('Your project access profile does not allow committing this source.','error'); break; }
          openModal('Commit source changes',`<label>Commit message<input id="commit-message" placeholder="Describe what changed"></label><label>Purpose<textarea id="commit-purpose" rows="3" placeholder="Why this change is needed"></textarea></label><div class="notice-line">Files and UI-selected dependency versions will be serialized into Jali's versioned commit request. No JSON is required from the user.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="confirm-source-commit">Commit version</button>`); break;
        case 'discard-artifact': case 'discard-service': {
          if (!state.activeArtifact) break;
          const kind=state.activeArtifact.kind, name=state.activeArtifact.name;
          state.editorEditable=false; state.serviceEditable=false;
          await loadArtifactSource(kind,name); render(); toast('Uncommitted changes discarded.','success'); break;
        }
        case 'show-dependency-graph': case 'ack-log': await showDependencyGuidance(); break;
        case 'acknowledge-dependency': await acknowledgeDependency(action); break;
        case 'create-artifact-folder': await createArtifactFolder(); break;
        case 'create-source-file': addNewSourceFile(); break;
        case 'new-service': {
          if (!permissionAllows('webservice:write')) { toast('Your project access profile does not allow Web Service changes.','error'); break; }
          const easy=state.serviceTab==='easy';
          openModal(easy?'Create Easy Web Service':'Create Java Module',
            `<label>Name<input id="new-service-name" placeholder="${easy?'GetCustomerSummary':'CustomerSummary'}"></label><label>Purpose<input id="new-service-purpose" placeholder="Describe what this service/module does"></label>${easy?'<label>HTTP route<input id="new-service-route" value="/api/example"></label><label>HTTP method<select id="new-service-method"><option>GET</option><option>POST</option><option>PUT</option><option>DELETE</option></select></label>':''}<div class="notice-line">The new source folder will be committed through Jali Version Control. Module execution and service hosting remain disabled until their runtime is implemented.</div>`,
            `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-service-folder">Create source</button>`);
          break;
        }
        case 'create-service-folder': createServiceFolder(); break;
        case 'confirm-source-commit': await commitCurrentArtifact(); break;
        case 'choose-dep': if(!permissionAllows('component:write')){toast('Your project access profile is read-only for UI Builder.','warning');break;} await loadDependencyCandidate(action.dataset.name,action.dataset.kind); break;
        case 'pin-dep': {
          if(!permissionAllows('component:write')){toast('Your project access profile is read-only for UI Builder.','warning');break;}
          const v=$('#dep-version')?.value; if(state.depCandidate&&v){state.dependencies=state.dependencies.filter(d=>!(d.kind===state.depCandidate.kind&&d.name===state.depCandidate.name));state.dependencies.push({kind:state.depCandidate.kind,name:state.depCandidate.name,version:v});state.depCandidate=null;state.depSearch='';render();toast('Dependency pinned to '+v,'success');} break;
        }
        case 'select-vc-artifact': await selectVcArtifact(action.dataset.kind || (artifacts.find(x=>x.name===action.dataset.name)?.kind || 'page'),action.dataset.name); break;
        case 'refresh-artifacts': await refreshArtifacts(); await refreshDependencyGraph(); render(); break;
        case 'activate-stage-version': {
          const version=action.closest('.version-row')?.querySelector('.version-info b')?.textContent?.split(' ')[0];
          const kind=state.activeArtifact?.kind, name=state.activeArtifact?.name;
          if(!kind||!name||!version) break;
          await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/activate`,{method:'POST',body:JSON.stringify({version})});
          await refreshArtifacts(); await loadVersionHistory(kind,name); await refreshDependencyGraph(); render(); toast('Stage active version changed.','success'); break;
        }
        case 'stage-plan': {
          const notes=window.prompt('Deployment notes for this Stage release:','Stage deployment from Jali Workbench');
          if(notes===null) break;
          const result=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/deployments/stage/plan`,{method:'POST',body:JSON.stringify({notes})});
          await refreshDeployments(); render(); toast(`Stage plan created: ${result.deploymentCode}. Review it, then use Execute Stage.`,'success'); break;
        }
        case 'execute-stage-deployment': {
          const code=action.dataset.code;
          const deployment=state.deployments.find(d=>d.deploymentCode===code);
          if(!deployment || String(deployment.status||'').toUpperCase()!=='PENDING'){toast('Only a pending Stage deployment can be executed. Refresh the deployment list.','warning');break;}
          if(!window.confirm(`Execute Stage deployment ${code}?`)) break;
          const result=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/deployments/${encodeURIComponent(code)}/execute`,{method:'POST',body:JSON.stringify({confirmDeploymentCode:code})});
          await refreshDeployments(); render(); toast(`Stage deployment ${code}: ${result.status || 'completed'}.`,'success'); break;
        }
        case 'refresh-deployments': await refreshDeployments(); render(); break;
        case 'verify-deployment': await verifyDeployment(action.dataset.code); break;
        case 'open-vc-source': if(state.activeArtifact) await openArtifactInBuilder(state.activeArtifact.kind,state.activeArtifact.name); else {state.view='ui';render();} break;
        case 'open-db-object': await openDatabaseObject(action.dataset.kind,action.dataset.name,action.dataset.schema || 'dbo'); break;
        case 'db-object-tab': state.dbDetailTab=action.dataset.tab||'columns'; if(state.dbDetailTab==='data') await loadDatabaseRows(0); if(state.dbDetailTab==='history') await loadDbObjectVersions(); render(); break;
        case 'db-browse-data': state.dbDetailTab='data'; await loadDatabaseRows(0); break;
        case 'db-page-prev': await loadDatabaseRows(Math.max(0,(state.dbRowsOffset||0)-(state.dbRowsLimit||50))); break;
        case 'db-page-next': await loadDatabaseRows((state.dbRowsOffset||0)+(state.dbRowsLimit||50)); break;
        case 'run-query': await runDatabaseQuery(); break;
        case 'show-suggestions': { const editor=$('#code-input');if(editor){await showSuggestions(editor,true);editor.focus();} break; }
        case 'insert-suggestion': insertSuggestion(action.dataset.value||''); break;
        case 'validate-sql': await validateSqlEditorNow(); break;
        case 'new-query-tab': newQueryTab(); break;
        case 'select-query-tab': selectQueryTab(action.dataset.id); break;
        case 'close-query-tab': closeQueryTab(action.dataset.id); break;
        case 'undo-query': restoreQueryHistory('undo'); break;
        case 'redo-query': restoreQueryHistory('redo'); break;
        case 'undo-db-code': restoreDbCodeHistory('undo'); break;
        case 'redo-db-code': restoreDbCodeHistory('redo'); break;
        case 'format-sql': { const input=$('#code-input');if(input){input.value=formatSqlText(input.value);input.dispatchEvent(new Event('input',{bubbles:true}));}break; }
        case 'add-db-schema': openSchemaSqlDraft(); break;
        case 'db-open-query': await switchDatabaseWorkspaceTab('query'); break;
        case 'open-stage': openStageInNewTab(); break;
        case 'open-prod': openProductionInNewTab(); break;
        case 'file-select': state.selectedFile=action.dataset.name; render(); break;
        case 'file-open-selected': { const node=resolveFs(state.filePath); const item=node?.children?.[state.selectedFile]; if(item){ const pseudo={dataset:{name:state.selectedFile,type:item.type}}; openFileItem(pseudo); } break; }
        case 'file-back': if(state.fileHistory.length){state.fileFuture.push([...state.filePath]);state.filePath=state.fileHistory.pop();state.selectedFile=null;render();} break;
        case 'file-forward': if(state.fileFuture.length){state.fileHistory.push([...state.filePath]);state.filePath=state.fileFuture.pop();state.selectedFile=null;render();} break;
        case 'file-up': if(state.filePath.length>1){state.fileHistory.push([...state.filePath]);state.fileFuture=[];state.filePath.pop();state.selectedFile=null;render();} break;
        case 'file-breadcrumb': {const idx=Number(action.dataset.index);if(Number.isInteger(idx)&&idx>=0&&idx<state.filePath.length-1){state.fileHistory.push([...state.filePath]);state.fileFuture=[];state.filePath=state.filePath.slice(0,idx+1);state.selectedFile=null;render();}break;}
        case 'file-refresh': render(); break;
        case 'file-mode': state.fileMode=action.dataset.mode==='list'?'list':'grid';render();break;
        case 'file-env': state.env=action.dataset.env==='PRODUCTION'?'PRODUCTION':'STAGE';state.filePath=[state.filePath[0]||'JALITEST',state.env==='STAGE'?'stage':'production'];state.selectedFile=null;state.fileHistory=[];state.fileFuture=[];render();break;
        case 'insert-db-row': openInsertRowDialog(); break;
        case 'save-db-insert': {const obj=state.dbSelectedObject;const values={};$$('[data-insert-column]').forEach(input=>{const val=input.value; if(val!=='')values[input.dataset.insertColumn]=val;});await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/tables/${encodeURIComponent(obj.schema)}/${encodeURIComponent(obj.name)}/rows`,{method:'POST',body:JSON.stringify({values})});closeModal(true);await loadDatabaseRows(state.dbRowsOffset);toast('Stage row inserted.','success');break;}
        case 'save-db-row': {const index=Number(action.dataset.rowIndex);const obj=state.dbSelectedObject;const row=state.dbSelectedRows?.rows?.[index];const values={};action.closest('tr')?.querySelectorAll('[data-row-column]').forEach(input=>values[input.dataset.rowColumn]=input.value);const key={};(state.dbSelectedRows?.primaryKey||[]).forEach(col=>key[col]=readField(row,col));await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/tables/${encodeURIComponent(obj.schema)}/${encodeURIComponent(obj.name)}/rows`,{method:'PATCH',body:JSON.stringify({key,values})});await loadDatabaseRows(state.dbRowsOffset);toast('Row updated.','success');break;}
        case 'delete-db-row': {const index=Number(action.dataset.rowIndex);const obj=state.dbSelectedObject;const row=state.dbSelectedRows?.rows?.[index];const key={};(state.dbSelectedRows?.primaryKey||[]).forEach(col=>key[col]=readField(row,col));if(!window.confirm('Delete this Stage row?'))break;await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/tables/${encodeURIComponent(obj.schema)}/${encodeURIComponent(obj.name)}/rows`,{method:'DELETE',body:JSON.stringify({key})});await loadDatabaseRows(state.dbRowsOffset);toast('Row deleted.','success');break;}
        case 'db-object-history': await showDbObjectHistory();break;
        case 'inspect-db-version': await showDbVersionSource(action.dataset.version);break;
        case 'refresh-database-history': await refreshDatabaseHistory(); render(); break;
        case 'inspect-database-history': await inspectDatabaseHistory(action.dataset.kind, action.dataset.artifactName, action.dataset.version); break;
        case 'new-project-confirm': {
          const code=$('#new-project-code')?.value?.trim()||'';
          const name=$('#new-project-name')?.value?.trim()||'';
          const stagePort=Number($('#new-project-stage-port')?.value||0);
          const prodPort=Number($('#new-project-prod-port')?.value||0);
          const stageContext=$('#new-project-stage-context')?.value?.trim()||'';
          const prodContext=$('#new-project-prod-context')?.value?.trim()||'';
          if(!code||!name||!stagePort||!prodPort||!stageContext||!prodContext){toast('Complete all required project fields.','warning');break;}
          const result=await jaliApi('/api/projects',{method:'POST',body:JSON.stringify({code,name,stagePort,prodPort,stageContext,prodContext,rootPage:'Home'})});
          closeModal(true);state.project=code;state.activeArtifact=null;state.activeFiles={};state.activeFilePaths=[];state.activeFilePath=null;state.vcVersions=[];state.dependencies=[];await refreshWorkspace();render();toast(`Project ${result.project?.code || code} created.`,'success');break;
        }
        case 'template-import': case 'template-export': toast('Project template archive endpoints are not implemented yet. No files were changed.','warning'); break;
      }
    } catch(error) {
      console.error('Workbench action failed:',error);
      toast(error.message || 'The operation failed.','error');
    }
  }, true);

  // FILE056 navigation regression fix:
  // The Workbench renders navigation and quick-access buttons with data-view,
  // but the previous batch omitted the delegated click listener that routes
  // those buttons through setView(). Keep this listener delegated because the
  // shell is re-rendered after every view transition.
  document.addEventListener('click', async e => {
    const trigger = e.target && e.target.closest
      ? e.target.closest('[data-view]')
      : null;
    if (!trigger || !$('#app')?.contains(trigger)) return;

    const view = trigger.dataset.view;
    if (!view) return;

    e.preventDefault();
    try {
      await setView(view);
    } catch (error) {
      console.error('Workbench navigation failed:', error);
      toast(error.message || `Could not open ${view}.`, 'error');
    }
  }, true);


  document.addEventListener('change', async e => {
    if(e.target.id==='project-select') {
      saveActiveQueryDraft(); state.project=e.target.value; state.dbQueryTabs=null;state.activeDbQueryTabId='';ensureQueryTabs(); state.activeArtifact=null; state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null; state.vcVersions=[]; state.dependencies=[];
      await refreshWorkspace();
      if(!canOpenView(state.view)) state.view='dashboard';
      render();
    }
  }, true);

  document.addEventListener('input', e => {
    if(e.target.id==='service-search') {
      const q=e.target.value.toLowerCase();
      $$('.service-entry').forEach(el=>el.hidden=!el.textContent.toLowerCase().includes(q));
    }
    if(e.target.id==='project-search' || e.target.id==='users-search') {
      const q=e.target.value.toLowerCase();
      $$('.data-table tbody tr').forEach(el=>el.hidden=!el.textContent.toLowerCase().includes(q));
    }
    if(e.target.id==='object-filter') {
      const q=e.target.value.toLowerCase();
      $$('.schema-entry').forEach(schema=>{
        const schemaMatch=schema.querySelector('.schema-name')?.textContent.toLowerCase().includes(q);
        let visible=0;
        schema.querySelectorAll('.object-entry').forEach(item=>{const show=!q||schemaMatch||item.textContent.toLowerCase().includes(q);item.hidden=!show;if(show)visible++;});
        schema.hidden=!!q&&!schemaMatch&&visible===0;
      });
    }
  });

  state.dbObjectTab='objects';
  bootWorkbench();
})();

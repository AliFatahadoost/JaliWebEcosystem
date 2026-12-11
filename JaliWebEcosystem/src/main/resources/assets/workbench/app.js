/* Jali Workbench — integrated browser application. Unimplemented modules are explicitly marked in their views. */
(() => {
  'use strict';

  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const esc = (v = '') => String(v).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
  const defaultDeveloperFilters = { search: '', status: 'all', project: '' };
  const state = {
    view: 'login', previousView: 'dashboard', project: '', env: 'STAGE', dbEnv: 'STAGE', locale: localStorage.getItem('jali-locale') || 'en',
    theme: localStorage.getItem('jali-theme') === 'light' ? 'light' : 'dark', activeEditor: 'page', editorTab: 'Home.page', editorEditable: false, serviceEditable: false,
    activeDbTab: 'query', dbObjectFilter: 'all', serviceTab: 'easy', serviceKind: 'Easy Web Services', javaPackageVersions: {},
    libraryTab: 'java', libraryEditable: false, sharedImportTarget: '', sharedImportKind: '', sharedImportCandidates: [],
    filePath: [], fileHistory: [], fileFuture: [], fileMode: 'grid', selectedFile: null, fileEntries: [], fileLoading: false, fileError: '', filePreviewObjectUrl: null,
    docsSection: 'overview', docsMode: 'ecosystem', docsSearch: '', ecosystemMarkdown: '', ecosystemMarkdownLocale: '', docsLoading: false, projectDocs: null, projectDocsProject: '', projectDocsLoading: false, projectDocsError: '', settingsSection: 'General', settingsConfig: null, settingsError: '', accent: localStorage.getItem('jali-accent') || 'blue', fontScale: Math.min(1.25, Math.max(0.85, Number(localStorage.getItem('jali-font-scale') || 1))), navbarSide: localStorage.getItem('jali-navbar-side') === 'right' ? 'right' : 'left', workspaceSearch: '', workspaceResults: [], workspaceSearchRunId: 0, searchFilter: 'All', searchLoading: false, searchTruncated: false, searchSourceCache: {}, commandSearchTimer: null, vcArtifact: 'Dashboard', vcCategory: 'frontend', vcDetailTab: 'versions', vcOpenTabs: [], vcCodeVersion: null, vcCodeFiles: {}, vcCodePath: null, vcSearch: '', deployEnvironment: 'STAGE', deployCategory: 'frontend', deploySelected: null, productionArtifacts: [], user: 'mainadmin', bottomPanel: false,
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
    activeFilePath: null, builderKind: 'page', builderSearch: '', editorDirty: false,
    sourceLoaded: false, selectedServiceKind: 'ws.easy', serviceFiles: {},
    serviceProcedures: [], serviceCompatibility: [], serviceMetadataError: '', serviceTestResult: null,
    dbLoadError: null, liveError: null, projectPermissions: [],
    adminUsers: [], adminRoles: [], permissionCatalog: [], accessLoaded: false,
    developerFilters: { ...defaultDeveloperFilters }, developerProjectMembers: null,
    accessTab: 'users', selectedAccessUser: null, signingOut: false, templateMode: 'PRODUCTION', templateFile: null,
    serverLogs: [], serverLogsError: '', serverLogsHealthy: null, serverLogsQueueSize: 0, serverLogsLastWriteError: '',
    serverLogSeverity: 'ALL', serverLogSearch: '',
    templateProjectCode: 'NEW_PROJECT', templateProjectName: '', templateProdPort: '9101', templateStagePort: '9102', templateProdContext: '/new-project/', templateStageContext: '/stage/new-project/', templateRootPage: 'Home'
  };
  let serverLogsPollTimer = null;
  let serverLogsRequest = null;
  let serverLogsRenderPending = false;
  const databaseBackupSection = 'Database Backup';
  const settingsSections = new Map([
    ['general', 'General'], ['appearance', 'Appearance'], ['network', 'Network & Ports'],
    ['security', 'Security'], ['storage', 'Storage'], ['database-backup', databaseBackupSection],
    ['localization', 'Localization'], ['about', 'About']
  ]);
  const databaseBackupApi = '/api/settings/database-backup';
  let databaseBackup = {};
  let sessionVersion = 0;
  let vcJavaReview = null;
  let localDraftContext = null;
  let artifactSourceRequest = 0;
  let projectSwitch = null;
  const draftConfigurationInputs = new Set([
    'page-context', 'page-authentication-required', 'page-authorization-required',
    'component-tag-name', 'component-attributes', 'component-access-code'
  ]);
  let modalTrigger = null;
  let signInPending = false;
  let signInError = '';
  let accountSecurity = null;
  let accountSecurityLoad = 0;
  let activeAuthenticationDialog = null;
  const pendingStepUpRetries = new Map();
  let workbenchBooting = true;
  let workbenchMenuTrigger = null;
  let hoveredWorkbenchMenuTrigger = null;
  let workbenchSidebarWidth = Math.min(440, Math.max(0, Number(localStorage.getItem('jali-workbench-sidebar-width')) || 0));
  let workbenchSidebarOpen = false;
  let workbenchPaneDrag = null;
  const pendingAdminActions = new Set(['save-settings','create-dev-user','save-dev-user','save-dev-password','save-user-project-access','create-custom-role','save-custom-role','save-own-password','new-project-confirm']);
  document.documentElement.dataset.theme = state.theme;

  const icons = {
    logo:'<path d="M4 4h16v16H4z"/><path d="M8 16V8l8 8V8"/>',
    dashboard:'<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
    explorer:'<path d="M3 6h7l2 2h9v11H3z"/><path d="M3 9h18"/>',
    search:'<circle cx="10.8" cy="10.8" r="6.4"/><path d="m16 16 5 5"/>',
    source:'<circle cx="6" cy="5" r="2"/><circle cx="18" cy="19" r="2"/><circle cx="18" cy="5" r="2"/><path d="M6 7v5a4 4 0 0 0 4 4h6M18 7v10"/>',
    run:'<path d="m8 5 11 7-11 7z"/>',
    db:'<ellipse cx="12" cy="5" rx="8" ry="3"/><path d="M4 5v14c0 1.7 3.6 3 8 3s8-1.3 8-3V5M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3"/>',
    code:'<path d="m8 5-6 7 6 7M16 5l6 7-6 7M14 3l-4 18"/>',
    web:'<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18"/>',
    deploy:'<path d="M12 15V3m-5 5 5-5 5 5M4 15v5h16v-5"/>',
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
    menu:'<path d="M4 6h16M4 12h16M4 18h16"/>',
    sidebar:'<rect x="3" y="4" width="18" height="16" rx="2"/><path d="M9 4v16"/>',
    archive:'<rect x="3" y="4" width="18" height="5" rx="1"/><path d="M5 9v11h14V9M10 13h4"/>',
    external:'<path d="M13 4h7v7m0-7-9 9m-2-8H4v15h15v-5"/>',
    home:'<path d="m3 10 9-7 9 7M5 9v12h14V9m-9 12v-7h4v7"/>',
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
  const iconAliases = { projects: 'folder', database: 'db', history: 'clock' };
  const ico = (name, size=16) => `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false">${icons[iconAliases[name] || name] || icons.file}</svg>`;

  const fa = {
    dashboard:'داشبورد', projects:'پروژه‌ها', templates:'قالب‌های پروژه', database:'مدیریت پایگاه داده', ui:'صفحات و کامپوننت‌ها', vc:'کنترل نسخه', deploy:'مرحله و پروداکشن', files:'مدیریت فایل‌ها', services:'وب‌سرویس‌ها', libraries:'بسته‌ها و کتابخانه‌ها', docs:'مستندات', users:'کاربران و دسترسی‌ها', security:'امنیت', servers:'سرورها', settings:'تنظیمات Jali', logs:'گزارش‌های سرور',
    'security-audit':'ممیزی امنیتی', 'account-security':'امنیت حساب', backup:'پشتیبان‌گیری پایگاه داده', 'access-denied':'دسترسی محدود',
    workspace:'فضای کاری', project:'پروژه', stage:'مرحله', production:'پروداکشن', overview:'نمای کلی', objects:'اشیای پایگاه داده', query:'ویرایشگر Query', easy:'وب‌سرویس آسان', java:'ماژول‌های Java', javaPackages:'بسته‌های Java', javascriptLib:'کتابخانه JavaScript', cssLib:'کتابخانه CSS', pages:'صفحات', components:'کامپوننت‌ها', editor:'ویرایشگر کد', dependencies:'وابستگی‌ها', history:'تاریخچه', folders:'ساختار پوشه‌ها', documentation:'مستندات', appearance:'ظاهر', language:'زبان', theme:'پوسته', light:'روشن', dark:'تیره', save:'ذخیره', cancel:'لغو', connect:'اتصال', search:'جستجو', version:'نسخه', close:'بستن', open:'باز کردن', refresh:'بازخوانی', upload:'بارگذاری فایل', newFolder:'پوشه جدید', moveToProd:'انتقال به Production', moveStageToProd:'انتقال کل Stage به Production', takeStage:'باز کردن Stage', takeProd:'باز کردن Production', addDependency:'افزودن وابستگی', selected:'انتخاب‌شده', noResults:'موردی پیدا نشد', signIn:'ورود', username:'نام کاربری', password:'گذرواژه'
  };
  const tr = (key, en) => state.locale === 'fa' ? `<span class="fa-text" lang="fa">${esc(fa[key] || en || key)}</span>` : esc(en || key);
  const userInitials = () => String(state.userInfo?.displayName || state.userInfo?.username || 'JU').trim().split(/\s+/).slice(0,2).map(x=>x[0]||'').join('').toUpperCase() || 'JU';
  const text = (key, en) => state.locale === 'fa' ? (fa[key] || en || key) : (en || key);

  const nav = [
    {group:'WORKBENCH',groupFa:'محیط کار',items:[['dashboard','Dashboard','dashboard'],['projects','Projects','projects'],['templates','Project Templates','folder']]},
    {group:'DEVELOPMENT',groupFa:'توسعه',items:[['database','Database','database'],['ui','UI Builder','code'],['services','Web Services','web'],['libraries','Custom Packages & Libs','grid'],['vc','Version Control','source'],['deploy','Stage / Production','deploy'],['files','File Explorer','folder']]},
    {group:'REFERENCE',groupFa:'مستندات',items:[['docs','Documentation','docs']]},
    {group:'ADMINISTRATION',groupFa:'مدیریت',items:[['users','Users & Access','users'],['security','Security','shield'],['account-security','Account Security','shield'],['security-audit','Security Audit','list'],['servers','Servers','server'],['logs','Server Logs','terminal'],['settings','Jali Engine Settings','settings'],['backup','Database Backup','archive']]}
  ];
  const viewEntries = new Map(nav.flatMap(group => group.items.map(([id,label,icon])=>[id,{label,icon}])));
  viewEntries.set('search', {label:'Search',icon:'search'});
  viewEntries.set('access-denied', {label:'Access restricted',icon:'shield'});
  const ownerToolsViews = new Set(['dashboard','projects','templates','users','security','settings','servers','logs','security-audit','account-security']);
  const adminCopy = (english, persian) => state.locale === 'fa' ? persian : english;
  function workbenchViewLabel(view, label = viewEntries.get(view)?.label || 'Workspace') {
    return view === 'dashboard' && state.userInfo?.administrator ? adminCopy('Overview', 'نمای کلی') : text(view, label);
  }

  const projects = [];
  const artifacts = [];
  const dependencyCatalog = [];

  const codeSamples = {
    page:`<!DOCTYPE html>\n<html lang="en">\n<head>\n  <meta charset="UTF-8">\n  <meta name="viewport" content="width=device-width, initial-scale=1">\n  <title>Dashboard</title>\n</head>\n<body>\n  <SiteHeader title="Dashboard" />\n  <main class="page-layout">\n    <h1>Welcome to Jali</h1>\n    <p>Your workspace is ready.</p>\n  </main>\n  <Footer />\n</body>\n</html>`,
    component:`export default function SiteHeader({ title = "Jali" }) {\n  return (\n    <header className="site-header">\n      <a className="brand" href="/">{title}</a>\n      <nav aria-label="Main navigation">\n        <a href="/dashboard">Dashboard</a>\n        <a href="/documentation">Docs</a>\n      </nav>\n    </header>\n  );\n}`, 
    sql:`-- Stage query · JALITESTDB\nSELECT\n    TABLE_SCHEMA,\n    TABLE_NAME,\n    TABLE_TYPE\nFROM INFORMATION_SCHEMA.TABLES\nWHERE TABLE_TYPE = 'BASE TABLE'\nORDER BY TABLE_SCHEMA, TABLE_NAME;`,
    easy:`{\n  "name": "GetCustomerSummary",\n  "purpose": "Returns a customer summary",\n  "method": "GET",\n  "path": "/api/getCustomerSummary",\n  "enabled": false,\n  "authenticationRequired": true,\n  "procedure": {\n    "schema": "dbo",\n    "name": "P_GET_CUSTOMER_SUMMARY",\n    "artifactName": "db_dbo_P_GET_CUSTOMER_SUMMARY_xxxxxxxx",\n    "version": "v.0.0.0.0.4"\n  },\n  "inputs": [{"parameter":"@CustomerId","name":"customerId","type":"bigint","source":"URL","required":true}]\n}`,
    java:`package io.jali.project.modules;\n\nimport io.jali.utils.JaliContext;\nimport io.jali.utils.JaliModule;\nimport io.jali.utils.JaliUtils;\n\npublic final class CustomerSummary extends JaliModule {\n\n    // >>> JALI:GENERATED QUERY - DO NOT EDIT\n    public static final String Query = "SELECT CustomerId, Name FROM dbo.Customer WHERE CustomerId = #customerId";\n    // <<< JALI:GENERATED QUERY\n\n    public CustomerSummary(JaliContext context) {\n        super(context);\n    }\n\n    @Override\n    public Object execute(JaliContext context) throws Exception {\n        return JaliUtils.runQuery(Query);\n    }\n}`,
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



  function renderSignInBrand() {
    return `<div class="jali-sign-in-brand"><span class="jali-admin-brand-icon">${ico('logo',25)}</span><strong>Jali Workbench</strong><button type="button" class="jali-admin-icon-button jali-sign-in-language" data-action="language" aria-label="${esc(adminCopy('Switch to Persian', 'تغییر زبان به انگلیسی'))}">${state.locale === 'en' ? 'FA' : 'EN'}</button></div>`;
  }

  function renderLogin() {
    return `<main class="jali-sign-in">
      <div class="jali-sign-in-card">
        ${renderSignInBrand()}
        <h1>${tr('signIn','Sign in')}</h1>
        <p>${esc(adminCopy('Sign in with your local owner or developer account.', 'با حساب مالک محلی یا توسعه‌دهنده وارد شوید.'))}</p>
        <form id="jali-login-form" method="post" action="/api/auth/login">
          <label for="login-user">${tr('username','Username')}</label>
          <input id="login-user" name="username" dir="ltr" autocomplete="username" autocapitalize="none" spellcheck="false" required>
          <label for="login-pass">${tr('password','Password')}</label>
          <div class="jali-sign-in-password"><input id="login-pass" name="password" type="password" dir="ltr" autocomplete="current-password" required><button type="button" class="jali-admin-icon-button" data-sign-in-password-toggle aria-pressed="false" aria-label="${esc(adminCopy('Show password','نمایش گذرواژه'))}">${ico('eye',18)}</button></div>
          <div id="jali-login-mfa" hidden>
            <label for="login-mfa-code">${esc(adminCopy('Verification or recovery code','کد تأیید یا بازیابی'))}</label>
            <input id="login-mfa-code" type="password" dir="ltr" autocomplete="one-time-code" spellcheck="false" maxlength="128" aria-describedby="jali-login-mfa-hint">
            <p class="muted-note" id="jali-login-mfa-hint">${esc(adminCopy('Use your authenticator app or one of your recovery codes.','از برنامهٔ احراز هویت یا یکی از کدهای بازیابی استفاده کنید.'))}</p>
          </div>
          <p class="jali-sign-in-error" id="jali-login-error" role="alert" ${signInError ? '' : 'hidden'}>${esc(signInError)}</p>
          <button type="submit" class="primary" ${workbenchBooting ? 'disabled' : ''}>${tr('signIn','Sign in')}${ico('forward',16)}</button>
        </form>
        <div class="jali-sign-in-footer"><span>${esc(adminCopy('Local management panel','پنل مدیریت محلی'))}</span>${state.installerStatus?.installationComplete ? '' : `<button type="button" data-action="installation">${esc(adminCopy('Installation','نصب'))}</button>`}</div>
      </div>
    </main>`;
  }

  const minimumNewPasswordLength = 15;
  const maximumPasswordUnits = 1024;
  const newPasswordAttributes = `type="password" maxlength="${maximumPasswordUnits}" autocomplete="new-password"`;

  function newPasswordHelp() {
    return adminCopy(`Use at least ${minimumNewPasswordLength} characters.`, 'از دست‌کم ۱۵ نویسه استفاده کنید.');
  }

  function validateNewPassword(input) {
    const value = input?.value ?? '';
    const message = value.length > maximumPasswordUnits
      ? adminCopy('This password is too long.', 'این گذرواژه بیش از حد طولانی است.')
      : Array.from(value).length < minimumNewPasswordLength ? newPasswordHelp() : '';
    if (!message) return true;
    toast(message, 'warning');
    input?.focus();
    return false;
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
      <div class="form-grid"><label>Administrator username<input id="install-admin-user" value="mainadmin" autocomplete="username"></label><label>Administrator password<input id="install-admin-pass" ${newPasswordAttributes} aria-describedby="install-password-help"></label><label class="full">Confirm password<input id="install-admin-confirm" ${newPasswordAttributes}></label></div>
      <div class="notice-line" id="install-password-help">${esc(newPasswordHelp())}</div>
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
    libraries:'component:read',
    vc:'vc:read',
    deploy:'deploy:read',
    files:'files:read',
    docs:'config:read',
    servers:'server:read'
  };
  const adminOnlyViews = new Set(['templates','users','security','settings','logs','backup','security-audit']);
  function artifactReadPermission(kind) {
    if (['page','component'].includes(String(kind).toLowerCase())) return 'component:read';
    if (['table','procedure','view'].includes(String(kind).toLowerCase())) return 'db:read';
    if (['ws.easy','ws.java','ws.package'].includes(String(kind).toLowerCase())) return 'webservice:read';
    if (['shared.js','shared.css'].includes(String(kind).toLowerCase())) return 'component:read';
    return null;
  }
  function canWriteLocalDraft(kind) {
    const read = artifactReadPermission(kind);
    return ['component:read','webservice:read'].includes(read)
      && permissionAllows([read, read.replace(':read', ':write')]);
  }

  function localDraftWorkspace() {
    const user = state.userInfo;
    const project = state.projectInfo?.code === state.project
      ? state.projectInfo : projects.find(candidate => candidate.code === state.project);
    if (!user || user.mustChangePassword || !project?.code) return '';
    const account = user.administrator ? ['admin', user.username] : ['developer', user.userId, user.username];
    return JSON.stringify([account, project.raw?.projectId ?? project.code, project.code, project.raw?.createdAt ?? '']);
  }

  function draftMatchesEditor(context) {
    return !!context && context === localDraftContext && context.artifact === state.activeArtifact
      && context.session === sessionVersion && context.workspace === localDraftWorkspace()
      && localDraftKinds().includes(context.artifact.kind) && canWriteLocalDraft(context.artifact.kind);
  }

  function localDraftKinds() {
    if (state.view === 'ui') return ['page','component'];
    if (state.view === 'services') return ['ws.easy','ws.java','ws.package'];
    if (state.view === 'libraries') return ['ws.package','shared.js','shared.css'];
    return [];
  }

  function localDraftKey(workspace, kind, name, base, baseTime = '') {
    return JSON.stringify([workspace, kind, name, base, baseTime]);
  }

  function setLocalDraftContext(artifact, version = null, versionCreatedAt = '') {
    const workspace = localDraftWorkspace();
    localDraftContext = workspace ? {
      workspace, artifact, session: sessionVersion, version, versionCreatedAt,
      key: localDraftKey(workspace, artifact.kind, artifact.name, version, versionCreatedAt),
      status: '', pending: null, operation: null, revision: null, restoring: false, formFields: {}
    } : null;
    return localDraftContext;
  }

  function isArtifactEditing() {
    return state.view === 'ui' && state.editorEditable
      || state.view === 'services' && state.serviceEditable
      || state.view === 'libraries' && state.libraryEditable;
  }

  function localDraftMessage(context = localDraftContext) {
    if (!draftMatchesEditor(context) || !isArtifactEditing()) return '';
    const messages = {
      pending: ['Saving locally…', 'در حال ذخیرهٔ محلی…'],
      saved: ['Local draft saved', 'پیش‌نویس محلی ذخیره شد'],
      restored: ['Local draft restored', 'پیش‌نویس محلی بازیابی شد'],
      conflict: ['Draft changed in another tab. Copy these edits before reopening.', 'پیش‌نویس در زبانه‌ای دیگر تغییر کرد. پیش از باز کردن دوباره، از این ویرایش‌ها کپی بگیرید.'],
      failed: ['Local save failed. Keep this editor open.', 'ذخیرهٔ محلی ناموفق بود. ویرایشگر را باز نگه دارید.']
    };
    return messages[context.status] ? adminCopy(...messages[context.status]) : '';
  }

  function updateLocalDraftStatus(context, status) {
    context.status = status;
    if (!draftMatchesEditor(context)) return;
    const indicator = $('[data-local-draft-status]');
    if (indicator && indicator.textContent !== localDraftMessage(context)) {
      indicator.textContent = localDraftMessage(context);
    }
  }

  function rememberLocalDraft() {
    const context = localDraftContext;
    if (!draftMatchesEditor(context) || !isArtifactEditing() || context.restoring) return;
    const { workspace, key, artifact, version, versionCreatedAt } = context;
    state.editorDirty = true;
    context.pending = {
      key, workspace, kind: artifact.kind, name: artifact.name, version, versionCreatedAt,
      files: Object.entries(state.activeFiles), path: state.activeFilePath,
      dependencies: state.dependencies.map(item => ({ kind:item.kind, name:item.name, version:item.version })),
      formFields: { ...context.formFields }, purpose: state.pendingArtifactPurpose || '', savedAt: new Date().toISOString()
    };
    flushLocalDraft(context);
  }

  function flushLocalDraft(context) {
    updateLocalDraftStatus(context, 'pending');
    if (context.operation) return;
    context.operation = (async () => {
      while (context.pending) {
        const draft = context.pending;
        context.pending = null;
        try {
          if (!window.JaliDrafts) throw new Error('Browser draft store unavailable.');
          context.revision = await window.JaliDrafts.save(draft, context.revision);
          if (!context.pending) updateLocalDraftStatus(context, 'saved');
        } catch (error) {
          if (!context.pending) updateLocalDraftStatus(context, error.name === 'DraftChangedError' ? 'conflict' : 'failed');
        }
      }
    })().finally(() => {
      context.operation = null;
      if (context.pending) flushLocalDraft(context);
    });
  }

  function applyLocalDraft(draft) {
    state.activeFiles = Object.assign(Object.create(null), Object.fromEntries(draft.files));
    state.activeFilePaths = Object.keys(state.activeFiles);
    if (Object.hasOwn(state.activeFiles, draft.path)) state.activeFilePath = draft.path;
    else state.activeFilePath = state.activeFilePaths[0] || null;
    state.dependencies = draft.dependencies;
    localDraftContext.formFields = draft.formFields || {};
    state.pendingArtifactPurpose = draft.purpose || '';
    state.editorDirty = true;
  }

  async function restoreLocalDraft(context = localDraftContext) {
    if (!window.JaliDrafts || !draftMatchesEditor(context) || !isArtifactEditing()) return;
    context.restoring = true;
    try {
      await context.operation;
      const draft = await window.JaliDrafts.get(context.key);
      if (draft && !state.editorDirty && draftMatchesEditor(context) && isArtifactEditing()) {
        context.revision = draft.revision ?? 0;
        applyLocalDraft(draft);
        updateLocalDraftStatus(context, 'restored');
      }
    } catch {
      updateLocalDraftStatus(context, 'failed');
    } finally {
      context.restoring = false;
      if (draftMatchesEditor(context) && isArtifactEditing()) render();
    }
  }

  async function clearLocalDraft(context) {
    if (!context || !window.JaliDrafts) return true;
    await context.operation;
    try {
      if (context.revision !== null) await window.JaliDrafts.remove(context.key, context.revision);
      updateLocalDraftStatus(context, '');
      return true;
    } catch {
      updateLocalDraftStatus(context, 'failed');
      toast(adminCopy('The local draft could not be removed.', 'پیش‌نویس محلی حذف نشد.'), 'warning');
      return false;
    }
  }

  function localDraftButton() {
    return localDraftWorkspace() && localDraftKinds().some(canWriteLocalDraft)
      ? `<button type="button" class="secondary" data-local-draft-action="open">${esc(adminCopy('Local drafts','پیش‌نویس‌های محلی'))}</button>` : '';
  }

  function localDraftIndicator() {
    return `<span class="draft-indicator" data-local-draft-status role="status">${esc(localDraftMessage())}</span>`;
  }

  function populateDraftConfigurationInputs() {
    const context = localDraftContext;
    if (!draftMatchesEditor(context) || !isArtifactEditing()) return;
    for (const id of draftConfigurationInputs) {
      if (!Object.hasOwn(context.formFields, id)) continue;
      const field = document.getElementById(id);
      if (!field) continue;
      const value = context.formFields[id];
      if (field.type === 'checkbox') field.checked = value === true;
      else if (typeof value === 'string') field.value = value;
    }
  }

  document.addEventListener('input', event => {
    const field = event.target;
    const context = localDraftContext;
    if (!draftConfigurationInputs.has(field.id) || field.disabled
        || !draftMatchesEditor(context) || !isArtifactEditing() || context.restoring) return;
    context.formFields[field.id] = field.type === 'checkbox' ? field.checked : field.value;
    rememberLocalDraft();
  });

  document.addEventListener('change', event => {
    const field = event.target;
    if (!field.matches('input:not([type=password]),select,textarea') || field.disabled
        || !draftMatchesEditor(localDraftContext) || !isArtifactEditing()) return;
    try {
      if (draftConfigurationInputs.has(field.id)) {
        syncUiArtifactDefinitionFromForm();
      } else if (field.closest('.service-config-card')) {
        const { kind } = state.activeArtifact;
        if (kind === 'shared.js' || kind === 'shared.css') syncSharedLibraryManifestFromForm();
        else syncServiceFileFromForm();
      } else return;
      rememberLocalDraft();
    } catch {
      // The raw Page and Component field is saved separately until the definition can be validated.
    }
  });

  function newLocalDraft() {
    const context = setLocalDraftContext(state.activeArtifact);
    state.editorDirty = false;
    return restoreLocalDraft(context).then(() => {
      if (draftMatchesEditor(context) && isArtifactEditing() && !state.editorDirty) rememberLocalDraft();
    });
  }

  async function showLocalDrafts() {
    const workspace = localDraftWorkspace();
    const view = state.view;
    const session = sessionVersion;
    if (!workspace || !localDraftKinds().some(canWriteLocalDraft)) return;
    let drafts;
    try {
      await localDraftContext?.operation;
      drafts = await window.JaliDrafts.list(workspace);
    } catch {
      toast(adminCopy('Local drafts are unavailable in this browser.', 'پیش‌نویس‌های محلی در این مرورگر در دسترس نیستند.'), 'warning');
      return;
    }
    if (session !== sessionVersion || workspace !== localDraftWorkspace() || view !== state.view) return;
    const allowed = drafts.filter(draft => localDraftKinds().includes(draft.kind) && canWriteLocalDraft(draft.kind));
    allowed.sort((a,b) => b.savedAt.localeCompare(a.savedAt));
    const rows = allowed.map(draft => {
      const active = artifacts.find(artifact => artifact.kind === draft.kind && artifact.name === draft.name);
      const canResume = draft.version ? active?.activeVersion === draft.version : !active;
      const timestamp = new Date(draft.savedAt).toLocaleString(state.locale === 'fa' ? 'fa' : 'en');
      const data = `data-draft-key="${esc(draft.key)}"`;
      return `<li><div><strong><bdi>${esc(draft.name)}</bdi></strong><small>${esc(`${draft.kind} · ${draft.version || adminCopy('New source folder','پوشهٔ منبع جدید')} · ${timestamp}`)}</small>
        ${canResume ? '' : `<small>${esc(adminCopy('The Stage base changed. Download this draft to review it.', 'نسخهٔ پایه تغییر کرده است. برای بررسی، پیش‌نویس را دانلود کنید.'))}</small>`}</div>
        <div class="draft-row-actions">${canResume ? `<button type="button" class="secondary" data-local-draft-action="resume" ${data}>${esc(adminCopy('Resume','ادامه'))}</button>` : ''}
        <button type="button" class="secondary" data-local-draft-action="download" ${data}>${esc(adminCopy('Download','دانلود'))}</button>
        <button type="button" class="secondary" data-local-draft-action="discard" ${data}>${esc(adminCopy('Discard','حذف پیش‌نویس'))}</button></div></li>`;
    }).join('');
    openModal(adminCopy('Local drafts','پیش‌نویس‌های محلی'),
      `<p>${esc(adminCopy('Drafts stay in this browser profile. Commit to create a version on the server.', 'پیش‌نویس‌ها در این نمایهٔ مرورگر می‌مانند. برای ساخت نسخه در سرور، تغییرات را ثبت کنید.'))}</p>
      ${rows ? `<ul class="local-draft-list">${rows}</ul>` : `<p>${esc(adminCopy('No drafts for this workspace and editor.', 'برای این فضای کاری و ویرایشگر پیش‌نویسی وجود ندارد.'))}</p>`}`);
  }

  async function beginArtifactEdit() {
    const artifact = state.activeArtifact;
    if (!artifact || !localDraftKinds().includes(artifact.kind) || !canWriteLocalDraft(artifact.kind)) return;
    if (localDraftContext?.restoring) return;
    if (!state.sourceLoaded || localDraftContext?.artifact !== artifact) {
      toast(adminCopy('Open the source folder again before editing.', 'پیش از ویرایش پوشهٔ منبع را دوباره باز کنید.'), 'warning');
      return;
    }
    state.editorEditable = state.view === 'ui';
    state.serviceEditable = state.view === 'services' || (state.view === 'libraries' && artifact.kind === 'ws.package');
    state.libraryEditable = state.view === 'libraries';
    const restoring = restoreLocalDraft();
    render();
    await restoring;
    if (artifact === state.activeArtifact && isArtifactEditing()) $('#code-input')?.focus();
  }

  async function discardCurrentDraft() {
    const context = localDraftContext;
    if (!draftMatchesEditor(context) || !isArtifactEditing()) return;
    if (state.editorDirty && !window.confirm(adminCopy('Discard this local draft?', 'این پیش‌نویس محلی حذف شود؟'))) return;
    const { artifact, version } = context;
    if (version) {
      await loadArtifactSource(artifact.kind, artifact.name, version);
      if (state.activeArtifact === artifact || state.activeArtifact?.name !== artifact.name) return;
    } else {
      state.activeArtifact = null;
      state.activeFiles = {};
      state.activeFilePaths = [];
      state.activeFilePath = null;
      state.sourceLoaded = false;
      localDraftContext = null;
    }
    state.editorEditable = false;
    state.serviceEditable = false;
    state.libraryEditable = false;
    state.editorDirty = false;
    render();
    if (await clearLocalDraft(context)) toast(adminCopy('Draft discarded.', 'پیش‌نویس حذف شد.'), 'success');
  }

  function downloadLocalDraft(draft) {
    const payload = JSON.stringify({
      artifact: draft.name, kind: draft.kind, baseVersion: draft.version, files: Object.fromEntries(draft.files),
      dependencies: draft.dependencies, formFields: draft.formFields || {}, purpose: draft.purpose
    }, null, 2);
    const url = URL.createObjectURL(new Blob([payload], { type:'application/json' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = `${draft.name.replace(/[^A-Za-z0-9._-]/g, '_')}-local-draft.json`;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  document.addEventListener('click', async event => {
    const button = event.target.closest('[data-local-draft-action]');
    if (!button) return;
    const action = button.dataset.localDraftAction;
    if (action === 'open') return showLocalDrafts();
    const workspace = localDraftWorkspace();
    const view = state.view;
    const session = sessionVersion;
    const currentScope = () => workspace === localDraftWorkspace() && view === state.view && session === sessionVersion;
    button.disabled = true;
    try {
      await localDraftContext?.operation;
      const draft = await window.JaliDrafts.get(button.dataset.draftKey);
      if (!draft || !currentScope() || draft.workspace !== workspace || !localDraftKinds().includes(draft.kind) || !canWriteLocalDraft(draft.kind)) return;
      if (action === 'download') return downloadLocalDraft(draft);
      if (action === 'discard') {
        if (draft.key === localDraftContext?.key && isArtifactEditing()) {
          closeModal(true);
          await discardCurrentDraft();
          return;
        }
        if (!window.confirm(adminCopy('Permanently remove this local draft?', 'این پیش‌نویس محلی برای همیشه حذف شود؟'))) return;
        await window.JaliDrafts.remove(draft.key, draft.revision ?? 0);
        await showLocalDrafts();
        return;
      }
      if (action !== 'resume') return;
      const active = artifacts.find(artifact => artifact.kind === draft.kind && artifact.name === draft.name);
      const javaDraft = draft.kind === 'ws.java';
      if ((draft.version && !javaDraft && active?.activeVersion !== draft.version) || (!draft.version && active)) {
        toast(adminCopy('The Stage base changed. Download this draft to review it.', 'نسخهٔ پایه تغییر کرده است. برای بررسی، پیش‌نویس را دانلود کنید.'), 'warning');
        return;
      }
      closeModal(true);
      if (draft.version) {
        if (view === 'ui') await openArtifactInBuilder(draft.kind, draft.name);
        if (view === 'services') await openServiceInEditor(draft.kind, draft.name, javaDraft ? draft.version : undefined);
        if (view === 'libraries') await openSharedArtifact(draft.kind, draft.name);
        if (currentScope() && draft.key === localDraftContext?.key) await beginArtifactEdit();
        return;
      }
      state.activeArtifact = { kind:draft.kind, name:draft.name, activeVersion:null, dependencies:[] };
      if (view === 'ui') state.builderKind = draft.kind;
      if (view === 'services') state.serviceTab = draft.kind === 'ws.easy' ? 'easy' : 'java';
      if (view === 'libraries') state.libraryTab = draft.kind === 'ws.package' ? 'java' : draft.kind.split('.')[1];
      state.editorTab = draft.name;
      state.vcArtifact = draft.name;
      state.sourceLoaded = true;
      setLocalDraftContext(state.activeArtifact);
      applyLocalDraft(draft);
      localDraftContext.revision = draft.revision ?? 0;
      localDraftContext.status = 'restored';
      await beginArtifactEdit();
    } catch {
      if (currentScope()) toast(adminCopy('Could not open or update the local draft.', 'باز کردن یا به‌روزرسانی پیش‌نویس محلی ممکن نبود.'), 'warning');
    } finally {
      button.disabled = false;
    }
  });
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
    if (!state.userInfo || state.userInfo.mustChangePassword || !viewEntries.has(view) || view === 'access-denied') return false;
    if (state.userInfo?.administrator) return true;
    if (adminOnlyViews.has(view)) return false;
    if (view === 'dashboard' || view === 'projects' || view === 'search' || view === 'account-security') return true;
    if (view === 'libraries') return permissionAllows('component:read') || permissionAllows('webservice:read');
    return permissionAllows(viewPermission[view]);
  }
  function isCurrentWorkbenchView(view) {
    if (view === 'backup') return state.view === 'settings' && state.settingsSection === databaseBackupSection;
    return state.view === view && !(view === 'settings' && state.settingsSection === databaseBackupSection);
  }
  function renderNav() {
    const activity = [['explorer','projects','Explorer'],['search','search','Search'],['source','vc','Source Control'],['run','deploy','Run and Deploy'],['web','services','Web Services'],['docs','docs','Documentation']]
      .filter(([,view]) => canOpenView(view));
    const visibleGroups = nav.map(group => ({...group, items:group.items.filter(([id])=>canOpenView(id)
      && (id !== 'account-security' || state.userInfo.administrator))})).filter(group=>group.items.length);
    const accountLabel = esc(adminCopy('Account menu', 'منوی حساب'));
    const projectLabel = esc(adminCopy('Project', 'پروژه'));
    const projectOptions = projects.map(p => `<option value="${esc(p.code)}"${state.project===p.code?' selected':''}>${esc(p.code)}</option>`).join('');
    const dirtyCount = (state.dependencyGraph?.dirtyCount || 0) + (state.dependencyGraph?.blockedCount || 0);
    return `<nav class="activity-bar" aria-label="${esc(adminCopy('Workspace shortcuts', 'میان‌برهای فضای کاری'))}">
      ${activity.map(([icon,view,label])=>`<button type="button" class="activity-item ${state.view===view?'active':''}" aria-label="${esc(text(view,label))}"${state.view===view?' aria-current="page"':''} title="${esc(text(view,label))}" data-view="${view}">${ico(icon,19)}</button>`).join('')}
      <div class="activity-spacer"></div>
      ${canOpenView('settings') ? `<button type="button" class="activity-item${state.view === 'settings' ? ' active' : ''}" aria-label="${esc(text('settings','Settings'))}"${state.view === 'settings'?' aria-current="page"':''} data-view="settings">${ico('settings',19)}</button>` : ''}
      <button type="button" class="activity-user" aria-label="${accountLabel}" data-action="profile">${esc(userInitials())}</button>
    </nav>
    <aside class="side-panel" id="workbench-sidebar" aria-label="${esc(adminCopy('Workspace explorer', 'کاوشگر فضای کاری'))}">
      <div class="side-heading"><span>${esc(adminCopy('JALI WORKSPACE', 'فضای کاری Jali'))}</span></div>
      <div class="project-chooser"><div class="project-badge" aria-hidden="true">J</div><div class="project-chooser-meta"><label for="project-select"><small>${projectLabel}</small></label><select id="project-select"${!projectOptions || projectSwitch?' disabled':''}>${projectOptions || `<option>${esc(adminCopy('No projects', 'پروژه‌ای وجود ندارد'))}</option>`}</select></div></div>
      <div class="nav-scroll">${visibleGroups.map(group=>`<section class="nav-group">
        <div class="nav-group-title" role="heading" aria-level="2">${esc(state.locale==='fa'?group.groupFa:group.group)}</div>
        ${group.items.map(([id,label,icon])=>`<button type="button" class="nav-link ${isCurrentWorkbenchView(id)?'active':''}"${isCurrentWorkbenchView(id)?' aria-current="page"':''} data-view="${id}">${ico(icon,16)}<span>${esc(workbenchViewLabel(id,label))}</span>${id==='vc' && dirtyCount > 0 ? `<i class="dirty-pill">${dirtyCount}</i>` : ''}</button>`).join('')}
      </section>`).join('')}</div>
      <div class="side-bottom"><div class="avatar-mini" aria-hidden="true">${esc(userInitials())}</div><div class="side-user"><b>${esc(state.userInfo?.displayName || state.userInfo?.username || 'Jali User')}</b><small>${esc(state.userInfo?.administrator ? adminCopy('Local administrator','مدیر محلی') : adminCopy('Developer','توسعه‌دهنده'))}</small></div><button type="button" class="icon-btn" aria-label="${accountLabel}" data-action="profile">${ico('more')}</button></div>
      <div data-workbench-pane-resizer class="workbench-pane-resizer" role="separator" tabindex="0" aria-orientation="vertical" aria-controls="workbench-sidebar" aria-label="${esc(adminCopy('Resize workspace explorer','تغییر اندازهٔ کاوشگر فضای کاری'))}"></div>
    </aside>
    <div class="workbench-sidebar-backdrop" aria-hidden="true"></div>`;
  }

  const workbenchMenuNames = {
    file: ['File', 'فایل'], edit: ['Edit', 'ویرایش'], view: ['View', 'نمایش'],
    go: ['Go', 'رفتن به'], run: ['Run', 'اجرا'], help: ['Help', 'راهنما']
  };

  function renderTopbar() {
    const commandLabel = esc(adminCopy('Command Center','مرکز فرمان'));
    const menuLabel = esc(adminCopy('Workbench menus','منوهای محیط کار'));
    const explorerLabel = esc(adminCopy('Workspace explorer','کاوشگر فضای کاری'));
    return `<header class="titlebar">
      <div class="titlebar-left">
        <span class="workbench-title-mark" aria-hidden="true">${ico('logo',17)}</span>
        <button type="button" class="icon-btn workbench-sidebar-toggle" data-workbench-sidebar-toggle aria-label="${explorerLabel}" aria-controls="workbench-sidebar" aria-expanded="${workbenchSidebarOpen}">${ico('sidebar')}</button>
        <nav class="menubar" aria-label="${menuLabel}">
          <div class="workbench-menubar-triggers" role="menubar" aria-label="${menuLabel}">
            ${Object.entries(workbenchMenuNames).map(([name,label],index)=>`<button type="button" id="workbench-menu-${name}" role="menuitem" tabindex="${index ? -1 : 0}" data-workbench-menu="${name}" aria-haspopup="menu" aria-expanded="false" aria-controls="workbench-header-menu">${esc(adminCopy(...label))}</button>`).join('')}
          </div>
          <button type="button" class="workbench-compact-menu" id="workbench-menu-compact" data-workbench-menu="compact" aria-haspopup="menu" aria-controls="workbench-header-menu" aria-expanded="false" aria-label="${menuLabel}">${ico('menu')}</button>
          <div id="workbench-header-menu" class="workbench-header-menu" role="menu" hidden></div>
        </nav>
      </div>
      <div class="command-center">${ico('search',15)}<input aria-label="${commandLabel}" placeholder="${esc(adminCopy('Search the workspace','جستجو در فضای کاری'))}" id="command-search" autocomplete="off"><kbd>Ctrl P</kbd><div id="command-results" class="command-results hidden"></div></div>
      <div class="titlebar-right">
        <button type="button" class="icon-btn" data-action="theme" aria-label="${esc(adminCopy('Toggle theme','تغییر پوسته'))}">${ico(state.theme==='dark'?'sun':'moon')}</button>
        <button type="button" class="lang-toggle" data-action="language" aria-label="${esc(adminCopy('Switch to Persian','تغییر زبان به انگلیسی'))}">${state.locale==='en'?'FA':'EN'}</button>
        <button type="button" class="user-menu" data-action="profile" aria-label="${esc(adminCopy('Account menu','منوی حساب'))}"><span class="avatar-mini" aria-hidden="true">${esc(userInitials())}</span><span>${esc(state.userInfo?.displayName || state.userInfo?.username || 'Jali User')}</span><span aria-hidden="true">⌄</span></button>
      </div>
    </header>`;
  }

  function renderStatus() {
    const projectLabel = state.project
      ? adminCopy(`Project: ${state.project}`, `پروژه: ${state.project}`)
      : adminCopy('No project selected', 'پروژه‌ای انتخاب نشده است');
    const environmentLabel = state.view === 'deploy'
      ? state.env === 'PRODUCTION' ? adminCopy('Production view', 'نمای پروداکشن') : adminCopy('Stage workspace', 'فضای کاری مرحله')
      : adminCopy('Management workspace', 'فضای کاری مدیریت');
    return `<footer class="statusbar" aria-label="${esc(adminCopy('Jali workspace status', 'وضعیت فضای کاری Jali'))}">
      <div class="status-left"><span class="status-brand">${ico('logo',12)} JALI</span>${renderConnectionStatus()}</div>
      <div class="status-right"><span dir="auto">${esc(projectLabel)}</span><span>${esc(environmentLabel)}</span></div>
    </footer>`;
  }

  const connectionInterval = 30_000;
  const connection = { state: 'checking', transport: null, latency: null, checkedAt: null };
  let connectionTimer = null;
  let connectionRequest = null;
  let connectionSocketPort;

  function connectionCopy() {
    const draftStatus = window.JaliDrafts?.getStorageStatus() || 'checking';
    const latency = connection.latency === null ? '—'
      : connection.latency === 0 ? adminCopy('<1 ms', 'کمتر از ۱ میلی‌ثانیه')
      : adminCopy(`${connection.latency} ms`, `${new Intl.NumberFormat('fa').format(connection.latency)} میلی‌ثانیه`);
    const stateLabel = {
      checking: adminCopy('Checking server…', 'در حال بررسی سرور…'),
      ready: adminCopy('Server reachable', 'سرور در دسترس است'),
      offline: adminCopy('Browser offline', 'مرورگر آفلاین است'),
      unavailable: adminCopy('Server unreachable', 'سرور در دسترس نیست'),
      session: adminCopy('Session unavailable', 'نشست در دسترس نیست')
    }[connection.state];
    const drafts = {
      checking: adminCopy('Checking drafts…', 'در حال بررسی پیش‌نویس‌ها…'),
      ready: adminCopy('Drafts available', 'پیش‌نویس‌ها در دسترس‌اند'),
      unavailable: adminCopy('Drafts unavailable', 'پیش‌نویس‌ها در دسترس نیستند')
    }[draftStatus];
    return {
      summary: connection.state === 'ready' ? `${connection.transport} · ${latency}` : stateLabel,
      state: stateLabel,
      drafts,
      latency,
      transport: connection.transport || '—',
      checked: connection.checkedAt?.toLocaleTimeString(state.locale === 'fa' ? 'fa' : 'en', {
        hour: 'numeric', minute: '2-digit', second: '2-digit'
      }) || '—'
    };
  }

  function renderConnectionStatus() {
    const copy = connectionCopy();
    return `<details class="jali-connection" data-jali-connection="${connection.state}">
      <summary aria-label="${esc(adminCopy('Connection details', 'جزئیات اتصال'))}" aria-describedby="jali-connection-summary jali-draft-summary">
        <i class="jali-connection-dot" aria-hidden="true"></i><bdi id="jali-connection-summary" data-connection-copy="summary">${esc(copy.summary)}</bdi>
        <span class="jali-connection-drafts" id="jali-draft-summary" data-connection-copy="drafts">${esc(copy.drafts)}</span>
      </summary>
      <div class="jali-connection-details">
        <dl>
          <div><dt>${esc(adminCopy('Server', 'سرور'))}</dt><dd data-connection-copy="state">${esc(copy.state)}</dd></div>
          <div><dt>${esc(adminCopy('Transport', 'پروتکل'))}</dt><dd><bdi data-connection-copy="transport">${esc(copy.transport)}</bdi></dd></div>
          <div><dt>${esc(adminCopy('Round-trip latency', 'تأخیر رفت‌وبرگشت'))}</dt><dd><bdi data-connection-copy="latency">${esc(copy.latency)}</bdi></dd></div>
          <div><dt>${esc(adminCopy('Last check', 'آخرین بررسی'))}</dt><dd><bdi data-connection-copy="checked">${esc(copy.checked)}</bdi></dd></div>
          <div><dt>${esc(adminCopy('Browser storage (IndexedDB)', 'ذخیره‌سازی مرورگر (IndexedDB)'))}</dt><dd data-connection-copy="drafts">${esc(copy.drafts)}</dd></div>
        </dl>
        <button type="button" class="jali-connection-check" data-connection-check>${esc(adminCopy('Check now', 'بررسی اکنون'))}</button>
      </div>
    </details>`;
  }

  function updateConnectionStatus() {
    const indicator = $('[data-jali-connection]');
    if (!indicator) return;
    const copy = connectionCopy();
    indicator.dataset.jaliConnection = connection.state;
    $$('[data-connection-copy]', indicator).forEach(field => {
      const value = copy[field.dataset.connectionCopy];
      if (field.textContent !== value) field.textContent = value;
    });
    $('[data-connection-check]', indicator).setAttribute('aria-disabled',
      String(Boolean(connectionRequest) || !navigator.onLine));
  }

  function stopConnectionChecks() {
    window.clearTimeout(connectionTimer);
    connectionTimer = null;
    connectionRequest?.abort();
    connectionRequest = null;
  }

  function scheduleConnectionCheck(delay = 0) {
    if (!state.authenticated || document.hidden || connectionTimer !== null || connectionRequest) return;
    connectionTimer = window.setTimeout(() => { void checkConnection(); }, delay);
  }

  async function connectionAttempt(signal, timeoutMs, probe) {
    const attempt = new AbortController();
    const cancel = () => attempt.abort();
    signal.throwIfAborted();
    signal.addEventListener('abort', cancel, { once: true });
    const deadline = window.setTimeout(cancel, timeoutMs);
    try { return await probe(attempt.signal); }
    finally {
      window.clearTimeout(deadline);
      signal.removeEventListener('abort', cancel);
    }
  }

  function fetchConnectionStatus(path, signal) {
    return fetch(path, { cache: 'no-store', credentials: 'same-origin', redirect: 'error', signal });
  }

  async function loadConnectionSocketPort(signal) {
    if (connectionSocketPort !== undefined) return connectionSocketPort;
    if (location.protocol !== 'http:' || !['127.0.0.1', 'localhost', '[::1]'].includes(location.hostname)) return null;
    if (typeof WebSocket !== 'function') return null;
    const port = await connectionAttempt(signal, 2_500, async attemptSignal => {
      const response = await fetchConnectionStatus('/api/auth/connection/websocket', attemptSignal);
      if (response.status !== 200) return null;
      const config = await response.json();
      return Number.isInteger(config?.port) && config.port > 0 && config.port <= 65535 ? config.port : null;
    });
    signal.throwIfAborted();
    connectionSocketPort = port;
    return port;
  }

  function measureConnectionSocket(port, signal) {
    return new Promise((resolve, reject) => {
      const nonce = Array.from(crypto.getRandomValues(new Uint8Array(12)), byte => byte.toString(16).padStart(2, '0')).join('');
      const socket = new WebSocket(`ws://${location.hostname}:${port}/jali-connection`);
      let sentAt = null;
      let settled = false;
      const finish = (error, latency) => {
        if (settled) return;
        settled = true;
        signal.removeEventListener('abort', cancel);
        if (socket.readyState < WebSocket.CLOSING) socket.close();
        if (error) reject(error);
        else resolve(latency);
      };
      const cancel = () => finish(new Error('WebSocket connection check timed out.'));
      signal.addEventListener('abort', cancel, { once: true });
      socket.addEventListener('open', () => {
        if (socket.readyState !== WebSocket.OPEN) {
          finish(new Error('WebSocket closed before sending the check.'));
          return;
        }
        sentAt = performance.now();
        socket.send(`ping:${nonce}`);
      }, { once: true });
      socket.addEventListener('message', event => {
        if (sentAt !== null && event.data === `pong:${nonce}`) finish(null, Math.round(performance.now() - sentAt));
      });
      socket.addEventListener('error', () => finish(new Error('WebSocket connection check failed.')), { once: true });
      socket.addEventListener('close', () => finish(new Error('WebSocket closed before responding.')), { once: true });
    });
  }

  async function measureJaliConnection(signal) {
    try {
      const port = await loadConnectionSocketPort(signal);
      if (port) {
        const latency = await connectionAttempt(signal, 2_500, attemptSignal => measureConnectionSocket(port, attemptSignal));
        return { state: 'ready', transport: 'WebSocket', latency };
      }
    } catch {
      signal.throwIfAborted();
      connectionSocketPort = undefined;
    }
    return connectionAttempt(signal, 5_000, async attemptSignal => {
      const started = performance.now();
      const response = await fetchConnectionStatus('/api/auth/connection', attemptSignal);
      if (response.status === 204) {
        return { state: 'ready', transport: 'HTTP', latency: Math.round(performance.now() - started) };
      }
      return { state: response.status === 401 ? 'session' : 'unavailable', transport: null, latency: null };
    });
  }

  async function checkConnection() {
    window.clearTimeout(connectionTimer);
    connectionTimer = null;
    if (!state.authenticated || document.hidden || connectionRequest) return;
    if (!navigator.onLine) {
      Object.assign(connection, { state: 'offline', transport: null, latency: null });
      updateConnectionStatus();
      return;
    }

    const request = new AbortController();
    connectionRequest = request;
    updateConnectionStatus();
    try {
      const result = await measureJaliConnection(request.signal);
      if (connectionRequest === request) Object.assign(connection, result);
    } catch {
      if (connectionRequest !== request) return;
      Object.assign(connection, { state: navigator.onLine ? 'unavailable' : 'offline', transport: null, latency: null });
    } finally {
      if (connectionRequest === request) {
        connectionRequest = null;
        connection.checkedAt = new Date();
        updateConnectionStatus();
        scheduleConnectionCheck(connectionInterval);
      }
    }
  }

  document.addEventListener('click', event => {
    if (event.target.closest('[data-connection-check]')) void checkConnection();
  });
  document.addEventListener('jali:draft-storage', updateConnectionStatus);
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) stopConnectionChecks();
    else scheduleConnectionCheck();
  });
  window.addEventListener('online', () => scheduleConnectionCheck());
  window.addEventListener('offline', () => {
    stopConnectionChecks();
    Object.assign(connection, { state: 'offline', transport: null, latency: null });
    updateConnectionStatus();
  });
  window.addEventListener('pagehide', stopConnectionChecks);
  window.addEventListener('pageshow', () => scheduleConnectionCheck());

  const pageTitlesFa = {
    'Dashboard':'داشبورد', 'Projects':'پروژه‌ها', 'Database':'مدیریت پایگاه داده',
    'UI Builder':'طراحی صفحات و کامپوننت‌ها', 'Web Services':'وب‌سرویس‌ها', 'Custom Packages & Libs':'بسته‌ها و کتابخانه‌ها',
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

  function adminHeading(title, description, actions='') {
    return `<header class="jali-admin-heading">
      <div><h1>${esc(title)}</h1><p>${esc(description)}</p></div>
      ${actions ? `<div class="jali-admin-heading-actions">${actions}</div>` : ''}
    </header>`;
  }

  function adminMetric(icon, label, value, note) {
    return `<article class="jali-admin-card jali-admin-metric"><span class="jali-admin-tile-icon">${ico(icon,19)}</span><div><h2>${esc(label)}</h2><strong>${esc(value)}</strong><p>${esc(note)}</p></div></article>`;
  }

  function renderAdminDashboard() {
    const project = state.projectInfo || projects.find(item => item.code === state.project);
    const latestDeployment = state.deployments.find(deployment => deployment.status === 'SUCCEEDED');
    const activeArtifacts = artifacts.filter(artifact => artifact.activeVersion).length;
    const shortcuts = [
      ['users','Users & Access','users','Manage accounts and project permissions','مدیریت حساب‌ها و دسترسی پروژه'],
      ['security','Security','shield','Review sessions and login policy','بررسی نشست‌ها و سیاست ورود'],
      ['security-audit','Security Audit','list','Review sensitive changes','بررسی تغییرات حساس'],
      ['logs','Server Logs','terminal','Inspect startup messages and exceptions','بررسی پیام‌های راه‌اندازی و خطاها']
    ];
    return `${adminHeading(adminCopy('Overview','نمای کلی'), adminCopy('Manage projects, developer access, and the local Jali engine.','مدیریت پروژه‌ها، دسترسی توسعه‌دهندگان و موتور محلی جالی.'), btn(esc(adminCopy('New project','پروژهٔ جدید')), 'new-project', 'primary', 'plus'))}
      <section class="jali-admin-metrics" aria-label="${esc(adminCopy('Workspace summary','خلاصهٔ فضای کاری'))}">
        ${adminMetric('folder', adminCopy('Projects','پروژه‌ها'), projects.length, adminCopy('In the project registry','در فهرست پروژه‌ها'))}
        ${adminMetric('source', adminCopy('Active artifacts','آثار فعال'), project ? activeArtifacts : '—', project ? adminCopy('In the selected project','در پروژهٔ انتخاب‌شده') : adminCopy('Select a project to view artifacts','برای مشاهدهٔ آثار، پروژه‌ای انتخاب کنید'))}
        ${adminMetric('deploy', adminCopy('Deployments','استقرارها'), project ? state.deployments.length : '—', project ? adminCopy('In the selected project history','در تاریخچهٔ پروژهٔ انتخاب‌شده') : adminCopy('Select a project to view deployments','برای مشاهدهٔ استقرارها، پروژه‌ای انتخاب کنید'))}
      </section>
      <div class="jali-admin-overview-grid">
        <section class="jali-admin-card jali-admin-project-card">
          <div class="jali-admin-card-heading"><span class="jali-admin-tile-icon">${ico('folder',20)}</span><div><h2>${esc(adminCopy('Current project','پروژهٔ جاری'))}</h2><p>${esc(project?.name || project?.code || adminCopy('No project selected','پروژه‌ای انتخاب نشده است'))}</p></div></div>
          ${project ? `<dl class="jali-admin-facts"><div><dt>${esc(adminCopy('Project code','کد پروژه'))}</dt><dd class="mono">${esc(project.code || state.project)}</dd></div><div><dt>${esc(adminCopy('Stage context','مسیر مرحله'))}</dt><dd class="mono">${esc(project.stageContext || '—')}</dd></div><div><dt>${esc(adminCopy('Latest successful deployment','آخرین استقرار موفق'))}</dt><dd>${esc(latestDeployment?.deploymentCode || '—')}</dd></div></dl>` : `<p class="jali-admin-empty-text">${esc(adminCopy('Open the project registry to select an existing project or create a new workspace.','برای انتخاب پروژه یا ایجاد فضای کاری جدید، فهرست پروژه‌ها را باز کنید.'))}</p>`}
          <div class="jali-admin-card-actions"><button type="button" class="secondary" data-view="projects">${ico('folder',16)}${esc(adminCopy('Open projects','باز کردن پروژه‌ها'))}</button>${project ? btn(esc(adminCopy('Open Stage','باز کردن مرحله')), 'open-stage', 'secondary', 'run') : ''}</div>
        </section>
        <section class="jali-admin-card jali-admin-shortcuts">
          <h2>${esc(adminCopy('Administration','مدیریت'))}</h2>
          ${shortcuts.map(([view,label,icon,english,persian]) => `<button type="button" class="jali-admin-shortcut" data-view="${view}"><span class="jali-admin-tile-icon">${ico(icon,18)}</span><span><strong>${esc(workbenchViewLabel(view,label))}</strong><small>${esc(adminCopy(english,persian))}</small></span>${ico('chevron',16)}</button>`).join('')}
        </section>
      </div>`;
  }

  function renderDashboard() {
    if (state.userInfo?.administrator) return renderAdminDashboard();
    const activeArtifacts=artifacts.filter(a=>a.activeVersion).length;
    const latestDeployment=state.deployments?.find(d=>d.status==='SUCCEEDED');
    const current=state.projectInfo || {};
    const shortcuts = [
      ['ui', 'html', '</>', 'Pages & Components', 'صفحات و کامپوننت‌ها', 'Source folders and code editor', 'پوشه‌های سورس و ویرایشگر کد'],
      ['services', 'java', 'WS', 'Web Services', 'وب‌سرویس‌ها', 'Service definitions and modules', 'تعریف سرویس‌ها و ماژول‌ها'],
      ['database', 'sql', 'DB', 'Database Manager', 'مدیریت پایگاه داده', 'Project object metadata', 'اطلاعات آبجکت‌های پروژه'],
      ['vc', 'java', 'VC', 'Version Control', 'کنترل نسخه', 'Artifact versions and dependencies', 'نسخه‌ها و وابستگی‌های آثار']
    ].filter(([view]) => canOpenView(view));
    return `${pageHead('Dashboard','Welcome to your Jali development workspace.',state.userInfo?.administrator?btn('New project','new-project','primary','plus'):'')}
      <div class="dashboard-grid"><section class="welcome-strip"><div><div class="eyebrow">JALI WORKSPACE</div><h2>Welcome, ${esc(state.userInfo?.displayName || state.userInfo?.username || 'Developer')}.</h2><p>${state.project ? `Current project: ${esc(state.project)}` : 'Select or create a project to begin.'}</p><div class="welcome-actions"><button class="primary" data-view="projects">${ico('folder',14)}Open Project</button>${state.project ? btn('Open Stage','open-stage','secondary','run'):''}</div></div><div class="welcome-art"><div class="orbit orbit-a"></div><div class="orbit orbit-b"></div><div class="jali-glyph">J</div></div></section>
      <section class="metric-row"><div class="metric"><small>ACCESSIBLE PROJECTS</small><strong>${projects.length}</strong><span>Available to this account</span></div><div class="metric"><small>VERSIONED ARTIFACTS</small><strong>${artifacts.length}</strong><span>${activeArtifacts} with active versions</span></div><div class="metric"><small>DEPLOYMENTS</small><strong>${state.deployments?.length || 0}</strong><span>Current project history</span></div><div class="metric"><small>DEPENDENCY CONFLICTS</small><strong>${(state.dependencyGraph?.dirtyCount||0)+(state.dependencyGraph?.blockedCount||0)}</strong><span>${state.dependencyGraph?.acknowledgedCount||0} acknowledged</span></div></section>
      <div class="dashboard-columns"><section class="workbench-panel"><div class="panel-title"><div><b>Project workspace</b><small>Live project registry information</small></div>${chip(state.project?'CONNECTED':'NO PROJECT',state.project?'success':'warning')}</div><div class="health-list"><div><span class="health-icon">${ico('folder',15)}</span><span><b>${esc(current.name || state.project || 'No project selected')}</b><small>${esc(current.code || 'Select a project')}</small></span><em>${current.active?'REGISTERED':'—'}</em></div><div><span class="health-icon">${ico('db',15)}</span><span><b>Project databases</b><small>Stage and Production pools</small></span><em class="muted-text">METADATA API</em></div><div><span class="health-icon">${ico('deploy',15)}</span><span><b>Latest successful deployment</b><small>${esc(latestDeployment?.deploymentCode || 'No successful deployment found')}</small></span><em class="muted-text">${esc(latestDeployment?.status || '—')}</em></div></div></section>
      <section class="workbench-panel"><div class="panel-title"><div><b>${adminCopy('Quick access', 'دسترسی سریع')}</b></div></div><div class="recent-list">${shortcuts.map(([view, type, mark, en, fa, detailEn, detailFa]) => `<button type="button" data-view="${view}"><span class="file-type ${type}" aria-hidden="true">${esc(mark)}</span><span><b>${esc(adminCopy(en, fa))}</b><small>${esc(adminCopy(detailEn, detailFa))}</small></span></button>`).join('') || `<p class="muted-note">${adminCopy('No shortcuts are available for this project.', 'میانبری برای این پروژه در دسترس نیست.')}</p>`}</div></section></div>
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
        <td><button type="button" class="icon-btn" data-action="select-project" data-code="${esc(p.code)}" aria-label="${esc(adminCopy(`Select project ${p.code}`, `انتخاب پروژهٔ ${p.code}`))}">${ico('chevron')}</button>${state.userInfo?.administrator?` <button class="tool-btn danger" data-action="archive-project" data-code="${esc(p.code)}" title="Archive project; databases are preserved">Archive</button>`:''}</td>
      </tr>`).join('');
    const selected = projects.find(p => p.code === state.project);
    return `${pageHead('Projects','Create and manage project workspaces, ports, contexts and user access.',state.userInfo?.administrator?btn('Create project','new-project','primary','plus'):'')}
      <section class="workbench-panel table-panel project-registry" aria-label="${esc(adminCopy('Project registry', 'فهرست پروژه‌ها'))}">
        <div class="table-toolbar"><div class="segmented"><button class="selected">Projects <small>${projects.length}</small></button></div>
        <div class="toolbar-right"><input class="compact-search" id="project-search" placeholder="Filter projects...">${btn('Refresh','refresh-projects','secondary','refresh')}</div></div>
        <div class="project-registry-scroll" tabindex="0" role="region" aria-label="${esc(adminCopy('Project table', 'جدول پروژه‌ها'))}">
          <table class="data-table"><thead><tr><th>PROJECT</th><th>CODE</th><th>REGISTRY</th><th>PRODUCTION</th><th>STAGE / PROD PORT</th><th>MEMBERS</th><th></th></tr></thead>
          <tbody>${rows || '<tr><td colspan="7">No accessible projects are registered for this account.</td></tr>'}</tbody></table>
        </div>
      </section>
      ${selected ? `<div class="project-detail-strip"><div><small>SELECTED PROJECT</small><b>${esc(selected.code)}</b></div><div><small>STAGE CONTEXT</small><b>${esc(selected.stageContext)}</b></div><div><small>STAGE PORT</small><b>${esc(selected.stagePort)}</b></div><div><small>PRODUCTION PORT</small><b>${esc(selected.prodPort)}</b></div><button class="secondary" data-action="project-workspace">Open workspace ${ico('chevron',13)}</button></div>` : ''}`;
  }

  function currentDatabaseLabel() {
    if (state.dbActualName) return state.dbActualName;
    const configured = state.projectInfo?.databaseName || state.projectInfo?.dbName || state.projectInfo?.DbName || state.project + 'DB';
    return state.dbEnv === 'STAGE' ? `stage_${configured}` : configured;
  }

  function applyAppearance() {
    state.accent = ['blue','orange','purple','green','cyan'].includes(state.accent) ? state.accent : 'blue';
    state.fontScale = Math.min(1.25, Math.max(0.85, Number(state.fontScale) || 1));
    state.navbarSide = state.navbarSide === 'right' ? 'right' : 'left';
    document.documentElement.dataset.theme = state.theme;
    document.documentElement.dataset.accent = state.accent;
    document.documentElement.lang = state.locale;
    document.documentElement.dir = state.locale === 'fa' ? 'rtl' : 'ltr';
    document.documentElement.style.colorScheme = state.theme === 'light' ? 'light' : 'dark';
    document.documentElement.style.setProperty('--font-scale', String(state.fontScale));
    const shell = $('.workbench');
    if (shell) {
      shell.dataset.navbarSide = state.navbarSide;
      shell.dir = state.locale === 'fa' ? 'rtl' : 'ltr';
    }
    const themeButton = $('[data-action="theme"]');
    if (themeButton) themeButton.innerHTML = ico(state.theme === 'dark' ? 'sun' : 'moon');
    $$('[data-action="set-theme"]').forEach(button => button.classList.toggle('selected', button.dataset.theme === state.theme));
    $$('[data-action="set-accent"]').forEach(button => button.classList.toggle('selected', button.dataset.accent === state.accent));
  }

  function applyTheme(theme) {
    state.theme = theme === 'light' ? 'light' : 'dark';
    localStorage.setItem('jali-theme', state.theme);
    applyAppearance();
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
          <div class="object-filter"><input type="search" id="object-filter" aria-label="${esc(adminCopy('Filter database schemas and objects', 'فیلتر طرح‌واره‌ها و آبجکت‌های پایگاه داده'))}" placeholder="${esc(adminCopy('Filter schemas and objects…', 'فیلتر طرح‌واره‌ها و آبجکت‌ها…'))}"><span class="object-filter-icon" aria-hidden="true">${ico('filter',13)}</span></div>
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
    const sample = (view==='ui' || view==='services' || view==='libraries') ? (state.activeFiles?.[state.activeFilePath] ?? '')
      : view==='db-code' ? (state.dbObjectDefinitionText || '')
      : (key==='sql' ? (state.queryCode ?? codeSamples.sql) : (codeSamples[key] || codeSamples.page));
    const libraryWritePermission = state.activeArtifact?.kind === 'ws.package' ? 'webservice:write' : 'component:write';
    const moduleWritePermission = view==='ui' ? 'component:write' : view==='services' ? 'webservice:write' : view==='libraries' ? libraryWritePermission : null;
    const lacksModuleWrite = moduleWritePermission && !permissionAllows(moduleWritePermission);
    const readOnly = (moduleWritePermission && localDraftContext?.restoring)
      || (view==='ui' && (!state.editorEditable || lacksModuleWrite))
      || (view==='services' && (!state.serviceEditable || lacksModuleWrite))
      || (view==='libraries' && (!state.libraryEditable || lacksModuleWrite))
      || (view==='db-code' && (!state.dbCodeEditable || state.dbEnv!=='STAGE' || !permissionAllows('db:write') || !permissionAllows('db:execute')));
    const extension = state.activeFilePath?.split('.').pop().toLowerCase();
    const language = kind === 'sql' ? 'sql' : ({html:'html', htm:'html', css:'css', js:'javascript', mjs:'javascript', java:'java', json:'json'})[extension];
    const help = adminCopy(
      'Control Space opens suggestions. Select with the arrow keys, then press Tab or Enter to insert. Tab indents, and Shift Tab outdents. Press Escape then Tab to leave the editor, or Control M to toggle focus navigation.',
      'کنترل و فاصله پیشنهادها را باز می‌کند. با کلیدهای جهت‌نما انتخاب کنید و با تب یا اینتر درج کنید. تب تورفتگی را زیاد می‌کند و شیفت و تب آن را کم می‌کند. برای خروج از ویرایشگر ابتدا اسکیپ و سپس تب را بزنید یا با کنترل و M حالت جابه‌جایی تمرکز را تغییر دهید.'
    );
    return `<div class="editor-canvas" data-kind="${kind}"><div class="line-gutter" id="editor-gutter"></div><pre class="syntax-layer" id="syntax-layer" aria-hidden="true"></pre>
      <textarea id="code-input" ${readOnly?'readonly':''} spellcheck="false" autocapitalize="off" autocomplete="off" autocorrect="off" data-editor-language="${language || ''}" aria-label="${esc(adminCopy('Code editor','ویرایشگر کد'))}"${readOnly ? '' : ' aria-describedby="editor-completion-help"'}${readOnly || !language ? '' : ' aria-autocomplete="list" aria-controls="editor-suggestion-options"'}>${esc(sample)}</textarea>
      <p id="editor-completion-help" class="editor-assistive">${esc(help)}</p><p id="editor-suggestion-status" class="editor-assistive" role="status"></p>
      <div id="suggestion-list" class="suggestion-list hidden"><div id="editor-suggestion-title" class="suggestion-head"></div><div id="editor-suggestion-options" role="listbox" aria-labelledby="editor-suggestion-title"></div></div></div>`;
  }

  function renderDependencyPanel(readOnly=false) {
    const composer = readOnly
      ? `<div class="notice-box">This access profile can inspect pinned dependencies but cannot change them.</div>`
      : `<div class="dep-search-box">${ico('search',14)}<input id="dep-search" placeholder="Search pages & components..." value="${esc(state.depSearch)}"><kbd>⌘ K</kbd></div><div class="dep-search-results" id="dep-results"><small class="list-caption">AVAILABLE ARTIFACTS</small>${renderDepResults()}</div><div class="dep-version-pick" id="dep-version-pick">${state.depCandidate?renderVersionPicker():`<div class="dep-empty">Select an artifact to choose its version.</div>`}</div>`;
    return `<aside class="dependency-panel"><div class="dep-panel-head"><div><b>DEPENDENCIES</b><small>Pin exact artifact versions</small></div><button type="button" class="icon-btn tiny" data-action="close-deps" aria-label="${esc(adminCopy('Close dependencies','بستن وابستگی‌ها'))}">${ico('close',13)}</button></div>${composer}<div class="dep-pinned"><div class="dep-pinned-head"><b>PINNED IN THIS PAGE</b><span>${state.dependencies.length}</span></div>${state.dependencies.map((d,i)=>`<div class="pinned-item"><span class="type-mini">${d.kind==='component'?'C':'P'}</span><span><b>${esc(d.name)}</b><small>${esc(d.version)}</small></span>${readOnly?'':`<button class="icon-btn tiny" data-action="remove-dep" data-index="${i}">×</button>`}</div>`).join('') || '<div class="dep-empty">No dependencies selected.</div>'}</div><div class="dep-footer"><span>Dependency manifest generated by Jali</span></div></aside>`;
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
    const editing = canWrite && state.editorEditable && !localDraftContext?.restoring;
    const selected = (state.activeArtifact?.kind === kind ? state.activeArtifact : null)
      || artifacts.find(a => a.kind === kind && a.name === state.vcArtifact)
      || artifacts.find(a => a.kind === kind);
    const allKindItems = artifacts.filter(a => a.kind === kind);
    const search = String(state.builderSearch || '').trim().toLowerCase();
    const kindItems = allKindItems.filter(a => !search || a.name.toLowerCase().includes(search)
      || String(a.activeVersion || '').toLowerCase().includes(search));
    const allPaths = state.activeFilePaths || [];
    const paths = allPaths.filter(path => !search || path.toLowerCase().includes(search));
    const html = paths.filter(p => p.toLowerCase().endsWith('.html') || p.toLowerCase().endsWith('.htm'));
    const css = paths.filter(p => p.toLowerCase().endsWith('.css'));
    const js = paths.filter(p => p.toLowerCase().endsWith('.js') || p.toLowerCase().endsWith('.mjs'));
    const other = paths.filter(p => !/\.(html|htm|css|js|mjs)$/i.test(p));
    const activePath = state.activeFilePath || html[0] || allPaths[0] || '';
    const sourceExplorerOpen = state.builderExplorerOpen ?? !activePath;
    let pageMeta = {};
    let componentMeta = {};
    try { pageMeta = JSON.parse(state.activeFiles?.['page.json'] || '{}'); } catch (_) { pageMeta = {}; }
    try { componentMeta = JSON.parse(state.activeFiles?.['component.json'] || '{}'); } catch (_) { componentMeta = {}; }
    const fileButton = (path, ext) => `<button class="builder-file ${activePath===path?'active':''}" data-action="select-source-file" data-path="${esc(path)}"><span class="file-ext ${ext}">${ext==='html'?'H':ext==='css'?'{}':ext==='js'?'JS':'•'}</span>${esc(path)}</button>`;
    const isRoot = kind === 'page' && String(state.projectInfo?.rootPage || '').toLowerCase() === String(selected?.name || '').toLowerCase();
    const pageConfiguration = selected && kind === 'page' ? `<section class="builder-config-card">
      <div class="service-card-heading"><div><b>Page configuration</b><small>Defines the public URL context and request gates for this Page.</small></div>${isRoot ? chip('PROJECT ROOT','success') : (editing && selected.activeVersion ? btn('Set as project root','set-root-page','secondary','home') : '')}</div>
      <div class="service-config-grid">
        <label>Page context<input id="page-context" value="${esc(pageMeta.context || '/'+selected.name.toLowerCase())}" ${editing?'':'disabled'} placeholder="/about"><small>Use / for the selected project root, or one simple path such as /about.</small></label>
        <div class="builder-checkboxes">
          <label class="service-toggle"><input type="checkbox" id="page-authentication-required" ${pageMeta.requiredAuthentication !== false?'checked':''} ${editing?'':'disabled'}> Required to be authenticated</label>
          <label class="service-toggle"><input type="checkbox" id="page-authorization-required" ${pageMeta.requiredAuthorization !== false?'checked':''} ${editing?'':'disabled'}> Required to be authorized</label>
        </div>
      </div>
      <div class="notice-line">When both checkboxes are off, the Page is public. Otherwise, Jali runs the corresponding request hook. The authorization hook receives the composed HTML and this context before access-code filtering.</div>
    </section>` : '';
    const componentConfiguration = selected && kind === 'component' ? `<section class="builder-config-card">
      <div class="service-card-heading"><div><b>Component configuration</b><small>Project-wide reusable custom HTML tag.</small></div>${chip(componentMeta.accessCode === null || componentMeta.accessCode === undefined || componentMeta.accessCode === '' ? 'NO ACCESS CODE' : 'ACCESS CODE '+componentMeta.accessCode, 'info')}</div>
      <div class="service-config-grid">
        <label>Custom tag name<input id="component-tag-name" value="${esc(componentMeta.tagName || selected.name.toLowerCase().replace(/_/g,'-'))}" ${editing?'':'disabled'} placeholder="card"></label>
        <label>Custom attributes<input id="component-attributes" value="${esc(Array.isArray(componentMeta.attributes)?componentMeta.attributes.join(', '):'')}" ${editing?'':'disabled'} placeholder="something, color, imageUrl"><small>Reference values inside the template as #attribute-something#.</small></label>
        <label>Optional access code<input id="component-access-code" inputmode="numeric" value="${esc(componentMeta.accessCode ?? '')}" ${editing?'':'disabled'} placeholder="Leave empty to allow always"></label>
      </div>
      <div class="notice-line">Every HTML element produced by this Component receives the same access code. Do not define access-code as a custom Component attribute. Components are available to every Page in this project without imports.</div>
    </section>` : '';
    const importLabel = activePath.toLowerCase().endsWith('.js') || activePath.toLowerCase().endsWith('.mjs')
      ? 'Import JS Lib' : (activePath.toLowerCase().endsWith('.css') || activePath.toLowerCase().endsWith('.html') || activePath.toLowerCase().endsWith('.htm'))
        ? 'Import CSS Lib' : '';
    return `${pageHead('UI Builder','Create Pages with one HTML entry point, multiple CSS / JavaScript files, shared CSS libraries and reusable project Components.',
      `<span class="env-label stage-label">● STAGE SOURCE</span>${localDraftButton()}${canWrite?btn('New '+(kind==='page'?'page':'component'),'new-artifact','primary','plus'):chip('READ ONLY','muted')}`)}
      <div class="builder-layout" data-builder-explorer-open="${sourceExplorerOpen}">
        <button type="button" class="tool-btn builder-explorer-toggle" data-builder-explorer-toggle aria-controls="builder-source-explorer" aria-expanded="${sourceExplorerOpen}">${ico('explorer',15)}${esc(adminCopy('Source files','فایل‌های منبع'))}</button>
        <aside class="builder-explorer" id="builder-source-explorer" aria-label="${esc(adminCopy('Source files','فایل‌های منبع'))}">
          <div class="builder-explorer-head"><b>${esc(state.project)}</b><button type="button" class="icon-btn tiny" data-action="builder-refresh" aria-label="${esc(adminCopy('Refresh UI Builder files', 'تازه‌سازی فایل‌های ویرایشگر رابط'))}">${ico('refresh',13)}</button></div>
          <div class="builder-tabs"><button class="${kind==='page'?'active':''}" data-action="builder-kind" data-kind="page">Pages</button><button class="${kind==='component'?'active':''}" data-action="builder-kind" data-kind="component">Components</button></div>
          <div class="builder-search"><input id="builder-search" type="search" value="${esc(state.builderSearch || '')}" placeholder="Search pages and source files…"></div>
          <div class="builder-explorer-section"><span>${kind==='page'?'PAGES':'COMPONENTS'} · ${kindItems.length}${kindItems.length!==allKindItems.length?' / '+allKindItems.length:''}</span>
            ${kindItems.map(a=>`<button class="builder-folder-entry ${selected?.name===a.name?'active':''}" data-action="open-artifact" data-kind="${esc(a.kind)}" data-name="${esc(a.name)}">${ico('folder',14)} <span>${esc(a.name)}</span><small>${esc(a.activeVersion || 'No active version')}</small></button>`).join('') || '<div class="dep-empty">No matching artifacts.</div>'}
          </div>
          <div class="builder-explorer-section file-groups"><span>${selected ? esc(selected.name) + ' FILES' : 'SOURCE FILES'}</span>
            ${html.length ? `<small class="file-group-label">HTML · ENTRY POINT</small>${html.map(p=>fileButton(p,'html')).join('')}` : ''}
            ${css.length ? `<small class="file-group-label">CSS</small>${css.map(p=>fileButton(p,'css')).join('')}` : ''}
            ${js.length ? `<small class="file-group-label">JAVASCRIPT</small>${js.map(p=>fileButton(p,'js')).join('')}` : ''}
            ${other.length ? `<small class="file-group-label">METADATA / OTHER</small>${other.map(p=>fileButton(p,'other')).join('')}` : ''}
            ${selected && editing ? `<button class="tool-btn" data-action="new-source-file" data-ext="css">Add CSS file</button><button class="tool-btn" data-action="new-source-file" data-ext="js">Add JS file</button>` : ''}
          </div>
          <div class="builder-explorer-foot"><span>ARTIFACT FOLDER</span><span>${allPaths.length} source file(s)</span></div>
        </aside>
        <section class="builder-main">
          <div class="builder-tabs"><button class="${kind==='page'?'active':''}" data-action="builder-kind" data-kind="page">Pages</button><button class="${kind==='component'?'active':''}" data-action="builder-kind" data-kind="component">Components</button><span class="flex-spacer"></span>${selected&&canWrite?btn('Dependencies','open-deps','secondary','branch'):''}${selected ? (editing ? btn('Discard','discard-artifact','secondary','close')+btn('Commit','commit-artifact','primary','check') : (canWrite ? btn('Edit Code','edit-artifact','primary','edit') : chip('READ ONLY','muted'))) : ''}</div>
          ${pageConfiguration}${componentConfiguration}
          <div class="editor-tabs-row"><div class="open-file-tab active" title="${esc(activePath)}"><span class="file-ext ${activePath.endsWith('.html')?'html':activePath.endsWith('.css')?'css':'js'}" aria-hidden="true">${activePath.endsWith('.html')?'H':activePath.endsWith('.css')?'{}':'JS'}</span><span class="builder-file-tab-label" dir="auto">${esc(activePath || adminCopy('No file selected','فایلی انتخاب نشده است'))}</span><span class="tab-unsaved" aria-hidden="true">${state.editorDirty&&editing?'●':''}</span></div><div class="editor-crumbs">${esc(state.project)} <span>›</span> ${kind==='page'?'pages':'components'} <span>›</span> ${esc(selected?.name || '—')} <span>›</span> ${esc(activePath)}</div></div>
          <div class="editor-toolbar"><span class="file-title"><b>${esc(selected?.name || 'Select a Page or Component')}</b><small>${kind.toUpperCase()} FOLDER · ${esc(state.project)} · STAGE</small></span><div class="toolbar-right">${btn('Suggestions','show-suggestions','tool-btn')}${editing && importLabel?btn(importLabel,'suggest-shared-import','tool-btn'):''}${editing?chip('EDITING','warning'):chip('READ ONLY','muted')}<span class="editor-lock-label">${editing?'● EDITING':'⌑ READ ONLY'}</span></div></div>
          <div class="main-editor-area">${selected && activePath ? editorSurface(activePath.endsWith('.css')?'component':activePath.endsWith('.js')||activePath.endsWith('.mjs')?'component':'page','ui') : `<div class="empty-object"><div class="empty-icon">${ico('code',28)}</div><h2>Select a source folder</h2><p>Choose a Page or Component. Each contains one HTML entry point and any number of CSS / JavaScript files.</p></div>`}</div>
          ${selected && html.length!==1 ? `<div class="notice-box warning">This source folder currently has ${html.length} HTML files. Jali Pages and Components require exactly one HTML entry point before a new version can be committed.</div>` : ''}<div class="editor-bottom-meta">${localDraftIndicator()}<span class="flex-spacer"></span><span>UTF-8</span></div>
        </section>${state.showDeps?renderDependencyPanel(!editing):''}
      </div>`;
  }

  function serviceDefinition(kind = state.activeArtifact?.kind) {
    const path = kind === 'ws.easy' ? 'service.json' : kind === 'ws.package' ? 'package.json' : 'module.json';
    try { return JSON.parse(state.activeFiles?.[path] || '{}'); }
    catch (_) { return {}; }
  }

  function serviceCompatibility(name) {
    return (state.serviceCompatibility || []).find(item => item.name === name) || null;
  }

  function renderServiceInputRows(inputs, editable, prefix = 'ws') {
    const rows = Array.isArray(inputs) ? inputs : [];
    if (!rows.length) return '<div class="service-empty-inputs">No request inputs are declared. Add a Java input or select a procedure with parameters.</div>';
    return rows.map((input, index) => {
      const source = String(input.source || 'BODY').toUpperCase();
      const sourceOptions = ['BODY','URL','DEFAULT'].map(v => `<option value="${v}" ${source===v?'selected':''}>${v}</option>`).join('');
      const name = input.name || String(input.parameter || '').replace(/^@/,'');
      return `<div class="service-input-row" data-${prefix}-input-row data-index="${index}" data-parameter="${esc(input.parameter || '')}" data-type="${esc(input.type || 'string')}">
        <div class="service-input-identity"><b>${esc(input.parameter || name)}</b><small>${esc(input.type || 'string')}</small></div>
        <label>Request name<input data-${prefix}-name value="${esc(name)}" ${editable?'':'disabled'} placeholder="${esc(name)}"></label>
        ${prefix==='java' ? `<label>Type<select data-java-type ${editable?'':'disabled'}>${['string','int','long','boolean','decimal','date','datetime','uuid','json'].map(type=>`<option value="${type}" ${String(input.type||'string').toLowerCase()===type?'selected':''}>${type}</option>`).join('')}</select></label>` : ''}
        <label>Source<select data-${prefix}-source ${editable?'':'disabled'}>${sourceOptions}</select></label>
        <label class="service-default-value">Default value<input data-${prefix}-default value="${esc(input.defaultValue ?? '')}" ${editable?'':'disabled'} placeholder="Default value"></label>
        <label class="service-required"><input type="checkbox" data-${prefix}-required ${input.required===false?'':'checked'} ${editable?'':'disabled'}> Required</label>
        ${prefix==='java' && editable ? `<button type="button" class="icon-btn danger" data-action="remove-java-input" data-index="${index}" title="Remove input">×</button>` : ''}
      </div>`;
    }).join('');
  }

  function renderServices() {
    const kind = state.serviceTab === 'easy' ? 'ws.easy' : 'ws.java';
    const isPackageTab = false;
    const canWrite = permissionAllows('webservice:write');
    const editing = canWrite && state.serviceEditable && !localDraftContext?.restoring;
    const services = artifacts.filter(a => a.kind === kind);
    const selected = state.activeArtifact?.kind === kind ? state.activeArtifact : null;
    const definition = selected ? serviceDefinition(kind) : {};
    const compatibility = state.serviceTab === 'easy' && selected ? serviceCompatibility(selected.name) : null;
    const status = compatibility?.status || 'clean';
    const selectedProcedure = state.serviceProcedures.find(p => p.artifactName === definition.procedure?.artifactName)
      || state.serviceProcedures.find(p => p.schema === definition.procedure?.schema && p.name === definition.procedure?.name);
    const procedureOptions = state.serviceProcedures.map(proc => {
      const value = `${proc.schema}.${proc.name}`;
      const current = proc.artifactName === definition.procedure?.artifactName;
      const disabled = !proc.versioned || !proc.activeVersion;
      return `<option value="${esc(proc.artifactName)}" ${current?'selected':''} ${disabled?'disabled':''}>${esc(value)}${disabled?' · commit procedure first':''}</option>`;
    }).join('');
    const methodOptions = ['GET','POST','PUT','PATCH','DELETE'].map(method => `<option ${String(definition.method||'GET').toUpperCase()===method?'selected':''}>${method}</option>`).join('');
    const statusPanel = compatibility ? `<div class="service-compatibility ${status}"><div><b>${status==='error'?'Procedure mapping error':status==='warning'?'Procedure changed':'Procedure compatible'}</b><small>Pinned ${esc(compatibility.pinnedProcedureVersion || '—')} · Stage active ${esc(compatibility.activeProcedureVersion || 'missing')}</small></div><ul>${[...(compatibility.removedParameters||[]),...(compatibility.addedParameters||[]),...(compatibility.changedParameters||[])].map(item=>`<li>${esc(item)}</li>`).join('') || (compatibility.procedureVersionChanged?'<li>The procedure version changed. Review and test this endpoint.</li>':'')}</ul>${editing && status!=='clean' && selectedProcedure ? btn('Rebuild mappings from active procedure','review-procedure-change','secondary','refresh') : ''}</div>` : '';
    const metadataWarning = !isPackageTab && state.serviceMetadataError ? `<div class="notice-box warning">Could not load the Stage procedure catalogue or compatibility status: ${esc(state.serviceMetadataError)} <button class="tool-btn" data-action="refresh-service-metadata">Retry</button></div>` : '';
    const easyConfig = selected && state.serviceTab === 'easy' ? `<section class="service-config-card">
      <div class="service-card-heading"><div><b>Endpoint configuration</b><small>Choose the HTTP contract and bind it to a Stage stored procedure.</small></div>${chip(definition.enabled===true?'ENABLED':'DISABLED',definition.enabled===true?'success':'muted')}</div>
      <div class="service-config-grid">
        <label>HTTP method<select id="service-method" ${editing?'':'disabled'}>${methodOptions}</select></label>
        <label>Endpoint path<input id="service-path" value="${esc(definition.path || '/api/'+selected.name)}" ${editing?'':'disabled'} placeholder="/api/getCustomers"></label>
        <label class="service-procedure-field">Stage stored procedure<select id="service-procedure" ${editing?'':'disabled'}><option value="">Select a procedure…</option>${procedureOptions}</select></label>
        <label class="service-toggle"><input type="checkbox" id="service-enabled" ${definition.enabled===true?'checked':''} ${editing?'':'disabled'}> Endpoint enabled on Stage</label>
        <label class="service-toggle"><input type="checkbox" id="service-auth-required" ${definition.authenticationRequired!==false?'checked':''} ${editing?'':'disabled'}> Require a request token</label>
      </div>
      ${selectedProcedure ? `<div class="service-procedure-meta"><span>${esc(selectedProcedure.parameters.filter(p=>!p.output).length)} input parameter(s)</span><span>Schema: ${esc(selectedProcedure.schema)}</span><span>Version: ${esc(selectedProcedure.activeVersion || 'not committed')}</span></div>` : '<div class="notice-box warning">Select a committed stored procedure. Procedures are chosen from the Stage database catalogue, never typed as free text.</div>'}
      <div class="service-card-heading service-input-heading"><div><b>Input mapping</b><small>Each procedure parameter comes from the JSON body, URL query string, or a fixed default value.</small></div></div>
      <div class="service-input-grid service-input-grid-easy">${renderServiceInputRows(definition.inputs || [], editing, 'ws')}</div>
      ${statusPanel}
    </section>` : '';
    const packageArtifacts = artifacts.filter(a => a.kind === 'ws.package');
    const chosenPackages = new Map((Array.isArray(definition.packages) ? definition.packages : []).map(item => [String(item.name||'').toLowerCase(), item]));
    const packageOptions = packageArtifacts.map(item => {
      const pinned = chosenPackages.get(item.name.toLowerCase());
      const activeVersion = item.activeVersion || '';
      const checked = !!pinned;
      const usable = !!(pinned?.version || activeVersion);
      const versions = [...new Set([...(state.javaPackageVersions?.[item.name] || []), pinned?.version, activeVersion].filter(Boolean))]
        .sort((a,b)=>a.localeCompare(b,undefined,{numeric:true})).reverse();
      return `<div class="java-package-option"><label><input type="checkbox" data-java-package="${esc(item.name)}" ${checked?'checked':''} ${editing && usable?'':'disabled'}><span><b>${esc(item.name)}</b><small>${esc(pinned?.version ? `Pinned ${pinned.version}` : `Active ${activeVersion || 'not committed'}`)}${pinned && activeVersion && pinned.version!==activeVersion?' · newer version available':''}</small></span></label><select data-java-package-version ${editing?'':'disabled'} title="Package version">${versions.map(version=>`<option value="${esc(version)}" ${version===(pinned?.version || activeVersion)?'selected':''}>${esc(version)}${version===activeVersion?' · active':''}</option>`).join('')}</select></div>`;
    }).join('');
    const javaConfig = selected && state.serviceTab === 'java' && String(definition.type||'endpoint')==='endpoint' ? `<section class="service-config-card">
      <div class="service-card-heading"><div><b>Java endpoint configuration</b><small>Declare validated request inputs before using them in your module.</small></div>${chip(definition.enabled===true?'ENABLED':'DISABLED',definition.enabled===true?'success':'muted')}</div>
      <div class="service-config-grid">
        <label>HTTP method<select id="service-method" ${editing?'':'disabled'}>${methodOptions}</select></label>
        <label>Endpoint path<input id="service-path" value="${esc(definition.path || '/api/'+selected.name)}" ${editing?'':'disabled'}></label>
        <label class="service-toggle"><input type="checkbox" id="service-enabled" ${definition.enabled===true?'checked':''} ${editing?'':'disabled'}> Endpoint enabled on Stage</label>
        <label class="service-toggle"><input type="checkbox" id="service-auth-required" ${definition.authenticationRequired!==false?'checked':''} ${editing?'':'disabled'}> Require a request token</label>
      </div>
      <label class="service-query-field">Generated SQL Query<textarea id="service-query" rows="4" ${editing?'':'disabled'} spellcheck="false">${esc(definition.query || 'SELECT 1 AS ready')}</textarea><small>Use #inputName placeholders. Jali generates the protected final String Query constant and binds values with PreparedStatement.</small></label>
      <div class="service-card-heading service-input-heading"><div><b>Declared inputs</b><small>Read from body, URL query string, or a default value.</small></div>${editing?btn('Add input','add-java-input','secondary','plus'):''}</div>
      <div class="service-input-grid">${renderServiceInputRows(definition.inputs || [], editing, 'java')}</div>
    </section>` : '';
    const javaPackageDependencies = selected && state.serviceTab === 'java' ? `<section class="service-config-card">
      <div class="service-card-heading service-input-heading"><div><b>Custom package dependencies</b><small>Select reusable Java package artifacts for this module, including request hooks. The commit pins their exact versions and records dependency edges in JaliVC.</small></div><button class="secondary" data-action="suggest-java-package-imports">Suggest imports</button></div>
      <div class="java-package-options">${packageOptions || '<div class="service-empty-inputs">No custom packages yet. Create one in Custom Packages & Libs → Java Packages.</div>'}</div>
    </section>` : '';
    const javaFiles = (state.activeFilePaths || []).filter(path => path.toLowerCase().endsWith('.java'));
    const activePackageFile = state.activeFilePath || javaFiles[0] || '';
    const packageConfig = selected && isPackageTab ? `<section class="service-config-card">
      <div class="service-card-heading"><div><b>Custom Java package</b><small>A reusable, versioned library. It is not an HTTP endpoint and cannot be called directly.</small></div>${chip(selected.activeVersion ? `ACTIVE ${selected.activeVersion}` : 'NOT COMMITTED',selected.activeVersion?'success':'warning')}</div>
      <div class="service-config-grid">
        <label>Java package name<input id="package-name" value="${esc(definition.packageName || '')}" ${editing && !selected.activeVersion?'':'disabled'} placeholder="com.myapp.shared"></label>
        <label>Purpose<input id="package-purpose" value="${esc(definition.purpose || '')}" ${editing?'':'disabled'} placeholder="Reusable business and utility classes"></label>
      </div>
      <div class="notice-line">Source files must declare this package name or a subpackage, and each file path must match its package declaration. The namespace is immutable after the first commit; create a new package artifact to use a different namespace. Select this artifact under Custom package dependencies in Java Modules or request hooks.</div>
    </section>` : '';
    const isHook = state.serviceTab === 'java' && definition.type === 'hook';
    const isPageAuthorizationHook = isHook && selected?.name === 'authorizationAccessPage';
    const editorPath = state.activeFilePath || (state.serviceTab==='easy'?'service.json':state.serviceTab==='packages'?javaFiles[0] || 'src/Example.java':`src/${selected?.name || 'Module'}.java`);
    const inactiveJavaSource = kind === 'ws.java' && selected?.version && selected.version !== selected.activeVersion;
    const artifactStatus = selected ? (
      inactiveJavaSource ? chip(`INACTIVE SOURCE ${selected.version}`, 'warning')
        : selected.activeVersion ? chip(`ACTIVE ${selected.activeVersion}`, 'success') : chip('NOT COMMITTED', 'warning')
    ) : '';
    const stageServiceAction = selected?.activeVersion && !editing && !isHook && !isPackageTab
      ? inactiveJavaSource ? btn('Open Stage source','open-active-java-module','secondary','code') : btn('Test','test-service','secondary','run')
      : '';
    const tabTitle = state.serviceTab==='easy'?'Easy Web Services':'Java Modules';
    const createLabel = state.serviceTab==='easy'?'New Easy Web Service':'New Java Module';
    const emptyText = state.serviceTab==='easy'?'Select a committed Stage stored procedure to define a JSON/URL endpoint.':'Open a Java module to edit its endpoint logic or the three default request hooks.';
    const packageFilePanel = selected && isPackageTab ? `<div class="service-package-files"><div class="service-package-files-head"><b>PACKAGE SOURCE FILES</b>${editing?btn('Add Java class','add-java-class','secondary','plus'):''}</div>${javaFiles.map(path=>`<div class="service-package-file-row"><button class="${activePackageFile===path?'active':''}" data-action="select-package-file" data-path="${esc(path)}">${ico('file',13)}<span>${esc(path)}</span></button>${editing?`<button class="icon-btn tiny danger" data-action="remove-package-file" data-path="${esc(path)}" title="Remove file">×</button>`:''}</div>`).join('') || '<div class="service-empty-inputs">No Java source files yet.</div>'}</div>` : '';
    return `${pageHead('Web Services','Build and test Stage HTTP endpoints and Java Modules for your project.',localDraftButton()+(canWrite?btn(createLabel,'new-service','primary','plus'):chip('READ ONLY','muted')))}
      <div class="services-workspace"><aside class="service-list"><div class="service-tabs service-tabs-two"><button class="${state.serviceTab==='easy'?'active':''}" data-service-tab="easy">Easy Web Services</button><button class="${state.serviceTab==='java'?'active':''}" data-service-tab="java">Java Modules</button></div>
        <div class="service-search"><input placeholder="Search ${esc(tabTitle)}..." id="service-search"></div><div class="service-list-title">${isPackageTab?'CUSTOM PACKAGES':state.serviceTab==='easy'?'EASY SERVICES':'JAVA MODULES'} · ${services.length}</div>
        ${services.map(a=>{const c=state.serviceTab==='easy'?serviceCompatibility(a.name):null;return `<button class="service-entry ${selected?.name===a.name?'active':''}" data-action="open-service-artifact" data-kind="${kind}" data-name="${esc(a.name)}"><span class="service-glyph ${state.serviceTab}">${state.serviceTab==='easy'?'⇄':isPackageTab?'{}':'J'}</span><span><b>${esc(a.name)}</b><small>${esc(a.activeVersion || 'No active version')}</small></span>${c?.status==='error'?'<i class="service-status-dot error" title="Procedure mapping error"></i>':c?.status==='warning'?'<i class="service-status-dot warning" title="Procedure changed"></i>':''}</button>`;}).join('') || `<div class="dep-empty">No ${isPackageTab?'custom packages':state.serviceTab==='easy'?'Easy Web Services':'Java Modules'} have been created in this project.</div>`}
        <div class="service-list-foot">${chip('STAGE ONLY','info')} <span>Changes are versioned in Stage.</span></div>
      </aside><section class="service-editor"><div class="service-editor-header"><div class="service-title"><span class="service-glyph large ${state.serviceTab}">${state.serviceTab==='easy'?'⇄':isPackageTab?'{}':'J'}</span><div><h2>${esc(selected?.name || (isPackageTab?'Select a package':'Select a service'))}</h2><small>${tabTitle} · ${esc(state.project)}</small></div></div><div class="toolbar-right">${artifactStatus}${selected ? (editing ? (isPackageTab?btn('Discard','discard-service','secondary','close')+btn('Commit','commit-service','primary','check')+btn('Add class','add-java-class','secondary','plus'):btn('Discard','discard-service','secondary','close')+btn('Commit','commit-service','primary','check')) : (canWrite ? btn(isHook?'Edit Code':'Edit Configuration','edit-service','primary','edit') : chip('READ ONLY','muted'))) : ''}${stageServiceAction}${!isPackageTab?`<button class="icon-btn" data-action="refresh-service-metadata" title="Refresh procedure catalogue">${ico('refresh',14)}</button>`:''}</div></div>
        ${metadataWarning}
        ${easyConfig}${javaConfig}${javaPackageDependencies}${packageConfig}
        ${isHook?`<div class="notice-box info"><b>Default request hook</b><br>This module runs on requests that have its corresponding gate enabled. The caller token is injected as the inherited <code>REQUEST_TOKEN</code> field. Return <code>true</code> to allow the request and <code>false</code> to reject it.</div>`:''}
        ${isPageAuthorizationHook?`<section class="service-config-card page-hook-help"><div class="service-card-heading"><div><b>Page HTML and context are injected</b><small>These values are supplied for each request before the response is sent to the browser.</small></div></div><div class="notice-line"><b>JaliUtils.pageHtml()</b> returns the fully composed Page HTML after Components have expanded. <b>JaliUtils.pageContext()</b> returns the Page's declared context, such as <code>/account</code>. The same values are available through <code>context.pageHtml()</code> and <code>context.pageContext()</code>.</div><pre class="hook-example">String pageContext = JaliUtils.pageContext();
String html = JaliUtils.pageHtml();

// Hide all elements marked access-code="1".
JaliUtils.disableElement(1);

// Optional: replace the complete HTML that will be sent.
// html = html.replace("old text", "new text");
// JaliUtils.setPageHtml(html);

// Return false to reject the whole Page with HTTP 403.
return Boolean.TRUE;</pre><div class="notice-line">Elements without an <code>access-code</code> remain visible when the Page is allowed. All <code>access-code</code> attributes are removed before HTML reaches the browser.</div></section>`:''}
        ${packageFilePanel}
        <div class="editor-tabs-row"><div class="open-file-tab active">${state.serviceTab==='easy'?'{}':isPackageTab?'J+':'J'} ${esc(editorPath)}</div><span class="flex-spacer"></span>${editing?chip('EDITING','warning'):chip('READ ONLY','muted')}</div>
        <div class="main-editor-area service-code">${selected && state.serviceTab==='easy' ? `<div class="service-definition-preview"><div class="service-card-heading"><div><b>Generated service manifest</b><small>Managed by the form above. This JSON is read-only; no scripting is needed for an Easy Web Service.</small></div></div><pre>${esc(JSON.stringify(definition,null,2))}</pre></div>` : selected && editorPath ? editorSurface('java','services') : `<div class="empty-object"><h2>Select a ${isPackageTab?'package':state.serviceTab==='easy'?'service':'module'}</h2><p>${emptyText}</p></div>`}</div>
        <div class="service-bottom"><span>Source: <b class="success-text">${selected?'Loaded':'Waiting'}</b></span>${localDraftIndicator()}</div>
      </section></div>`;
  }

  function renderSharedLibraries() {
    const tab = ['java','js','css'].includes(state.libraryTab) ? state.libraryTab : 'java';
    const kind = tab === 'java' ? 'ws.package' : tab === 'js' ? 'shared.js' : 'shared.css';
    const canRead = permissionAllows(tab === 'java' ? 'webservice:read' : 'component:read');
    const canWrite = permissionAllows(tab === 'java' ? 'webservice:write' : 'component:write');
    const items = canRead ? artifacts.filter(item => item.kind === kind) : [];
    const selected = canRead ? (state.activeArtifact?.kind === kind
      ? state.activeArtifact
      : items.find(item => item.name === state.vcArtifact) || items.find(item => item.activeVersion) || items[0] || null) : null;
    const editing = !!(state.libraryEditable && canWrite && selected && !localDraftContext?.restoring);
    const manifestFile = tab === 'java' ? 'package.json' : 'library.json';
    let definition = {};
    try { definition = JSON.parse(state.activeFiles?.[manifestFile] || '{}'); } catch (_) { }
    const paths = state.activeFilePaths || [];
    const sourcePaths = paths.filter(path => path.toLowerCase().endsWith(tab === 'java' ? '.java' : tab === 'js' ? '.js' : '.css'));
    const activePath = state.activeFilePath || sourcePaths[0] || manifestFile;
    const targetKind = activePath.toLowerCase().endsWith('.js') ? 'shared.js'
      : activePath.toLowerCase().endsWith('.css') ? 'shared.css' : '';
    const createLabel = tab === 'java' ? 'New Java Package' : tab === 'js' ? 'New JavaScript Library' : 'New CSS Library';
    const title = tab === 'java' ? 'Java Packages' : tab === 'js' ? 'JavaScript Libraries' : 'CSS Libraries';
    const subtitle = tab === 'java'
      ? 'Reusable Java source packages shared by Java Modules and request hooks.'
      : tab === 'js'
        ? 'Reusable browser-side JavaScript modules. Import them from Page or Component JavaScript files.'
        : 'Reusable stylesheets. Import them from HTML or CSS files.';
    const fileButtons = sourcePaths.map(path => `<div class="service-package-file-row"><button class="${activePath===path?'active':''}" data-action="select-shared-file" data-path="${esc(path)}">${ico('file',13)}<span>${esc(path)}</span></button>${editing?`<button class="icon-btn tiny danger" data-action="remove-shared-file" data-path="${esc(path)}" title="Remove file">×</button>`:''}</div>`).join('');
    const config = selected && tab === 'java' ? `<section class="service-config-card">
      <div class="service-card-heading"><div><b>Java package definition</b><small>Compiled with consuming Java Modules at the exact pinned version.</small></div>${chip(selected.activeVersion ? `ACTIVE ${selected.activeVersion}` : 'NOT COMMITTED',selected.activeVersion?'success':'warning')}</div>
      <div class="service-config-grid"><label>Java namespace<input id="package-name" value="${esc(definition.packageName || '')}" ${editing && !selected.activeVersion?'':'disabled'} placeholder="com.myapp.shared"></label><label>Purpose<input id="package-purpose" value="${esc(definition.purpose || '')}" ${editing?'':'disabled'} placeholder="Reusable domain models and utilities"></label></div>
      <div class="notice-line">Source paths must match their Java package declarations. The namespace becomes immutable after the first commit.</div></section>` : selected ? `<section class="service-config-card">
      <div class="service-card-heading"><div><b>${tab==='js'?'JavaScript library definition':'CSS library definition'}</b><small>Stored in the project shared folder and versioned like other Stage artifacts.</small></div>${chip(selected.activeVersion ? `ACTIVE ${selected.activeVersion}` : 'NOT COMMITTED',selected.activeVersion?'success':'warning')}</div>
      <div class="service-config-grid"><label>Library name<input value="${esc(selected.name)}" disabled></label><label>Purpose<input id="shared-library-purpose" value="${esc(definition.purpose || '')}" ${editing?'':'disabled'} placeholder="What does this library provide?"></label><label class="full">Entry file<select id="shared-library-entry" ${editing?'':'disabled'}>${sourcePaths.map(path=>`<option value="${esc(path)}" ${String(definition.entryFile||'')===path?'selected':''}>${esc(path)}</option>`).join('')}</select></label></div>
      <div class="notice-line">Libraries are served from the active Stage release. Imports pin an exact library version; deploying a different version requires updating or resolving dependent artifacts.</div></section>` : '';
    const addFile = selected && editing ? (tab === 'java' ? btn('Add Java class','add-java-class','secondary','plus') : btn(tab==='js'?'Add JS file':'Add CSS file','add-shared-file','secondary','plus')) : '';
    const suggestButton = selected && editing && (targetKind || activePath.toLowerCase().endsWith('.html'))
      ? `<button class="secondary" data-action="suggest-shared-import">Suggest import</button>` : '';
    const actions = selected ? (editing
      ? `${btn('Discard','discard-shared-artifact','secondary','close')}${btn('Commit','commit-shared-artifact','primary','check')}${suggestButton}`
      : `${canWrite?btn('Edit','edit-shared-artifact','primary','edit'):chip('READ ONLY','muted')}${suggestButton}`) : '';
    const newButton = !canRead ? chip('NO ACCESS','danger') : canWrite ? `<button class="primary" data-action="new-shared-artifact">${ico('plus',14)} ${createLabel}</button>` : chip('READ ONLY','muted');
    return `${pageHead('Custom Packages & Libs','Manage reusable Java, JavaScript and CSS libraries for this project.',localDraftButton()+newButton)}
      <div class="services-workspace library-workspace"><aside class="service-list">
        <div class="service-tabs library-tabs"><button class="${tab==='java'?'active':''}" data-library-tab="java" ${!permissionAllows('webservice:read')?'disabled title="Web Services read permission required"':''}>${tr('javaPackages','Java Packages')}</button><button class="${tab==='js'?'active':''}" data-library-tab="js" ${!permissionAllows('component:read')?'disabled title="Component read permission required"':''}>${tr('javascriptLib','JavaScript Lib')}</button><button class="${tab==='css'?'active':''}" data-library-tab="css" ${!permissionAllows('component:read')?'disabled title="Component read permission required"':''}>${tr('cssLib','CSS Lib')}</button></div>
        <div class="service-search"><input placeholder="Search ${title}..." id="library-search"></div><div class="service-list-title">${title.toUpperCase()} · ${items.length}</div>
        ${items.map(item=>`<button class="service-entry ${selected?.name===item.name?'active':''}" data-action="open-shared-artifact" data-kind="${kind}" data-name="${esc(item.name)}"><span class="service-glyph ${tab}">${tab==='java'?'J':tab==='js'?'JS':'{}'}</span><span><b>${esc(item.name)}</b><small>${esc(item.activeVersion || 'No committed version')}</small></span></button>`).join('') || `<div class="dep-empty">No ${title.toLowerCase()} have been created yet.</div>`}
        <div class="service-list-foot">${chip('STAGE ONLY','info')} <span>Changes are committed as immutable versions.</span></div>
      </aside><section class="service-editor"><div class="service-editor-header"><div class="service-title"><span class="service-glyph large ${tab}">${tab==='java'?'J':tab==='js'?'JS':'{}'}</span><div><h2>${esc(selected?.name || `Select a ${tab==='java'?'Java package':tab==='js'?'JavaScript library':'CSS library'}`)}</h2><small>${title} · ${esc(state.project)}</small></div></div><div class="toolbar-right">${selected?.activeVersion?chip(`ACTIVE ${selected.activeVersion}`,'success'):selected?chip('NOT COMMITTED','warning'):''}${actions}</div></div>
        ${!canRead?'<div class="notice-box warning">Your project role does not grant access to this library type.</div>':''}${selected?config:''}
        ${selected?`<div class="service-package-files"><div class="service-package-files-head"><b>${tab==='java'?'JAVA SOURCE FILES':tab==='js'?'JAVASCRIPT SOURCE FILES':'CSS SOURCE FILES'}</b>${addFile}</div>${fileButtons||'<div class="service-empty-inputs">No source files found.</div>'}</div>`:''}
        <div class="editor-tabs-row"><div class="open-file-tab active">${tab==='java'?'J':tab==='js'?'JS':'{}'} ${esc(activePath)}</div><span class="flex-spacer"></span>${editing?chip('EDITING','warning'):chip('READ ONLY','muted')}</div>
        <div class="main-editor-area service-code">${selected&&activePath?editorSurface(tab==='java'?'java':tab==='js'?'component':'component','libraries'):`<div class="empty-object"><h2>${selected?'No source file selected':'Select a library'}</h2><p>${selected?'Add a source file to this library.':subtitle}</p></div>`}</div>
        <div class="service-bottom"><span>Storage: <b class="success-text">stage/shared/${tab==='java'?'java':tab}</b></span>${localDraftIndicator()}</div>
      </section></div>`;
  }

  const vcCategories = [
    {id:'database',label:'Database',icon:'db'},
    {id:'backend',label:'BackEnd',icon:'code'},
    {id:'frontend',label:'FrontEnd',icon:'web'},
    {id:'libraries',label:'Libraries',icon:'grid'}
  ];
  const vcGroups = {
    database:[['db.script','Schemas & DDL Scripts','SQL'],['table','Tables','DB'],['procedure','Procedures','PROC'],['view','Views','VIEW'],['function','Functions','FN']],
    backend:[['ws.easy','Easy WebServices','API'],['ws.java','Java Modules','J']],
    frontend:[['page','Pages','H'],['component','Components','<>']],
    libraries:[['ws.package','Java Packages','PKG'],['shared.js','JavaScript Libraries','JS'],['shared.css','CSS Libraries','CSS']]
  };
  function vcArtifactConflicts(kind,name) {
    const edges = Array.isArray(state.dependencyGraph?.edges) ? state.dependencyGraph.edges : [];
    return edges.filter(edge => {
      const status = String(edge.status || '').toUpperCase();
      // Acknowledged dependencies remain visible in the dependency detail
      // history, but they are resolved and must never produce a warning badge.
      if (!['DIRTY','BLOCKED'].includes(status)) return false;
      const sourceMatch = String(edge.sourceKind || '').toLowerCase()===kind && String(edge.sourceName||'')===name;
      const targetMatch = String(edge.targetKind || '').toLowerCase()===kind && String(edge.targetName||'')===name;
      return sourceMatch || targetMatch;
    });
  }
  function vcStatus(kind,name) {
    const edges = vcArtifactConflicts(kind,name);
    if (edges.some(edge=>String(edge.status||'').toUpperCase()==='BLOCKED')) return 'blocked';
    if (edges.some(edge=>String(edge.status||'').toUpperCase()==='DIRTY')) return 'dirty';
    return 'clean';
  }
  function vcBadge(kind,name) {
    const status=vcStatus(kind,name);
    if(status==='blocked') return '<i class="vc-conflict-badge blocked" title="Unresolved dependency is missing or blocked">!</i>';
    if(status==='dirty') return '<i class="vc-conflict-badge dirty" title="Unresolved dependency conflict">!</i>';
    return '';
  }
  function selectVcCategory(category) {
    return vcCategories.some(item=>item.id===category) ? category : 'frontend';
  }
  function renderVcTree() {
    const category=selectVcCategory(state.vcCategory);
    const groups=vcGroups[category] || [];
    const query=String(state.vcSearch||'').trim().toLowerCase();
    return groups.map(([kind,label,glyph])=>{
      const items=artifacts.filter(item=>item.kind===kind && (!query || `${item.name} ${kind} ${label}`.toLowerCase().includes(query)));
      const groupStatuses=items.map(item=>vcStatus(item.kind,item.name));
      const groupBadge=groupStatuses.includes('blocked')?'blocked':groupStatuses.includes('dirty')?'dirty':null;
      return `<section class="vc-tree-group"><button class="vc-tree-folder" type="button" data-action="toggle-vc-folder" data-kind="${esc(kind)}"><span class="vc-folder-chevron">⌄</span>${ico('folder',14)}<b>${esc(label)}</b><small>${items.length}</small>${groupBadge?`<i class="vc-conflict-badge ${groupBadge}" title="Contains ${groupBadge} dependency items">!</i>`:''}</button><div class="vc-tree-children">${items.map(item=>{
        const selected=state.activeArtifact?.kind===item.kind && state.activeArtifact?.name===item.name;
        const status=vcStatus(item.kind,item.name);
        return `<button class="vc-tree-item ${selected?'active':''} ${status==='blocked'?'has-blocked':status==='dirty'?'has-conflict':''}" data-action="select-vc-artifact" data-kind="${esc(item.kind)}" data-name="${esc(item.name)}"><span class="file-ext ${['page','component'].includes(item.kind)?'html':item.kind==='procedure'?'sql':item.kind.startsWith('shared.')?'css':item.kind==='ws.java'?'java':'json'}">${esc(glyph)}</span><span class="vc-tree-item-name">${esc(item.name)}</span><small>${esc(item.activeVersion||'—')}</small>${vcBadge(item.kind,item.name)}</button>`;
      }).join('') || '<div class="vc-tree-empty">No artifacts</div>'}</div></section>`;
    }).join('');
  }
  function renderVcVersioning(active,versions,canActivate) {
    const tableRestoreNotice=active.kind==='table'?'<div class="notice-box warning">Historical Table activation is currently blocked when it would require changing the live SQL Server table. Jali will not guess a rollback that could destroy rows. Use a forward migration; data-preserving historical schema restore will be added with the Database migration planner.</div>':'';
    const javaModule = active.kind === 'ws.java';
    const canReview = javaModule && state.userInfo?.administrator;
    const guidance = javaModule ? 'The local owner reviews each version before Java execution in Stage or Production.' : 'Immutable committed versions. A successful activation is reflected in Stage automatically.';
    const rows = versions.map(version => {
      const target = esc(version.version);
      const review = canReview ? `<button type="button" class="tool-btn" data-action="review-java-execution" data-version="${target}">Review Java execution</button>` : '';
      const activate = !version.active && canActivate && (!javaModule || canReview)
        ? `<button type="button" class="secondary" data-action="activate-stage-version" data-version="${target}">Set active</button>` : '';
      return `<article class="version-row ${version.active?'current':''}"><div class="version-marker">${version.active?ico('check',13):ico('clock',13)}</div><div class="version-info"><b>${target} ${version.active?chip('ACTIVE IN STAGE','success'):''}</b><small>${esc(version.createdAt||'')} · ${esc(version.authorName||version.authorId||'Unknown author')}</small><p>${esc(version.message||'No commit message')}</p><small>${esc(version.purpose||'No purpose provided')} · Parent: ${esc(version.parentVersion||'—')}</small></div><div class="version-actions"><button type="button" class="tool-btn" data-action="vc-view-code" data-version="${target}">View code</button>${review}${activate}</div></article>`;
    }).join('');
    return `<div class="vc-version-panel"><div class="vc-section-heading"><div><b>Version history</b><small>${guidance}</small></div><span>${versions.length} version(s)</span></div>${tableRestoreNotice}${rows||'<div class="dep-empty">No committed versions are available.</div>'}</div>`;
  }
  function renderVcDependencies(active) {
    const edges=(state.dependencyGraph?.edges||[]).filter(edge =>
      (String(edge.sourceKind||'').toLowerCase()===active.kind && edge.sourceName===active.name)
      || (String(edge.targetKind||'').toLowerCase()===active.kind && edge.targetName===active.name));
    if(!edges.length) return '<div class="dep-empty">This artifact has no declared dependencies and no active dependents.</div>';
    return `<div class="vc-dependency-list">${edges.map(edge=>{
      const status=String(edge.status||'CLEAN').toUpperCase();
      const isSource=String(edge.sourceKind||'').toLowerCase()===active.kind && edge.sourceName===active.name;
      const counterpart=isSource?{kind:String(edge.targetKind||'').toLowerCase(),name:edge.targetName}:{kind:String(edge.sourceKind||'').toLowerCase(),name:edge.sourceName};
      const reviewed=status==='ACKNOWLEDGED';
      const displayStatus=reviewed?'REVIEWED':status;
      const pillClass=reviewed?'reviewed':status.toLowerCase();
      return `<article class="vc-dependency-item ${reviewed?'reviewed':status.toLowerCase()}"><div><b>${isSource?'Depends on':'Used by'} · ${esc(counterpart.kind)} / ${esc(counterpart.name)}</b><small>${isSource?'Pinned':'Dependent'} version: ${esc(isSource?edge.pinnedVersion:edge.sourceVersion)} · Active target: ${esc(edge.observedActiveVersion||'missing')}</small><p>${esc(reviewed?'This version mismatch was explicitly acknowledged.':edge.reason||status)}</p></div><div class="vc-dependency-actions"><span class="status-pill ${pillClass}">${esc(displayStatus)}</span><button class="tool-btn" data-action="select-vc-artifact" data-kind="${esc(counterpart.kind)}" data-name="${esc(counterpart.name)}">Open</button>${status==='DIRTY'?`<button class="tool-btn" data-action="acknowledge-dependency" data-source-kind="${esc(String(edge.sourceKind).toLowerCase())}" data-source-name="${esc(edge.sourceName)}" data-source-version="${esc(edge.sourceVersion)}" data-target-kind="${esc(String(edge.targetKind).toLowerCase())}" data-target-name="${esc(edge.targetName)}" data-pinned-version="${esc(edge.pinnedVersion)}">Acknowledge</button>`:''}</div></article>`;
    }).join('')}</div>`;
  }
  function renderVcCode(active) {
    const review = currentVcJavaReview();
    const files = review?.packageFiles || state.vcCodeFiles || {};
    const paths=Object.keys(files);
    const back = '<button type="button" class="tool-btn" data-action="select-vc-detail-tab" data-tab="versions">Back to versions</button>';
    if(!review && (!state.vcCodeVersion || !paths.length)) return `<div class="empty-object"><h2>View source code</h2><p>Select View code beside any historical version to inspect its exact committed files.</p></div>`;
    const source = review?.dependencies?.[review.packageIndex];
    const current=state.vcCodePath&&files[state.vcCodePath]!=null?state.vcCodePath:paths[0];
    const code = paths.length ? `<div class="vc-code-layout"><aside class="vc-code-files">${paths.map(path=>`<button class="${path===current?'active':''}" data-action="select-vc-code-file" data-path="${esc(path)}">${ico('file',13)} ${esc(path)}</button>`).join('')}</aside><pre class="vc-code-source">${esc(files[current]||'')}</pre></div>` : '';
    return `<div class="vc-code-view"><div class="vc-code-header"><b>${esc(source?.name || active.name)} · ${esc(source?.version || state.vcCodeVersion)}</b><span>${paths.length} file(s)</span>${back}</div>${review ? renderVcJavaReview(review) : ''}${code}</div>`;
  }
  function renderVcJavaReview(review) {
    if (review.error) return `<p class="notice-box warning" role="alert">${esc(review.error)} <button type="button" class="tool-btn" data-action="review-java-execution" data-version="${esc(review.version)}">Retry</button></p>`;
    if (!review.statuses) return '<p class="notice-box" role="status">Loading Java execution review…</p>';
    if (review.statuses.every(status => status.builtIn)) return '<p class="notice-box">This exact version is a built-in Jali hook and can run in either environment.</p>';
    const packageOptions = review.dependencies.map(({name,version}, index) =>
      `<option value="${index}"${review.packageIndex === index ? ' selected' : ''}>${esc(name)} · ${esc(version)}</option>`).join('');
    const environments = review.statuses.map(({environment,approved,builtIn}) => {
      const label = environment === 'STAGE' ? 'Stage' : 'Production';
      const action = approved ? 'Revoke approval' : `Approve for ${label}`;
      return `<div class="settings-row"><div><b>${label}</b><small>${builtIn ? 'Built-in Jali hook' : approved ? 'Approved' : 'Approval required'}</small></div>
        ${builtIn ? '' : `<button type="button" class="secondary" data-action="save-java-trust" data-environment="${environment}" aria-label="${approved ? `Revoke ${label} approval` : action}" ${approved ? '' : 'data-review-required'} ${review.pending || (!approved && !review.confirmed) ? 'disabled' : ''}>${action}</button>`}</div>`;
    }).join('');
    return `<section class="workbench-panel" aria-label="Java execution review">
      <div class="notice-box warning">Approved Java runs with the Jali engine’s privileges. Review every source file in this version and its pinned packages. Apply Stage activation or Production promotion separately.</div>
      <div class="settings-row"><div><b>${esc(review.project)} / ${esc(review.name)} · ${esc(review.version)}</b><small>SHA-256 <code dir="ltr">${review.statuses[0].digest.match(/.{16}/g).join('<wbr>')}</code></small></div></div>
      <div class="settings-row"><label for="vc-review-source"><b>Source to inspect</b></label><select class="setting-input" id="vc-review-source">
        <option value="-1" ${review.packageIndex === -1 ? 'selected' : ''}>Java module · ${esc(review.version)}</option>${packageOptions}</select></div>
      <div class="settings-row"><label class="service-toggle"><input type="checkbox" id="vc-java-reviewed" ${review.confirmed ? 'checked' : ''} ${review.pending ? 'disabled' : ''}> I reviewed this exact version and its pinned packages.</label></div>
      ${environments}</section>`;
  }
  function renderVc() {
    const active=state.activeArtifact;
    const versions=state.vcVersions||[];
    const graph=state.dependencyGraph||{};
    const canActivate=permissionAllows('vc:activate');
    const category=selectVcCategory(state.vcCategory);
    const tabs=(state.vcOpenTabs||[]);
    const status=active?vcStatus(active.kind,active.name):'clean';
    let detail='';
    if(active) {
      const detailTab=state.vcDetailTab||'versions';
      const sourcePermission=permissionAllows(artifactReadPermission(active.kind));
      const tabBody=detailTab==='dependencies'?renderVcDependencies(active):detailTab==='code'?renderVcCode(active):renderVcVersioning(active,versions,canActivate);
      detail=`<div class="vc-open-tabs">${tabs.map(tab=>{const [kind,name]=tab.split('|');return `<div class="vc-open-tab ${active.kind===kind&&active.name===name?'active':''}"><button type="button" data-action="select-vc-artifact" data-kind="${esc(kind)}" data-name="${esc(name)}"><span>${esc(name)}</span><small>${esc(kind)}</small></button><button type="button" class="vc-open-tab-close" data-action="close-vc-tab" data-kind="${esc(kind)}" data-name="${esc(name)}" aria-label="Close ${esc(name)}">×</button></div>`;}).join('')}</div><div class="vc-detail-header"><div><div class="breadcrumbs">${esc(state.project)} <span>/</span> ${esc(category)} <span>/</span> ${esc(active.kind)} <span>/</span> ${esc(active.name)}</div><h2>${esc(active.name)} ${status==='blocked'?'<i class="vc-conflict-badge blocked" title="Blocked dependency">!</i>':status==='dirty'?'<i class="vc-conflict-badge dirty" title="Unresolved dependency">!</i>':''}</h2><p>Stage active version <b>${esc(active.activeVersion||'No active version')}</b> · ${esc(active.kind)}</p></div><div class="toolbar-right">${active.kind==='page'||active.kind==='component'?btn('Open UI Builder','open-vc-source','secondary','code'):['ws.easy','ws.java'].includes(active.kind)?btn('Open Web Services','open-vc-service','secondary','code'):['ws.package','shared.js','shared.css'].includes(active.kind)?btn('Open Libraries','open-vc-library','secondary','code'):''}</div></div>${!sourcePermission?'<div class="notice-box warning">You can view version metadata, but your role does not grant source-code access for this artifact.</div>':''}<div class="vc-subtabs"><button class="${state.vcDetailTab==='versions'?'active':''}" data-action="select-vc-detail-tab" data-tab="versions">Versioning</button><button class="${state.vcDetailTab==='dependencies'?'active':''}" data-action="select-vc-detail-tab" data-tab="dependencies">Dependencies ${vcArtifactConflicts(active.kind,active.name).length?`<i class="vc-conflict-mini">${vcArtifactConflicts(active.kind,active.name).length}</i>`:''}</button><button class="${state.vcDetailTab==='code'?'active':''}" data-action="select-vc-detail-tab" data-tab="code">Code</button></div>${tabBody}`;
    }
    const conflictCount=(graph.dirtyCount||0)+(graph.blockedCount||0);
    return `${pageHead('Version Control','Select an artifact family, browse its file explorer, then inspect versions, dependencies and source code.',btn('Refresh','refresh-artifacts','secondary','refresh'))}<div class="vc-category-tabs">${vcCategories.map(item=>`<button class="${category===item.id?'active':''}" data-action="select-vc-category" data-category="${item.id}">${ico(item.icon,15)} ${item.label}</button>`).join('')}<span class="flex-spacer"></span><span class="vc-health-summary"><i class="${conflictCount?'warning-dot':'success-dot'}"></i>${conflictCount} unresolved</span></div><div class="vc-workspace"><aside class="vc-tree"><div class="vc-tree-head"><div><b>${esc(state.project)}</b><small>PROJECT ARTIFACTS</small></div><button class="icon-btn tiny" data-action="refresh-artifacts" title="Refresh">${ico('refresh',13)}</button></div><div class="vc-tree-search"><input id="vc-search" type="search" value="${esc(state.vcSearch||'')}" placeholder="Filter this explorer..."></div>${renderVcTree()}<div class="vc-tree-footer">${chip('STAGE · LIVE','success')}<small>Active versions appear in Stage automatically.</small></div></aside><section class="vc-detail">${detail||'<div class="empty-object"><div class="empty-icon">'+ico('source',28)+'</div><h2>Select an artifact</h2><p>Choose an item from the explorer. Each artifact opens a versioning workspace with history, dependencies and read-only source inspection.</p></div>'}</section></div>`;
  }

  function deployArtifactList() {
    if (state.deployEnvironment === 'PRODUCTION') return state.productionArtifacts || [];
    return artifacts.filter(item => item.activeVersion).map(item => ({
      kind:item.kind, name:item.name, version:item.activeVersion,
      stageVersion:item.activeVersion,
      productionVersion:(state.productionArtifacts||[]).find(prod=>prod.kind===item.kind&&prod.name===item.name)?.version||null
    }));
  }
  function renderDeployTree() {
    const category=selectVcCategory(state.deployCategory);
    const rows=deployArtifactList();
    const query=String(state.deploySearch||'').trim().toLowerCase();
    return (vcGroups[category]||[]).map(([kind,label,glyph])=>{
      const entries=rows.filter(item=>item.kind===kind&&(!query||`${item.name} ${kind} ${label}`.toLowerCase().includes(query)));
      const groupStatuses=entries.map(item=>vcStatus(item.kind,item.name));
      const groupBadge=groupStatuses.includes('blocked')?'blocked':groupStatuses.includes('dirty')?'dirty':null;
      return `<section class="vc-tree-group"><button class="vc-tree-folder" type="button" data-action="toggle-vc-folder"><span class="vc-folder-chevron">⌄</span>${ico('folder',14)}<b>${esc(label)}</b><small>${entries.length}</small>${groupBadge?`<i class="vc-conflict-badge ${groupBadge}">!</i>`:''}</button><div class="vc-tree-children">${entries.map(item=>{
        const selected=state.deploySelected?.kind===item.kind&&state.deploySelected?.name===item.name;
        const v=state.deployEnvironment==='STAGE'?item.stageVersion||item.version:item.version;
        const status=vcStatus(item.kind,item.name);
        return `<button class="vc-tree-item ${selected?'active':''}" data-action="select-deploy-artifact" data-kind="${esc(item.kind)}" data-name="${esc(item.name)}"><span class="file-ext">${esc(glyph)}</span><span class="vc-tree-item-name">${esc(item.name)}</span><small>${esc(v||'—')}</small>${vcBadge(item.kind,item.name)}</button>`;
      }).join('')||'<div class="vc-tree-empty">No artifacts</div>'}</div></section>`;
    }).join('');
  }
  function renderDeployDetail() {
    const selected=state.deploySelected;
    if(!selected) return '<div class="empty-object"><h2>Select an artifact</h2><p>Browse the Stage or Production artifact tree. Stage reflects the current ACTIVE versions automatically.</p></div>';
    const row=deployArtifactList().find(item=>item.kind===selected.kind&&item.name===selected.name);
    if(!row) return '<div class="empty-object"><h2>Artifact is not present</h2><p>Refresh the environment inventory.</p></div>';
    const stageVersion=row.stageVersion||(state.deployEnvironment==='STAGE'?row.version:null);
    const prodVersion=row.productionVersion||(state.deployEnvironment==='PRODUCTION'?row.version:null);
    const conflict=vcStatus(selected.kind,selected.name);
    const canPromote=permissionAllows('deploy:production')&&state.deployEnvironment==='STAGE'&&!!stageVersion&&stageVersion!==prodVersion&&conflict==='clean';
    return `<div class="vc-detail-header"><div><div class="breadcrumbs">${esc(state.project)} <span>/</span> ${state.deployEnvironment} <span>/</span> ${esc(selected.kind)}</div><h2>${esc(selected.name)} ${vcBadge(selected.kind,selected.name)}</h2><p>Stage: <b>${esc(stageVersion||'Not committed')}</b> · Production: <b>${esc(prodVersion||'Not promoted')}</b></p></div><div class="toolbar-right">${canPromote?`<button class="primary" data-action="promote-production-artifact" data-kind="${esc(selected.kind)}" data-name="${esc(selected.name)}" data-version="${esc(stageVersion)}">Promote to Production</button>`:''}</div></div><div class="environment-artifact-summary"><div><small>SELECTED ENVIRONMENT</small><b>${esc(state.deployEnvironment)}</b></div><div><small>VERSION</small><b class="mono">${esc(row.version||'—')}</b></div><div><small>STAGE / PROD</small><b>${esc(stageVersion||'—')} / ${esc(prodVersion||'—')}</b></div><div><small>DEPENDENCY STATUS</small>${chip(conflict.toUpperCase(),conflict==='clean'?'success':'danger')}</div></div>${conflict==='dirty'||conflict==='blocked'?`<div class="notice-box warning">This artifact is not eligible for Production promotion until its dependency conflicts are resolved or acknowledged. Open Version Control for details.</div>`:state.deployEnvironment==='PRODUCTION'?'<div class="notice-box">Production contains the promoted immutable artifact version. Promoting source files does not copy database rows.</div>':'<div class="notice-box success">Stage is live. A successful commit or version activation is reflected automatically; no Stage deployment plan is required.</div>'}`;
  }
  function renderDeploy() {
    const rows=(state.deployments||[]).map(d=>`<tr><td class="mono">${esc(d.deploymentCode)}</td><td>${esc(d.targetEnvironment||'STAGE')}</td><td>${chip(d.status||'UNKNOWN',d.status==='SUCCEEDED'?'success':d.status==='FAILED'?'danger':'warning')}</td><td>${esc(d.targetVersion||'—')}</td><td>${esc(d.requestedAt||d.createdAt||'—')}</td><td><button class="tool-btn" data-action="verify-deployment" data-code="${esc(d.deploymentCode)}">Verify</button></td></tr>`).join('');
    const project=state.projectInfo||{};
    const graph=state.dependencyGraph||{};
    const canPromoteAll=permissionAllows('deploy:production')&&state.deployEnvironment==='STAGE'&&(graph.dirtyCount||0)===0&&(graph.blockedCount||0)===0;
    return `${pageHead('Stage / Production','Stage follows committed ACTIVE versions automatically. Production changes only through explicit promotion.',btn('Refresh','refresh-environments','secondary','refresh'))}<div class="environment-switcher"><button class="${state.deployEnvironment==='STAGE'?'active':''}" data-action="select-deploy-environment" data-environment="STAGE"><span class="env-label stage-label">● STAGE</span><small>Live active versions</small></button><button class="${state.deployEnvironment==='PRODUCTION'?'active':''}" data-action="select-deploy-environment" data-environment="PRODUCTION"><span class="env-label prod-label">● PRODUCTION</span><small>Explicitly promoted artifact set</small></button><span class="flex-spacer"></span>${state.deployEnvironment==='STAGE'&&permissionAllows('deploy:production')?`<button class="primary" data-action="promote-production-all" ${canPromoteAll?'':'disabled title="Resolve or acknowledge all conflicts first"'}>Promote entire Stage to Production</button>`:''}</div><div class="environment-cards compact"><section class="environment-card stage-env"><div class="environment-head"><div><span class="env-label stage-label">● STAGE</span><h2>Development</h2><p>${esc(state.project)} · ${esc(project.stageContext||'/stage/'+state.project)}</p></div><div class="env-actions">${btn('Open Stage','open-stage','secondary','eye')}</div></div><div class="env-stats"><div><small>ACTIVE ARTIFACTS</small><b>${artifacts.filter(a=>a.activeVersion).length}</b></div><div><small>UPDATE MODE</small><b class="success-text">Automatic</b></div><div><small>DATABASE</small><b>Stage schema</b></div></div></section><section class="environment-card prod-env"><div class="environment-head"><div><span class="env-label prod-label">● PRODUCTION</span><h2>Promoted release</h2><p>${esc(state.project)} · ${esc(project.prodContext||'—')}</p></div><div class="env-actions">${Number(project.prodPort||project.ProdPort||0)>0?btn('Open Production','open-prod','secondary','external'):'<button class="secondary" disabled title="Configure a Production port in Projects first.">Production port not configured</button>'}</div></div><div class="env-stats"><div><small>PROMOTED ARTIFACTS</small><b>${state.productionArtifacts?.length||0}</b></div><div><small>UPDATE MODE</small><b>Explicit promotion</b></div><div><small>DATABASE</small><b>Schema only</b></div></div></section></div><div class="vc-category-tabs deploy-category-tabs">${vcCategories.map(item=>`<button class="${state.deployCategory===item.id?'active':''}" data-action="select-deploy-category" data-category="${item.id}">${ico(item.icon,15)} ${item.label}</button>`).join('')}</div><div class="vc-workspace deploy-workspace"><aside class="vc-tree"><div class="vc-tree-head"><div><b>${esc(state.project)}</b><small>${state.deployEnvironment} ARTIFACTS</small></div><button type="button" class="icon-btn tiny" data-action="refresh-environments" aria-label="${esc(adminCopy('Refresh deployment artifacts', 'تازه‌سازی آثار استقرار'))}">${ico('refresh',13)}</button></div><div class="vc-tree-search"><input id="deploy-search" type="search" value="${esc(state.deploySearch||'')}" placeholder="Filter artifacts..."></div>${renderDeployTree()}<div class="vc-tree-footer">${chip(state.deployEnvironment==='STAGE'?'LIVE · AUTOMATIC':'PROMOTED · EXPLICIT',state.deployEnvironment==='STAGE'?'success':'info')}<small>${state.deployEnvironment==='STAGE'?'ACTIVE versions are served immediately.':'Production keeps its separately promoted version set.'}</small></div></aside><section class="vc-detail">${renderDeployDetail()}</section></div><section class="workbench-panel table-panel deploy-history"><div class="table-toolbar"><div><b>Deployment history</b><small>Historical Stage snapshots and integrity records. Stage serving no longer depends on these snapshots.</small></div>${btn('Refresh history','refresh-deployments','secondary','refresh')}</div><table class="data-table"><thead><tr><th>DEPLOYMENT</th><th>ENV</th><th>STATUS</th><th>VERSION</th><th>REQUESTED</th><th></th></tr></thead><tbody>${rows||'<tr><td colspan="6">No historical deployment snapshots.</td></tr>'}</tbody></table></section><div class="notice-box warning">Production promotion copies versioned application artifacts and applies approved database schema DDL to the Production database. It never copies table rows. Database scripts that cannot be identified as schema definitions are stored as artifacts but are not executed in Production.</div>`;
  }

  function renderFiles() {
    const path = state.filePath.join('/');
    const entries = Array.isArray(state.fileEntries) ? state.fileEntries : [];
    const selected = entries.find(item => item.path === state.selectedFile) || null;
    const writableFolder = path === 'writable' || path.startsWith('writable/');
    const canWrite = writableFolder && permissionAllows('files:write');
    const breadcrumbs = [
      `<button data-action="file-breadcrumb" data-index="-1">${esc(state.project || 'Project')}</button>`,
      ...state.filePath.map((segment, index) => `<span>›</span><button data-action="file-breadcrumb" data-index="${index}">${esc(segment)}</button>`)
    ].join('');
    const rows = entries.map(item => `
      <button class="file-item ${state.selectedFile===item.path?'selected':''}" data-action="file-select" data-path="${esc(item.path)}" data-type="${item.type}" title="${esc(item.path)}">
        <span class="file-item-icon ${item.type==='folder'?'folder-icon':'file-icon'}">${item.type==='folder'?ico('folder',26):ico('file',25)}</span>
        <span class="file-item-name">${esc(item.name)}</span>
        <small>${item.type==='folder'?'Folder':esc(item.size || humanFileSize(item.sizeBytes))}</small>
      </button>`).join('');
    const selectedDetails = renderFileDetails(selected);
    const actions = `${btn('Refresh','file-refresh','secondary','refresh')}${path===''?btn('Open writable/','file-open-writable','secondary','folder'):''}${canWrite?`${btn('New folder','file-new-folder','secondary','plus')}<button class="primary" data-action="file-upload">${ico('upload',14)} Upload file</button>`:''}`;
    return `${pageHead('File Explorer','Browse project files. All project content is read-only except the writable/ folder.',actions)}
      <div class="file-explorer-note">${ico('shield',14)} <span><b>Protected filesystem:</b> you can inspect project source and runtime files. Only <code>writable/</code> accepts uploads, folder creation, rename and delete. Symbolic links and paths outside this project are blocked.</span></div>
      ${state.fileError?`<div class="notice-box warning">${esc(state.fileError)}</div>`:''}
      <div class="file-manager live-file-manager">
        <div class="file-manager-toolbar">
          <div class="file-nav-buttons">
            <button class="icon-btn" data-action="file-back" title="Back" ${state.fileHistory.length?'':'disabled'}>${ico('back')}</button>
            <button class="icon-btn" data-action="file-forward" title="Forward" ${state.fileFuture.length?'':'disabled'}>${ico('forward')}</button>
            <button class="icon-btn" data-action="file-up" title="Parent folder" ${state.filePath.length?'':'disabled'}>${ico('up')}</button>
            <button class="icon-btn" data-action="file-refresh" title="Refresh">${ico('refresh')}</button>
          </div>
          <div class="file-address">${breadcrumbs}</div>
          <div class="file-layout-toggle" role="group" aria-label="${esc(adminCopy('File layout', 'چیدمان فایل‌ها'))}">
            <button type="button" class="icon-btn ${state.fileMode==='grid'?'active':''}" data-action="file-mode" data-mode="grid" aria-label="${esc(adminCopy('Grid view', 'نمای شبکه‌ای'))}" aria-pressed="${state.fileMode === 'grid'}">${ico('grid')}</button>
            <button type="button" class="icon-btn ${state.fileMode==='list'?'active':''}" data-action="file-mode" data-mode="list" aria-label="${esc(adminCopy('List view', 'نمای فهرست'))}" aria-pressed="${state.fileMode === 'list'}">${ico('list')}</button>
          </div>
          <input class="file-search" id="file-search" placeholder="Search this folder...">
        </div>
        <div class="file-manager-body">
          <div class="file-content">
            <div class="file-content-head"><b>${esc(path ? state.filePath.at(-1) : (state.project || 'Project root'))}</b><span>${entries.length} items · ${writableFolder?'Writable folder':'Read-only view'}</span></div>
            <div class="file-items ${state.fileMode==='list'?'as-list':''}" id="file-items">${state.fileLoading?'<div class="file-empty">Loading project files…</div>':rows||'<div class="file-empty">This folder is empty.</div>'}</div>
          </div>
          <aside class="file-info"><div class="file-info-head">DETAILS</div>${selectedDetails}</aside>
        </div>
        <div class="file-manager-status"><span>${esc(state.project || 'No project')} / ${esc(path || '')}</span><span>${canWrite?'READ / WRITE · writable/':'READ ONLY'} · ${entries.length} entries</span></div>
      </div>
      <input id="file-upload-input" type="file" multiple hidden>`;
  }

  function renderFileDetails(selected) {
    if (!selected) return `<div class="file-info-empty"><div>${ico('file',30)}</div><b>No item selected</b><span>Select a file or folder to inspect it.</span></div>`;
    return `<div class="file-info-icon">${ico(selected.type==='folder'?'folder':'file',34)}</div><h3>${esc(selected.name)}</h3><span>${selected.type==='folder'?'Folder':esc(selected.size || humanFileSize(selected.sizeBytes))}</span><div class="file-info-rule"></div><p class="mono">${esc(selected.path)}</p><p>${selected.canWrite?'Writable project area':'Read-only project content'}</p><p>Modified ${esc(selected.modifiedAt ? new Date(selected.modifiedAt).toLocaleString() : '—')}</p><div class="file-info-actions">${btn(selected.type==='folder'?'Open folder':'Preview','file-open-selected','secondary','eye')}${selected.type==='file'?btn('Download','file-download-selected','secondary','download'):''}${selected.canWrite?`${btn('Rename','file-rename-selected','secondary','edit')}${btn('Delete','file-delete-selected','danger','close')}`:''}</div>`;
  }

  function updateFileSelection(path) {
    state.selectedFile = path;
    $$('.file-item').forEach(item => item.classList.toggle('selected', item.dataset.path === path));
    const selected = state.fileEntries.find(item => item.path === path) || null;
    const details = $('#workspace-view .file-info');
    if (details) details.innerHTML = `<div class="file-info-head">DETAILS</div>${renderFileDetails(selected)}`;
  }

  function humanFileSize(bytes) {
    const size = Number(bytes || 0);
    if (size < 1024) return `${size} B`;
    if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
    return `${(size / (1024 * 1024)).toFixed(1)} MB`;
  }

  function currentFilePath() { return state.filePath.join('/'); }

  async function loadFileDirectory() {
    if (!state.project) {
      state.fileEntries = [];
      state.fileError = 'Select a project to browse its filesystem.';
      return;
    }
    state.fileLoading = true;
    state.fileError = '';
    try {
      const query = new URLSearchParams({path: currentFilePath()});
      const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/files?${query}`);
      state.fileEntries = Array.isArray(result.entries) ? result.entries : [];
      if (state.selectedFile && !state.fileEntries.some(item => item.path === state.selectedFile)) state.selectedFile = null;
    } catch (error) {
      state.fileEntries = [];
      state.fileError = error.message || 'Could not load this project folder.';
      throw error;
    } finally {
      state.fileLoading = false;
    }
  }

  function navigateFilePath(nextPath) {
    state.fileHistory.push([...state.filePath]);
    state.fileFuture = [];
    state.filePath = nextPath;
    state.selectedFile = null;
    loadFileDirectory().then(render).catch(() => render());
  }

  async function openFileItem(item) {
    if (!item) return;
    if (item.type === 'folder') {
      navigateFilePath(item.path.split('/').filter(Boolean));
      return;
    }
    state.selectedFile = item.path;
    render();
    try {
      const query = new URLSearchParams({path: item.path});
      const preview = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/files/content?${query}`);
      const ext = String(item.extension || '').toLowerCase();
      const content = String(preview.content || '');
      const language = ['html','htm','xml','svg'].includes(ext) ? 'HTML / XML'
        : ['js','mjs','cjs'].includes(ext) ? 'JavaScript'
        : ext==='css' ? 'CSS' : ext==='java' ? 'Java' : ext==='sql' ? 'SQL'
        : ext==='json' ? 'JSON' : 'Text';
      openModal(`${item.name} · ${language}`,
        `<div class="file-preview-meta">${chip('READ ONLY','info')} <span>${esc(item.path)} · ${esc(preview.sizeBytes)} bytes</span></div><pre class="file-preview">${esc(content)}</pre>`,
        `${btn('Close','close-modal','secondary')}<button class="primary" data-action="file-download-selected" data-path="${esc(item.path)}">${ico('download',14)} Download</button>`);
    } catch (error) {
      if (error.status === 415) {
        openModal(item.name, `<div class="file-preview-meta">${chip('BINARY FILE','info')} <span>${esc(item.path)}</span></div><p class="muted-note">This file cannot be shown as text. Download it to inspect it with the appropriate application.</p>`,
          `${btn('Close','close-modal','secondary')}<button class="primary" data-action="file-download-selected" data-path="${esc(item.path)}">${ico('download',14)} Download</button>`);
      } else {
        toast(`Preview failed: ${error.message}`,'error');
      }
    }
  }

  async function downloadProjectFile(relativePath) {
    const query = new URLSearchParams({path: relativePath});
    const response = await fetch(`/api/projects/${encodeURIComponent(state.project)}/files/download?${query}`, {credentials:'same-origin'});
    if (!response.ok) {
      let payload = null; try { payload = await response.json(); } catch (_) { }
      throw new Error(payload?.message || payload?.error || `Download failed (${response.status})`);
    }
    const blob = await response.blob();
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = relativePath.split('/').at(-1) || 'download';
    document.body.appendChild(anchor); anchor.click(); anchor.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1500);
  }

  function openNewProjectFolderDialog() {
    if (!(currentFilePath()==='writable' || currentFilePath().startsWith('writable/'))) return;
    openModal('Create folder', `<label>Folder name<input id="file-new-folder-name" maxlength="160" placeholder="product-images"></label><p class="muted-note">The new folder will be created beneath <code>${esc(currentFilePath())}</code>.</p>`,
      `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="file-create-folder">Create folder</button>`);
  }

  function openRenameProjectFileDialog() {
    const selected = state.fileEntries.find(item => item.path === state.selectedFile);
    if (!selected || !selected.canWrite) return;
    openModal('Rename entry', `<label>New name<input id="file-rename-name" maxlength="160" value="${esc(selected.name)}"></label>`,
      `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="file-rename-selected-confirm" data-path="${esc(selected.path)}">Rename</button>`);
  }

  function renderTemplates() {
    const selectedProject=projects.find(project=>project.code===state.project);
    const selectedName=selectedProject?.name || state.project || 'No project selected';
    const mode=state.templateMode || 'PRODUCTION';
    const selectedFile=state.templateFile?.name || 'No ZIP archive selected';
    return `${pageHead('Project Templates','Export a portable project skeleton from Stage or Production and recreate it on another Jali instance.',chip('PORTABLE ZIP','success'))}
      <div class="template-page">
        <section class="template-context-bar">
          <div class="template-context-icon">${ico('folder',18)}</div>
          <div class="template-context-copy"><small>ACTIVE SOURCE PROJECT</small><b>${esc(selectedName)}</b><span>${esc(state.project||'Select a project first')}</span></div>
          <span class="flex-spacer"></span>${chip(state.project?'PROJECT SELECTED':'NO PROJECT','info')}
        </section>
        <div class="template-workspace">
          <section class="template-card export-template-card">
            <div class="template-card-top"><div class="template-icon export-icon">${ico('download',22)}</div><span class="template-step-number">01 · EXPORT</span></div>
            <div class="template-card-heading"><div><h2>Export project skeleton</h2><p>Select which environment defines the exported application.</p></div><span class="template-status">ZIP ARCHIVE</span></div>
            <div class="template-mode-options">
              <label class="template-mode-option ${mode==='PRODUCTION'?'selected':''}">
                <input type="radio" name="template-export-mode" value="PRODUCTION" ${mode==='PRODUCTION'?'checked':''}>
                <span><b>Production</b><small>Export the artifacts currently published in Production, their required version history and the Production database schema.</small></span>
              </label>
              <label class="template-mode-option ${mode==='STAGE'?'selected':''}">
                <input type="radio" name="template-export-mode" value="STAGE" ${mode==='STAGE'?'checked':''}>
                <span><b>Stage</b><small>Export the Stage active artifacts, their version history and the Stage database schema. Unreleased work stays in Stage after import.</small></span>
              </label>
            </div>
            <div class="template-includes">
              <span>WHAT THE ARCHIVE CONTAINS</span>
              <div><i>✓</i> Pages, components, WebServices, Java modules and shared libraries</div>
              <div><i>✓</i> Artifact versions, commit messages, purposes and dependency pins</div>
              <div><i>✓</i> Database schemas, tables, procedures, views and functions (definitions only)</div>
              <div><i>✓</i> Root page and source environment metadata</div>
              <div class="template-exclusion"><i>${ico('shield',12)}</i> No DB rows, writable uploads, credentials, JDBC URLs, project config, keys, logs or backups</div>
            </div>
            <div class="template-card-actions">
              <button class="primary" data-action="template-export" ${!state.project?'disabled title="Select a project first"':''}>${ico('download',14)} Export ${mode==='PRODUCTION'?'Production':'Stage'} ZIP</button>
              <small>Production imports initialize both databases from the published schema. Stage imports initialize Stage only; Production remains empty and unpublished.</small>
            </div>
          </section>
          <section class="template-card import-template-card">
            <div class="template-card-top"><div class="template-icon import-icon">${ico('upload',22)}</div><span class="template-step-number">02 · IMPORT</span></div>
            <div class="template-card-heading"><div><h2>Import as a new project</h2><p>Create fresh Stage and Production databases and restore the selected project skeleton.</p></div><span class="template-status">SAFE CLONE</span></div>
            <div class="template-dropzone" aria-label="Choose a Jali template ZIP">
              <div class="template-drop-icon">${ico('archive',28)}</div>
              <b>${esc(selectedFile)}</b>
              <span>Jali project template · .zip · maximum 16 MiB</span>
              <input id="template-file-input" type="file" accept=".zip,application/zip,application/octet-stream" hidden>
              <button class="secondary" data-action="template-browse">Browse ZIP</button>
            </div>
            <div class="template-import-fields">
              <label>New project code<input id="template-project-code" type="text" maxlength="31" placeholder="NEW_PROJECT" value="${esc(state.templateProjectCode)}"></label>
              <label>New project name<input id="template-project-name" type="text" maxlength="120" placeholder="Project name" value="${esc(state.templateProjectName)}"></label>
              <label>Production port<input id="template-prod-port" type="number" min="1" max="65535" value="${esc(state.templateProdPort)}"></label>
              <label>Stage port<input id="template-stage-port" type="number" min="1" max="65535" value="${esc(state.templateStagePort)}"></label>
              <label>Production context<input id="template-prod-context" type="text" value="${esc(state.templateProdContext)}"></label>
              <label>Stage context<input id="template-stage-context" type="text" value="${esc(state.templateStageContext)}"></label>
              <label class="full">Root page<input id="template-root-page" type="text" value="${esc(state.templateRootPage)}"></label>
            </div>
            <div class="template-card-actions">
              <button class="primary" data-action="template-import" ${!state.templateFile?'disabled title="Choose a ZIP archive first"':''}>${ico('upload',14)} Validate and create project</button>
              <small>Import never overwrites an existing project. Database row data is never restored.</small>
            </div>
          </section>
        </div>
        <div class="template-safety-footer"><span class="template-safety-icon">${ico('shield',16)}</span><div><b>Portable by design</b><p>Jali recreates the project folder, version histories, active Stage artifacts and database object structure. The new project receives newly provisioned databases and clean project configuration. Passwords, JDBC connection details, tokens, private keys, environment values, server settings, database rows, writable files and backups are not copied. Review source code for any credentials that may have been hard-coded by a developer before sharing a template.</p></div></div>
      </div>`;
  }

  function newSecurityAuditState() {
    return {filters:{q:'',category:'',outcome:'',days:'30'}, events:[], cursor:'', loading:false,
      loadingEarlier:false, hasLoaded:false, error:'', retentionDays:0, saving:false, droppedEvents:0};
  }

  let securityAudit = newSecurityAuditState();

  function renderSecurityAudit() {
    const label = (english, persian) => esc(adminCopy(english,persian));
    const audit = securityAudit;
    const option = (value, selected, title) => `<option value="${esc(value)}"${selected===value?' selected':''}>${title}</option>`;
    const category = [
      ['',label('All categories','همهٔ گروه‌ها')], ['SECURITY',label('Security','امنیت')],
      ['DEPLOYMENT',label('Production promotion','انتشار در پروداکشن')]
    ].map(([value,title])=>option(value,audit.filters.category,title)).join('');
    const outcome = [
      ['',label('All outcomes','همهٔ نتایج')], ['SUCCESS',label('Success','موفق')],
      ['SUCCEEDED',label('Completed','تکمیل‌شده')], ['FAILED',label('Failed','ناموفق')],
      ['DENIED',label('Denied','رد دسترسی')], ['REJECTED',label('Rejected','ردشده')]
    ].map(([value,title])=>option(value,audit.filters.outcome,title)).join('');
    const days = ['7','30','90','365','3650'].map(value =>
      option(value,audit.filters.days,label(`${value} days`,`${Number(value).toLocaleString('fa')} روز`))).join('');
    const issue = audit.error ? `<p role="alert" class="notice-box warning">${esc(audit.error)}</p>` : '';
    const dropped = audit.droppedEvents > 0 ? `<p class="notice-box warning" role="status">${label(
      'The audit writer dropped events since startup. Recent history may be incomplete.',
      'از زمان راه‌اندازی، تعدادی رویداد ثبت نشده است. تاریخچهٔ اخیر ممکن است ناقص باشد.')}</p>` : '';
    const busy = audit.loading ? ' disabled' : '';
    const columns = [['Time','زمان'], ['Actor','انجام‌دهنده'], ['Action','اقدام'], ['Target','هدف'],
      ['Outcome','نتیجه'], ['Correlation ID','شناسهٔ پیگیری']].map(([en, fa])=>`<th scope="col">${label(en, fa)}</th>`).join('');
    const rows = audit.events.map(event => {
      const time = new Date(event.occurredAt);
      const shownTime = Number.isNaN(time.getTime()) ? '—' : time.toLocaleString(state.locale === 'fa' ? 'fa' : 'en', {dateStyle:'short',timeStyle:'medium'});
      const target = [event.projectCode, event.resourceType, event.resourceId].filter(Boolean).join(' · ');
      return `<tr><td><time datetime="${esc(event.occurredAt || '')}">${esc(shownTime)}</time></td>
        <td>${esc(event.actorName || (event.actorId == null ? '—' : String(event.actorId)))}</td>
        <td><span class="mono" dir="ltr">${esc(event.action)}</span></td><td dir="auto">${esc(target || '—')}</td>
        <td>${esc(event.outcome)}</td><td class="mono" dir="ltr">${esc(event.correlationId || '—')}</td></tr>`;
    }).join('');
    const status = audit.loading ? label('Loading security events…','در حال بارگیری رویدادهای امنیتی…') :
      audit.hasLoaded ? (audit.events.length ? label(`${audit.events.length} event(s)`, `${audit.events.length.toLocaleString('fa')} رویداد`) :
        label('No security events match these filters.','رویداد امنیتی مطابق این فیلترها یافت نشد.')) : '';
    return `${pageHead(adminCopy('Security Audit','ممیزی امنیتی'),adminCopy(
      'Review account, access, and Production changes. Diagnostic messages are in Server Logs.',
      'تغییرات حساب، دسترسی و پروداکشن را بررسی کنید. پیام‌های تشخیصی در گزارش‌های سرور هستند.'))}
      <section class="workbench-panel security-audit-panel" aria-labelledby="security-audit-history">
        <h2 id="security-audit-history" tabindex="-1">${label('Event history','تاریخچهٔ رویدادها')}</h2>
        <form id="security-audit-filter" class="security-audit-form">
          <label>${label('Search events','جستجوی رویدادها')}<input type="search" name="q" maxlength="80" value="${esc(audit.filters.q)}"
            placeholder="${label('Actor, action, target, or correlation ID','انجام‌دهنده، اقدام، هدف یا شناسه')}"${busy}></label>
          <label>${label('Category','گروه')}<select name="category"${busy}>${category}</select></label>
          <label>${label('Outcome','نتیجه')}<select name="outcome"${busy}>${outcome}</select></label>
          <label>${label('Time range','بازهٔ زمانی')}<select name="days"${busy}>${days}</select></label>
          <button type="submit" class="secondary"${busy}>${label('Apply filters','اعمال فیلترها')}</button>
        </form>
        ${issue}${dropped}<p id="security-audit-status" role="status">${status}</p>
        ${rows ? `<div class="security-audit-scroll" role="region" tabindex="0" aria-label="${label('Security events','رویدادهای امنیتی')}">
          <table class="data-table"><thead><tr>${columns}</tr></thead><tbody>${rows}</tbody></table></div>` : ''}
        ${audit.cursor || audit.loadingEarlier ? `<div class="security-audit-pages">
          <button type="button" class="secondary" data-security-audit-page="latest"${busy}>${label('Newest events','جدیدترین رویدادها')}</button>
          <button type="button" class="secondary" data-security-audit-page="older"${busy || (!audit.cursor?' disabled':'')}>${label('Older events','رویدادهای قدیمی‌تر')}</button></div>` : ''}
      </section>
      <section class="workbench-panel security-audit-panel" aria-labelledby="security-audit-retention-heading">
        <h2 id="security-audit-retention-heading">${label('Security audit retention','مدت نگهداری ممیزی امنیتی')}</h2>
        <p id="security-audit-retention-note">${label('Use 0 to keep all security events, or enter 30–3650 days. The policy removes older security records in batches. Production deployment history is kept separately.',
          'برای نگهداری همهٔ رویدادهای امنیتی ۰ یا برای مدت محدود ۳۰ تا ۳۶۵۰ روز وارد کنید. رویدادهای قدیمی به‌صورت دسته‌ای حذف می‌شوند. تاریخچهٔ پروداکشن جداگانه نگهداری می‌شود.')}</p>
        <form id="security-audit-retention" class="security-audit-form">
          <label>${label('Retention days','روزهای نگهداری')}<input aria-describedby="security-audit-retention-note" name="retentionDays" type="number" min="0" max="3650" step="1" required dir="ltr" value="${audit.retentionDays}"${audit.saving||!audit.hasLoaded?' disabled':''}></label>
          <button type="submit" class="secondary"${audit.saving||!audit.hasLoaded?' disabled':''}>${label('Save retention policy','ذخیرهٔ سیاست نگهداری')}</button>
        </form>
      </section>`;
  }

  async function loadSecurityAudit(older = false, focus = false) {
    const audit = securityAudit;
    if (!state.userInfo?.administrator || audit.loading || (older && !audit.cursor)) return;
    const params = new URLSearchParams(Object.entries(audit.filters).filter(([, value]) => value));
    if (older) params.set('before',audit.cursor);
    audit.loading = true;
    audit.error = '';
    if (state.view === 'security-audit') render();
    try {
      const response = await jaliApi(`/api/admin/security-audit?${params}`);
      if (securityAudit !== audit) return;
      audit.events = response.events || [];
      audit.cursor = response.nextCursor || '';
      audit.loadingEarlier = older;
      audit.retentionDays = Number(response.retentionDays || 0);
      audit.droppedEvents = Number(response.droppedEvents || 0);
      audit.hasLoaded = true;
    } catch (error) {
      audit.error = error.message || adminCopy('Could not read security audit history.','خواندن تاریخچهٔ ممیزی ممکن نبود.');
    } finally {
      audit.loading = false;
      if (securityAudit === audit && state.view === 'security-audit') {
        render();
        if (focus) $('#security-audit-history')?.focus();
      }
    }
  }

  async function saveSecurityAuditRetention(form) {
    const audit = securityAudit;
    if (!state.userInfo?.administrator || audit.saving || !audit.hasLoaded) return;
    const field = form.elements.retentionDays;
    const days = Number(field.value);
    if (days !== 0 && days < 30) {
      toast(adminCopy('Enter 0 or a retention period of at least 30 days.','۰ یا دست‌کم ۳۰ روز وارد کنید.'),'warning');
      field.focus();
      return;
    }
    if (days > 0 && (audit.retentionDays === 0 || days < audit.retentionDays) && !window.confirm(adminCopy(
      'Apply retention to existing security records? Older events can be permanently removed.',
      'سیاست نگهداری به رویدادهای موجود اعمال شود؟ رویدادهای قدیمی ممکن است به‌طور دائمی حذف شوند.'))) return;
    audit.saving = true;
    const saveButton = $('button[type="submit"]',form);
    saveButton.disabled = true;
    try {
      const response = await jaliApi('/api/admin/security-audit/retention', {method:'PUT',body:JSON.stringify({retentionDays:days})});
      if (securityAudit !== audit) return;
      audit.retentionDays = Number(response.retentionDays);
      toast(adminCopy('Security audit retention saved.','سیاست نگهداری ممیزی ذخیره شد.'),'success');
    } catch (error) {
      if (securityAudit === audit) toast(error.message,'error');
    } finally {
      audit.saving = false;
      if (saveButton.isConnected) saveButton.disabled = false;
    }
  }

  document.addEventListener('submit', event => {
    if (event.target.id === 'security-audit-filter') {
      event.preventDefault();
      if (securityAudit.loading) return;
      const values = new FormData(event.target);
      Object.keys(securityAudit.filters).forEach(key => { securityAudit.filters[key] = String(values.get(key) || '').trim(); });
      void loadSecurityAudit(false,true);
    } else if (event.target.id === 'security-audit-retention') {
      event.preventDefault();
      void saveSecurityAuditRetention(event.target);
    }
  });

  document.addEventListener('click', event => {
    const pageButton = event.target.closest('[data-security-audit-page]');
    if (pageButton) void loadSecurityAudit(pageButton.dataset.securityAuditPage === 'older',true);
  });

  function renderServerLogEntries() {
    const query=String(state.serverLogSearch||'').trim().toLowerCase();
    const level=state.serverLogSeverity||'ALL';
    const rows=(state.serverLogs||[]).filter(entry=>{
      if(level!=='ALL' && String(entry.severity||'INFO').toUpperCase()!==level) return false;
      if(!query) return true;
      const exception=entry.exception||{};
      return `${entry.logger||''} ${entry.sourceClass||''} ${entry.sourceMethod||''} ${entry.message||''} ${exception.type||''} ${exception.message||''} ${exception.stackTrace||''}`.toLowerCase().includes(query);
    });
    if(!rows.length) return `<div class="server-log-empty">${state.serverLogsError?esc(state.serverLogsError):'No server log entries match the current filters.'}</div>`;
    return rows.map((entry,index)=>{
      const severity=String(entry.severity||'INFO').toLowerCase();
      const source=entry.sourceClass ? `${entry.sourceClass}${entry.sourceMethod?' · '+entry.sourceMethod:''}` : (entry.logger||'Jali');
      const exception=entry.exception||{};
      return `<article class="server-log-entry severity-${esc(severity)}"><div class="server-log-main"><time>${esc(entry.displayTime||entry.timestamp||'')}</time><span class="server-log-level">${esc(String(entry.severity||'INFO').toUpperCase())}</span><b class="server-log-source" title="${esc(source)}">${esc(source)}</b><span class="server-log-message">${esc(entry.message||'')}</span>${exception.stackTrace?`<details class="server-log-exception"><summary>${esc(exception.type||'Exception')}${exception.message?': '+esc(exception.message):''}</summary><pre>${esc(exception.stackTrace)}</pre></details>`:''}</div><div class="server-log-meta"><span>${esc(entry.thread||'')}</span><span>${esc(entry.event||'')}</span></div></article>`;
    }).join('');
  }

  function renderServerLogs() {
    const healthy=state.serverLogsHealthy===null?null:!!state.serverLogsHealthy;
    return `${pageHead('Server Logs','Live Jali process log. Includes startup information, JUL logger entries, warnings, failures and exception stack traces.',`<button class="secondary" data-action="refresh-server-logs">${ico('refresh',14)} Refresh</button>`)}
      <section class="workbench-panel server-log-status-panel"><div class="server-log-status"><div><small>LOGGER</small><b>${healthy===null?'UNAVAILABLE':healthy?'HEALTHY':'WRITE ERROR'}</b></div><div><small>PENDING QUEUE</small><b>${Number(state.serverLogsQueueSize||0)}</b></div><div><small>ENTRIES LOADED</small><b>${(state.serverLogs||[]).length}</b></div><span class="flex-spacer"></span><span class="server-log-live-label">Refreshes every 2.5s</span></div><div class="notice-box warning" id="server-log-connection" role="status" ${state.serverLogsError ? '' : 'hidden'}>${esc(state.serverLogsError)}</div>${state.serverLogsLastWriteError?`<div class="notice-box warning" id="server-log-write-error">Logging write error: ${esc(state.serverLogsLastWriteError)}</div>`:''}</section>
      <section class="workbench-panel server-log-console"><div class="server-log-toolbar"><label>Severity<select id="server-log-severity"><option value="ALL" ${state.serverLogSeverity==='ALL'?'selected':''}>All levels</option>${['SEVERE','WARNING','INFO','FINE'].map(level=>`<option value="${level}" ${state.serverLogSeverity===level?'selected':''}>${level}</option>`).join('')}</select></label><label class="server-log-search">Filter log text<input id="server-log-search" type="search" value="${esc(state.serverLogSearch)}" placeholder="Logger, method, message or exception..."></label><span class="flex-spacer"></span><span id="server-log-updated">${state.serverLogsUpdatedAt ? `Updated ${esc(state.serverLogsUpdatedAt)}` : 'Waiting for first update'}</span></div><div class="server-log-feed" id="server-log-feed">${renderServerLogEntries()}</div></section>`;
  }

  async function exportProjectTemplate() {
    if(!state.project) throw new Error('Select a project before exporting a template.');
    const environment=state.templateMode==='STAGE'?'STAGE':'PRODUCTION';
    const response=await fetch(`/api/projects/${encodeURIComponent(state.project)}/templates/export?environment=${environment}`,{method:'GET',credentials:'same-origin',headers:{'Accept':'application/zip'}});
    if(!response.ok){let payload=null;try{payload=await response.json();}catch(_){}throw new Error(payload?.message||payload?.error||`Export failed (HTTP ${response.status}).`);}
    const blob=await response.blob();
    const disposition=response.headers.get('Content-Disposition')||'';
    const filename=disposition.match(/filename="?([^";]+)"?/i)?.[1]||`${state.project.toLowerCase()}-${environment.toLowerCase()}-template.zip`;
    const url=URL.createObjectURL(blob);
    const anchor=document.createElement('a');anchor.href=url;anchor.download=filename;document.body.appendChild(anchor);anchor.click();anchor.remove();setTimeout(()=>URL.revokeObjectURL(url),1000);
    toast(`${environment} project template exported (${(blob.size/1024/1024).toFixed(2)} MiB).`,'success');
  }

  async function importProjectTemplate() {
    if(!state.templateFile) throw new Error('Choose a Jali template ZIP first.');
    const value=id=>document.getElementById(id)?.value?.trim()||'';
    const fields={code:value('template-project-code'),name:value('template-project-name'),prodPort:value('template-prod-port'),stagePort:value('template-stage-port'),prodContext:value('template-prod-context'),stageContext:value('template-stage-context'),rootPage:value('template-root-page')||'Home'};
    if(!fields.code||!fields.name||!fields.prodPort||!fields.stagePort||!fields.prodContext||!fields.stageContext) throw new Error('Complete the project identity, both ports and both contexts.');
    if(!window.confirm(`Create ${fields.code} as a new project from this ZIP? Jali will create two new empty databases and restore only the schema and selected artifact versions. No existing project will be overwritten.`)) return;
    const query=new URLSearchParams(fields);
    const payload=await jaliApi(`/api/project-templates/import?${query}`, {
      method:'POST', headers:{'Content-Type':'application/zip'}, body:state.templateFile
    });
    const createdCode=payload?.project?.code||fields.code;
    state.templateFile=null;
    await switchWorkspaceProject(createdCode);
    state.view='templates';render();
    toast(payload?.message||`Project ${createdCode} imported successfully.`,'success');
  }

  function stopServerLogsPolling() {
    if(serverLogsPollTimer!==null){clearInterval(serverLogsPollTimer);serverLogsPollTimer=null;}
    serverLogsRequest?.abort();
    serverLogsRequest = null;
  }

  function startServerLogsPolling() {
    stopServerLogsPolling();
    if (state.view !== 'logs' || !state.userInfo?.administrator) return;
    serverLogsPollTimer=setInterval(()=>{if(state.view!=='logs')stopServerLogsPolling();else if(!document.hidden)loadServerLogs(true);},2500);
  }

  async function loadServerLogs(silent=false) {
    if (serverLogsRequest) return;
    const request = new AbortController();
    serverLogsRequest = request;
    const version = sessionVersion;
    try {
      const response=await jaliApi('/api/system/logs?limit=500', {signal:request.signal});
      if (version !== sessionVersion || request.signal.aborted) return;
      const entries=Array.isArray(response?.entries)?response.entries:[];
      serverLogsRenderPending ||= JSON.stringify(entries) !== JSON.stringify(state.serverLogs);
      state.serverLogs=entries;
      state.serverLogsHealthy=!!response?.loggingHealthy;
      state.serverLogsQueueSize=Number(response?.queueSize||0);
      state.serverLogsLastWriteError=response?.lastWriteError||'';
      state.serverLogsError='';
      state.serverLogsUpdatedAt = new Date().toLocaleTimeString();
    } catch(error) {
      if (version !== sessionVersion || request.signal.aborted) return;
      state.serverLogsError=error.message||'Could not load server logs.';
      if(!silent) toast(`Could not load server logs: ${state.serverLogsError}`,'error');
    } finally {
      if (serverLogsRequest === request) serverLogsRequest = null;
    }
    if(state.view==='logs'){
      const feed=$('#server-log-feed');if(feed&&serverLogsRenderPending&&!feed.contains(document.activeElement)){const nearBottom=feed.scrollHeight-feed.scrollTop-feed.clientHeight<60;const previousScroll=feed.scrollTop;feed.innerHTML=renderServerLogEntries();feed.scrollTop=nearBottom?feed.scrollHeight:previousScroll;serverLogsRenderPending=false;}
      const updated=$('#server-log-updated');if(updated&&state.serverLogsUpdatedAt)updated.textContent=`Updated ${state.serverLogsUpdatedAt}`;
      const connection=$('#server-log-connection');if(connection){connection.hidden=!state.serverLogsError;connection.textContent=state.serverLogsError;}
      const status=$('.server-log-status-panel .server-log-status');
      if(status){const blocks=status.querySelectorAll('div b');if(blocks[0])blocks[0].textContent=state.serverLogsHealthy===null?'UNAVAILABLE':state.serverLogsHealthy?'HEALTHY':'WRITE ERROR';if(blocks[1])blocks[1].textContent=String(state.serverLogsQueueSize);if(blocks[2])blocks[2].textContent=String(state.serverLogs.length);}
      const errorBox=$('#server-log-write-error');
      if(state.serverLogsLastWriteError && !errorBox){const panel=$('.server-log-status-panel');if(panel)panel.insertAdjacentHTML('beforeend',`<div class="notice-box warning" id="server-log-write-error">Logging write error: ${esc(state.serverLogsLastWriteError)}</div>`);}
      else if(state.serverLogsLastWriteError && errorBox)errorBox.textContent=`Logging write error: ${state.serverLogsLastWriteError}`;
      else if(!state.serverLogsLastWriteError&&errorBox)errorBox.remove();
    }
    return state.serverLogs;
  }

  const DOC_GUIDE_URL = {
    en: '/assets/docs/jali-ecosystem.en.md',
    fa: '/assets/docs/jali-ecosystem.fa.md'
  };

  function docsSlug(value) {
    return String(value || '').toLowerCase().replace(/[^\p{L}\p{N}\s-]/gu, '').trim().replace(/\s+/g, '-').replace(/-+/g, '-');
  }

  function inlineMarkdown(value) {
    let html = esc(value);
    html = html.replace(/`([^`]+)`/g, '<code>$1</code>');
    html = html.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
    html = html.replace(/\*([^*]+)\*/g, '<em>$1</em>');
    html = html.replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, '<a href="$2" target="_blank" rel="noopener noreferrer">$1</a>');
    return html;
  }

  function markdownTableCells(line) {
    return String(line || '').trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map(cell => cell.trim());
  }

  function markdownToHtml(markdown) {
    const lines = String(markdown || '').replace(/\r/g, '').split('\n');
    const out = [];
    let listType = null;
    let inCode = false;
    let codeLines = [];
    let inQuote = false;
    let headingCount = new Map();
    const closeList = () => { if (listType) { out.push(listType === 'ol' ? '</ol>' : '</ul>'); listType = null; } };
    const closeQuote = () => { if (inQuote) { out.push('</blockquote>'); inQuote = false; } };
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      if (/^\s*```/.test(line)) {
        closeList(); closeQuote();
        if (inCode) { out.push(`<pre><code>${esc(codeLines.join('\n'))}</code></pre>`); codeLines = []; inCode = false; }
        else inCode = true;
        continue;
      }
      if (inCode) { codeLines.push(line); continue; }
      if (!line.trim()) { closeList(); closeQuote(); continue; }
      const heading = line.match(/^(#{1,4})\s+(.+)$/);
      if (heading) {
        closeList(); closeQuote();
        const level = heading[1].length;
        const title = heading[2].replace(/\s+#+\s*$/, '');
        const baseId = `doc-${docsSlug(title) || 'section'}`;
        const occurrence = (headingCount.get(baseId) || 0) + 1;
        headingCount.set(baseId, occurrence);
        out.push(`<h${level} id="${esc(occurrence === 1 ? baseId : `${baseId}-${occurrence}`)}">${inlineMarkdown(title)}</h${level}>`);
        continue;
      }
      // GitHub-style Markdown tables are common in the helper references.
      if (line.includes('|') && i + 1 < lines.length && /^\s*\|?\s*:?-{3,}/.test(lines[i + 1]) && lines[i + 1].includes('|')) {
        closeList(); closeQuote();
        const headers = markdownTableCells(line);
        i += 1; // skip the --- alignment row
        const rows = [];
        while (i + 1 < lines.length && lines[i + 1].includes('|') && lines[i + 1].trim()) {
          rows.push(markdownTableCells(lines[++i]));
        }
        out.push(`<div class="markdown-table-wrap"><table class="markdown-table"><thead><tr>${headers.map(cell=>`<th>${inlineMarkdown(cell)}</th>`).join('')}</tr></thead><tbody>${rows.map(row=>`<tr>${headers.map((_,index)=>`<td>${inlineMarkdown(row[index] || '')}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`);
        continue;
      }
      if (/^>\s?/.test(line)) {
        closeList();
        if (!inQuote) { out.push('<blockquote>'); inQuote = true; }
        out.push(`<p>${inlineMarkdown(line.replace(/^>\s?/, ''))}</p>`);
        continue;
      }
      const unordered = line.match(/^\s*[-*+]\s+(.+)$/);
      const ordered = line.match(/^\s*\d+[.)]\s+(.+)$/);
      if (unordered || ordered) {
        closeQuote();
        const type = ordered ? 'ol' : 'ul';
        if (listType !== type) { closeList(); out.push(type === 'ol' ? '<ol>' : '<ul>'); listType = type; }
        out.push(`<li>${inlineMarkdown((unordered || ordered)[1])}</li>`);
        continue;
      }
      closeList(); closeQuote();
      if (/^---+$/.test(line.trim())) { out.push('<hr>'); continue; }
      out.push(`<p>${inlineMarkdown(line)}</p>`);
    }
    closeList(); closeQuote();
    if (inCode) out.push(`<pre><code>${esc(codeLines.join('\n'))}</code></pre>`);
    return out.join('\n');
  }

  async function loadEcosystemGuide(force = false) {
    const locale = state.locale === 'fa' ? 'fa' : 'en';
    if (!force && state.ecosystemMarkdown && state.ecosystemMarkdownLocale === locale) return state.ecosystemMarkdown;
    const response = await fetch(DOC_GUIDE_URL[locale], { credentials: 'same-origin', headers: { Accept: 'text/markdown, text/plain' } });
    if (!response.ok) throw new Error(`Could not load the Jali handbook (HTTP ${response.status}).`);
    state.ecosystemMarkdown = await response.text();
    state.ecosystemMarkdownLocale = locale;
    return state.ecosystemMarkdown;
  }

  async function mapWithLimit(items, limit, worker) {
    const input = Array.from(items || []);
    const results = new Array(input.length);
    let next = 0;
    const runners = Array.from({ length: Math.min(Math.max(1, limit), input.length) }, async () => {
      while (true) {
        const index = next++;
        if (index >= input.length) break;
        try { results[index] = await worker(input[index], index); }
        catch (error) { results[index] = { __error: error?.message || String(error) }; }
      }
    });
    await Promise.all(runners);
    return results;
  }

  function artifactDocumentationCategory(kind) {
    if (kind === 'page') return 'Pages';
    if (kind === 'component') return 'Components';
    if (['table','procedure','view','function','database-script'].includes(kind)) return 'Database objects';
    if (kind === 'ws.easy') return 'Easy Web Services';
    if (kind === 'ws.java') return 'Java Modules';
    if (['ws.package','shared.js','shared.css'].includes(kind)) return 'Libraries';
    return 'Other';
  }

  function normalizeDbObjectKind(kind) {
    const value = String(kind || '').toUpperCase();
    if (value.includes('TABLE')) return 'table';
    if (value.includes('VIEW')) return 'view';
    if (value.includes('PROCEDURE')) return 'procedure';
    if (value.includes('FUNCTION')) return 'function';
    return 'other';
  }

  async function fetchAllArtifactIndex(projectCode) {
    const all = [];
    const limit = 200;
    let offset = 0;
    while (true) {
      const result = await jaliApi(`/api/projects/${encodeURIComponent(projectCode)}/vc/artifacts?limit=${limit}&offset=${offset}`);
      const batch = Array.isArray(result?.artifacts) ? result.artifacts : [];
      all.push(...batch);
      if (!result?.hasMore || batch.length === 0) break;
      offset += batch.length;
      if (offset > 100000) throw new Error('Artifact listing exceeded the supported pagination limit.');
    }
    return all;
  }

  async function fetchVersionDocumentation(artifact, projectCode = state.project) {
    const base = `/api/projects/${encodeURIComponent(projectCode)}/vc/artifacts/${encodeURIComponent(artifact.kind)}/${encodeURIComponent(artifact.name)}/versions`;
    const all = [];
    const limit = 200;
    let offset = 0;
    while (true) {
      const result = await jaliApi(`${base}?limit=${limit}&offset=${offset}`);
      const batch = Array.isArray(result?.versions) ? result.versions : [];
      all.push(...batch);
      if (!result?.hasMore || batch.length === 0) break;
      offset += batch.length;
      if (offset > 1000000) throw new Error(`Version history for ${artifact.name} exceeded the supported pagination limit.`);
    }
    return all;
  }

  async function fetchProjectDatabaseDocumentation(projectCode, environment = 'STAGE') {
    const env = String(environment || 'STAGE').toUpperCase();
    const result = await jaliApi(`/api/projects/${encodeURIComponent(projectCode)}/database/${env}/schemas`);
    const schemaRows = result?.schemas || [];
    const schemas = await Promise.all(schemaRows.map(async schema => {
      const name = readField(schema,'SchemaName','name');
      const objectsResult = await jaliApi(`/api/projects/${encodeURIComponent(projectCode)}/database/${env}/objects?schema=${encodeURIComponent(name)}&type=ALL`);
      const items = (objectsResult?.objects || []).map(obj => {
        const type = String(readField(obj,'ObjectType','type') || '').toUpperCase();
        const kind = type === 'TABLE' ? 'table' : type === 'VIEW' ? 'view' : type === 'PROCEDURE' ? 'procedure' : type.includes('FUNCTION') ? 'function' : 'other';
        return [kind, readField(obj,'ObjectName','name'), readField(obj,'ObjectType','type')];
      });
      return { name, items };
    }));
    return { databaseName: String(result?.databaseName || '').trim(), schemas };
  }

  async function fetchDatabaseObjectDocumentation(object, projectCode = state.project, environment = 'STAGE') {
    const env = String(environment || 'STAGE').toUpperCase();
    const base = `/api/projects/${encodeURIComponent(projectCode)}/database/${env}/objects/${encodeURIComponent(object.schema)}/${encodeURIComponent(object.name)}`;
    const detail = { ...object, columns: [], definition: '' };
    if (object.kind === 'table' || object.kind === 'view') {
      try {
        const columns = await jaliApi(`${base}/columns`);
        detail.columns = columns?.columns || [];
      } catch (error) { detail.columnsError = error.message; }
    }
    if (['procedure','view','function'].includes(object.kind)) {
      try {
        const definition = await jaliApi(`${base}/definition`);
        detail.definition = definition?.definition || '';
        detail.definitionAvailable = definition?.definitionAvailable !== false;
      } catch (error) { detail.definitionError = error.message; }
    }
    return detail;
  }

  async function loadProjectDocumentation(force = false) {
    if (!state.project) {
      state.projectDocs = null;
      state.projectDocsProject = '';
      return null;
    }
    if (!force && state.projectDocs && state.projectDocsProject === state.project) return state.projectDocs;
    const projectCode = state.project;
    state.projectDocsLoading = true;
    state.projectDocsError = '';
    try {
      const [artifactResult, databaseResult] = await Promise.allSettled([
        fetchAllArtifactIndex(projectCode),
        fetchProjectDatabaseDocumentation(projectCode, 'STAGE')
      ]);
      if (artifactResult.status === 'rejected') throw artifactResult.reason;
      if (state.project !== projectCode) return null;
      const artifactRows = artifactResult.value;
      const databaseMetadata = databaseResult.status === 'fulfilled'
        ? databaseResult.value
        : { databaseName:'', schemas:[], error:databaseResult.reason?.message || 'Database metadata is not available to this account.' };
      const versionRows = await mapWithLimit(artifactRows, 6, async artifact => ({
        kind: artifact.kind,
        name: artifact.name,
        activeVersion: artifact.activeVersion,
        versions: await fetchVersionDocumentation(artifact, projectCode)
      }));
      const artifactDocs = versionRows.filter(item => item && !item.__error);
      const objects = (databaseMetadata.schemas || []).flatMap(schema => (schema.items || []).map(item => ({
        schema: schema.name,
        kind: item[0] || normalizeDbObjectKind(item[2]),
        name: item[1],
        sourceType: item[2] || item[0]
      }))).filter(item => item.name && item.kind !== 'other');
      const objectDocs = await mapWithLimit(objects, 8, object => fetchDatabaseObjectDocumentation(object, projectCode, 'STAGE'));
      if (state.project !== projectCode) return null;
      const dbObjectMap = {};
      objectDocs.filter(item => item && !item.__error).forEach(item => {
        dbObjectMap[`${item.schema}.${item.name}`.toLowerCase()] = item;
      });
      state.projectDocs = {
        project: projectCode,
        projectInfo: state.projectInfo || projects.find(item => item.code === projectCode) || {},
        databaseName: databaseMetadata.databaseName || '',
        schemas: databaseMetadata.schemas || [],
        objects: objectDocs.filter(item => item && !item.__error),
        objectMap: dbObjectMap,
        artifacts: artifactDocs,
        artifactCount: artifactRows.length,
        databaseError: databaseMetadata.error || '',
        omittedArtifactHistories: versionRows.filter(item => item?.__error).length,
        updatedAt: new Date().toISOString()
      };
      state.projectDocsProject = projectCode;
      return state.projectDocs;
    } catch (error) {
      state.projectDocsError = error?.message || 'Project documentation could not be generated.';
      state.projectDocs = null;
      throw error;
    } finally {
      state.projectDocsLoading = false;
    }
  }

  function docsVersionValue(version, ...fields) {
    return readField(version, ...fields);
  }

  function renderProjectDocumentation() {
    const doc = state.projectDocs;
    if (state.projectDocsLoading) return `<div class="docs-state-card"><div class="loading-spinner"></div><h2>Building project documentation</h2><p>Reading Stage schema metadata and version histories. This includes every visible artifact's commit message, author, purpose and pinned dependencies.</p></div>`;
    if (state.projectDocsError && !doc) return `<div class="docs-state-card error"><h2>Project documentation could not be generated</h2><p>${esc(state.projectDocsError)}</p><button class="primary" data-action="refresh-project-docs">Retry</button></div>`;
    if (!doc) return `<div class="docs-state-card"><h2>No project selected</h2><p>Select a project to generate its database structure and complete artifact commit history.</p><button class="primary" data-view="projects">Open Projects</button></div>`;
    const info = doc.projectInfo || {};
    const get = (...names) => readField(info, ...names) ?? '—';
    const artifactsHtml = doc.artifacts.map(artifact => {
      const versions = [...(artifact.versions || [])].sort((a,b) => String(docsVersionValue(b,'createdAt','CreatedAt')||'').localeCompare(String(docsVersionValue(a,'createdAt','CreatedAt')||'')));
      const currentVersion = artifact.activeVersion || versions.find(v => v.active)?.version || '—';
      if (!versions.length) return '';
      return `<article class="project-doc-artifact doc-searchable" data-doc-search="${esc([artifact.kind,artifact.name,...versions.flatMap(v=>[docsVersionValue(v,'message','Message'),docsVersionValue(v,'purpose','Purpose'),docsVersionValue(v,'authorName','AuthorName'),docsVersionValue(v,'version','Version')])].join(' ').toLowerCase())}">
        <div class="project-doc-artifact-head"><div><span class="eyebrow">${esc(artifactDocumentationCategory(artifact.kind))}</span><h3>${esc(artifact.name)}</h3><small>${esc(artifact.kind)} · ${versions.length} commit(s)</small></div><div class="project-doc-active">ACTIVE IN STAGE <b>${esc(currentVersion)}</b></div></div>
        <div class="project-doc-versions">${versions.map(version => {
          const ver = docsVersionValue(version,'version','Version') || '—';
          const message = docsVersionValue(version,'message','Message') || '(no commit message recorded)';
          const purpose = docsVersionValue(version,'purpose','Purpose') || '(no purpose recorded)';
          const author = docsVersionValue(version,'authorName','AuthorName') || docsVersionValue(version,'authorId','AuthorId') || 'Unknown';
          const created = docsVersionValue(version,'createdAt','CreatedAt') || '—';
          const parent = docsVersionValue(version,'parentVersion','ParentVersion') || '—';
          const deps = docsVersionValue(version,'dependencies','Dependencies') || [];
          return `<div class="project-doc-version"><div class="project-doc-version-top"><b>${esc(ver)}</b>${ver===currentVersion?chip('ACTIVE','success'):chip('HISTORY','muted')}<span>${esc(author)} · ${esc(created)}</span></div><p><strong>Commit:</strong> ${esc(message)}</p><p><strong>Purpose:</strong> ${esc(purpose)}</p><small>Parent: <code>${esc(parent)}</code></small>${deps.length?`<div class="project-doc-dependencies"><b>Pinned dependencies</b>${deps.map(dep=>`<span><code>${esc(readField(dep,'kind','Kind')||'artifact')}/${esc(readField(dep,'name','Name')||'')}</code> · ${esc(readField(dep,'version','Version')||'')}</span>`).join('')}</div>`:''}</div>`;
        }).join('')}</div>
      </article>`;
    }).join('');
    const schemaHtml = doc.schemas.map(schema => {
      const items = (schema.items || []).map(item => {
        const [kind,name,sourceType] = item;
        const object = doc.objectMap[`${schema.name}.${name}`.toLowerCase()] || {};
        const columns = object.columns || [];
        return `<div class="project-doc-db-object doc-searchable" data-doc-search="${esc(`${schema.name} ${name} ${kind} ${sourceType} ${columns.map(c=>[readField(c,'ColumnName'),readField(c,'DataType')].join(' ')).join(' ')}`.toLowerCase())}"><div class="project-doc-db-object-head"><b>${esc(name)}</b><span>${esc(kind)}</span></div>${columns.length?`<div class="project-doc-columns"><table class="data-table"><thead><tr><th>#</th><th>Column</th><th>Type / Size</th><th>Nullable</th><th>Identity</th><th>Primary key</th><th>Computed</th><th>Default</th></tr></thead><tbody>${columns.map(column=>`<tr><td>${esc(readField(column,'OrdinalPosition')??'')}</td><td><code>${esc(readField(column,'ColumnName')||'')}</code></td><td>${esc(readField(column,'DataType')||'')}${readField(column,'MaxLengthBytes')!=null?`(${esc(readField(column,'MaxLengthBytes'))} bytes)`:''}${['decimal','numeric'].includes(String(readField(column,'DataType')||'').toLowerCase())?` · ${esc(readField(column,'NumericPrecision')??'')},${esc(readField(column,'NumericScale')??'')}`:''}</td><td>${['true','1'].includes(String(readField(column,'IsNullable')).toLowerCase())?'YES':'NO'}</td><td>${['true','1'].includes(String(readField(column,'IsIdentity')).toLowerCase())?'YES':'NO'}</td><td>${['true','1'].includes(String(readField(column,'IsPrimaryKey')).toLowerCase())?'YES':'NO'}</td><td>${['true','1'].includes(String(readField(column,'IsComputed')).toLowerCase())?'YES':'NO'}</td><td><code>${esc(readField(column,'DefaultDefinition')||'—')}</code></td></tr>`).join('')}</tbody></table></div>`:''}${object.definition?`<details class="project-doc-definition"><summary>View current Stage definition</summary><pre><code>${esc(object.definition)}</code></pre></details>`:''}${object.columnsError||object.definitionError?`<small class="muted-note">Some metadata was not available: ${esc(object.columnsError||object.definitionError)}</small>`:''}</div>`;
      }).join('');
      return `<section class="project-doc-schema doc-searchable" data-doc-search="${esc(`${schema.name} ${(schema.items||[]).flatMap(x=>x.slice(0,2)).join(' ')}`.toLowerCase())}"><div class="project-doc-schema-head"><h3>${ico('database',16)} ${esc(schema.name)}</h3><small>${(schema.items||[]).length} object(s)</small></div>${items || '<p class="muted-note">No objects were returned for this schema.</p>'}</section>`;
    }).join('');
    const relations = [];
    doc.artifacts.forEach(artifact => (artifact.versions || []).forEach(version => {
      const fromVersion = docsVersionValue(version,'version','Version') || '—';
      const deps = docsVersionValue(version,'dependencies','Dependencies') || [];
      deps.forEach(dep => relations.push(`<li><code>${esc(artifact.kind)}/${esc(artifact.name)}@${esc(fromVersion)}</code> → <code>${esc(readField(dep,'kind','Kind')||'')}/${esc(readField(dep,'name','Name')||'')}@${esc(readField(dep,'version','Version')||'')}</code></li>`));
    }));
    const contextPath = get('stageContext','StageContext') || '—';
    const prodContext = get('prodContext','ProdContext') || '—';
    return `<div id="project-doc-overview" class="project-doc-overview doc-searchable" data-doc-search="${esc(`${state.project} ${get('name','Name')} ${doc.databaseName} ${contextPath} ${prodContext} ${get('rootPage','RootPage')}`.toLowerCase())}">
      <div class="project-doc-overview-grid"><div><small>PROJECT</small><b>${esc(state.project)}</b></div><div><small>NAME</small><b>${esc(get('name','Name'))}</b></div><div><small>STAGE DATABASE</small><b>${esc(doc.databaseName || `stage_${state.project}DB`)}</b></div><div><small>ROOT PAGE</small><b>${esc(get('rootPage','RootPage'))}</b></div></div>
      <div class="project-doc-context-grid"><div><small>STAGE CONTEXT</small><code>${esc(contextPath)}</code></div><div><small>PRODUCTION CONTEXT</small><code>${esc(prodContext)}</code></div></div>
      <div class="docs-source-note">Generated from Stage database metadata and all artifact-version records available to the signed-in user. Generated at ${esc(doc.updatedAt)}. Historical commits remain visible even when they are not ACTIVE.</div>
    </div>
    <section id="project-doc-database" class="project-doc-section"><div class="project-doc-section-head"><h2>Database structure</h2><span>${doc.objects.length} object(s) · ${doc.schemas.length} schema(s)</span></div>${schemaHtml || `<div class="docs-state-card">${doc.databaseError ? `Database metadata unavailable: ${esc(doc.databaseError)}` : 'No schema metadata was returned for the Stage database.'}</div>`}</section>
    <section id="project-doc-artifacts" class="project-doc-section"><div class="project-doc-section-head"><h2>Artifact history and purpose</h2><span>${doc.artifacts.length} / ${doc.artifactCount || doc.artifacts.length} versioned artifact(s)${doc.omittedArtifactHistories?` · ${doc.omittedArtifactHistories} history load error(s)`:''}</span></div>${artifactsHtml || '<div class="docs-state-card">No versioned artifact metadata was returned for this project.</div>'}</section>
    <section id="project-doc-relations" class="project-doc-section"><div class="project-doc-section-head"><h2>Recorded dependencies and relations</h2><span>${relations.length} relationship(s)</span></div>${relations.length?`<ul class="project-doc-relations">${relations.join('')}</ul>`:'<div class="docs-state-card">No pinned artifact dependencies are recorded in the visible version histories.</div>'}</section>`;
  }

  function searchDocumentation(query) {
    const q = String(query || '').trim().toLowerCase();
    if (!q) return [];
    const results = [];
    const markdown = String(state.ecosystemMarkdown || '').split('\n');
    markdown.forEach((line,index) => {
      if (line.toLowerCase().includes(q)) {
        const title = line.replace(/^#+\s*/, '').replace(/^[-*+]\s*/, '').slice(0,160);
        results.push({ category:'Documentation', title:title || `Handbook line ${index+1}`, detail:`Jali Ecosystem handbook · line ${index+1}`, action:'docs-ecosystem', snippet:line.slice(0,240) });
      }
    });
    const project = state.projectDocs;
    if (project) {
      project.artifacts.forEach(artifact => (artifact.versions || []).forEach(version => {
        const message = docsVersionValue(version,'message','Message') || '';
        const purpose = docsVersionValue(version,'purpose','Purpose') || '';
        const author = docsVersionValue(version,'authorName','AuthorName') || '';
        if (`${artifact.kind} ${artifact.name} ${message} ${purpose} ${author}`.toLowerCase().includes(q)) {
          results.push({category:'Documentation',title:`${artifact.name} · ${docsVersionValue(version,'version','Version')||''}`,detail:`${artifact.kind} · ${message}`,action:'docs-project',snippet:purpose});
        }
      }));
      project.objects.forEach(object => {
        const columns = object.columns || [];
        const hit = `${object.schema} ${object.name} ${object.kind} ${object.definition||''} ${columns.map(c=>`${readField(c,'ColumnName')} ${readField(c,'DataType')}`).join(' ')}`.toLowerCase();
        if (hit.includes(q)) results.push({category:'Database objects',title:`${object.schema}.${object.name}`,detail:`${object.kind} · Stage schema`,action:'database',kind:object.kind,name:object.name,schema:object.schema,object,snippet:columns.map(c=>readField(c,'ColumnName')).join(', ')});
      });
    }
    return results.slice(0,120);
  }

  function renderDocsSearchResults(query) {
    const results = searchDocumentation(query);
    if (!String(query || '').trim()) return '';
    return `<div class="docs-search-results"><div class="docs-search-results-head"><b>${results.length} documentation match(es)</b><button class="tool-btn" data-action="clear-docs-search">Clear search</button></div>${results.map((item,index)=>`<button class="docs-search-result" data-action="docs-search-open" data-index="${index}"><span class="search-result-type">${esc(item.category)}</span><b>${esc(item.title)}</b><small>${esc(item.detail||'')}</small><p>${esc(item.snippet||'')}</p></button>`).join('')||'<p class="muted-note">No documentation matches.</p>'}</div>`;
  }

  function updateDocsSearchPanel() {
    const workspace = $('.docs-workspace');
    const toolbar = $('.docs-toolbar');
    if (!workspace || !toolbar) return;
    let panel = $('.docs-search-results');
    const query = String(state.docsSearch || '').trim();
    if (!query) { panel?.remove(); return; }
    const html = renderDocsSearchResults(query);
    if (panel) panel.outerHTML = html;
    else workspace.insertAdjacentHTML('beforebegin', html);
  }

  function updateWorkspaceSearchPanel() {
    const root = $('#workspace-search-results');
    const summary = $('#workspace-search-summary');
    if (!root || !summary) return;
    const results = (state.workspaceResults || []).filter(result => state.searchFilter === 'All' || result.category === state.searchFilter);
    summary.innerHTML = `${state.searchLoading ? '<span class="search-loading">Searching current project…</span>' : state.workspaceSearch.trim().length >= 2 ? `${results.length} result(s)${state.searchTruncated?' · some source files were omitted from this search':''}` : 'Enter at least two characters to search the selected project.'}<span class="flex-spacer"></span>${state.project?`<span>PROJECT <b>${esc(state.project)}</b></span>`:'<span>No project selected</span>'}`;
    root.innerHTML = state.searchLoading && !results.length
      ? '<div class="docs-state-card"><div class="loading-spinner"></div><p>Searching project metadata and source files…</p></div>'
      : results.map((result,index)=>`<button class="workspace-search-result" data-action="search-open-result" data-index="${index}"><span class="search-result-icon">${ico(result.icon||'file',16)}</span><span class="search-result-main"><b>${esc(result.title)}</b><small>${esc(result.detail||'')}</small>${result.snippet?`<p>${esc(result.snippet)}</p>`:''}</span><span class="search-result-type">${esc(result.category)}</span>${ico('chevron',13)}</button>`).join('') || (!state.searchLoading && state.workspaceSearch.trim().length>=2 ? '<div class="docs-state-card">No matches were found in the accessible project workspace.</div>' : '');
  }

  function renderDocs() {
    const mode = state.docsMode === 'project' ? 'project' : 'ecosystem';
    const guide = state.ecosystemMarkdown || '';
    const headingIds = new Map();
    const headings = [...guide.matchAll(/^(#{1,3})\s+(.+)$/gm)].map(match=>{
      const base = `doc-${docsSlug(match[2]) || 'section'}`;
      const occurrence = (headingIds.get(base) || 0) + 1;
      headingIds.set(base, occurrence);
      return { title:match[2], id:occurrence === 1 ? base : `${base}-${occurrence}`, level:match[1].length };
    });
    const query = String(state.docsSearch || '').trim();
    const searchResults = query ? searchDocumentation(query) : [];
    const article = mode === 'project'
      ? renderProjectDocumentation()
      : guide ? `<div class="ecosystem-guide-article">${markdownToHtml(guide)}</div>` : `<div class="docs-state-card"><h2>Jali Ecosystem handbook</h2><p>${state.docsLoading?'Loading the developer handbook…':'The handbook has not been loaded.'}</p><button class="primary" data-action="refresh-docs">Load handbook</button></div>`;
    const navigation = mode === 'project'
      ? `<div class="docs-category">PROJECT DOCUMENTATION</div><button class="docs-nav-item active" data-action="docs-section" data-id="overview">Project overview</button><button class="docs-nav-item" data-action="docs-section" data-id="database">Database structures</button><button class="docs-nav-item" data-action="docs-section" data-id="artifacts">Artifact commit history</button><button class="docs-nav-item" data-action="docs-section" data-id="relations">Dependencies and relations</button><div class="docs-nav-note">Generated from Stage metadata and version history. Access follows your project permissions.</div>`
      : `<div class="docs-category">JALI ECOSYSTEM</div>${headings.map(h=>`<a class="docs-nav-item docs-toc-item level-${h.level}" href="#${esc(h.id)}">${esc(h.title)}</a>`).join('')}`;
    return `${pageHead('Documentation','A developer handbook for the Jali platform and live, project-specific technical documentation.',`<button class="secondary" data-action="refresh-docs">${ico('refresh',14)} Refresh</button>`)}
      <div class="docs-toolbar"><div class="docs-mode-tabs"><button class="${mode==='ecosystem'?'active':''}" data-action="docs-mode" data-mode="ecosystem">${ico('book',14)} Jali Ecosystem</button><button class="${mode==='project'?'active':''}" data-action="docs-mode" data-mode="project" ${state.project?'':'disabled'}>${ico('folder',14)} Project Documentation</button></div><label class="docs-search-box">${ico('search',15)}<input id="docs-search" value="${esc(state.docsSearch||'')}" placeholder="Search functions, modules, commits, tables and purposes…"><kbd>Ctrl F</kbd></label></div>
      ${query?renderDocsSearchResults(query):''}
      <div class="docs-workspace"><aside class="docs-nav"><div class="docs-nav-head">REFERENCE</div>${navigation}</aside><article class="docs-article"><div class="docs-breadcrumb">Jali / Documentation / ${mode==='project'?'Project':'Jali Ecosystem'}</div><div class="eyebrow">${mode==='project'?'PROJECT DOCUMENTATION':'PLATFORM DEVELOPER HANDBOOK'}</div>${article}</article></div>`;
  }

  function settingsValue(group, key, fallback) {
    return state.settingsConfig?.[group]?.[key] ?? fallback;
  }

  function renderSettings() {
    const sections = Array.from(settingsSections.values());
    const active = sections.includes(state.settingsSection) ? state.settingsSection : 'General';
    const selected = name => active === name ? 'active' : '';
    const persianSections = {
      General:'عمومی', Appearance:'ظاهر', 'Network & Ports':'شبکه و درگاه‌ها', Security:'امنیت',
      Storage:'ذخیره‌سازی', [databaseBackupSection]:'پشتیبان‌گیری پایگاه داده', Localization:'زبان', About:'دربارهٔ جالی'
    };
    const server = state.settingsConfig?.panel || {};
    const security = state.settingsConfig?.security || {};
    let content = '';
    if (active === databaseBackupSection) {
      content = renderDatabaseBackupSettings();
    } else if (!state.settingsConfig && !['Appearance','Localization','About'].includes(active)) {
      content = state.settingsError ? '' : '<p role="status">Loading server settings…</p>';
    } else if (active === 'General') {
      content = `<h2>General</h2><p>Manage the local Jali control plane. Configuration is persisted to the installation's panel properties file.</p>
        <div class="settings-row"><div><b>Management panel port</b><small>Changing the port requires restarting Jali and reconnecting on the new port. It cannot overlap an active project Stage or Production port.</small></div><input id="setting-panel-port" class="setting-input mono" type="number" min="1" max="65535" value="${esc(server.port ?? 9090)}"></div>
        <div class="settings-row"><div><b>Panel bind address</b><small>The management panel remains loopback-only by design in this build.</small></div><code class="setting-readonly">${esc(server.bindAddress || '127.0.0.1')}</code></div>
        <div class="settings-row"><div><b>Default project</b><small>Current project selection is retained in this browser.</small></div><span class="setting-readonly">${esc(state.project || 'No project selected')}</span></div>
        <div class="notice-box info">Server settings are saved to Jali's local configuration files, not JaliSystemDB. Secret values are never sent to the browser.</div>`;
    } else if (active === 'Appearance') {
      const accents = [['blue','#3794ff'],['orange','#ff9a3c'],['purple','#b48cff'],['green','#55c68a'],['cyan','#4cccf0']];
      content = `<h2>Appearance</h2><p>Customize the workbench palette, density, navigation and language. These preferences are stored in this browser profile.</p>
        <div class="settings-subhead">COLOR MODE</div><div class="theme-options"><button class="theme-option ${state.theme==='dark'?'selected':''}" data-action="set-theme" data-theme="dark"><span class="theme-preview dark-preview"></span><b>Dark</b></button><button class="theme-option ${state.theme==='light'?'selected':''}" data-action="set-theme" data-theme="light"><span class="theme-preview light-preview"></span><b>Light</b></button></div>
        <div class="settings-subhead">ACCENT COLOR</div><div class="accent-options">${accents.map(([name,color])=>`<button class="accent-option ${state.accent===name?'selected':''}" data-action="set-accent" data-accent="${name}" title="${name}" aria-label="${name}"><i style="--swatch:${color}"></i><span>${name[0].toUpperCase()+name.slice(1)}</span></button>`).join('')}</div>
        <div class="settings-row"><div><b>Interface font scale</b><small>Adjust the workbench UI size from compact to comfortable.</small></div><div class="setting-range-wrap"><input type="range" id="setting-font-scale" min="0.85" max="1.25" step="0.05" value="${state.fontScale}"><output id="font-scale-value">${Math.round(state.fontScale*100)}%</output></div></div>
        <div class="settings-row"><div><b>Navigation position</b><small>Place the project navigation on the left or right side.</small></div><select id="setting-navbar-side"><option value="left" ${state.navbarSide==='left'?'selected':''}>Left</option><option value="right" ${state.navbarSide==='right'?'selected':''}>Right</option></select></div>
        <div class="settings-row"><div><b>Interface language</b><small>Switch the workbench between English and Persian.</small></div><select id="settings-language"><option value="en" ${state.locale==='en'?'selected':''}>English</option><option value="fa" ${state.locale==='fa'?'selected':''}>فارسی</option></select></div>
        <div class="notice-box">Editor contents and code remain left-to-right. Persian changes the interface direction and navigation chrome.</div>
        ${btn('Save appearance','save-preferences','primary','check')}`;
    } else if (active === 'Network & Ports') {
      content = `<h2>Network & Ports</h2><p>Control the project Production listener bind interface and the login IP policy.</p>
        <div class="settings-row"><div><b>Production bind address</b><small>IPv4 or IPv6 literal. Changing this requires a Jali restart so listeners can be rebound.</small></div><input id="setting-production-bind" class="setting-input mono" value="${esc(server.productionBindAddress || '127.0.0.1')}" placeholder="127.0.0.1"></div>
        <div class="settings-row"><div><b>Login IP policy</b><small>Allow any IP to attempt login or require an allowlist match before credential checks.</small></div><select id="setting-ip-mode"><option value="allowlist" ${security.ipMode==='allowlist'?'selected':''}>Allowlist only</option><option value="all" ${security.ipMode==='all'?'selected':''}>All IPs may attempt login</option></select></div>
        <div class="notice-box warning">This policy controls whether an IP may attempt authentication. It does not grant project access; developer authentication and RBAC still apply. The local main administrator remains loopback-only.</div>`;
    } else if (active === 'Security') {
      content = `<h2>Security</h2><p>These controls are written to <code>security.properties</code>. Login rate limits apply immediately; session lifetime applies to newly issued sessions.</p>
        <div class="settings-row"><div><b>Session lifetime</b><small>New administrator and developer sessions, in minutes (1–43,200).</small></div><input id="setting-session-ttl" class="setting-input" type="number" min="1" max="43200" value="${esc(security.sessionTtlMinutes ?? 180)}"></div>
        <div class="settings-row"><div><b>Maximum login attempts</b><small>Allowed failed attempts in the configured time window (1–1,000).</small></div><input id="setting-login-attempts" class="setting-input" type="number" min="1" max="1000" value="${esc(security.loginMaxAttempts ?? 5)}"></div>
        <div class="settings-row"><div><b>Login rate-limit window</b><small>Window size in seconds (1–86,400).</small></div><input id="setting-login-window" class="setting-input" type="number" min="1" max="86400" value="${esc(security.loginWindowSeconds ?? 300)}"></div>
        <div class="settings-row published-service-origins">
          <div><label for="setting-published-service-origins"><b>${esc(adminCopy('Allowed Web Service origins', 'مبدأهای مجاز وب‌سرویس'))}</b></label>
            <small id="published-service-origins-help">${esc(adminCopy('Enter one exact origin per line, including the scheme and any non-default port. An empty list permits only same-origin browser requests to published Production Web Services. Cross-origin callers can use a request token. Changes apply immediately.', 'در هر سطر یک مبدأ دقیق با طرح و درگاه غیراستاندارد آن وارد کنید. فهرست خالی تنها درخواست‌های هم‌مبدأ مرورگر به وب‌سرویس‌های انتشار‌یافته را مجاز می‌کند. درخواست‌های برون‌مبدأ می‌توانند از توکن استفاده کنند. تغییرات بلافاصله اعمال می‌شوند.'))}</small>
          </div>
          <textarea id="setting-published-service-origins" class="mono" rows="4" maxlength="9632" dir="ltr"
            spellcheck="false" autocomplete="off" placeholder="https://app.example.com" aria-describedby="published-service-origins-help">${esc((security.publishedServiceOrigins || []).join('\n'))}</textarea>
        </div>`;
    } else if (active === 'Storage') {
      content = `<h2>Storage & Logs</h2><p>Configure log retention on disk.</p>
        <div class="settings-row"><div><b>Log retention</b><small>Retention period in days (1–3,650). The logger reads this when the service starts, so restart required.</small></div><input id="setting-log-retention" class="setting-input" type="number" min="1" max="3650" value="${esc(security.logRetentionDays ?? 30)}"></div>
        <div class="notice-box info">Project backups and artifact version storage are managed by their own modules. This setting only changes the configured log retention period.</div>`;
    } else if (active === 'Localization') {
      content = `<h2>Localization</h2><p>Choose the language and navigation direction for this browser.</p>
        <div class="settings-row"><div><b>Interface language</b><small>English or فارسی.</small></div><select id="settings-language"><option value="en" ${state.locale==='en'?'selected':''}>English</option><option value="fa" ${state.locale==='fa'?'selected':''}>فارسی</option></select></div>
        <div class="settings-row"><div><b>Navigation direction</b><small>Automatically follows the language. The editor remains LTR.</small></div><span class="setting-readonly">${state.locale==='fa'?'RTL':'LTR'}</span></div>
        ${btn('Save language','save-preferences','primary','check')}`;
    } else {
      content = `<h2>About Jali</h2><p>Jali is a self-hosted application development workbench.</p><div class="settings-about-grid"><div><small>APPLICATION</small><b>Jali Ecosystem</b></div><div><small>CONFIG STORAGE</small><b>Local files</b></div><div><small>SYSTEM DATABASE</small><b>SQL Server</b></div><div><small>PROJECT ENVIRONMENT</small><b>Stage / Production</b></div></div><button class="secondary" data-view="docs">Open developer handbook</button>`;
    }
    const error = state.settingsError && active !== databaseBackupSection ? `<div class="notice-box warning">${esc(state.settingsError)}</div>` : '';
    const saveButton = ['Appearance','Localization','About',databaseBackupSection].includes(active) || !state.settingsConfig ? '' : `${btn('Save server settings','save-settings','primary','check')}<small class="settings-save-note">Saved to local Jali configuration files. Some settings require a restart.</small>`;
    const reload = btn(esc(adminCopy('Reload', 'بارگیری دوباره')), 'refresh-settings', 'secondary', 'refresh');
    const heading = active === databaseBackupSection
      ? adminHeading(adminCopy(databaseBackupSection, persianSections[databaseBackupSection]), adminCopy('Manage backups of the Jali System Database.', 'پشتیبان‌های پایگاه دادهٔ سامانهٔ جالی را مدیریت کنید.'), reload)
      : pageHead('Jali Settings', 'Manage effective panel settings and personal workbench appearance.', reload);
    return `${heading}
      <div class="settings-layout"><nav class="settings-nav" aria-label="${esc(adminCopy('Settings sections', 'بخش‌های تنظیمات'))}">${sections.map(name=>`<button type="button" class="${selected(name)}" aria-current="${active === name ? 'true' : 'false'}" data-action="setting-section" data-name="${esc(name)}">${esc(adminCopy(name, persianSections[name]))}</button>`).join('')}</nav><section class="settings-content">${error}${content}${saveButton}</section></div>`;
  }

  function formatDatabaseBackupTime(value) {
    const date = value ? new Date(value) : null;
    return date && !Number.isNaN(date.getTime())
      ? new Intl.DateTimeFormat(state.locale, { dateStyle: 'medium', timeStyle: 'short' }).format(date)
      : '—';
  }

  function databaseBackupMessage() {
    const { config, error, notice, pending } = databaseBackup;
    if (pending === 'save') return adminCopy('Saving backup settings…', 'در حال ذخیرهٔ تنظیمات پشتیبان‌گیری…');
    if (pending === 'run') return adminCopy('Requesting a database backup…', 'در حال درخواست پشتیبان‌گیری…');
    if (config?.running && !error) return adminCopy('Backup in progress', 'پشتیبان‌گیری در حال اجراست');
    if (notice === 'saved') return adminCopy('Backup settings saved.', 'تنظیمات پشتیبان‌گیری ذخیره شد.');
    if (notice === 'complete') return adminCopy('Database backup completed.', 'پشتیبان‌گیری پایگاه داده انجام شد.');
    return !config && !error ? adminCopy('Loading backup settings…', 'در حال بارگیری تنظیمات پشتیبان‌گیری…') : '';
  }

  function renderDatabaseBackupStatus() {
    const { config, error } = databaseBackup;
    const timestamps = config ? [
      [adminCopy('Last attempt', 'آخرین تلاش'), config.lastRunAt],
      [adminCopy('Last successful backup', 'آخرین پشتیبان‌گیری موفق'), config.lastSuccessAt],
      [adminCopy('Next scheduled backup', 'زمان پشتیبان‌گیری بعدی'), config.nextRunAt]
    ] : [];
    return `${error ? `<p class="notice-box warning" role="alert">${esc(error)}</p>${!config ? btn(esc(adminCopy('Try again', 'تلاش دوباره')), 'refresh-settings', 'secondary', 'refresh') : ''}` : ''}
      ${config?.lastError ? `<p class="notice-box warning">${esc(adminCopy('Last backup error', 'آخرین خطای پشتیبان‌گیری'))} · ${esc(config.lastError)}</p>` : ''}
      ${config ? `<dl class="database-backup-metrics">${timestamps.map(([label, value]) => `<div><dt>${esc(label)}</dt><dd>${esc(formatDatabaseBackupTime(value))}</dd></div>`).join('')}</dl>` : ''}`;
  }

  function renderDatabaseBackupSettings() {
    const { config, draft, pending } = databaseBackup;
    const values = draft || config;
    const busy = Boolean(pending && pending !== 'status');
    const runUnavailable = !config?.folder || Boolean(draft || config?.running);
    const heading = adminCopy(databaseBackupSection, 'پشتیبان‌گیری پایگاه داده');
    const help = adminCopy('Configure SQL Server backups for the Jali System Database.', 'پشتیبان‌گیری SQL Server از پایگاه دادهٔ سیستمی Jali را تنظیم کنید.');
    return `<section id="database-backup-section" aria-labelledby="database-backup-title">
      <h2 id="database-backup-title">${esc(heading)}</h2><p>${esc(help)}</p>
      ${config ? `<form id="database-backup-form" aria-busy="${busy}">
        <div class="settings-row"><label for="database-backup-enabled"><b>${esc(adminCopy('Scheduled backups', 'پشتیبان‌گیری زمان‌بندی‌شده'))}</b></label>
          <input id="database-backup-enabled" name="enabled" type="checkbox"${values.enabled ? ' checked' : ''}></div>
        <div class="settings-row"><div><label for="database-backup-folder"><b>${esc(adminCopy('Backup folder', 'پوشهٔ پشتیبان'))}</b></label>
          <small id="database-backup-folder-hint">${esc(adminCopy('Enter an existing local folder that SQL Server can write to. Jali stores its backups in a dedicated subfolder.', 'پوشه‌ای محلی و موجود را وارد کنید که SQL Server بتواند در آن بنویسد. Jali پشتیبان‌های خود را در زیرپوشه‌ای اختصاصی ذخیره می‌کند.'))}</small></div>
          <input id="database-backup-folder" name="folder" type="text" dir="ltr" spellcheck="false" autocomplete="off" value="${esc(values.folder)}"${config.suggestedFolder ? ` placeholder="${esc(config.suggestedFolder)}"` : ''} aria-describedby="database-backup-folder-hint"${values.enabled ? ' required' : ''}></div>
        <div class="settings-row"><label for="database-backup-interval"><b>${esc(adminCopy('Interval (hours)', 'فاصلهٔ پشتیبان‌گیری (ساعت)'))}</b></label>
          <input id="database-backup-interval" name="intervalHours" type="number" dir="ltr" required min="1" max="8760" step="1" value="${esc(values.intervalHours)}"></div>
        <div class="settings-row"><div><label for="database-backup-retention"><b>${esc(adminCopy('Keep backups for (days)', 'مدت نگهداری پشتیبان‌ها (روز)'))}</b></label>
          <small id="database-backup-retention-hint">${esc(adminCopy('Retention applies to backups created by Jali in the configured folder.', 'مدت نگهداری فقط برای پشتیبان‌های ایجادشده توسط Jali در پوشهٔ تنظیم‌شده اعمال می‌شود.'))}</small></div>
          <input id="database-backup-retention" name="retentionDays" type="number" dir="ltr" required min="1" max="3650" step="1" value="${esc(values.retentionDays)}" aria-describedby="database-backup-retention-hint"></div>
        <div class="database-backup-actions">
          <button type="submit" id="database-backup-save" class="primary" value="save" aria-disabled="${busy}">${esc(adminCopy('Save backup settings', 'ذخیرهٔ تنظیمات پشتیبان‌گیری'))}</button>
          <button type="submit" id="database-backup-run" class="secondary" value="run" formnovalidate aria-disabled="${busy || runUnavailable}"${runUnavailable ? ' disabled' : ''}>${esc(adminCopy('Run backup now', 'پشتیبان‌گیری اکنون'))}</button>
        </div></form>` : ''}
      <p id="database-backup-message" role="status">${esc(databaseBackupMessage())}</p>
      <div id="database-backup-status">${renderDatabaseBackupStatus()}</div>
    </section>`;
  }

  function categoryForArtifact(kind) {
    if (kind === 'page') return 'Pages';
    if (kind === 'component') return 'Components';
    if (['table','procedure','view','function','database-script'].includes(kind)) return 'Database objects';
    if (kind === 'ws.easy') return 'Easy Web Services';
    if (kind === 'ws.java') return 'Java Modules';
    if (['ws.package','shared.js','shared.css'].includes(kind)) return 'Libraries';
    return 'Other';
  }

  function renderSearch() {
    const query = state.workspaceSearch || '';
    const categories = ['All','Pages','Components','Database objects','Easy Web Services','Java Modules','Libraries','Documentation'];
    const results = (state.workspaceResults || []).filter(result => state.searchFilter === 'All' || result.category === state.searchFilter);
    return `${pageHead('Search','Search page and component sources, SQL objects, Web Services, Java modules, packages and documentation.',`<button class="secondary" data-action="refresh-workspace-search">${ico('refresh',14)} Refresh index</button>`)}
      <section class="workbench-panel workspace-search-panel"><div class="search-intro">${ico('search',28)}<h2>Find in workspace</h2><p>Search artifact names, committed source files, Stage database structures, commit messages, purposes and the Jali handbook.</p></div>
      <label class="workspace-search-input">${ico('search',16)}<input id="workspace-search" value="${esc(query)}" placeholder="Search pages, components, SQL, Java, Web Services and docs…" autocomplete="off"><kbd>Enter</kbd></label>
      <div class="search-categories">${categories.map(category=>`<button class="${state.searchFilter===category?'active':''}" data-action="search-filter" data-filter="${esc(category)}">${esc(category)}</button>`).join('')}</div>
      <div id="workspace-search-summary" class="workspace-search-summary">${state.searchLoading?'<span class="search-loading">Searching current project…</span>':query?`${results.length} result(s)${state.searchTruncated?' · some source files were omitted from this search':''}`:'Enter at least two characters to search the selected project.'}<span class="flex-spacer"></span>${state.project?`<span>PROJECT <b>${esc(state.project)}</b></span>`:'<span>No project selected</span>'}</div>
      <div id="workspace-search-results" class="workspace-search-results">${state.searchLoading&&!results.length?'<div class="docs-state-card"><div class="loading-spinner"></div><p>Searching project metadata and source files…</p></div>':results.map((result,index)=>`<button class="workspace-search-result" data-action="search-open-result" data-index="${index}"><span class="search-result-icon">${ico(result.icon||'file',16)}</span><span class="search-result-main"><b>${esc(result.title)}</b><small>${esc(result.detail||'')}</small>${result.snippet?`<p>${esc(result.snippet)}</p>`:''}</span><span class="search-result-type">${esc(result.category)}</span>${ico('chevron',13)}</button>`).join('') || (!state.searchLoading&&query?'<div class="docs-state-card">No matches were found in the accessible project workspace.</div>':'')}</div></section>`;
  }

  function normalizeDeveloperSearch(value) {
    return String(value ?? '').normalize('NFKC').toLowerCase()
      .replaceAll('ي', 'ی').replaceAll('ك', 'ک').replaceAll('\u200c', ' ');
  }

  function renderDeveloperRow(user) {
    const username = readField(user, 'Username') || '';
    const displayName = readField(user, 'DisplayName') || '';
    const userId = esc(readField(user, 'UserId'));
    const active = Boolean(readField(user, 'IsActive'));
    const mustChange = Boolean(readField(user, 'MustChangePassword'));
    return `<tr>
      <td><div class="user-cell"><span class="avatar-mini" aria-hidden="true">${esc(username.slice(0, 2).toUpperCase())}</span><span><b><bdi>${esc(username)}</bdi></b><small><bdi>${esc(displayName)}</bdi></small></span></div></td>
      <td>${active ? chip(adminCopy('Active', 'فعال'), 'success') : chip(adminCopy('Inactive', 'غیرفعال'), 'warning')}</td>
      <td>${esc(readField(user, 'ProjectCount') ?? 0)}</td>
      <td>${esc(readField(user, 'ActiveSessionCount') ?? 0)}</td>
      <td>${mustChange ? chip(adminCopy('Password change required', 'تغییر گذرواژه الزامی است'), 'warning') : chip(adminCopy('Ready', 'آماده'), 'muted')}</td>
      <td><div class="row-actions">
        <button type="button" class="tool-btn" data-action="manage-user-access" data-user-id="${userId}">${esc(adminCopy('Project access', 'دسترسی پروژه'))}</button>
        <button type="button" class="tool-btn" data-action="edit-dev-user" data-user-id="${userId}">${esc(adminCopy('Edit', 'ویرایش'))}</button>
        <button type="button" class="tool-btn" data-action="reset-dev-password" data-user-id="${userId}">${esc(adminCopy('Reset password', 'بازنشانی گذرواژه'))}</button>
      </div></td>
    </tr>`;
  }

  function developerDirectoryResults() {
    const { search, status, project } = state.developerFilters;
    const projectMembers = state.developerProjectMembers;
    if (project && !projectMembers?.ids) {
      return {
        summary: projectMembers?.error
          ? adminCopy('Project access could not be loaded. Refresh to try again.', 'بارگیری دسترسی پروژه ممکن نبود. برای تلاش دوباره، تازه‌سازی کنید.')
          : adminCopy('Loading project access…', 'در حال بارگیری دسترسی پروژه…'),
        rows: null
      };
    }

    const tokens = normalizeDeveloperSearch(search).trim().split(/\s+/).filter(Boolean);
    const users = state.adminUsers.filter(user => {
      if (status !== 'all' && Boolean(readField(user, 'IsActive')) !== (status === 'active')) return false;
      if (project && !projectMembers.ids.has(String(readField(user, 'UserId')))) return false;
      if (!tokens.length) return true;
      const identity = normalizeDeveloperSearch([readField(user, 'Username'), readField(user, 'DisplayName')].join(' '));
      return tokens.every(token => identity.includes(token));
    });
    const number = new Intl.NumberFormat(state.locale === 'fa' ? 'fa' : 'en');
    const shown = number.format(users.length);
    const total = number.format(state.adminUsers.length);
    const empty = state.adminUsers.length
      ? adminCopy('No developer accounts match these filters.', 'هیچ حسابی با این فیلترها مطابقت ندارد.')
      : adminCopy('No developer accounts have been created yet.', 'هنوز هیچ حساب توسعه‌دهنده‌ای ایجاد نشده است.');
    return {
      summary: adminCopy(`Showing ${shown} of ${total} developer accounts`, `نمایش ${shown} از ${total} حساب توسعه‌دهنده`),
      rows: users.map(renderDeveloperRow).join('') || `<tr><td colspan="6">${esc(empty)}</td></tr>`
    };
  }

  function hasDeveloperFilters() {
    const { search, status, project } = state.developerFilters;
    return Boolean(search || status !== 'all' || project);
  }

  function renderDeveloperAccounts() {
    const { search, status, project } = state.developerFilters;
    const { summary, rows } = developerDirectoryResults();
    const resultsLabel = adminCopy('Developer account results', 'نتیجه‌های حساب توسعه‌دهندگان');
    const heading = adminCopy('Developer accounts', 'حساب‌های توسعه‌دهندگان');
    const columns = [
      adminCopy('Developer', 'توسعه‌دهنده'), adminCopy('Status', 'وضعیت'),
      adminCopy('Projects', 'پروژه‌ها'), adminCopy('Active sessions', 'نشست‌های فعال'),
      adminCopy('Password state', 'وضعیت گذرواژه'), adminCopy('Actions', 'اقدام‌ها')
    ];
    const projectOptions = projects.filter(item => item.active).map(item =>
      `<option value="${esc(item.code)}"${project === item.code ? ' selected' : ''}>${esc(item.name && item.name !== item.code ? `${item.name} (${item.code})` : item.code)}</option>`
    ).join('');
    return `<section class="workbench-panel table-panel developer-accounts" aria-labelledby="developer-accounts-title">
      <div class="table-toolbar">
        <h2 id="developer-accounts-title">${esc(heading)}</h2>
        ${btn(esc(adminCopy('Refresh', 'تازه‌سازی')), 'refresh-admin-access', 'secondary', 'refresh')}
      </div>
      <div class="developer-account-filters">
        <label for="users-search">${esc(adminCopy('Search developers', 'جستجوی توسعه‌دهندگان'))}
          <input id="users-search" type="search" dir="auto" autocomplete="off" value="${esc(search)}"
            placeholder="${esc(adminCopy('Name or username', 'نام یا نام کاربری'))}" aria-controls="developer-account-results">
        </label>
        <label for="developer-account-status">${esc(adminCopy('Account status', 'وضعیت حساب'))}
          <select id="developer-account-status" aria-controls="developer-account-results">
            <option value="all"${status === 'all' ? ' selected' : ''}>${esc(adminCopy('All statuses', 'همهٔ وضعیت‌ها'))}</option>
            <option value="active"${status === 'active' ? ' selected' : ''}>${esc(adminCopy('Active', 'فعال'))}</option>
            <option value="inactive"${status === 'inactive' ? ' selected' : ''}>${esc(adminCopy('Inactive', 'غیرفعال'))}</option>
          </select>
        </label>
        <label for="developer-account-project">${esc(adminCopy('Project access', 'دسترسی پروژه'))}
          <select id="developer-account-project" aria-controls="developer-account-results">
            <option value="">${esc(adminCopy('All projects', 'همهٔ پروژه‌ها'))}</option>
            ${projectOptions}
          </select>
        </label>
      </div>
      <div class="developer-account-summary">
        <p id="developer-account-count" role="status">${esc(summary)}</p>
        <button type="button" class="secondary" data-action="clear-developer-filters"${hasDeveloperFilters() ? '' : ' disabled'}>${esc(adminCopy('Clear filters', 'پاک کردن فیلترها'))}</button>
      </div>
      <div id="developer-account-results" class="table-scroll" role="region" aria-label="${esc(resultsLabel)}" tabindex="0"${rows === null ? ' hidden' : ''}>
        <table class="data-table">
          <thead><tr>${columns.map(label => `<th scope="col">${esc(label)}</th>`).join('')}</tr></thead>
          <tbody>${rows ?? ''}</tbody>
        </table>
      </div>
    </section>`;
  }

  function updateDeveloperDirectory() {
    const results = $('#developer-account-results');
    if (!results) return;
    const { summary, rows } = developerDirectoryResults();
    const count = $('#developer-account-count');
    if (count.textContent !== summary) count.textContent = summary;
    results.hidden = rows === null;
    $('tbody', results).innerHTML = rows ?? '';
    $('[data-action="clear-developer-filters"]').disabled = !hasDeveloperFilters();
  }

  function clearDeveloperFilters() {
    state.developerFilters = { ...defaultDeveloperFilters };
    state.developerProjectMembers = null;
    const search = $('#users-search');
    search.value = defaultDeveloperFilters.search;
    $('#developer-account-status').value = defaultDeveloperFilters.status;
    $('#developer-account-project').value = defaultDeveloperFilters.project;
    updateDeveloperDirectory();
    search.focus();
  }

  function renderUsers() {
    if(!state.userInfo?.administrator) return `${pageHead('Users & Access','This section is restricted to the local main administrator.',chip('ADMINISTRATOR ONLY','warning'))}<div class="notice-box warning">Developer accounts cannot administer other identities.</div>`;
    if (state.accessLoading) return `${adminHeading(adminCopy('Users & Access','کاربران و دسترسی‌ها'), adminCopy('Manage developer accounts and their project permissions.','حساب‌های توسعه‌دهندگان و دسترسی پروژهٔ آن‌ها را مدیریت کنید.'))}<p class="notice-box" role="status">${esc(adminCopy('Loading accounts and roles…','در حال بارگیری حساب‌ها و نقش‌ها…'))}</p>`;
    if (state.accessError) return `${adminHeading(adminCopy('Users & Access','کاربران و دسترسی‌ها'), adminCopy('Manage developer accounts and their project permissions.','حساب‌های توسعه‌دهندگان و دسترسی پروژهٔ آن‌ها را مدیریت کنید.'), btn(esc(adminCopy('Retry','تلاش دوباره')),'refresh-admin-access','secondary','refresh'))}<p class="notice-box warning" role="alert">${esc(state.accessError)}</p>`;
    const tabs=`<div class="segmented access-tabs" role="group" aria-label="${esc(adminCopy('User and role management', 'مدیریت کاربران و نقش‌ها'))}">
      <button type="button" class="${state.accessTab === 'users' ? 'selected' : ''}" aria-pressed="${state.accessTab === 'users'}" data-action="access-tab" data-tab="users">${esc(adminCopy('Developer accounts', 'حساب‌های توسعه‌دهندگان'))}</button>
      <button type="button" class="${state.accessTab === 'roles' ? 'selected' : ''}" aria-pressed="${state.accessTab === 'roles'}" data-action="access-tab" data-tab="roles">${esc(adminCopy('Reusable role templates', 'الگوهای نقش'))}</button>
    </div>`;
    if(!state.accessLoaded) return `${pageHead('Users & Access','Manage database-backed developer identities and project-scoped permissions.',btn('Load access data','load-admin-access','primary','refresh'))}<div class="notice-box">User management uses the existing Auth.Users, Auth.Roles, Auth.Permissions, Auth.RolePermissions and Projects.Memberships tables.</div>`;
    if(state.accessTab==='roles') {
      const rows=state.adminRoles.map(role=>{
        const system=Boolean(readField(role,'IsSystemRole'));
        const grants=role.permissions||[];
        return `<tr><td><b>${esc(readField(role,'RoleName'))}</b><small>${esc(readField(role,'Description')||'')}</small></td><td>${system?chip('BUILT-IN','muted'):chip('CUSTOM','info')}</td><td>${grants.length}</td><td><div class="permission-code-list">${grants.slice(0,4).map(p=>`<code>${esc(p)}</code>`).join('')}${grants.length>4?`<small>+${grants.length-4} more</small>`:''}</div></td><td>${system?'<span class="muted-note">Read only</span>':`<button class="tool-btn" data-action="edit-custom-role" data-role-id="${esc(readField(role,'RoleId'))}">Edit grants</button>`}</td></tr>`;
      }).join('');
      return `${pageHead('Users & Access','Reusable permission templates. For exact per-project access, configure each project from a developer account.',btn('Create role','new-custom-role','primary','plus'))}${tabs}<section class="workbench-panel table-panel"><div class="table-toolbar"><div><b>Reusable role templates</b><small>Optional presets. A developer can have a different permission profile in every project.</small></div><span class="flex-spacer"></span>${btn('Refresh','refresh-admin-access','secondary','refresh')}</div><table class="data-table"><thead><tr><th>ROLE</th><th>TYPE</th><th>PERMISSIONS</th><th>GRANTS</th><th></th></tr></thead><tbody>${rows||'<tr><td colspan="5">No roles are registered. Check the system database migrations.</td></tr>'}</tbody></table></section><div class="notice-box">Built-in roles are read-only. Reusable templates are convenient starting points; project-specific access is configured separately for each user and project from the Developer accounts tab.</div>`;
    }
    return `${adminHeading(
      adminCopy('Users & Access', 'کاربران و دسترسی‌ها'),
      adminCopy('The local owner manages developer accounts and project permissions.', 'مالک محلی حساب‌های توسعه‌دهندگان و دسترسی پروژهٔ آن‌ها را مدیریت می‌کند.'),
      btn(esc(adminCopy('Create developer', 'ایجاد حساب توسعه‌دهنده')), 'new-dev-user', 'primary', 'plus')
    )}${tabs}${renderDeveloperAccounts()}`;
  }

  function renderSecurity() {
    const security = state.settingsConfig?.security;
    const effects = state.settingsConfig?.effects;
    const panel = state.settingsConfig?.panel;
    const unavailable = adminCopy('Unavailable','در دسترس نیست');
    const asCount = value => Number.isInteger(value) ? String(value) : unavailable;
    const ipPolicy = security?.ipMode === 'allowlist' ? adminCopy('Allowlist only','فقط فهرست مجاز') : security?.ipMode === 'all' ? adminCopy('All clients','همهٔ کارخواه‌ها') : unavailable;
    const settings = `<button type="button" class="primary" data-view="settings" data-settings-section="Security">${ico('settings',16)}${esc(adminCopy('Edit security settings','ویرایش تنظیمات امنیت'))}</button>`;
    const status = (title, definition, value) => `<div><dt>${esc(title)}<small>${esc(definition)}</small></dt><dd>${esc(value)}</dd></div>`;
    return `${adminHeading(adminCopy('Security','امنیت'), adminCopy('Review the access policy for this Jali installation.','سیاست دسترسی این نصب جالی را بررسی کنید.'), settings)}
      ${state.settingsError ? `<p class="notice-box warning" role="alert">${esc(state.settingsError)}</p>` : !state.settingsConfig ? `<p class="notice-box" role="status">${esc(adminCopy('Loading security settings…','در حال بارگیری تنظیمات امنیت…'))}</p>` : ''}
      <div class="jali-admin-overview-grid jali-admin-security-grid">
        <section class="jali-admin-card jali-admin-project-card">
          <div class="jali-admin-card-heading"><span class="jali-admin-tile-icon">${ico('shield',20)}</span><div><h2>${esc(adminCopy('Sign-in policy','سیاست ورود'))}</h2><p>${esc(adminCopy('Settings reported by the Jali engine','تنظیمات گزارش‌شده توسط موتور جالی'))}</p></div></div>
          <dl class="jali-admin-facts">
            ${status(adminCopy('Session lifetime','مدت نشست'), adminCopy('Minutes for newly issued sessions','دقیقه برای نشست‌های تازه'), asCount(security?.sessionTtlMinutes))}
            ${status(adminCopy('Failed sign-in limit','سقف تلاش‌های ورود ناموفق'), adminCopy('Attempts per rate-limit window','تلاش در هر بازهٔ محدودیت'), asCount(security?.loginMaxAttempts))}
            ${status(adminCopy('Rate-limit window','بازهٔ محدودیت'), adminCopy('Seconds','ثانیه'), asCount(security?.loginWindowSeconds))}
            ${status(adminCopy('Login IP policy','سیاست آی‌پی ورود'), adminCopy('Client addresses allowed to attempt sign-in','نشانی‌های مجاز برای تلاش ورود'), ipPolicy)}
          </dl>
        </section>
        <section class="jali-admin-card jali-admin-project-card">
          <div class="jali-admin-card-heading"><span class="jali-admin-tile-icon">${ico('server',20)}</span><div><h2>${esc(adminCopy('Management listener','شنوندهٔ مدیریت'))}</h2><p>${esc(adminCopy('Local administration boundary','مرز مدیریت محلی'))}</p></div></div>
          <dl class="jali-admin-facts">
            ${status(adminCopy('Bind address','نشانی اتصال'), adminCopy('Configured management interface','رابط مدیریت پیکربندی‌شده'), panel?.bindAddress || unavailable)}
            ${status(adminCopy('Management port','درگاه مدیریت'), adminCopy('Port in the saved configuration','درگاه در پیکربندی ذخیره‌شده'), asCount(panel?.port))}
            ${status(adminCopy('Built-in HTTPS listener','شنوندهٔ داخلی HTTPS'), adminCopy('Jali engine capability','قابلیت موتور جالی'), effects?.httpsListenerImplemented === false ? adminCopy('Unsupported','پشتیبانی نمی‌شود') : effects?.httpsListenerImplemented === true ? adminCopy('Supported','پشتیبانی می‌شود') : unavailable)}
          </dl>
          <div class="jali-admin-card-actions"><button type="button" class="secondary" data-view="logs">${ico('terminal',16)}${esc(adminCopy('Open server logs','باز کردن گزارش‌های سرور'))}</button></div>
        </section>
      </div>`;
  }

  async function uploadProjectFiles(files) {
    if (!(currentFilePath()==='writable' || currentFilePath().startsWith('writable/'))) {
      toast('Open writable/ before uploading files.','warning'); return;
    }
    try {
      for (const file of files) {
        const path = `${currentFilePath()}/${file.name}`;
        const query = new URLSearchParams({path});
        const response = await fetch(`/api/projects/${encodeURIComponent(state.project)}/files/upload?${query}`, {
          method:'POST', credentials:'same-origin', headers:{'Content-Type':file.type || 'application/octet-stream'}, body:file
        });
        if (!response.ok) {
          let payload = null; try { payload = await response.json(); } catch (_) { }
          throw new Error(payload?.message || payload?.error || `Upload failed (${response.status})`);
        }
      }
      toast(`${files.length} file${files.length===1?'':'s'} uploaded to writable/.`,'success');
      await loadFileDirectory(); render();
    } catch (error) {
      toast(`Upload failed: ${error.message}`,'error');
    } finally {
      const input = $('#file-upload-input'); if (input) input.value='';
    }
  }

  function listenerAddress(address, port) {
    if (!address || !port) return '—';
    const host = address.includes(':') && !address.startsWith('[') ? `[${address}]` : address;
    return `${host}:${port}`;
  }

  function renderServers() {
    const owner = Boolean(state.userInfo?.administrator);
    const title = adminCopy('Servers', 'سرورها');
    const panel = owner ? state.settingsConfig?.panel : null;
    const productionListeners = panel?.productionListeners;
    const hasSnapshot = Array.isArray(productionListeners);
    const management = panel?.managementListener;
    const unconfigured = adminCopy('Not configured', 'پیکربندی نشده');
    const unbound = adminCopy('Not bound', 'شنونده فعال نیست');
    const project = state.projectInfo || projects.find(item => item.code === state.project);
    const productionPort = Number(project?.prodPort);
    const productionConfigured = Number.isInteger(productionPort) && productionPort > 0 && productionPort <= 65535;
    const rows = [];

    if (owner) {
      const bound = management ? listenerAddress(management.address, management.port)
        : panel && 'managementListener' in panel ? unbound : '—';
      rows.push([
        adminCopy('Management', 'مدیریت'), listenerAddress(panel?.bindAddress, panel?.port), bound
      ]);
    }
    if (project) {
      const stageRoute = project.stageContext || `/stage/${project.code}`;
      const productionRoute = project.prodContext || '/';
      const name = project.name || project.code;
      rows.push([
        `${name} · ${adminCopy('Stage', 'مرحله')}`, stageRoute,
        adminCopy('Shared management listener', 'شنوندهٔ مشترک مدیریت')
      ]);
      const bound = hasSnapshot && productionListeners.find(listener => listener.port === productionPort);
      const configured = panel?.productionBindAddress
        ? listenerAddress(panel.productionBindAddress, productionPort)
        : `${adminCopy('Port', 'درگاه')} ${productionPort}`;
      rows.push([
        `${name} · ${adminCopy('Production', 'انتشار')}`,
        productionConfigured ? `${configured} · ${productionRoute}` : unconfigured,
        bound ? listenerAddress(bound.address, bound.port) : productionConfigured && hasSnapshot ? unbound : '—'
      ]);
    }

    const description = owner
      ? adminCopy('Compare the configured addresses with the sockets bound by the local engine.', 'نشانی‌های پیکربندی‌شده را با شنونده‌های فعال موتور محلی مقایسه کنید.')
      : adminCopy('Review the selected project’s Stage and Production routes.', 'مسیرهای مرحله و انتشار پروژهٔ انتخاب‌شده را بررسی کنید.');
    const heading = owner ? adminHeading(title, description,
      `${btn(esc(adminCopy('Refresh listeners', 'تازه‌سازی شنونده‌ها')), 'refresh-settings', 'secondary', 'refresh')}
      <button type="button" class="secondary" data-view="logs">${ico('terminal', 16)}${esc(adminCopy('Open server logs', 'باز کردن گزارش‌های سرور'))}</button>`)
      : pageHead('Servers', description);
    const loadStatus = !owner || panel ? '' : state.settingsError
      ? `<p class="notice-box warning" role="alert">${esc(state.settingsError)}</p>`
      : `<p class="notice-box" role="status">${esc(adminCopy('Loading listener status…', 'در حال بارگیری وضعیت شنونده‌ها…'))}</p>`;
    return `${heading}${loadStatus}
      ${rows.length ? `<section id="server-listeners" class="workbench-panel table-panel server-listeners" tabindex="0" aria-label="${esc(adminCopy('Runtime listeners', 'شنونده‌های اجرا'))}">
        <table class="data-table"><thead><tr>
          <th scope="col">${esc(adminCopy('Listener or route', 'شنونده یا مسیر'))}</th>
          <th scope="col">${esc(adminCopy('Configured address or route', 'نشانی یا مسیر پیکربندی‌شده'))}</th>
          ${owner ? `<th scope="col">${esc(adminCopy('Local binding', 'اتصال محلی'))}</th>` : ''}
        </tr></thead><tbody>${rows.map(([name, configured, bound]) => `<tr><th scope="row">${esc(name)}</th><td><bdi>${esc(configured)}</bdi></td>${owner ? `<td><bdi>${esc(bound)}</bdi></td>` : ''}</tr>`).join('')}</tbody></table>
      </section>` : ''}
      ${project ? '' : `<p class="notice-box">${esc(adminCopy('Select a project to see its Stage and Production routes.', 'برای مشاهدهٔ مسیرهای مرحله و انتشار، پروژه‌ای انتخاب کنید.'))}</p>`}
      ${owner && hasSnapshot ? `<p class="notice-box">${esc(adminCopy('A bound socket confirms a listener in this process. Route health and external reachability are unmeasured.', 'اتصال سوکت نشان می‌دهد این فرایند یک شنونده دارد. سلامت مسیر و دسترسی بیرونی اندازه‌گیری نشده‌اند.'))}</p>` : ''}`;
  }

  function renderView() {
    if (projectSwitch) return `<p class="notice-box" role="status">${esc(adminCopy('Opening project…','در حال باز کردن پروژه…'))}</p>`;
    if (!canOpenView(state.view)) return `${adminHeading(adminCopy('Access restricted','دسترسی محدود'), adminCopy('Your current role or project assignment does not grant access to this view.','نقش یا دسترسی پروژهٔ کنونی شما اجازهٔ باز کردن این بخش را نمی‌دهد.'))}<button type="button" class="secondary" data-view="dashboard">${esc(adminCopy('Back to workspace','بازگشت به فضای کاری'))}</button>`;
    state.showDeps = !!state.showDeps;
    switch(state.view){
      case 'dashboard':return renderDashboard(); case 'projects':return renderProjects(); case 'templates':return renderTemplates(); case 'database':return renderDatabase(); case 'ui':return renderUiBuilder(); case 'services':return renderServices(); case 'libraries':return renderSharedLibraries(); case 'vc':return renderVc(); case 'deploy':return renderDeploy(); case 'files':return renderFiles(); case 'docs':return renderDocs(); case 'users':return renderUsers(); case 'security':return renderSecurity(); case 'servers':return renderServers(); case 'logs':return renderServerLogs(); case 'settings':return renderSettings(); case 'search':return renderSearch();
      case 'security-audit':return renderSecurityAudit();
      case 'account-security':return renderAccountSecurity();
      default:return renderDashboard();
    }
  }

  function renderShell() {
    const restorePaneFocus = document.activeElement?.matches('[data-workbench-pane-resizer]');
    closeWorkbenchMenu();
    const active = isCurrentWorkbenchView('backup') ? 'backup' : state.view;
    const icon = viewEntries.get(active)?.icon || 'logo';
    const workspaceLabel = workbenchViewLabel(active);
    const contentClass = state.userInfo?.administrator && ownerToolsViews.has(state.view) ? ' owner-tools' : '';
    const path = ['ui','services','libraries'].includes(state.view) ? state.activeFilePath : '';
    const title = path ? `${workspaceLabel} · ${path}` : workspaceLabel;
    $('#app').innerHTML = `<div class="workbench" data-navbar-side="${esc(state.navbarSide)}" data-sidebar-open="${workbenchSidebarOpen}">
      ${renderTopbar()}<div class="workbench-body">${renderNav()}
      <main class="editor-group"><div class="editor-group-tabs"><div class="workspace-tab active" title="${esc(title)}">${ico(icon,14)}<span>${esc(title)}</span></div></div><div class="workspace-view${contentClass}" id="workspace-view" tabindex="-1">${renderView()}</div></main>
      </div>${renderStatus()}</div>`;
    const sidebar = $('#workbench-sidebar');
    if (workbenchSidebarWidth > 0) sidebar.closest('.workbench').style.setProperty('--workspace-sidebar-width',`${workbenchSidebarWidth}px`);
    updateWorkbenchPaneValue(sidebar);
    bindEditor();
    if (restorePaneFocus) $('[data-workbench-pane-resizer]',sidebar).focus({ preventScroll: true });
  }

  function render() {
    applyAppearance();
    if(state.view==='login') { $('#app').innerHTML=renderLogin(); return; }
    if(state.view==='installation') { $('#app').innerHTML=renderInstall(); return; }
    if (state.userInfo?.mustChangePassword) { $('#app').innerHTML = renderRequiredPasswordChange(); return; }
    renderShell();
    populateDraftConfigurationInputs();
    updateConnectionStatus();
    scheduleConnectionCheck();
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
    if (context !== '/' && !context.endsWith('/')) context += '/';
    const url = `http://${window.location.hostname}:${port}${context}`;
    openExternalTarget(url, 'Production');
    toast(`Opening ${state.project} Production on port ${port}.`, 'success');
  }

  async function loadSettings() {
    const version = sessionVersion;
    state.settingsError = '';
    try {
      const config = await jaliApi('/api/settings', { headers: { Accept: 'application/json' } });
      if (version !== sessionVersion) return;
      state.settingsConfig = { panel: config?.panel || {}, security: config?.security || {}, effects: config?.effects || {} };
      return state.settingsConfig;
    } catch (error) {
      if (version !== sessionVersion) return;
      state.settingsConfig = null;
      state.settingsError = error?.message || 'Could not load Jali settings.';
      throw error;
    }
  }

  function updateDatabaseBackupView(syncFields = false) {
    const section = $('#database-backup-section');
    if (!section) return;
    const { config, draft, pending } = databaseBackup;
    if (config && !$('#database-backup-form')) {
      section.outerHTML = renderDatabaseBackupSettings();
    }
    const form = $('#database-backup-form');
    const busy = Boolean(pending && pending !== 'status');
    if (form) {
      if (syncFields && !draft) {
        form.elements.enabled.checked = config.enabled;
        form.elements.folder.value = config.folder;
        form.elements.folder.required = config.enabled;
        form.elements.intervalHours.value = config.intervalHours;
        form.elements.retentionDays.value = config.retentionDays;
      }
      form.setAttribute('aria-busy', String(busy));
      $('#database-backup-save').setAttribute('aria-disabled', String(busy));
      const run = $('#database-backup-run');
      run.disabled = !config.folder || Boolean(draft || config.running);
      run.setAttribute('aria-disabled', String(busy || run.disabled));
    }
    const message = $('#database-backup-message');
    const nextMessage = databaseBackupMessage();
    if (message.textContent !== nextMessage) message.textContent = nextMessage;
    $('#database-backup-status').innerHTML = renderDatabaseBackupStatus();
  }

  async function requestDatabaseBackup(action = 'load', values) {
    const model = databaseBackup;
    if (!state.userInfo?.administrator || (model.pending && (model.pending !== 'status' || action === 'status'))) return;
    const draftAtRequest = model.draft;
    const request = Symbol();
    model.request = request;
    clearTimeout(model.timer);
    model.pending = action;
    if (action !== 'status') {
      model.error = '';
      model.notice = '';
      updateDatabaseBackupView();
    }
    try {
      const url = action === 'run' ? `${databaseBackupApi}/run` : databaseBackupApi;
      const options = action === 'save' ? { method: 'PUT', body: JSON.stringify(values) }
        : action === 'run' ? { method: 'POST', body: '{}' } : {};
      const response = await jaliApi(url, options);
      if (model !== databaseBackup || model.request !== request) return;
      if (typeof response?.backup?.enabled !== 'boolean') {
        throw new Error(adminCopy('The server did not return backup settings.', 'سرور تنظیمات پشتیبان‌گیری را برنگرداند.'));
      }
      const wasRunning = model.config?.running;
      model.config = response.backup;
      model.error = '';
      if (action === 'save') {
        if (model.draft === draftAtRequest) model.draft = null;
        model.notice = 'saved';
      } else if (wasRunning && !model.config.running && !model.config.lastError) {
        model.notice = 'complete';
      }
    } catch (error) {
      if (model !== databaseBackup || model.request !== request) return;
      model.error = error.message || adminCopy('Backup settings are unavailable.', 'تنظیمات پشتیبان‌گیری در دسترس نیست.');
    } finally {
      if (model === databaseBackup && model.request === request) {
        model.pending = null;
        updateDatabaseBackupView(!model.error && (action === 'load' || action === 'save'));
        if (model.config?.running && !model.error && $('#database-backup-section')) {
          model.timer = setTimeout(() => {
            if (model === databaseBackup && $('#database-backup-section')) void requestDatabaseBackup('status');
          }, 3000);
        }
      }
    }
  }

  function updateAppearancePreference(name, value, persist = true) {
    if (name === 'theme') state.theme = value === 'light' ? 'light' : 'dark';
    if (name === 'accent') state.accent = ['blue','orange','purple','green','cyan'].includes(value) ? value : 'blue';
    if (name === 'fontScale') state.fontScale = Math.min(1.25, Math.max(0.85, Number(value) || 1));
    if (name === 'navbarSide') state.navbarSide = value === 'right' ? 'right' : 'left';
    if (name === 'locale') state.locale = value === 'fa' ? 'fa' : 'en';
    if (persist) {
      localStorage.setItem('jali-theme', state.theme);
      localStorage.setItem('jali-accent', state.accent);
      localStorage.setItem('jali-font-scale', String(state.fontScale));
      localStorage.setItem('jali-navbar-side', state.navbarSide);
      localStorage.setItem('jali-locale', state.locale);
    }
    applyAppearance();
  }

  async function saveServerSettings() {
    const panel = {};
    const security = {};
    const originInput = $('#setting-published-service-origins');
    const pendingOrigins = originInput?.value;
    const readNumber = id => {
      const input = $(id);
      if (!input) return undefined;
      const value = Number(input.value);
      if (!Number.isInteger(value)) throw new Error(`${input.previousElementSibling?.textContent || id} must be a whole number.`);
      return value;
    };
    const readText = id => $(id)?.value?.trim();
    try {
      const port = readNumber('#setting-panel-port');
      if (port !== undefined) panel.port = port;
      const productionBindAddress = readText('#setting-production-bind');
      if (productionBindAddress !== undefined) panel.productionBindAddress = productionBindAddress;
      const ipMode = readText('#setting-ip-mode');
      if (ipMode !== undefined) security.ipMode = ipMode;
      const sessionTtlMinutes = readNumber('#setting-session-ttl');
      if (sessionTtlMinutes !== undefined) security.sessionTtlMinutes = sessionTtlMinutes;
      const loginMaxAttempts = readNumber('#setting-login-attempts');
      if (loginMaxAttempts !== undefined) security.loginMaxAttempts = loginMaxAttempts;
      const loginWindowSeconds = readNumber('#setting-login-window');
      if (loginWindowSeconds !== undefined) security.loginWindowSeconds = loginWindowSeconds;
      if (pendingOrigins !== undefined) {
        security.publishedServiceOrigins = pendingOrigins.split(/\r?\n/).map(origin => origin.trim()).filter(Boolean);
      }
      const logRetentionDays = readNumber('#setting-log-retention');
      if (logRetentionDays !== undefined) security.logRetentionDays = logRetentionDays;
      if (!Object.keys(panel).length && !Object.keys(security).length) {
        toast('There are no server settings to save in this section.','info');
        return;
      }
      const result = await jaliApi('/api/settings', { method:'PUT', body:JSON.stringify({panel,security}) });
      await loadSettings();
      state.settingsError = '';
      render();
      toast(result?.restartRequired
        ? 'Settings saved to local configuration. Restart Jali to apply the listener/logging changes.'
        : result?.changed?.includes('security.publishedServiceOrigins')
          ? adminCopy('Settings saved. Published Web Service origins are now applied.', 'تنظیمات ذخیره شد. مبدأهای وب‌سرویس‌های انتشار‌یافته اعمال شدند.')
        : 'Settings saved. Login policy changes apply immediately; session lifetime applies to new sessions.','success');
    } catch (error) {
      state.settingsError = error?.message || 'Could not save settings.';
      render();
      const restoredOriginInput = $('#setting-published-service-origins');
      if (restoredOriginInput && pendingOrigins !== undefined) restoredOriginInput.value = pendingOrigins;
      toast(state.settingsError,'error');
    }
  }

  async function refreshDocumentation() {
    state.docsLoading = true;
    state.projectDocsError = '';
    if (state.view === 'docs') render();
    const results = await Promise.allSettled([
      loadEcosystemGuide(true),
      state.project ? loadProjectDocumentation(true) : Promise.resolve(null)
    ]);
    state.docsLoading = false;
    const failures = results.filter(result => result.status === 'rejected');
    if (failures.length) {
      state.projectDocsError = failures.map(result => result.reason?.message || 'Documentation source unavailable').join(' · ');
    }
    if (state.view === 'docs') render();
    return results;
  }

  function addWorkspaceSearchResult(list, result) {
    const key = `${result.category}|${result.title}|${result.detail||''}`.toLowerCase();
    if (!list.some(item => `${item.category}|${item.title}|${item.detail||''}`.toLowerCase() === key)) list.push(result);
  }

  async function scanArtifactForSearch(artifact, query) {
    const project = state.project;
    const version = artifact.activeVersion;
    if (!version) return [];
    const cachePrefix = `${project}|${artifact.kind}|${artifact.name}|${version}|`;
    const base = `/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(artifact.kind)}/${encodeURIComponent(artifact.name)}/versions/${encodeURIComponent(version)}`;
    let paths;
    try {
      const listing = await jaliApi(`${base}/files`);
      paths = Array.isArray(listing?.files) ? listing.files : [];
    } catch (_) { return []; }
    const textPaths = paths.filter(path => /\.(html?|css|js|mjs|json|java|sql|xml|md|txt|properties|yml|yaml)$/i.test(path));
    const matches = [];
    for (const path of textPaths) {
      const cacheKey = cachePrefix + path;
      let content = state.searchSourceCache[cacheKey];
      if (content == null) {
        try {
          const response = await fetch(`${base}/file?path=${encodeURIComponent(path)}`, { credentials:'same-origin', headers:{Accept:'text/plain'} });
          if (!response.ok) continue;
          content = await response.text();
          if (content.length > 750000) { content = content.slice(0,750000); state.searchTruncated = true; }
          state.searchSourceCache[cacheKey] = content;
        } catch (_) { continue; }
      }
      const index = content.toLowerCase().indexOf(query);
      if (index >= 0) {
        const start = Math.max(0, index - 90);
        const end = Math.min(content.length, index + query.length + 140);
        matches.push({ category:categoryForArtifact(artifact.kind), title:artifact.name, detail:`${artifact.kind} · ${path} · ${version}`, snippet:content.slice(start,end).replace(/\s+/g,' '), icon:artifact.kind==='page'||artifact.kind==='component'?'code':'file', action:'artifact', kind:artifact.kind, name:artifact.name, path });
        break;
      }
    }
    return matches;
  }

  async function runWorkspaceSearch(query = state.workspaceSearch) {
    const value = String(query || '').trim().toLowerCase();
    state.workspaceSearch = String(query || '');
    state.workspaceResults = [];
    state.searchTruncated = false;
    if (value.length < 2) { state.workspaceSearchRunId++; state.searchLoading = false; state.workspaceResults = []; updateWorkspaceSearchPanel(); if (state.view==='search') render(); return []; }
    if (!state.project) { state.workspaceSearchRunId++; state.searchLoading = false; state.workspaceResults = []; updateWorkspaceSearchPanel(); if (state.view==='search') render(); return []; }
    const project = state.project;
    const runId = ++state.workspaceSearchRunId;
    state.searchLoading = true;
    updateWorkspaceSearchPanel();
    const results = [];
    try {
      const [artifactResult, databaseResult, guideResult] = await Promise.allSettled([
        fetchAllArtifactIndex(project),
        fetchProjectDatabaseDocumentation(project, 'STAGE'),
        loadEcosystemGuide()
      ]);
      if (artifactResult.status === 'rejected') throw artifactResult.reason;
      if (state.project !== project || runId !== state.workspaceSearchRunId) return [];
      const allArtifacts = artifactResult.value;
      const schemaRows = databaseResult.status === 'fulfilled' ? (databaseResult.value.schemas || []) : [];
      if (guideResult.status === 'rejected') console.warn('Jali handbook was not available to workspace search:', guideResult.reason);
      const artifactScans = await mapWithLimit(allArtifacts, 5, async artifact => {
        const local = [];
        if (`${artifact.kind} ${artifact.name}`.toLowerCase().includes(value)) {
          local.push({ category:categoryForArtifact(artifact.kind), title:artifact.name, detail:`${artifact.kind} · ACTIVE ${artifact.activeVersion || 'not committed'}`, icon:artifact.kind==='page'||artifact.kind==='component'?'code':'file', action:'artifact', kind:artifact.kind, name:artifact.name });
        }
        try {
          const history = await fetchVersionDocumentation(artifact, project);
          for (const version of history) {
            const message = readField(version,'message','Message') || '';
            const purpose = readField(version,'purpose','Purpose') || '';
            const author = readField(version,'authorName','AuthorName') || '';
            if (`${message} ${purpose} ${author}`.toLowerCase().includes(value)) {
              local.push({ category:'Documentation', title:`${artifact.name} · ${readField(version,'version','Version')||''}`, detail:`${artifact.kind} · ${message}`, snippet:purpose, icon:'docs', action:'docs-project', kind:artifact.kind, name:artifact.name });
              break;
            }
          }
        } catch (_) { /* no metadata permission for this artifact type */ }
        local.push(...await scanArtifactForSearch(artifact,value));
        return local;
      });
      artifactScans.forEach(group => (group || []).forEach(item => addWorkspaceSearchResult(results,item)));
      const searchableDbObjects = (schemaRows || []).flatMap(schema => (schema.items || []).map(item => ({
        schema: schema.name, kind: item[0] || normalizeDbObjectKind(item[2]), name: item[1]
      }))).filter(object => object.name && object.kind !== 'other');
      const detailedDbObjects = await mapWithLimit(searchableDbObjects, 8, object => fetchDatabaseObjectDocumentation(object, project, 'STAGE'));
      detailedDbObjects.filter(object => object && !object.__error).forEach(object => {
        const content = `${object.schema}.${object.name} ${object.kind} ${object.definition||''} ${(object.columns||[]).map(column=>`${readField(column,'ColumnName')} ${readField(column,'DataType')} ${readField(column,'DefaultDefinition')||''}`).join(' ')}`;
        if (content.toLowerCase().includes(value)) {
          addWorkspaceSearchResult(results,{category:'Database objects',title:`${object.schema}.${object.name}`,detail:`${object.kind} · Stage database`,snippet:(object.columns||[]).map(column=>readField(column,'ColumnName')).join(', ') || String(object.definition||'').slice(0,200),icon:'database',action:'database',kind:object.kind,name:object.name,schema:object.schema});
        }
      });
      (state.ecosystemMarkdown || '').split('\n').forEach((line,index) => {
        if (line.toLowerCase().includes(value)) addWorkspaceSearchResult(results,{category:'Documentation',title:line.replace(/^#+\s*/,'').slice(0,120)||`Handbook line ${index+1}`,detail:`Jali Ecosystem handbook · line ${index+1}`,snippet:line.slice(0,220),icon:'docs',action:'docs-ecosystem'});
      });
      if (state.projectDocs?.project === project) {
        state.projectDocs.objects.forEach(object => {
          const content = `${object.schema}.${object.name} ${object.definition||''} ${(object.columns||[]).map(c=>`${readField(c,'ColumnName')} ${readField(c,'DataType')}`).join(' ')}`;
          if (content.toLowerCase().includes(value)) addWorkspaceSearchResult(results,{category:'Database objects',title:`${object.schema}.${object.name}`,detail:`${object.kind} · Stage database`,icon:'database',action:'database',kind:object.kind,name:object.name,schema:object.schema});
        });
      }
      if (runId !== state.workspaceSearchRunId || state.project !== project) return [];
      state.searchTruncated = state.searchTruncated || results.length > 150;
      state.workspaceResults = results.slice(0, 150);
    } catch (error) {
      if (runId === state.workspaceSearchRunId) toast(`Workspace search failed: ${error.message}`,'error');
    } finally {
      if (runId === state.workspaceSearchRunId) {
        state.searchLoading = false;
        updateWorkspaceSearchPanel();
      }
    }
    return state.workspaceResults;
  }

  function commandChoices(query) {
    const q = String(query || '').trim().toLowerCase();
    const views = nav.flatMap(group => group.items.map(([id,english]) => {
      const label = workbenchViewLabel(id,english);
      return { label, detail:adminCopy(`Open ${label}`, `باز کردن ${label}`), command:`view:${id}`, english };
    }));
    const fixed = [
      ...(q.length >= 2 && state.project ? [{label:`Find "${String(query).trim()}" in workspace`,detail:'Search names, source files, commits, purposes, Stage database structures and documentation',command:`search:${String(query).trim()}`} ] : []),
      {label:'Search workspace',detail:'Search files, SQL objects, Web Services and documentation',command:'view:search'},
      {label:adminCopy('New Project','پروژهٔ جدید'),detail:adminCopy('Create a project with Stage and Production databases','ساخت پروژه با پایگاه دادهٔ مرحله و پروداکشن'),command:'new-project'},
      {label:'Open Stage',detail:'Open the selected project Stage context',command:'open-stage'},
      {label:'Open Production',detail:'Open the selected project Production context',command:'open-prod'},
      {label:'Run current SQL query',detail:'Execute the active Stage SQL query',command:'run-query'},
      {label:'Toggle light / dark mode',detail:'Change workbench color mode',command:'toggle-theme'},
      {label:'Open Jali Ecosystem handbook',detail:'Read platform APIs and workflows',command:'docs-ecosystem'},
      {label:'Open Project Documentation',detail:'Read this project schema and commit history',command:'docs-project'},
      {label:'Refresh workspace',detail:'Reload project artifacts and database metadata',command:'refresh-workspace'}
    ];
    return [...views,...fixed].filter(item=>canExecuteWorkbenchCommand(item.command) && (!q || `${item.label} ${item.english || ''} ${item.detail} ${item.command}`.toLowerCase().includes(q))).slice(0,10);
  }

  function updateCommandResults(query) {
    const box = $('#command-results');
    if (!box) return;
    const choices = commandChoices(query);
    const normalized = String(query || '').trim().toLowerCase();
    const searchMatches = normalized.length >= 2 && state.workspaceSearch.trim().toLowerCase() === normalized
      ? state.workspaceResults.slice(0, 6) : [];
    const commandHtml = choices.map((item,index)=>`<button class="command-result ${index===0?'selected':''}" data-action="execute-command" data-command="${esc(item.command)}"><b>${esc(item.label)}</b><small>${esc(item.detail)}</small></button>`).join('');
    const searchHtml = searchMatches.length
      ? `<div class="command-results-caption">WORKSPACE MATCHES</div>${searchMatches.map((item,index)=>`<button class="command-result command-workspace-result" data-action="command-search-open-result" data-index="${index}"><b>${esc(item.title)}</b><small>${esc(item.category)} · ${esc(item.detail||'')}</small></button>`).join('')}`
      : '';
    box.innerHTML = `${commandHtml ? `<div class="command-results-caption">COMMANDS & ACTIONS</div>${commandHtml}` : ''}${searchHtml}` || '<div class="command-empty">No matching command or workspace result.</div>';
    box.classList.remove('hidden');
  }

  function hideCommandResults() { $('#command-results')?.classList.add('hidden'); }

  function canExecuteWorkbenchCommand(command) {
    if (command.startsWith('view:')) return canOpenView(command.slice(5));
    switch (command) {
      case 'new-project': return canOpenView('settings');
      case 'docs-ecosystem': return canOpenView('docs');
      case 'docs-project': return Boolean(state.project) && canOpenView('docs');
      case 'open-stage': case 'open-prod': return Boolean(state.project);
      case 'run-query': return Boolean(state.project) && canOpenView('database');
      case 'test-service': return canOpenView('services');
      case 'format-sql': return canFormatSqlEditor($('#code-input'));
      case 'undo': case 'redo': return Boolean($('#code-input:not([readonly])'));
      default: return true;
    }
  }

  function workbenchMenuCommands(menu) {
    const sideLabel = state.navbarSide === 'right'
      ? adminCopy('Move explorer to the left','انتقال کاوشگر به چپ')
      : adminCopy('Move explorer to the right','انتقال کاوشگر به راست');
    const menus = {
      file: [
        [adminCopy('New Project','پروژهٔ جدید'),'new-project','plus'],
        [text('projects','Projects'),'view:projects','folder'],
        [adminCopy('Refresh workspace','بازخوانی فضای کاری'),'refresh-workspace','refresh'],
        [text('files','File Explorer'),'view:files','explorer'],
        [text('settings','Jali Settings'),'view:settings','settings']
      ],
      edit: [
        [adminCopy('Undo','واگرد'),'undo','back'],
        [adminCopy('Redo','بازانجام'),'redo','forward'],
        [adminCopy('Find in workspace','جستجو در فضای کاری'),'view:search','search'],
        [adminCopy('Format SQL','قالب‌بندی SQL'),'format-sql','code']
      ],
      view: [
        [text('dashboard','Dashboard'),'view:dashboard','dashboard'],
        [text('docs','Documentation'),'docs-ecosystem','book'],
        [state.theme === 'dark' ? adminCopy('Switch to light theme','تغییر به پوسته روشن') : adminCopy('Switch to dark theme','تغییر به پوسته تیره'),'toggle-theme',state.theme === 'dark' ? 'sun' : 'moon'],
        [sideLabel,'toggle-navbar','sidebar']
      ],
      go: nav.flatMap(group=>group.items.map(([id,label,icon])=>[workbenchViewLabel(id,label),`view:${id}`,icon])),
      run: [
        [text('takeStage','Open Stage'),'open-stage','external'],
        [text('takeProd','Open Production'),'open-prod','external'],
        [adminCopy('Run SQL query','اجرای کوئری SQL'),'run-query','run'],
        [adminCopy('Test Web Service','آزمایش وب‌سرویس'),'test-service','web']
      ],
      help: [
        [adminCopy('Jali Ecosystem handbook','راهنمای بوم‌سازگان Jali'),'docs-ecosystem','book'],
        [adminCopy('Project Documentation','مستندات پروژه'),'docs-project','docs'],
        [adminCopy('Keyboard shortcuts','میان‌برهای صفحه‌کلید'),'shortcuts','list']
      ]
    };
    return (menus[menu] || []).filter(([,command])=>canExecuteWorkbenchCommand(command));
  }

  function closeWorkbenchMenu(restoreFocus = false) {
    const trigger = workbenchMenuTrigger;
    workbenchMenuTrigger = null;
    hoveredWorkbenchMenuTrigger = null;
    if (!trigger?.isConnected) return;
    trigger.setAttribute('aria-expanded','false');
    $('#workbench-header-menu').hidden = true;
    if (restoreFocus) trigger.focus({ preventScroll: true });
  }

  function positionWorkbenchMenu(panel, trigger) {
    const parent = panel.parentElement;
    const bounds = parent.getBoundingClientRect();
    const anchor = trigger.getBoundingClientRect();
    if (!bounds.width || !parent.offsetWidth || !trigger.getClientRects().length) {
      closeWorkbenchMenu();
      return;
    }
    const scale = bounds.width / parent.offsetWidth;
    panel.style.maxWidth = `${(document.documentElement.clientWidth - 16) / scale}px`;
    const width = panel.offsetWidth * scale;
    const start = document.documentElement.dir === 'rtl' ? anchor.right - width : anchor.left;
    const safeLeft = Math.max(8, Math.min(start, document.documentElement.clientWidth - width - 8));
    panel.style.left = `${(safeLeft - bounds.left) / scale}px`;
    panel.style.maxHeight = `${Math.max(50, (document.documentElement.clientHeight - bounds.bottom - 8) / scale)}px`;
  }

  function openWorkbenchMenu(trigger, menu = trigger.dataset.workbenchMenu, focusLast = false) {
    const panel = $('#workbench-header-menu');
    if (!panel) return;
    closeWorkbenchMenu();
    hideCommandResults();
    workbenchMenuTrigger = trigger;
    trigger.setAttribute('aria-expanded','true');
    if (trigger.dataset.workbenchMenu !== 'compact') {
      $$('[role="menubar"] [data-workbench-menu]').forEach(item=>{ item.tabIndex = item===trigger ? 0 : -1; });
    }
    panel.dataset.workbenchMenuOpen = menu;
    panel.setAttribute('aria-label',menu === 'compact' ? adminCopy('Workbench menus','منوهای محیط کار') : adminCopy(...workbenchMenuNames[menu]));
    const categories = Object.entries(workbenchMenuNames).map(([name,label])=>
      `<button type="button" role="menuitem" tabindex="-1" data-workbench-menu-category="${name}">${esc(adminCopy(...label))}${ico('chevron',13)}</button>`).join('');
    const back = trigger.dataset.workbenchMenu === 'compact' && menu !== 'compact'
      ? `<button type="button" role="menuitem" tabindex="-1" data-workbench-menu-category="compact">${ico('back',15)}<span>${esc(adminCopy('All menus','همهٔ منوها'))}</span></button>` : '';
    const commands = workbenchMenuCommands(menu).map(([label,command,icon])=>
      `<button type="button" role="menuitem" tabindex="-1" data-action="execute-command" data-command="${esc(command)}">${ico(icon,15)}<span>${esc(label)}</span></button>`).join('');
    panel.innerHTML = menu === 'compact' ? categories : `${back}${commands || `<div role="menuitem" tabindex="-1" aria-disabled="true">${esc(adminCopy('No commands available','فرمانی در دسترس نیست'))}</div>`}`;
    panel.tabIndex = -1;
    panel.hidden = false;
    positionWorkbenchMenu(panel, trigger);
    const items = $$('[role="menuitem"]',panel);
    (items[focusLast ? items.length - 1 : 0] || panel).focus({ preventScroll: true });
  }

  document.addEventListener('click', event => {
    const trigger = event.target.closest('[data-workbench-menu]');
    if (trigger) {
      if (event.detail && hoveredWorkbenchMenuTrigger === trigger) {
        hoveredWorkbenchMenuTrigger = null;
        return;
      }
      if (workbenchMenuTrigger === trigger) closeWorkbenchMenu(true);
      else openWorkbenchMenu(trigger);
      return;
    }
    const category = event.target.closest('[data-workbench-menu-category]');
    if (category && workbenchMenuTrigger) openWorkbenchMenu(workbenchMenuTrigger,category.dataset.workbenchMenuCategory);
  });

  document.addEventListener('pointerover', event => {
    if (event.pointerType !== 'mouse' || !workbenchMenuTrigger) return;
    const trigger = event.target.closest('[role="menubar"] [data-workbench-menu]');
    if (!trigger || trigger === workbenchMenuTrigger) return;
    openWorkbenchMenu(trigger);
    hoveredWorkbenchMenuTrigger = trigger;
  });

  document.addEventListener('pointerout', event => {
    if (!hoveredWorkbenchMenuTrigger || event.pointerType !== 'mouse') return;
    if (hoveredWorkbenchMenuTrigger.contains(event.target) && !hoveredWorkbenchMenuTrigger.contains(event.relatedTarget)) {
      hoveredWorkbenchMenuTrigger = null;
    }
  });

  document.addEventListener('focusin', event => {
    if (workbenchMenuTrigger && !event.target.closest('.menubar')) closeWorkbenchMenu();
    if (workbenchSidebarOpen && !event.target.closest('.side-panel,[data-workbench-sidebar-toggle]')) setWorkbenchSidebarOpen(false);
  });

  document.addEventListener('keydown', event => {
    const panel = event.target.closest('#workbench-header-menu');
    const trigger = event.target.closest('[data-workbench-menu]');
    if (!panel && !trigger) return;
    const { key } = event;
    if (key === 'Tab' && workbenchMenuTrigger) { closeWorkbenchMenu(true); return; }
    if (key === 'Escape' && workbenchMenuTrigger) {
      event.preventDefault();
      event.stopImmediatePropagation();
      closeWorkbenchMenu(true);
      return;
    }

    if (panel && ['ArrowDown','ArrowUp','Home','End'].includes(key)) {
      const items = $$('[role="menuitem"]',panel);
      if (!items.length) return;
      const current = items.indexOf(document.activeElement);
      const next = key === 'Home' ? 0 : key === 'End' ? items.length - 1
        : (current + (key === 'ArrowDown' ? 1 : -1) + items.length) % items.length;
      event.preventDefault();
      items[next].focus();
      return;
    }

    if (trigger && ['ArrowDown','ArrowUp'].includes(key)) {
      event.preventDefault();
      openWorkbenchMenu(trigger,trigger.dataset.workbenchMenu,key === 'ArrowUp');
      return;
    }

    const currentTrigger = trigger || workbenchMenuTrigger;
    if (!currentTrigger?.matches('[role="menuitem"]') || !['ArrowLeft','ArrowRight','Home','End'].includes(key)) return;
    const triggers = $$('[data-workbench-menu]',currentTrigger.parentElement);
    const step = (key === 'ArrowRight' ? 1 : -1) * (document.documentElement.dir === 'rtl' ? -1 : 1);
    const index = key === 'Home' ? 0 : key === 'End' ? triggers.length - 1
      : (triggers.indexOf(currentTrigger) + step + triggers.length) % triggers.length;
    const target = triggers[index];
    event.preventDefault();
    if (workbenchMenuTrigger) openWorkbenchMenu(target);
    else {
      currentTrigger.tabIndex = -1;
      target.tabIndex = 0;
      target.focus();
    }
  }, true);

  function setWorkbenchSidebarOpen(open, restoreFocus = false) {
    const toggle = $('[data-workbench-sidebar-toggle]');
    if (!toggle) return;
    workbenchSidebarOpen = open;
    toggle.closest('.workbench').dataset.sidebarOpen = String(open);
    toggle.setAttribute('aria-expanded',String(open));
    if (restoreFocus) toggle.focus({ preventScroll: true });
    if (open) $('#project-select')?.focus({ preventScroll: true });
  }

  function workbenchPaneMetrics(sidebar) {
    const body = sidebar.parentElement;
    const main = $('.editor-group',body);
    const scale = body.getBoundingClientRect().width / (body.offsetWidth || 1);
    const max = Math.min(440, Math.floor(body.offsetWidth * 0.44));
    return { min: 150, max, scale: scale || 1, direction: sidebar.getBoundingClientRect().right <= main.getBoundingClientRect().left + 1 ? 1 : -1 };
  }

  function updateWorkbenchPaneValue(sidebar) {
    const handle = $('[data-workbench-pane-resizer]',sidebar);
    if (!handle.getClientRects().length) return;
    const { min, max } = workbenchPaneMetrics(sidebar);
    handle.setAttribute('aria-valuemin',min);
    handle.setAttribute('aria-valuemax',max);
    handle.setAttribute('aria-valuenow',sidebar.offsetWidth);
  }

  function resizeWorkbenchPane(sidebar, width, store = false) {
    const { min, max } = workbenchPaneMetrics(sidebar);
    const next = Math.min(max, Math.max(min, Math.round(width)));
    const workbench = sidebar.closest('.workbench');
    if (width !== null) workbench.style.setProperty('--workspace-sidebar-width',`${next}px`);
    else workbench.style.removeProperty('--workspace-sidebar-width');
    if (store) {
      workbenchSidebarWidth = width !== null ? next : 0;
      localStorage.setItem('jali-workbench-sidebar-width',String(workbenchSidebarWidth));
    }
    updateWorkbenchPaneValue(sidebar);
  }

  document.addEventListener('pointerdown', event => {
    if (workbenchMenuTrigger && !event.target.closest('.menubar')) closeWorkbenchMenu();
    const handle = event.target.closest('[data-workbench-pane-resizer]');
    if (!handle || !event.isPrimary || event.button !== 0) return;
    const sidebar = handle.closest('.side-panel');
    const { direction, scale } = workbenchPaneMetrics(sidebar);
    workbenchPaneDrag = { handle, sidebar, pointerId: event.pointerId, startX: event.clientX, startWidth: sidebar.offsetWidth, direction, scale };
    handle.setPointerCapture(event.pointerId);
    handle.focus({ preventScroll: true });
    sidebar.closest('.workbench').classList.add('workspace-resizing');
    event.preventDefault();
  });

  document.addEventListener('pointermove', event => {
    const drag = workbenchPaneDrag;
    if (drag?.pointerId !== event.pointerId || !drag.sidebar.isConnected) return;
    const signedDelta = (event.clientX - drag.startX) * drag.direction / drag.scale;
    resizeWorkbenchPane(drag.sidebar,drag.startWidth + signedDelta);
  });

  function endWorkbenchPaneDrag(event) {
    const drag = workbenchPaneDrag;
    if (drag?.pointerId !== event.pointerId) return;
    workbenchPaneDrag = null;
    if (!drag.sidebar.isConnected) return;
    drag.sidebar.closest('.workbench').classList.remove('workspace-resizing');
    if (drag.sidebar.offsetWidth && drag.sidebar.offsetWidth !== drag.startWidth) resizeWorkbenchPane(drag.sidebar,drag.sidebar.offsetWidth,true);
  }

  document.addEventListener('pointerup',endWorkbenchPaneDrag);
  document.addEventListener('pointercancel',endWorkbenchPaneDrag);
  document.addEventListener('lostpointercapture',endWorkbenchPaneDrag);
  document.addEventListener('dblclick', event => {
    const handle = event.target.closest('[data-workbench-pane-resizer]');
    if (handle) resizeWorkbenchPane(handle.closest('.side-panel'),null,true);
  });

  document.addEventListener('keydown', event => {
    const handle = event.target.closest('[data-workbench-pane-resizer]');
    if (handle && ['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) {
      const sidebar = handle.closest('.side-panel');
      const { min, max, direction } = workbenchPaneMetrics(sidebar);
      const delta = direction * (event.key === 'ArrowRight' ? 1 : -1) * (event.shiftKey ? 40 : 10);
      const width = event.key === 'Home' ? min : event.key === 'End' ? max : sidebar.offsetWidth + delta;
      event.preventDefault();
      resizeWorkbenchPane(sidebar,width,true);
    }
    if (event.key === 'Escape' && workbenchSidebarOpen && !$(':is(dialog[open],#modal-root .modal-backdrop,#workbench-header-menu:not([hidden]))')) {
      event.preventDefault();
      setWorkbenchSidebarOpen(false,true);
    }
  });

  document.addEventListener('click', event => {
    if (event.target.closest('[data-workbench-sidebar-toggle]')) setWorkbenchSidebarOpen(!workbenchSidebarOpen,workbenchSidebarOpen);
    if (workbenchSidebarOpen && event.target.closest('.workbench-sidebar-backdrop')) setWorkbenchSidebarOpen(false,true);
  });

  document.addEventListener('click', event => {
    const toggle = event.target.closest('[data-builder-explorer-toggle]');
    if (!toggle) return;
    state.builderExplorerOpen = toggle.getAttribute('aria-expanded') !== 'true';
    toggle.setAttribute('aria-expanded',String(state.builderExplorerOpen));
    toggle.closest('.builder-layout').dataset.builderExplorerOpen = String(state.builderExplorerOpen);
  });

  window.addEventListener('resize',()=>{
    const sidebar = $('#workbench-sidebar');
    if (sidebar) updateWorkbenchPaneValue(sidebar);
    if (workbenchSidebarOpen && !matchMedia('(max-width: 680px)').matches) setWorkbenchSidebarOpen(false);
    if (workbenchMenuTrigger) positionWorkbenchMenu($('#workbench-header-menu'),workbenchMenuTrigger);
  });

  async function executeWorkbenchCommand(command) {
    const value = String(command || '');
    closeWorkbenchMenu(true);
    if (!canExecuteWorkbenchCommand(value)) {
      toast(adminCopy('This command is unavailable in the current workspace.','این فرمان در فضای کاری کنونی در دسترس نیست.'),'warning');
      return;
    }
    if (value.startsWith('view:')) { closeModal(true); await setView(value.slice(5)); return; }
    switch(value) {
      case 'new-project': projectModal(); return;
      case 'open-stage': closeModal(true); openStageInNewTab(); return;
      case 'open-prod': closeModal(true); openProductionInNewTab(); return;
      case 'run-query':
        closeModal(true);
        if (state.view !== 'database') await setView('database');
        state.dbEnv='STAGE'; state.dbEnvironment='STAGE';
        if (state.project) await refreshDatabaseMetadata();
        state.dbObjectTab = 'query'; render();
        if ($('#code-input')) await runDatabaseQuery(); else toast('Open a Stage query tab and enter SQL before running.','info');
        return;
      case 'test-service': closeModal(true); if (state.view !== 'services') await setView('services'); openServiceTestDialog(); return;
      case 'toggle-theme': closeModal(true); applyTheme(state.theme==='dark'?'light':'dark'); return;
      case 'toggle-navbar': closeModal(true); updateAppearancePreference('navbarSide',state.navbarSide==='left'?'right':'left'); render(); return;
      case 'refresh-workspace': closeModal(true); await refreshWorkspace(); render(); toast('Workspace refreshed.','success'); return;
      case 'format-sql': closeModal(true); formatActiveSqlEditor(); return;
      case 'undo': case 'redo':
        closeModal(true);
        if (state.view==='database' && state.dbObjectTab==='query') restoreQueryHistory(value);
        else { $('#code-input')?.focus(); document.execCommand(value); }
        return;
      case 'docs-ecosystem': closeModal(true); state.docsMode='ecosystem'; await setView('docs'); return;
      case 'docs-project': closeModal(true); state.docsMode='project'; await setView('docs'); return;
      case 'shortcuts': openModal('Workbench keyboard shortcuts',`<div class="shortcut-list">
        <div><kbd>Ctrl</kbd> + <kbd>P</kbd><span>Open command center</span></div>
        <div><kbd>Ctrl</kbd> + <kbd>Space</kbd><span>Open editor suggestions</span></div>
        <div><kbd>Tab</kbd><span>Accept the visible suggestion or indent</span></div>
        <div><kbd>Shift</kbd> + <kbd>Tab</kbd><span>Outdent in the editor</span></div>
        <div><kbd>Esc</kbd> then <kbd>Tab</kbd><span>Move focus out of the editor</span></div>
        <div><kbd>Ctrl</kbd> + <kbd>M</kbd><span>Toggle whether Tab moves focus</span></div>
        <div><kbd>Enter</kbd><span>Run a workspace search or select a command</span></div>
        <div><kbd>Esc</kbd><span>Close the current dialog or command list</span></div>
      </div>`,btn('Close','close-modal','secondary')); return;
      default:
        if (value.startsWith('search:')) { closeModal(true); state.workspaceSearch=value.slice(7); await setView('search'); return; }
        toast('Command is not available in the current workspace.','warning');
    }
  }

  async function openWorkspaceSearchResult(result) {
    if (!result) return;
    if (result.action === 'database') {
      state.dbEnv='STAGE'; state.dbEnvironment='STAGE';
      await setView('database');
      await openDatabaseObject(result.kind || 'table',result.name,result.schema || 'dbo');
      return;
    }
    if (result.action === 'artifact') {
      const kind = result.kind;
      if (kind === 'page' || kind === 'component') {
        await openArtifactInBuilder(kind,result.name);
        if (result.path && state.activeFilePaths.includes(result.path)) { state.activeFilePath=result.path; render(); }
        return;
      }
      if (kind === 'ws.easy' || kind === 'ws.java') {
        await openServiceInEditor(kind,result.name);
        if (result.path && state.activeFilePaths.includes(result.path)) { state.activeFilePath=result.path; render(); }
        return;
      }
      if (['ws.package','shared.js','shared.css'].includes(kind)) {
        await openSharedArtifact(kind,result.name);
        if (result.path && state.activeFilePaths.includes(result.path)) { state.activeFilePath=result.path; render(); }
        return;
      }
      if (['table','procedure','view','function','database-script'].includes(kind)) {
        await setView('vc');
        if (state.view === 'vc') await selectVcArtifact(kind,result.name);
        return;
      }
    }
    if (result.action === 'docs-project' || result.action === 'docs-ecosystem') {
      state.docsMode = result.action === 'docs-project' ? 'project' : 'ecosystem';
      return setView('docs');
    }
  }

  function writeWorkbenchLocation(view, replace = false) {
    const route = new URLSearchParams({ view });
    if (view === 'settings') {
      const section = Array.from(settingsSections).find(([, label]) => label === state.settingsSection);
      if (section) route.set('section', section[0]);
    }
    const hash = `#${route}`;
    if (window.location.hash === hash) return;
    if (replace) window.history.replaceState(null, '', hash);
    else window.history.pushState(null, '', hash);
  }

  async function openWorkbenchLocation(useDefault = false) {
    if (!state.userInfo || state.userInfo.mustChangePassword) return false;
    if (projectSwitch) {
      projectSwitch.restoreLocation = true;
      return true;
    }
    const fragment = window.location.hash.slice(1);
    if (fragment.startsWith('doc-')) {
      let anchor;
      try {
        anchor = decodeURIComponent(fragment);
      } catch {
        return false;
      }
      if (state.view !== 'docs' || state.docsMode !== 'ecosystem') {
        state.docsMode = 'ecosystem';
        await setView('docs', { fromLocation: true });
      }
      if (state.view === 'docs' && window.location.hash.slice(1) === fragment) {
        document.getElementById(anchor)?.scrollIntoView({ block: 'start' });
      }
      return true;
    }
    const route = new URLSearchParams(fragment);
    const view = route.get('view') ?? (useDefault ? 'dashboard' : null);
    if (view === null) return false;
    await setView(view, { fromLocation: true, settingsSection: settingsSections.get(route.get('section')) || 'General' });
    return true;
  }

  window.addEventListener('hashchange', () => { void openWorkbenchLocation(true); });

  async function setView(view, { fromLocation = false, settingsSection } = {}) {
    if (projectSwitch) return;
    if (!canOpenView(view)) {
      if (fromLocation) {
        stopServerLogsPolling();
        state.view = 'access-denied';
        render();
      } else {
        toast(adminCopy('Your current role does not grant access to this view.', 'نقش کنونی شما اجازهٔ باز کردن این بخش را نمی‌دهد.'),'warning');
      }
      return;
    }
    if (view === 'backup') {
      view = 'settings';
      settingsSection = databaseBackupSection;
    }
    if (view === 'settings') {
      const previousSection = state.settingsSection;
      state.settingsSection = settingsSection || (previousSection === databaseBackupSection ? 'General' : previousSection);
    }
    if (view !== 'logs') stopServerLogsPolling();

    if (workbenchSidebarOpen) setWorkbenchSidebarOpen(false);
    state.view = view;
    state.showDeps = false;
    if (!fromLocation) writeWorkbenchLocation(view);
    render();
    const scope = { session: sessionVersion, project: state.project };
    const stillOpen = () => state.view === view && !projectSwitch && scope.session === sessionVersion && scope.project === state.project;

    try {
      if (view === 'users') {
        await loadAdminAccess();
      } else if (view === 'security-audit') {
        await loadSecurityAudit();
      } else if (view === 'account-security') {
        await loadAccountSecurity();
      } else if (view === 'logs') {
        await loadServerLogs(false);
        if (stillOpen()) startServerLogsPolling();
      } else if (view === 'docs') {
        state.docsLoading = true;
        render();
        const outcomes = await Promise.allSettled([
          loadEcosystemGuide(),
          state.project ? loadProjectDocumentation() : Promise.resolve(null)
        ]);
        state.docsLoading = false;
        const failure = outcomes.find(item => item.status === 'rejected');
        if (failure) state.projectDocsError = failure.reason?.message || 'Documentation source unavailable.';
        if (stillOpen()) render();
      } else if (view === 'servers' && state.userInfo?.administrator) {
        try { await loadSettings(); } catch (_) { }
        if (stillOpen()) render();
      } else if (view === 'settings' || view === 'security') {
        if (view === 'settings' && state.settingsSection === databaseBackupSection) {
          await requestDatabaseBackup();
        } else if (view === 'security' || !['Appearance','Localization','About'].includes(state.settingsSection)) {
          try { await loadSettings(); } catch (_) { }
          if (stillOpen()) render();
        }
      } else if (view === 'search') {
        await loadEcosystemGuide().catch(error => console.warn('Jali handbook unavailable to search:', error));
        if (!stillOpen()) return;
        if (state.workspaceSearch.trim().length >= 2) await runWorkspaceSearch(state.workspaceSearch);
        else render();
      } else if (view === 'database') {
        if (state.project) await refreshDatabaseMetadata();
        if (stillOpen()) render();
      } else if (view === 'deploy') {
        if (state.project) await refreshDeployments();
        if (stillOpen()) render();
      } else if (view === 'files') {
        state.filePath = [];
        state.selectedFile = null;
        if (state.project) await loadFileDirectory();
        if (stillOpen()) render();
      } else if (view === 'ui') {
        const page = state.activeArtifact?.kind === state.builderKind
          ? state.activeArtifact
          : artifacts.find(a => a.kind === state.builderKind && a.activeVersion) || null;
        if (page && (!state.sourceLoaded || state.activeArtifact?.kind !== page.kind || state.activeArtifact?.name !== page.name)) {
          await openArtifactInBuilder(page.kind, page.name);
        }
      } else if (view === 'services') {
        await refreshServiceMetadata();
        if (!stillOpen()) return;
        await refreshArtifacts();
        if (!stillOpen()) return;
        const kind = state.serviceTab === 'easy' ? 'ws.easy' : 'ws.java';
        const current = state.activeArtifact?.kind === kind ? state.activeArtifact : null;
        const service = current || artifacts.find(a => a.kind === kind && a.activeVersion) || artifacts.find(a => a.kind === kind) || null;
        if (service && (state.activeArtifact?.kind !== kind || state.activeArtifact?.name !== service.name || !state.sourceLoaded)) {
          await openServiceInEditor(kind, service.name);
        } else render();
      } else if (view === 'libraries') {
        await refreshArtifacts();
        if (!stillOpen()) return;
        const kinds = state.libraryTab === 'java' ? ['ws.package'] : state.libraryTab === 'js' ? ['shared.js'] : ['shared.css'];
        const item = artifacts.find(a => kinds.includes(a.kind) && a.activeVersion)
          || artifacts.find(a => kinds.includes(a.kind)) || null;
        if (item && (state.activeArtifact?.kind !== item.kind || state.activeArtifact?.name !== item.name || !state.sourceLoaded)) {
          await openSharedArtifact(item.kind, item.name);
        } else render();
      } else if (view === 'vc') {
        const item = artifacts.find(a => a.kind === state.activeArtifact?.kind && a.name === state.activeArtifact?.name)
          || artifacts.find(a => a.kind === 'page')
          || artifacts.find(a => a.kind === 'component')
          || artifacts.find(a => ['ws.easy','ws.java','ws.package'].includes(a.kind))
          || artifacts[0];
        if (item && (!state.vcVersions.length || state.activeArtifact?.kind !== item.kind || state.vcArtifact !== item.name)) {
          await selectVcArtifact(item.kind, item.name);
        }
      }
    } catch (error) {
      if (!stillOpen()) return;
      console.error(`Could not open Jali module: ${view}`, error);
      toast(`Could not open ${view}: ${error.message || 'module initialization failed'}`, 'error');
    }
  }
  function toast(message,kind='info') { const root=$('#toast-root'); const el=document.createElement('div'); el.className=`toast ${kind}`; el.innerHTML=`<span>${kind==='success'?'✓':kind==='error'?'!':'●'}</span>${esc(message)}`; root.appendChild(el); setTimeout(()=>el.classList.add('show'),10); setTimeout(()=>{el.classList.remove('show');setTimeout(()=>el.remove(),250)},2600); }

  function openModal(title,body,actions='') {
    const root=$('#modal-root');
    if(!root) return;
    if (!root.contains(document.activeElement)) modalTrigger = document.activeElement;
    root.innerHTML=`<div class="modal-backdrop" data-action="backdrop-close"><section class="modal-window" role="dialog" aria-modal="true" aria-labelledby="jali-modal-title"><div class="modal-head"><b id="jali-modal-title">${esc(title)}</b><button type="button" class="icon-btn" data-modal-close data-action="close-modal" aria-label="Close dialog">×</button></div><div class="modal-body">${body}</div><div class="modal-actions">${actions||btn('Close','close-modal','secondary')}</div></section></div>`;
    document.body.classList.add('jali-modal-open');
    queueMicrotask(() => {
      const field = root.querySelector('.modal-window :is(input:not([type=hidden]), select, textarea):not([disabled])');
      (field || root.querySelector('[data-modal-close]'))?.focus();
    });
  }
  function closeModal(force = false) {
    const root = $('#modal-root');
    if (!force && activeAuthenticationDialog?.open) return false;
    if (root) root.replaceChildren();
    document.body.classList.remove('jali-modal-open');
    state.pendingSqlScript = null;
    if (modalTrigger?.isConnected) modalTrigger.focus();
    modalTrigger = null;
    return true;
  }
  function projectModal() {
    const title = adminCopy('Create project', 'ساخت پروژه');
    openModal(title,`
      <label>${esc(adminCopy('Project name', 'نام پروژه'))}<input id="new-project-name" placeholder="My Application" required></label>
      <label>${esc(adminCopy('Project code', 'کد پروژه'))}<input id="new-project-code" placeholder="MYAPP" dir="ltr" required></label>
      <div class="two-fields">
        <label>${esc(adminCopy('Stage port', 'درگاه مرحله'))}<input id="new-project-stage-port" value="8081" inputmode="numeric" dir="ltr" required></label>
        <label>${esc(adminCopy('Production port', 'درگاه پروداکشن'))}<input id="new-project-prod-port" value="8082" inputmode="numeric" dir="ltr" required></label>
      </div>
      <label>${esc(adminCopy('Stage context', 'مسیر مرحله'))}<input id="new-project-stage-context" value="/stage/MYAPP/" dir="ltr" required></label>
      <label>${esc(adminCopy('Production context', 'مسیر پروداکشن'))}<input id="new-project-prod-context" value="/myapp/" dir="ltr" required></label>
      <p id="new-project-error" role="alert" class="notice-line warning"></p>`,
      `${btn(esc(adminCopy('Cancel', 'لغو')), 'close-modal')}${btn(esc(title), 'new-project-confirm', 'primary')}`);
  }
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
    input.addEventListener('input',event=>{
      if (editorTabEscapeInput === input) editorTabEscapeInput = null;
      renderSyntax();
      if (!event.isComposing && !applyingEditorEdit) maybeSuggest(input);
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
      if (!input.readOnly && state.activeFilePath && isArtifactEditing() && draftMatchesEditor(localDraftContext)) {
        state.activeFiles[state.activeFilePath] = input.value;
        rememberLocalDraft();
        const marker = $('.tab-unsaved');
        if (marker) marker.textContent = '●';
      }
    });
    input.addEventListener('scroll',()=>{pre.scrollTop=input.scrollTop;pre.scrollLeft=input.scrollLeft;gutter.scrollTop=input.scrollTop;});
    input.addEventListener('pointerdown', hideSuggestions);
    input.addEventListener('compositionstart', hideSuggestions);
    input.addEventListener('compositionend', () => maybeSuggest(input));
    input.addEventListener('blur', event => {
      if (editorTabEscapeInput === input) editorTabEscapeInput = null;
      if (!$('#suggestion-list')?.contains(event.relatedTarget)) hideSuggestions();
    });
    $('#editor-suggestion-options')?.addEventListener('pointerdown', event => {
      if (event.target.closest('button')) event.preventDefault();
    });
    input.addEventListener('keydown',e=>{
      if (e.defaultPrevented || e.isComposing || input.readOnly || input.disabled) return;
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
      handleEditorKey(e, input);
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
  let editorCompletion = null;
  let applyingEditorEdit = false;
  let editorTabMovesFocus = false;
  let editorTabEscapeInput = null;
  const editorTabWidth = 4;

  function canCompleteIn(input) {
    return Boolean(input?.dataset.editorLanguage && !input.readOnly && !input.disabled);
  }

  const sourceCompletionCatalog = {
    javascript: [
      'const', 'let', 'function', 'async function', 'await', 'export', 'import', 'return',
      'fetch()', 'setTimeout()', 'Promise.all()', 'JSON.parse()', 'JSON.stringify()',
      'console.log()', 'console.error()', 'document.querySelector()', 'document.querySelectorAll()',
      'document.createElement()', 'document.addEventListener()',
      'JaliUtils.webServices', 'JaliUtils.webServiceDefinitions', 'JaliUtils.projectCode',
      'JaliUtils.callService()', 'JaliUtils.getInfoFromApi()', 'JaliUtils.getFileUrl()',
      'JaliUtils.imageUrl()', 'JaliUtils.uploadFile()', 'JaliUtils.downloadFile()',
      'JaliUtils.retrieveFileByAddress()', 'JaliUtils.dataStore.createTable()',
      'JaliUtils.dataStore.insert()', 'JaliUtils.dataStore.select()', 'JaliUtils.dataStore.update()',
      'JaliUtils.dataStore.delete()', 'JaliUtils.dataStore.first()', 'JaliUtils.dataStore.count()'
    ],
    java: [
      'package', 'import', 'public', 'private', 'protected', 'class', 'extends', 'return',
      'String', 'Object', 'List', 'Map', 'List.of()', 'Map.of()', 'JaliContext', 'JaliModule',
      'JaliUtils.runQuery()', 'JaliUtils.runUpdate()', 'JaliUtils.input()', 'JaliUtils.now()',
      'JaliUtils.requestMethod()', 'JaliUtils.requestPath()', 'JaliUtils.parseBody()',
      'JaliUtils.parseUrl()', 'JaliUtils.readTextFile()', 'JaliUtils.saveFile()',
      'context.projectCode()', 'context.environment()', 'context.inputs()',
      'context.input()', 'context.inputString()', 'context.inputInt()', 'context.inputLong()',
      'context.inputBoolean()', 'context.body()', 'context.urlParameters()'
    ],
    html: [
      'a', 'article', 'aside', 'button', 'div', 'fieldset', 'footer', 'form', 'h1', 'h2',
      'header', 'img', 'input', 'label', 'li', 'link', 'main', 'nav', 'ol', 'option',
      'p', 'script', 'section', 'select', 'span', 'style', 'table', 'tbody', 'td',
      'textarea', 'th', 'thead', 'tr', 'ul'
    ],
    css: [
      'accent-color', 'align-items', 'background', 'background-color', 'border', 'border-radius',
      'box-shadow', 'color', 'display', 'flex', 'flex-direction', 'flex-wrap', 'font-size',
      'font-weight', 'gap', 'grid-template-columns', 'height', 'justify-content', 'line-height',
      'margin', 'margin-inline', 'max-width', 'min-width', 'overflow', 'padding',
      'padding-inline', 'position', 'text-align', 'transform', 'width',
      'calc()', 'clamp()', 'minmax()', 'repeat()', 'var()'
    ],
    json: ['false', 'null', 'true']
  };

  function sourceCompletionLanguage(language, before) {
    if (language !== 'html') return language;
    let active = 'html';
    for (const tag of before.matchAll(/<(\/?)(script|style)\b[^>]*>/gi)) {
      active = tag[1] ? 'html' : (tag[2].toLowerCase() === 'script' ? 'javascript' : 'css');
    }
    return active;
  }

  function completionContext(input, explicit) {
    if (!canCompleteIn(input) || input.selectionStart !== input.selectionEnd) return null;
    const value = input.value;
    const cursor = input.selectionStart;
    const before = value.slice(0, cursor);
    const after = value.slice(cursor);
    const language = sourceCompletionLanguage(input.dataset.editorLanguage, before);

    if (language === 'sql') {
      const match = before.match(/(\[[^\]\r\n]*|[A-Za-z_#$@][\w$#@]*)$/);
      const start = cursor - (match?.[0].length || 0);
      const prefix = before.slice(0, start);
      const qualified = prefix.match(/(\[[^\]\r\n]+\]|[A-Za-z_#$@][\w$#@]*)\s*\.\s*$/);
      const qualifier = qualified?.[1].replace(/^\[|\]$/g, '') || '';
      const chainStart = qualified?.index ?? start;
      const afterObjectKeyword = /\b(?:FROM|JOIN|INTO|UPDATE|TABLE|EXEC|PROCEDURE|FUNCTION|VIEW)\s*$/i.test(before.slice(0, chainStart));
      const afterClause = afterObjectKeyword || /\b(?:WHERE|ON|BY)\s+$/i.test(before);
      const token = match?.[0].replace(/^\[/, '') || '';
      const wordSuffix = after.match(/^[\w$#@]*/)[0];
      const suffix = match?.[0].startsWith('[') ? (after.match(/^[^\]\r\n]*\]/)?.[0] ?? wordSuffix) : wordSuffix;
      if (!token && !explicit && !qualifier && !afterClause) return null;
      return { input, value, cursor, start, end:cursor + suffix.length, token, language, qualifier, chainStart, afterObjectKeyword };
    }

    const pattern = language === 'html' ? /<\/?([A-Za-z][\w-]*|)$/
      : language === 'css' ? /([\w-]+)$/
      : /((?:[A-Za-z_$][\w$]*\.)*[A-Za-z_$][\w$]*\.?)$/;
    const match = before.match(pattern);
    const token = match?.[1] || '';
    if (!explicit && !match) return null;
    if (!explicit && language !== 'html' && token.length < 2) return null;
    if (language === 'html' && !match) return null;
    const suffix = after.match(language === 'html' || language === 'css' ? /^[\w-]*/ : /^[\w$]*/)[0];
    const cssProperty = language === 'css' && /(?:^|[;{])\s*[\w-]*$/.test(before.slice(before.lastIndexOf('\n') + 1));
    return { input, value, cursor, start:cursor - token.length, end:cursor + suffix.length, token, language, cssProperty };
  }

  function sourceSymbolSuggestions(source, language) {
    const symbols = new Map();
    const add = (name, kind) => {
      if (!symbols.has(name) || kind === 'function') {
        symbols.set(name, { label:name, kind, insertText:kind === 'function' ? name + '()' : name });
      }
    };
    // Collect declarations from the current source file.
    const code = source.replace(/\/\*[\s\S]*?\*\/|\/\/[^\r\n]*|(['"`])(?:\\[\s\S]|(?!\1)[^\\])*\1/g,
      part => part.replace(/[^\r\n]/g, ' '));
    if (language === 'javascript') {
      for (const match of code.matchAll(/\bfunction\s+([A-Za-z_$][\w$]*)\s*\(/g)) add(match[1], 'function');
      for (const match of code.matchAll(/\b(?:const|let|var|class)\s+([A-Za-z_$][\w$]*)(\s*=\s*(?:async\s+)?(?:(?:\([^)]*\)|[A-Za-z_$][\w$]*)\s*=>|function\b))?/g)) {
        add(match[1], match[2] ? 'function' : 'symbol');
      }
    } else if (language === 'java') {
      for (const match of code.matchAll(/\b(?:public|private|protected|static|final|synchronized)\s+(?:[\w.$<>?,\[\]]+\s+)+([A-Za-z_$][\w$]*)\s*\(/g)) {
        add(match[1], 'function');
      }
      for (const match of code.matchAll(/\b(?:class|interface|enum|record)\s+([A-Za-z_$][\w$]*)/g)) add(match[1], 'symbol');
    }
    return Array.from(symbols.values());
  }

  function sourceSuggestions(context) {
    const { language, value, cssProperty } = context;
    const symbols = language === 'javascript' || language === 'java' ? sourceSymbolSuggestions(value, language) : [];
    const detail = ({javascript:'JavaScript · Jali', java:'Java · Jali', html:'HTML', css:'CSS', json:'JSON'})[language];
    const builtIns = (sourceCompletionCatalog[language] || []).map(label => {
      const isCall = label.endsWith('()');
      const insertText = cssProperty && !isCall ? label + ': ' : label;
      return {
        label:language === 'html' ? '<' + label + '>' : label,
        detail,
        kind:isCall ? 'function' : 'completion',
        insertText
      };
    });
    return [...symbols, ...builtIns];
  }

  function sqlSuggestionCatalog() {
    const keywords=['SELECT','FROM','WHERE','JOIN','INNER JOIN','LEFT JOIN','RIGHT JOIN','FULL OUTER JOIN','ON','GROUP BY','ORDER BY','HAVING','DISTINCT','TOP','OFFSET','FETCH NEXT','AS','AND','OR','NOT','NULL','IS NULL','IS NOT NULL','IN','LIKE','BETWEEN','CASE','WHEN','THEN','ELSE','END','WITH','COUNT','COUNT_BIG','SUM','AVG','MIN','MAX','GETDATE','SYSDATETIMEOFFSET','SYSUTCDATETIME','COALESCE','ISNULL','CONVERT','CAST','ROW_NUMBER','OVER','PARTITION BY','CREATE OR ALTER PROCEDURE','CREATE OR ALTER VIEW','CREATE OR ALTER FUNCTION','BEGIN','END'];
    const quote = value => '[' + String(value).replaceAll(']', ']]') + ']';
    const objects = (state.dbSchemas || []).flatMap(schema => (schema.items || []).map(item => ({
      label:schema.name + '.' + item[1], detail:item[2] || item[0], kind:'object',
      insertText:quote(schema.name) + '.' + quote(item[1])
    })));
    const columns = (state.dbSelectedColumns || []).map(col => String(readField(col,'ColumnName') || '')).filter(Boolean).map(name => ({
      label:name, detail:'Selected table column', kind:'column', insertText:quote(name)
    }));
    return [...keywords.map(label => ({label,detail:'SQL keyword / function',kind:'keyword',insertText:label})), ...objects, ...columns];
  }

  function pickEditorSuggestions(items, context) {
    const { language, token, qualifier, afterObjectKeyword } = context;
    const term = token.toLowerCase();
    const seen = new Set();
    const ranked = [];
    for (const item of items) {
      if (typeof item.insertText !== 'string' || typeof item.label !== 'string') continue;
      if (language === 'sql' && qualifier) {
        if (afterObjectKeyword && (item.kind !== 'object' || !item.label.toLowerCase().startsWith(qualifier.toLowerCase() + '.'))) continue;
        if (!afterObjectKeyword && item.kind !== 'column') continue;
      }
      const label = item.label.replace(/^</, '').toLowerCase();
      const names = language === 'sql' && item.kind === 'object' ? [label, label.slice(label.indexOf('.') + 1)] : [label];
      const matchesPrefix = names.some(name => name.startsWith(term));
      if (!matchesPrefix && !(language === 'sql' && names.some(name => name.includes(term)))) continue;
      if (item.insertText === context.value.slice(context.start, context.end)) continue;
      const key = language === 'sql' ? item.insertText.toLowerCase() : item.insertText;
      if (seen.has(key)) continue;
      seen.add(key);
      const kindPriority = language === 'sql' && (afterObjectKeyword ? item.kind === 'object' : item.kind === 'keyword');
      ranked.push({ item, score:(matchesPrefix ? 2 : 0) + (kindPriority ? 1 : 0) });
    }
    return ranked.sort((a, b) => b.score - a.score).slice(0, 20).map(entry => entry.item);
  }

  function maybeSuggest(input) {
    showSuggestions(input, false);
  }

  function showSuggestions(input, explicit) {
    hideSuggestions();
    const context = completionContext(input, explicit);
    if (!context) return false;

    const mode = context.language === 'sql' ? activeSqlEditorMode() : null;
    if (context.language === 'sql' && !mode) return false;
    const session = { context, explicit, items:[], selected:0, userSelected:false, timer:null };
    editorCompletion = session;
    const local = mode ? sqlSuggestionCatalog() : sourceSuggestions(context);
    renderSuggestionItems(session, local);
    if (mode && state.project) {
      const project = state.project;
      const env = state.dbEnv;
      session.timer = setTimeout(async () => {
        try {
          const before = context.value.slice(0, context.cursor);
          const references = Array.from(before.matchAll(/\b(?:FROM|JOIN|UPDATE|INTO)\s+(?:\[([^\]]+)\]|([A-Za-z_][\w$#@]*))(?:\s*\.\s*(?:\[([^\]]+)\]|([A-Za-z_][\w$#@]*)))?/gi));
          const last = references.at(-1);
          const first = last?.[1] || last?.[2] || '';
          const second = last?.[3] || last?.[4] || '';
          const selected = state.dbSelectedObject;
          const referenceSchema = second ? first : (selected?.schema || (first ? 'dbo' : ''));
          const referenceTable = second || first || (selected?.kind === 'table' ? selected.name : '');
          const schema = context.afterObjectKeyword ? context.qualifier : referenceSchema;
          const table = context.afterObjectKeyword ? '' : referenceTable;
          const query = new URLSearchParams({ term:context.token, schema, table });
          const result = await jaliApi('/api/projects/' + encodeURIComponent(project) + '/database/' + env + '/suggestions?' + query);
          if (!editorCompletionCurrent(session) || document.activeElement !== input || state.project !== project || state.dbEnv !== env) return;
          renderSuggestionItems(session, [...(result.items || []), ...local]);
        } catch { /* Local completion remains available when metadata cannot be loaded. */ }
      }, 150);
    }
    return true;
  }

  function editorCompletionCurrent(session) {
    if (!session || session !== editorCompletion) return false;
    const { input, cursor, value } = session.context;
    return $('#code-input') === input && canCompleteIn(input)
      && input.value === value && input.selectionStart === cursor && input.selectionEnd === cursor;
  }

  function renderSuggestionItems(session, items) {
    const options = $('#editor-suggestion-options');
    if (!options) return;
    const selected = session.userSelected ? session.items[session.selected]?.insertText : null;
    session.items = pickEditorSuggestions(items, session.context);
    const selectedIndex = session.items.findIndex(item => item.insertText === selected);
    session.userSelected = selectedIndex !== -1;
    session.selected = Math.max(0, selectedIndex);
    const status = $('#editor-suggestion-status');
    const box = $('#suggestion-list');
    box.classList.toggle('hidden', !session.items.length);
    if (!session.items.length) {
      status.textContent = session.explicit ? adminCopy('No suggestions available.', 'پیشنهادی وجود ندارد.') : '';
      session.context.input.removeAttribute('aria-activedescendant');
      options.replaceChildren();
      return;
    }
    const label = ({sql:'SQL Server', javascript:'JavaScript', java:'Java', html:'HTML', css:'CSS', json:'JSON'})[session.context.language];
    $('#editor-suggestion-title').textContent = adminCopy(label + ' suggestions', 'پیشنهادهای ' + label);
    status.textContent = editorTabMovesFocus
      ? adminCopy(session.items.length + ' suggestions. Use the arrow keys to select and Enter to insert.', session.items.length + ' پیشنهاد. با کلیدهای جهت‌نما انتخاب کنید و با اینتر درج کنید.')
      : adminCopy(session.items.length + ' suggestions. Tab inserts the selected suggestion.', session.items.length + ' پیشنهاد. با کلید تب پیشنهاد انتخاب‌شده درج می‌شود.');
    options.innerHTML = session.items.map((item, index) => {
      const kind = ({object:'▦', column:'C', keyword:'SQL', function:'ƒ', symbol:'S'})[item.kind] || '•';
      return `<button id="editor-option-${index}" type="button" role="option" tabindex="-1" data-action="insert-suggestion" data-value="${esc(item.insertText)}"><span class="suggestion-kind" aria-hidden="true">${kind}</span><b>${esc(item.label)}</b><small>${esc(item.detail || '')}</small></button>`;
    }).join('');
    selectEditorSuggestion(session, session.selected);
  }

  function selectEditorSuggestion(session, index) {
    session.selected = index;
    const options = $$('#editor-suggestion-options [role="option"]');
    options.forEach((option, position) => {
      option.classList.toggle('selected', position === index);
      option.setAttribute('aria-selected', String(position === index));
    });
    const option = options[index];
    if (option) {
      session.context.input.setAttribute('aria-activedescendant', option.id);
      if (session.userSelected) option.scrollIntoView({ block:'nearest' });
    }
  }

  function hideSuggestions() {
    if (editorCompletion) {
      clearTimeout(editorCompletion.timer);
      editorCompletion.context.input.removeAttribute('aria-activedescendant');
      editorCompletion = null;
    }
    $('#suggestion-list')?.classList.add('hidden');
    const status = $('#editor-suggestion-status');
    if (status) status.textContent = '';
  }

  function handleEditorKey(event, input) {
    if (input.readOnly || input.disabled) return;
    if (event.ctrlKey && !event.metaKey && !event.altKey && !event.shiftKey && event.code === 'KeyM') {
      event.preventDefault();
      if (event.repeat) return;
      editorTabMovesFocus = !editorTabMovesFocus;
      editorTabEscapeInput = null;
      hideSuggestions();
      $('#editor-suggestion-status').textContent = editorTabMovesFocus
        ? adminCopy('Tab moves focus.', 'تب تمرکز را جابه‌جا می‌کند.')
        : adminCopy('Tab indents or accepts suggestions.', 'تب تورفتگی ایجاد می‌کند یا پیشنهاد را می‌پذیرد.');
      return;
    }
    if (canCompleteIn(input) && (event.ctrlKey || event.metaKey) && !event.altKey && event.code === 'Space') {
      event.preventDefault();
      editorTabEscapeInput = null;
      showSuggestions(input, true);
      return;
    }
    if (event.key === 'Escape') {
      if (editorCompletion) event.preventDefault();
      hideSuggestions();
      editorTabEscapeInput = input;
      return;
    }

    const session = editorCompletion;
    const hasSuggestions = editorCompletionCurrent(session) && session.items.length > 0;
    if (event.ctrlKey || event.metaKey || event.altKey) return;
    if (event.key === 'Tab') {
      const moveFocus = editorTabMovesFocus || editorTabEscapeInput === input;
      editorTabEscapeInput = null;
      if (moveFocus) { hideSuggestions(); return; }

      event.preventDefault();
      if (!event.shiftKey && hasSuggestions) insertSuggestion(session.items[session.selected].insertText);
      else {
        hideSuggestions();
        indentEditorSelection(input, event.shiftKey);
      }
      return;
    }
    if (event.key !== 'Shift') editorTabEscapeInput = null;
    if (!hasSuggestions || event.shiftKey) return;
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      const offset = event.key === 'ArrowDown' ? 1 : -1;
      session.userSelected = true;
      selectEditorSuggestion(session, (session.selected + offset + session.items.length) % session.items.length);
    } else if (event.key === 'Enter' && session.userSelected) {
      event.preventDefault();
      insertSuggestion(session.items[session.selected].insertText);
    } else if (['ArrowLeft', 'ArrowRight', 'Home', 'End', 'PageUp', 'PageDown'].includes(event.key)) {
      hideSuggestions();
    }
  }

  function indentEditorSelection(input, outdent) {
    const { value, selectionStart, selectionEnd, selectionDirection } = input;
    const lineStart = selectionStart === 0 ? 0 : value.lastIndexOf('\n', selectionStart - 1) + 1;
    if (!outdent && selectionStart === selectionEnd) {
      let column = 0;
      for (const character of value.slice(lineStart, selectionStart)) {
        column += character === '\t' ? editorTabWidth - column % editorTabWidth : 1;
      }
      const spaces = ' '.repeat(editorTabWidth - column % editorTabWidth);
      applyEditorTextEdit(input, spaces, selectionStart, selectionEnd);
      return;
    }

    // Keep an unselected line out of the block when the range ends at its start.
    const lastSelectedCharacter = Math.max(selectionStart, selectionEnd - 1);
    const nextBreak = value.indexOf('\n', lastSelectedCharacter);
    const lineEnd = nextBreak === -1 ? value.length : nextBreak;
    const lines = value.slice(lineStart, lineEnd).split('\n');
    const prefix = outdent ? '' : ' '.repeat(editorTabWidth);
    const edits = [];
    let offset = lineStart;
    const replacement = lines.map(line => {
      const remove = outdent ? (line.match(/^(?: {0,3}\t| {1,4})/)?.[0].length || 0) : 0;
      if (prefix || remove) edits.push({ offset, remove });
      offset += line.length + 1;
      return prefix + line.slice(remove);
    }).join('\n');
    if (!edits.length) return;

    function adjustPosition(position) {
      return edits.reduce((adjusted, edit) => {
        if (position < edit.offset) return adjusted;
        return adjusted + prefix.length - Math.min(edit.remove, position - edit.offset);
      }, position);
    }
    applyEditorTextEdit(input, replacement, lineStart, lineEnd,
      adjustPosition(selectionStart), adjustPosition(selectionEnd), selectionDirection);
  }

  function insertSuggestion(value) {
    const session = editorCompletion;
    if (!editorCompletionCurrent(session)) { hideSuggestions(); return; }
    const item = session.items.find(option => option.insertText === value);
    if (!item) return;
    const { input, start, end, qualifier, chainStart, value:original } = session.context;
    const following = original.slice(end);
    const insertStart = item.kind === 'object' && qualifier ? chainStart : start;
    let text = item.insertText;
    let caretOffset = text.length;
    if (text.endsWith('()')) {
      if (/^\s*\(/.test(following)) text = text.slice(0, -2);
      caretOffset = text.endsWith('()') ? text.length - 1 : text.length;
    } else if (text.endsWith(': ') && /^\s*:/.test(following)) {
      text = text.slice(0, -2);
      caretOffset = text.length;
    }

    hideSuggestions();
    const caret = insertStart + caretOffset;
    applyEditorTextEdit(input, text, insertStart, end, caret);
  }

  function applyEditorTextEdit(input, text, start, end, nextStart = start + text.length, nextEnd = nextStart, direction = 'none') {
    input.focus({ preventScroll:true });
    input.setSelectionRange(start, end);
    applyingEditorEdit = true;
    try {
      // Use the browser edit transaction so source editors can undo the operation.
      let inputSent = false;
      const trackInput = () => { inputSent = true; };
      input.addEventListener('input', trackInput, { once:true });
      let edited = false;
      try { edited = document.execCommand(text ? 'insertText' : 'delete', false, text); } catch { /* Older browsers use the range fallback. */ }
      input.removeEventListener('input', trackInput);
      if (!edited && !inputSent) input.setRangeText(text, start, end, 'end');
      if (!inputSent) input.dispatchEvent(new Event('input', { bubbles:true }));
      input.setSelectionRange(nextStart, nextEnd, direction);
    } finally {
      applyingEditorEdit = false;
    }
  }

  document.addEventListener('dblclick', e => {
    const item = e.target.closest('.file-item');
    if (!item || !$('#app')?.contains(item)) return;
    const entry = state.fileEntries.find(value => value.path === item.dataset.path);
    if (entry) openFileItem(entry);
  });
  document.addEventListener('input',e=>{
    if(e.target.id==='dep-search'){state.depSearch=e.target.value;const box=$('#dep-results');if(box)box.innerHTML=`<small class="list-caption">AVAILABLE ARTIFACTS</small>${renderDepResults()}`;}
    if(e.target.id==='object-filter'){const q=e.target.value.toLowerCase();$$('.object-entry').forEach(x=>x.hidden=!x.textContent.toLowerCase().includes(q));}
    if(e.target.id==='file-search'){const q=e.target.value.toLowerCase();$$('.file-item').forEach(x=>x.hidden=!x.textContent.toLowerCase().includes(q));}
    if(e.target.id==='command-search'){
      const query=e.target.value;
      updateCommandResults(query);
      clearTimeout(state.commandSearchTimer);
      if(query.trim().length>=2 && state.project){
        state.commandSearchTimer=setTimeout(async()=>{
          const current=$('#command-search')?.value.trim().toLowerCase();
          if(current!==query.trim().toLowerCase()) return;
          await runWorkspaceSearch(query);
          if($('#command-search')?.value.trim().toLowerCase()===query.trim().toLowerCase()) updateCommandResults(query);
        },350);
      } else {
        state.workspaceSearchRunId++; state.searchLoading=false; state.workspaceResults=[]; state.workspaceSearch='';
      }
    }
    if(e.target.id==='docs-search'){
      state.docsSearch=e.target.value;
      updateDocsSearchPanel();
    }
    if(e.target.id==='workspace-search'){
      state.workspaceSearch=e.target.value;
      clearTimeout(state.workspaceSearchTimer);
      if(state.workspaceSearch.trim().length>=2) state.workspaceSearchTimer=setTimeout(()=>runWorkspaceSearch(state.workspaceSearch),300);
      else { state.workspaceSearchRunId++; state.searchLoading=false; state.workspaceResults=[]; updateWorkspaceSearchPanel(); }
    }
    if(e.target.id==='server-log-search'){state.serverLogSearch=e.target.value;const feed=$('#server-log-feed');if(feed){const nearBottom=feed.scrollHeight-feed.scrollTop-feed.clientHeight<60;const previousScroll=feed.scrollTop;feed.innerHTML=renderServerLogEntries();feed.scrollTop=nearBottom?feed.scrollHeight:previousScroll;}}
    const templateFields={
      'template-project-code':'templateProjectCode','template-project-name':'templateProjectName',
      'template-prod-port':'templateProdPort','template-stage-port':'templateStagePort',
      'template-prod-context':'templateProdContext','template-stage-context':'templateStageContext',
      'template-root-page':'templateRootPage'
    };
    if(templateFields[e.target.id])state[templateFields[e.target.id]]=e.target.value;
    if(e.target.id==='setting-font-scale'){
      updateAppearancePreference('fontScale',e.target.value,false);
      const output=$('#font-scale-value'); if(output) output.value=`${Math.round(state.fontScale*100)}%`;
    }
  });
  document.addEventListener('change',async e=>{
    if(e.target.id==='shared-import-library') await refreshSharedImportVersions();
    if(e.target.id==='shared-import-version') await refreshSharedImportFiles();
    if(e.target.id==='project-select'){/* live capture handler updates project context and reloads its data */}
    if (e.target.id === 'developer-account-status') {
      state.developerFilters.status = e.target.value;
      updateDeveloperDirectory();
    }
    if (e.target.id === 'developer-account-project') {
      state.developerFilters.project = e.target.value;
      void loadDeveloperProjectMembers();
    }
    if(e.target.id==='settings-language'){updateAppearancePreference('locale',e.target.value);state.ecosystemMarkdown='';state.projectDocs=null;render();}
    if(e.target.id==='setting-navbar-side'){updateAppearancePreference('navbarSide',e.target.value);render();}
    if(e.target.name==='template-export-mode'){state.templateMode=e.target.value==='STAGE'?'STAGE':'PRODUCTION';render();}
    if(e.target.id==='template-file-input'){state.templateFile=e.target.files?.[0]||null;render();}
    if(e.target.id==='server-log-severity'){state.serverLogSeverity=e.target.value;const feed=$('#server-log-feed');if(feed){const nearBottom=feed.scrollHeight-feed.scrollTop-feed.clientHeight<60;const previousScroll=feed.scrollTop;feed.innerHTML=renderServerLogEntries();feed.scrollTop=nearBottom?feed.scrollHeight:previousScroll;}}
    if(e.target.id==='file-upload-input' && e.target.files?.length) await uploadProjectFiles([...e.target.files]);
  });
  // File preview and folder navigation are backed by the ProjectFiles API above.

  window.addEventListener('keydown',e=>{
    if (!state.authenticated || state.userInfo?.mustChangePassword || activeAuthenticationDialog?.open) return;
    if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='p'){e.preventDefault();$('#command-search')?.focus();}
    if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='f' && state.view==='docs'){e.preventDefault();$('#docs-search')?.focus();}
  });
  document.addEventListener('keydown',e=>{
    if(e.target?.id==='command-search' && e.key==='Enter'){
      e.preventDefault();
      const q=e.target.value.trim();
      if(q.length>=2 && state.project){
        hideCommandResults();
        state.workspaceSearch=q;
        setView('search');
      } else {
        const first=$('#command-results [data-action="execute-command"]');
        if(first) executeWorkbenchCommand(first.dataset.command);
        else if(q){hideCommandResults();state.workspaceSearch=q;setView('search');}
      }
    }
    if(e.target?.id==='command-search' && e.key==='Escape') hideCommandResults();
    if(e.target?.id==='workspace-search' && e.key==='Enter'){e.preventDefault();clearTimeout(state.workspaceSearchTimer);runWorkspaceSearch(e.target.value);}
  });

  // ============================================================
  // LIVE JALI API INTEGRATION
  // ============================================================

  class JaliApiError extends Error {
    constructor(message, status, payload) { super(message); this.status=status; this.payload=payload; }
  }

  function showAuthenticationDialog({title, description = '', details = '', fields = '', submitLabel, submit}) {
    if (activeAuthenticationDialog) {
      return Promise.reject(new Error(adminCopy('Finish the open verification first.','ابتدا تأیید باز را تکمیل کنید.')));
    }
    const trigger = document.activeElement;
    const dialog = document.createElement('dialog');
    dialog.className = 'modal-window jali-auth-dialog';
    dialog.setAttribute('aria-labelledby','jali-auth-dialog-title');
    dialog.innerHTML = `<form><div class="modal-head"><h2 id="jali-auth-dialog-title">${esc(title)}</h2></div>
      <div class="modal-body">${description ? `<p>${esc(description)}</p>` : ''}${details}${fields}
      <p class="jali-auth-error" role="alert" hidden></p></div>
      <div class="modal-actions"><button type="button" class="secondary" data-auth-dialog-close>${esc(submit ? adminCopy('Cancel','انصراف') : adminCopy('Close','بستن'))}</button>
      ${submit ? `<button type="submit" class="primary">${esc(submitLabel)}</button>` : ''}</div></form>`;
    activeAuthenticationDialog = dialog;
    document.body.append(dialog);
    const form = $('form', dialog);
    const errorArea = $('.jali-auth-error',dialog);
    const dismiss = $('[data-auth-dialog-close]',dialog);
    const submitButton = $('button[type=submit]',dialog);
    let pending = false;
    let expired = false;
    let output;
    return new Promise(resolve => {
      dialog.addEventListener('close', () => {
        dialog.remove();
        if (activeAuthenticationDialog === dialog) activeAuthenticationDialog = null;
        if (trigger?.isConnected) trigger.focus();
        resolve(output);
      }, {once:true});
      dialog.addEventListener('cancel', event => { if (pending) event.preventDefault(); });
      dismiss.addEventListener('click', () => dialog.close());
      form.addEventListener('submit', async event => {
        event.preventDefault();
        if (pending || expired || !submit) return;
        pending = true;
        const values = new FormData(form);
        $$('input[type=password]', form).forEach(input => { input.value = ''; });
        errorArea.hidden = true;
        dismiss.disabled = submitButton.disabled = true;
        form.setAttribute('aria-busy','true');
        try {
          output = await submit(values);
          if (dialog.open) dialog.close();
        } catch (error) {
          if (!dialog.open) return;
          errorArea.textContent = error.message || adminCopy('Verification could not be completed.','تأیید انجام نشد.');
          errorArea.hidden = false;
          expired = ['step_up_expired','mfa_enrollment_expired'].includes(error.payload?.error);
          if (!expired) $('input[type=password]',dialog)?.focus();
        } finally {
          values.delete('password');
          values.delete('mfaCode');
          pending = false;
          dismiss.disabled = false;
          submitButton.disabled = expired;
          form.removeAttribute('aria-busy');
          if (expired) dismiss.focus();
        }
      });
      dialog.showModal();
      ($('input:not([readonly])',dialog) || dismiss).focus();
    });
  }

  function authenticationFields(withPassword, codeLabel = '') {
    return `${withPassword ? `<label>${esc(adminCopy('Current password','گذرواژهٔ فعلی'))}<input name="password" type="password" autocomplete="current-password" maxlength="${maximumPasswordUnits}" dir="ltr" required></label>` : ''}
      ${codeLabel ? `<label>${esc(codeLabel)}<input name="mfaCode" type="password" autocomplete="one-time-code" spellcheck="false" maxlength="128" dir="ltr" required></label>` : ''}`;
  }

  async function approveWorkbenchAction(challenge, path) {
    const names = {
      create_developer:['Create developer','ایجاد توسعه‌دهنده'], reset_developer_password:['Reset developer password','بازنشانی گذرواژهٔ توسعه‌دهنده'],
      create_role:['Create role','ایجاد نقش'], run_backup:['Run database backup','اجرای پشتیبان‌گیری پایگاه داده'],
      create_project:['Create project','ایجاد پروژه'], import_project_template:['Import project template','واردکردن الگوی پروژه'],
      promote_production:['Promote to Production','انتشار در پروداکشن'], update_developer:['Update developer account','به‌روزرسانی حساب توسعه‌دهنده'],
      update_role:['Update role','به‌روزرسانی نقش'], change_membership:['Change project membership','تغییر عضویت پروژه'],
      remove_membership:['Remove project membership','حذف عضویت پروژه'], archive_project:['Archive project','بایگانی پروژه'],
      change_owner_password:['Change owner password','تغییر گذرواژهٔ مالک'],
      change_project_root:['Change root page for Stage and Production','تغییر صفحهٔ اصلی محیط آزمایشی و پروداکشن'],
      update_java_trust:['Change Java module trust','تغییر اعتماد به ماژول جاوا'], update_settings:['Change engine settings','تغییر تنظیمات موتور'],
      update_backup:['Change backup settings','تغییر تنظیمات پشتیبان‌گیری'], update_audit_retention:['Change audit retention','تغییر مدت نگهداری گزارش ممیزی']
    };
    const title = Object.hasOwn(names,challenge.action) ? adminCopy(...names[challenge.action]) : adminCopy('Verify this action','این اقدام را تأیید کنید');
    const target = path.match(/^\/api\/(?:admin\/)?projects\/([A-Za-z0-9_-]{1,64})(?:\/|$)/)?.[1];
    const approved = await showAuthenticationDialog({
      title,
      description:adminCopy('Confirm your identity to continue with this change.','برای ادامهٔ این تغییر، هویت خود را تأیید کنید.'),
      details:target ? `<p>${esc(adminCopy('Project','پروژه'))} <bdi>${esc(target)}</bdi></p>` : '',
      fields:authenticationFields(true, challenge.mfaRequired ? adminCopy('Authenticator code','کد برنامهٔ احراز هویت') : ''),
      submitLabel:adminCopy('Verify and continue','تأیید و ادامه'),
      submit:async values => {
        await jaliApi('/api/auth/step-up', {method:'POST', body:JSON.stringify({
          challengeId:challenge.challengeId, password:values.get('password'), mfaCode:values.get('mfaCode') || undefined
        })});
        return true;
      }
    });
    if (!approved) throw new JaliApiError(adminCopy('Verification canceled. The change was not sent.','تأیید لغو شد و تغییر ارسال نشد.'), 428, {error:'step_up_canceled'});
  }

  async function readJaliResponse(url, options) {
    const response = await fetch(url, options);
    const raw = await response.text();
    let payload = raw;
    try { payload = raw ? JSON.parse(raw) : null; } catch (_) { }
    return {response,payload};
  }

  async function stepUpRetryKey(url, request) {
    if (!globalThis.crypto?.subtle) return null;
    const body = request.body instanceof Blob
      ? Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',await request.body.arrayBuffer())))
      : request.body ?? '';
    const key = new TextEncoder().encode(JSON.stringify([String(url), request.method, request.headers.get('Content-Type'), body]));
    const hash = await crypto.subtle.digest('SHA-256', key);
    return Array.from(new Uint8Array(hash), value => value.toString(16).padStart(2,'0')).join('');
  }

  async function jaliApi(url, options = {}) {
    const version = sessionVersion;
    const headers = new Headers(options.headers || {});
    if (options.body && !headers.has('Content-Type')) headers.set('Content-Type','application/json');
    if (!headers.has('Accept')) headers.set('Accept','application/json');
    const request = { ...options, headers, credentials:'same-origin' };
    const path = String(url);
    const method = (request.method || 'GET').toUpperCase();
    const canApprove = state.authenticated && ['POST','PUT','PATCH','DELETE'].includes(method)
      && path.startsWith('/api/') && path !== '/api/auth/step-up'
      && (typeof request.body === 'string' || request.body == null || request.body instanceof Blob);
    let retryKey = canApprove && pendingStepUpRetries.size ? await stepUpRetryKey(url, request) : null;
    let approval = retryKey ? pendingStepUpRetries.get(retryKey) : null;
    if (approval && approval.version !== version) approval = null;
    let outcome;
    if (!approval) {
      outcome = await readJaliResponse(url,request);
      const {response,payload} = outcome;
      if (canApprove && response.status === 428 && payload?.error === 'step_up_required'
          && typeof payload.challengeId === 'string' && version === sessionVersion) {
        await approveWorkbenchAction(payload,path);
        if (version !== sessionVersion) throw new JaliApiError(adminCopy('Your session changed. Sign in again.','نشست شما تغییر کرد. دوباره وارد شوید.'),401);
        approval = {id:payload.challengeId,version};
        retryKey ||= await stepUpRetryKey(url,request);
        if (retryKey) {
          if (pendingStepUpRetries.size >= 24) pendingStepUpRetries.delete(pendingStepUpRetries.keys().next().value);
          pendingStepUpRetries.set(retryKey,approval);
        }
      }
    }
    if (approval) {
      if (version !== sessionVersion) throw new JaliApiError(adminCopy('Your session changed. Sign in again.','نشست شما تغییر کرد. دوباره وارد شوید.'),401);
      headers.set('X-Jali-Step-Up',approval.id);
      try {
        outcome = await readJaliResponse(url,request);
      } catch (error) {
        if (error.name === 'AbortError' || version !== sessionVersion) throw error;
        // Ask for the same operation result once. Never open a second challenge on an uncertain write.
        outcome = await readJaliResponse(url,request);
      }
      if (retryKey && outcome.payload?.error !== 'step_up_in_progress') pendingStepUpRetries.delete(retryKey);
    }
    const {response,payload} = outcome;
    if (!response.ok) {
      if (response.status === 401 && version === sessionVersion && state.authenticated
          && !['/api/auth/login','/api/auth/logout','/api/auth/change-password'].includes(url)) {
        closeModal(true);
        setSessionUser(null);
        state.view = 'login';
        signInError = adminCopy('Your session expired. Sign in again.', 'نشست شما پایان یافته است. دوباره وارد شوید.');
        render();
      }
      const messages = {
        step_up_expired:adminCopy('Verification expired. Refresh the view and check whether your change was applied before retrying.','تأیید منقضی شد. پیش از تلاش دوباره، نما را تازه کنید و بررسی کنید تغییر اعمال شده یا نه.'),
        step_up_in_progress:adminCopy('The approved change is still running. Check again in a moment.','تغییر تأییدشده در حال اجراست. لحظه‌ای دیگر دوباره بررسی کنید.'),
        step_up_verification_failed:adminCopy('Verification failed. Check the password and, if required, the current authenticator code.','تأیید ناموفق بود. گذرواژه و در صورت نیاز کد فعلی برنامهٔ احراز هویت را بررسی کنید.')
      };
      const message = Object.hasOwn(messages,payload?.error) ? messages[payload.error]
        : payload?.message || payload?.error || `Jali API returned HTTP ${response.status}`;
      throw new JaliApiError(message, response.status, payload);
    }
    return payload;
  }

  function setSessionUser(user) {
    if (!user || state.userInfo?.username !== user.username) {
      sessionVersion += 1;
      securityAudit = newSecurityAuditState();
      accountSecurityLoad += 1;
      accountSecurity = null;
      pendingStepUpRetries.clear();
      activeAuthenticationDialog?.close();
      localDraftContext = null;
      projectSwitch = null;
      stopConnectionChecks();
      connectionSocketPort = undefined;
      Object.assign(connection, { state: 'checking', transport: null, latency: null, checkedAt: null });
      stopServerLogsPolling();
      clearTimeout(databaseBackup.timer);
      databaseBackup = {};
      serverLogsRenderPending = false;
      projects.length = 0;
      artifacts.length = 0;
      Object.assign(state, {
        project: '', projectInfo: null, deployments: [], dependencyGraph: null,
        activeArtifact: null, activeFiles: {}, activeFilePaths: [], activeFilePath: null,
        dependencies: [], pendingArtifactPurpose: '', editorDirty: false, sourceLoaded: false,
        editorEditable: false, serviceEditable: false, libraryEditable: false,
        adminUsers: [], adminRoles: [], permissionCatalog: [], accessLoaded: false,
        accessLoading: false, accessError: '', accessTab: 'users', selectedAccessUser: null,
        developerFilters: { ...defaultDeveloperFilters }, developerProjectMembers: null,
        settingsConfig: null, settingsError: '', projectPermissions: [],
        serverLogs: [], serverLogsError: '', serverLogsHealthy: null,
        serverLogsQueueSize: 0, serverLogsLastWriteError: '', serverLogsUpdatedAt: '', serverLogSearch: ''
      });
    }
    state.userInfo = user || null;
    state.user = user?.username || 'Jali User';
    state.authenticated = !!user;
    if (user && !user.mustChangePassword) window.JaliDrafts?.initialize().catch(() => {});
  }

  async function refreshInstallerStatus() {
    state.installerStatus = await jaliApi('/api/installer/status');
    return state.installerStatus;
  }

  function renderAccountSecurity() {
    const owner = state.userInfo?.administrator;
    const heading = adminHeading(adminCopy('Account security','امنیت حساب'),
      owner ? adminCopy('Manage your authenticator, recovery codes, and sessions.','برنامهٔ احراز هویت، کدهای بازیابی و نشست‌های خود را مدیریت کنید.')
        : adminCopy('Review and revoke your active Workbench sessions.','نشست‌های فعال محیط کار خود را بررسی یا لغو کنید.'));
    if (!accountSecurity || accountSecurity.loading) return `${heading}<p class="notice-box" role="status">${esc(adminCopy('Loading account security…','در حال بارگیری امنیت حساب…'))}</p>`;
    const action = (name, english, persian, type = 'secondary') => `<button type="button" class="${type}" data-account-security="${name}">${esc(adminCopy(english,persian))}</button>`;
    if (accountSecurity.error) return `${heading}<p class="notice-box warning" role="alert">${esc(accountSecurity.error)}</p>${action('refresh','Retry','تلاش دوباره')}`;

    const {status,sessions,idleMinutes} = accountSecurity;
    const format = value => {
      const date = new Date(value);
      return value && Number.isFinite(date.valueOf()) ? date.toLocaleString(state.locale === 'fa' ? 'fa-IR' : 'en') : '—';
    };
    const rows = sessions.map(session => `<tr><th scope="row">${esc(adminCopy(session.current ? 'This session' : 'Other session', session.current ? 'این نشست' : 'نشست دیگر'))}</th>
      <td>${esc(format(session.issuedAt))}</td><td>${esc(format(session.lastSeenAt))}</td><td>${esc(format(session.expiresAt))}</td>
      <td><button type="button" class="secondary" data-account-security="revoke" data-session-id="${esc(session.id)}" data-current-session="${Boolean(session.current)}">${esc(adminCopy('Revoke','لغو نشست'))}</button></td></tr>`).join('');
    const column = (english,persian) => `<th scope="col">${esc(adminCopy(english,persian))}</th>`;
    return `${heading}${owner ? `<section class="workbench-panel jali-owner-security" aria-labelledby="owner-authenticator-heading">
      <h2 id="owner-authenticator-heading">${esc(adminCopy('Two-factor authentication','احراز هویت دومرحله‌ای'))}</h2>
      <p>${esc(status.mfaEnabled ? adminCopy('Enabled for the local owner.','برای مالک محلی فعال است.') : adminCopy('Add an authenticator app to protect owner sign-in.','برای محافظت از ورود مالک، برنامهٔ احراز هویت اضافه کنید.'))}</p>
      ${status.mfaEnabled ? `<p>${esc(adminCopy('Recovery codes remaining','کدهای بازیابی باقی‌مانده'))}: <strong>${esc(status.recoveryCodesRemaining ?? 0)}</strong></p>` : ''}
      <div class="jali-owner-security-actions">${status.mfaEnabled
        ? action('recovery','Replace recovery codes','جایگزینی کدهای بازیابی') + action('disable','Disable two-factor authentication','غیرفعال‌کردن احراز هویت دومرحله‌ای')
        : action('enable','Set up authenticator','راه‌اندازی برنامهٔ احراز هویت','primary')}</div>
    </section>` : ''}<section class="workbench-panel jali-owner-security" aria-labelledby="account-session-heading">
      <h2 id="account-session-heading">${esc(owner ? adminCopy('Owner sessions','نشست‌های مالک') : adminCopy('Your sessions','نشست‌های شما'))}</h2>
      <p>${esc(adminCopy('Idle limit','سقف بی‌کاری'))} ${esc(idleMinutes ?? '—')} ${esc(adminCopy('minutes','دقیقه'))}
        ${owner ? ` · ${esc(adminCopy('Maximum lifetime','حداکثر مدت نشست'))} ${esc(status.ownerAbsoluteMinutes ?? '—')} ${esc(adminCopy('minutes','دقیقه'))}` : ''}</p>
      <div class="jali-owner-security-actions">${action('refresh','Refresh sessions','تازه‌سازی نشست‌ها')}${action('revoke-all','Revoke all sessions','لغو همهٔ نشست‌ها')}</div>
      ${rows ? `<div class="table-scroll" tabindex="0" role="region" aria-label="${esc(adminCopy('Active sessions','نشست‌های فعال'))}"><table class="data-table"><thead><tr>${column('Session','نشست')}${column('Signed in','زمان ورود')}${column('Last activity','آخرین فعالیت')}${column('Expires','پایان اعتبار')}${column('Action','اقدام')}</tr></thead><tbody>${rows}</tbody></table></div>`
        : `<p role="status">${esc(adminCopy('No active sessions to display.','نشست فعالی برای نمایش وجود ندارد.'))}</p>`}
    </section>`;
  }

  async function loadAccountSecurity() {
    if (!canOpenView('account-security')) return;
    const version = sessionVersion;
    const load = ++accountSecurityLoad;
    accountSecurity = {loading:true};
    if (state.view === 'account-security') render();
    let next;
    try {
      const [status,data] = await Promise.all([
        state.userInfo.administrator ? jaliApi('/api/auth/account-security') : null,
        jaliApi('/api/auth/sessions')
      ]);
      next = {status,idleMinutes:data?.idleMinutes ?? status?.ownerIdleMinutes,sessions:Array.isArray(data?.sessions) ? data.sessions : []};
    } catch (error) {
      next = {error:error.message || adminCopy('Could not load account security.','بارگیری امنیت حساب انجام نشد.')};
    }
    if (version !== sessionVersion || load !== accountSecurityLoad) return;
    accountSecurity = next;
    if (state.view === 'account-security') render();
  }

  async function showOwnerRecoveryCodes(codes) {
    if (!Array.isArray(codes) || !codes.length) return;
    await showAuthenticationDialog({
      title:adminCopy('Save your recovery codes','کدهای بازیابی را نگه دارید'),
      description:adminCopy('Save these codes in a secure place. Each can sign you in once if you lose access to your authenticator. Jali only displays this set once.','کدها را در جای امنی نگه دارید. اگر به برنامهٔ احراز هویت دسترسی نداشتید، هر کد فقط یک بار برای ورود قابل استفاده است. جالی این مجموعه را فقط همین بار نمایش می‌دهد.'),
      details:`<ul class="jali-auth-recovery-codes" dir="ltr">${codes.map(code => `<li><code>${esc(code)}</code></li>`).join('')}</ul>`
    });
  }

  async function completeOwnerEnrollment() {
    const enrollment = await showAuthenticationDialog({
      title:adminCopy('Set up authenticator','راه‌اندازی برنامهٔ احراز هویت'),
      description:adminCopy('First verify your owner password.','ابتدا گذرواژهٔ مالک را تأیید کنید.'),
      fields:authenticationFields(true), submitLabel:adminCopy('Get setup key','دریافت کلید راه‌اندازی'),
      submit:values => jaliApi('/api/auth/mfa/enrollment',{method:'POST',body:JSON.stringify({password:values.get('password')})})
    });
    if (!enrollment?.secret || !state.userInfo?.administrator) return;
    const result = await showAuthenticationDialog({
      title:adminCopy('Confirm authenticator','تأیید برنامهٔ احراز هویت'),
      description:adminCopy('In your authenticator, add a time-based account named Jali and enter this setup key. Then enter the current six-digit code. Closing before confirmation leaves two-factor authentication disabled.','در برنامهٔ احراز هویت، یک حساب زمان‌محور به نام جالی اضافه کنید و این کلید را وارد کنید. سپس کد شش‌رقمی فعلی را وارد کنید. اگر پیش از تأیید ببندید، احراز هویت دومرحله‌ای غیرفعال می‌ماند.'),
      details:`<label>${esc(adminCopy('Setup key','کلید راه‌اندازی'))}<input readonly dir="ltr" value="${esc(enrollment.secret)}"></label>`,
      fields:authenticationFields(false,adminCopy('Six-digit authenticator code','کد شش‌رقمی برنامهٔ احراز هویت')),
      submitLabel:adminCopy('Enable two-factor authentication','فعال‌کردن احراز هویت دومرحله‌ای'),
      submit:values => jaliApi('/api/auth/mfa/confirm',{method:'POST',body:JSON.stringify({code:values.get('mfaCode')})})
    });
    if (result?.success && state.userInfo?.administrator) await showOwnerRecoveryCodes(result.recoveryCodes);
  }

  async function updateOwnerMfa(action) {
    const disable = action === 'disable';
    const result = await showAuthenticationDialog({
      title:disable ? adminCopy('Disable two-factor authentication','غیرفعال‌کردن احراز هویت دومرحله‌ای') : adminCopy('Replace recovery codes','جایگزینی کدهای بازیابی'),
      description:disable ? adminCopy('Disabling reduces protection for future owner sign-ins.','با غیرفعال‌کردن، امنیت ورودهای بعدی مالک کاهش می‌یابد.')
        : adminCopy('Replacing codes invalidates all unused recovery codes in the current set.','جایگزینی، کدهای استفاده‌نشدهٔ مجموعهٔ فعلی را بی‌اعتبار می‌کند.'),
      fields:authenticationFields(true,adminCopy('Authenticator or recovery code','کد برنامهٔ احراز هویت یا بازیابی')),
      submitLabel:disable ? adminCopy('Disable','غیرفعال‌کردن') : adminCopy('Replace codes','جایگزینی کدها'),
      submit:values => jaliApi(`/api/auth/mfa/${disable ? 'disable' : 'recovery-codes'}`,{method:'POST',body:JSON.stringify({password:values.get('password'),mfaCode:values.get('mfaCode')})})
    });
    if (result?.success && !disable && state.userInfo?.administrator) await showOwnerRecoveryCodes(result.recoveryCodes);
  }

  async function revokeAccountSession(action, button) {
    const all = action === 'revoke-all';
    const signOut = all || button.dataset.currentSession === 'true';
    const result = await showAuthenticationDialog({
      title:all ? adminCopy('Revoke all sessions','لغو همهٔ نشست‌ها') : adminCopy('Revoke this session','لغو این نشست'),
      description:signOut ? adminCopy('You will return to sign-in. Browser-local drafts remain on this device.','به صفحهٔ ورود برمی‌گردید. پیش‌نویس‌های محلی در این دستگاه باقی می‌مانند.')
        : adminCopy('The selected session will have to sign in again.','برای ادامهٔ نشست انتخاب‌شده، ورود دوباره لازم است.'),
      submitLabel:adminCopy('Revoke','لغو نشست'),
      submit:() => jaliApi('/api/auth/sessions/revoke',{method:'POST',body:JSON.stringify(all ? {all:true} : {id:button.dataset.sessionId})})
    });
    if (result?.signedOut) {
      closeModal(true);
      setSessionUser(null);
      signInError = '';
      state.view = 'login';
      render();
    }
  }

  document.addEventListener('click', async event => {
    if (event.target.closest('[data-open-account-security]') && canOpenView('account-security')) {
      closeModal(true);
      await setView('account-security');
      return;
    }
    const button = event.target.closest('[data-account-security]');
    if (!button || state.view !== 'account-security' || !canOpenView('account-security') || button.disabled) return;
    const action = button.dataset.accountSecurity;
    const owner = state.userInfo.administrator;
    button.disabled = true;
    try {
      if (owner && action === 'enable') await completeOwnerEnrollment();
      if (owner && (action === 'disable' || action === 'recovery')) await updateOwnerMfa(action);
      if (action === 'revoke' || action === 'revoke-all') await revokeAccountSession(action,button);
      if (state.view === 'account-security') await loadAccountSecurity();
    } catch (error) {
      toast(error.message || adminCopy('Account security request failed.','درخواست امنیت حساب ناموفق بود.'),'error');
    } finally { button.disabled = false; }
  });

  function preserveWorkspaceEdits() {
    saveActiveQueryDraft();
    const context = localDraftContext;
    const input = $('#code-input');
    const path = state.activeFilePath;
    if (input && !input.readOnly && path && draftMatchesEditor(context) && isArtifactEditing()
        && state.activeFiles[path] !== input.value) {
      state.activeFiles[path] = input.value;
      rememberLocalDraft();
    }
    return context;
  }

  function resetWorkspaceProject(code, projectInfo) {
    if (state.project === code) {
      state.projectInfo = projectInfo;
      return;
    }
    preserveWorkspaceEdits();
    artifactSourceRequest += 1;
    localDraftContext = null;
    artifacts.length = 0;
    dependencyCatalog.length = 0;
    Object.assign(state, {
      project: code, projectInfo, projectPermissions: [], projectDocs: null, projectDocsProject: '', projectDocsError: '',
      activeArtifact: null, activeFiles: {}, activeFilePaths: [], activeFilePath: null, sourceLoaded: false,
      editorEditable: false, serviceEditable: false, libraryEditable: false, editorDirty: false, pendingArtifactPurpose: '',
      showDeps: false, dependencies: [], dependencyGraph: null, vcVersions: [], vcOpenTabs: [], vcCodeFiles: {}, vcCodeVersion: null,
      dbActualName: '', dbSelectedObject: null, dbSelectedDeleted: false, dbSelectedColumns: [], dbSelectedRows: null,
      dbQueryTabs: null, activeDbQueryTabId: '', nextDbQueryId: 1, queryResult: null, queryError: '', dbCodeEditable: false,
      filePath: [], fileEntries: [], fileHistory: [], fileFuture: [], selectedFile: null
    });
    if (!projectSwitch && $('#code-input')) render();
  }

  async function switchWorkspaceProject(code) {
    if (projectSwitch || !code || state.project === code) return false;
    const previous = { code: state.project, info: state.projectInfo };
    const draft = preserveWorkspaceEdits();
    const switching = { session: sessionVersion };
    projectSwitch = switching;
    render();
    try {
      await draft?.operation;
      if (projectSwitch !== switching || switching.session !== sessionVersion) return false;
      if (draft && ['failed','conflict'].includes(draft.status) && state.editorDirty) {
        toast(adminCopy('Local edits could not be saved. Copy or commit them before switching projects.',
          'ویرایش‌های محلی ذخیره نشدند. قبل از تغییر پروژه از آن‌ها کپی بگیرید یا ثبتشان کنید.'), 'warning');
        return false;
      }
      resetWorkspaceProject(code, projects.find(project => project.code === code) || null);
      await refreshWorkspace();
      if (projectSwitch !== switching || switching.session !== sessionVersion) return false;
      if (!canOpenView(state.view)) {
        state.view = 'dashboard';
        if (!switching.restoreLocation) writeWorkbenchLocation('dashboard', true);
      }
      if (state.view === 'files') await loadFileDirectory().catch(() => {});
      return projectSwitch === switching && switching.session === sessionVersion;
    } catch (error) {
      if (projectSwitch === switching && switching.session === sessionVersion) {
        resetWorkspaceProject(previous.code, previous.info);
        state.view = 'dashboard';
        if (!switching.restoreLocation) writeWorkbenchLocation('dashboard', true);
      }
      throw error;
    } finally {
      if (projectSwitch === switching) {
        projectSwitch = null;
        if (!switching.restoreLocation || !(await openWorkbenchLocation(true))) render();
      }
    }
  }

  async function refreshProjects(keepCurrent = true) {
    const session = sessionVersion;
    const result = await jaliApi('/api/projects');
    if (session !== sessionVersion) return [];
    const rows = Array.isArray(result?.projects) ? result.projects : [];
    projects.splice(0, projects.length, ...rows.map(p => ({
      code:p.code, name:p.name, active:p.active, prodPort:p.prodPort, stagePort:p.stagePort,
      prodContext:p.prodContext, stageContext:p.stageContext, rootPage:p.rootPage,
      databaseName:p.databaseName, port:p.stagePort, context:p.stageContext,
      stage:p.active?'Registered':'Inactive', prod:'Not deployed', raw:p
    })));
    if (state.developerFilters.project && !projects.some(project => project.active && project.code === state.developerFilters.project)) {
      state.developerFilters.project = '';
      state.developerProjectMembers = null;
    }
    let selected = keepCurrent ? projects.find(p=>p.code===state.project) : null;
    if (!selected) selected = projects[0] || null;
    resetWorkspaceProject(selected?.code || '', selected);
    return rows;
  }

  async function refreshArtifacts() {
    if (!state.project) { artifacts.splice(0); dependencyCatalog.splice(0); return []; }
    const project = state.project;
    const session = sessionVersion;
    let result;
    try { result = await jaliApi(`/api/projects/${encodeURIComponent(project)}/vc/artifacts?limit=200`); }
    catch (error) {
      if (project !== state.project || session !== sessionVersion) return [];
      artifacts.splice(0); dependencyCatalog.splice(0); state.activeArtifact=null; state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null;
      throw error;
    }
    if (project !== state.project || session !== sessionVersion) return [];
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

  async function refreshJavaPackageVersions() {
    if (!state.project) { state.javaPackageVersions = {}; return state.javaPackageVersions; }
    const packages = artifacts.filter(item => item.kind === 'ws.package');
    const refreshed = {};
    await Promise.all(packages.map(async item => {
      try {
        const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/ws.package/${encodeURIComponent(item.name)}/versions?limit=200`);
        refreshed[item.name] = (result?.versions || []).map(version => String(version.version || '')).filter(Boolean);
      } catch (error) {
        console.warn(`Could not load versions for custom package ${item.name}:`, error);
        refreshed[item.name] = [];
      }
    }));
    state.javaPackageVersions = refreshed;
    return refreshed;
  }

  async function refreshServiceMetadata() {
    if (!state.project) {
      state.serviceProcedures = [];
      state.serviceCompatibility = [];
      state.serviceMetadataError = '';
      return;
    }
    const project = state.project;
    const session = sessionVersion;
    state.serviceMetadataError = '';
    const base = `/api/projects/${encodeURIComponent(project)}/webservices`;
    const [procedures, compatibility] = await Promise.allSettled([
      jaliApi(`${base}/procedures`),
      jaliApi(`${base}/compatibility`)
    ]);
    if (project !== state.project || session !== sessionVersion) return;
    if (procedures.status === 'fulfilled') {
      state.serviceProcedures = Array.isArray(procedures.value?.procedures) ? procedures.value.procedures : [];
    }
    if (compatibility.status === 'fulfilled') {
      state.serviceCompatibility = Array.isArray(compatibility.value?.services) ? compatibility.value.services : [];
      // Loading compatibility also ensures/upgrades untouched default request hooks.
      // Refresh the artifact index afterwards so the editor opens the newly active hook version.
      try { await refreshArtifacts(); }
      catch (error) { console.warn('Could not refresh the artifact index after hook initialization:', error); }
    }
    if (project !== state.project || session !== sessionVersion) return;
    const failed = [procedures, compatibility].filter(result => result.status === 'rejected');
    if (failed.length) state.serviceMetadataError = failed.map(result => result.reason?.message || 'metadata unavailable').join(' · ');
    return { procedures: state.serviceProcedures, services: state.serviceCompatibility };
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
    const project = state.project;
    const session = sessionVersion;
    try {
      const result = await jaliApi(`/api/authorization/projects/${encodeURIComponent(project)}/permissions`);
      if (project !== state.project || session !== sessionVersion) return [];
      state.projectPermissions = Array.isArray(result?.permissions) ? result.permissions : [];
    } catch (error) {
      if (project !== state.project || session !== sessionVersion) return [];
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
      refreshArtifacts(), refreshDependencyGraph(), refreshDeployments(), refreshDatabaseMetadata(), refreshEnvironmentArtifacts()
    ]);
    // Package version choices are project-scoped. Refresh them whenever the
    // workspace is switched while the Java Modules editor is open.
    if (state.view === 'services' && state.serviceTab === 'java') {
      await refreshJavaPackageVersions();
    } else {
      state.javaPackageVersions = {};
    }
    const currentMatches = state.activeArtifact && artifacts.some(a=>a.kind===state.activeArtifact.kind && a.name===state.activeArtifact.name);
    if (!currentMatches) {
      state.activeArtifact=null; state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null;
      const firstPage=artifacts.find(a=>a.kind==='page' && a.activeVersion);
      if (firstPage) { try { await loadArtifactSource('page',firstPage.name); } catch (error) { console.warn('Initial Page source could not be loaded:',error); } }
    }
  }

  async function loadDeveloperProjectMembers() {
    const project = state.developerFilters.project;
    const membership = project ? { ids: null, error: false } : null;
    state.developerProjectMembers = membership;
    updateDeveloperDirectory();
    if (!membership) return;

    try {
      const { members } = await jaliApi(`/api/admin/projects/${encodeURIComponent(project)}/members`);
      membership.ids = new Set(members
        .filter(member => readField(member, 'MembershipIsActive'))
        .map(member => String(readField(member, 'UserId'))));
    } catch {
      membership.error = true;
    }
    if (state.developerProjectMembers === membership) updateDeveloperDirectory();
  }

  async function loadAdminAccess(force=false) {
    if (!state.userInfo?.administrator) {
      toast('User and role administration is available to the local main administrator only.','warning');
      return;
    }
    if (state.accessLoaded && !force) return;
    if (state.accessLoading) return;
    const version = sessionVersion;
    state.accessLoading = true;
    state.accessError = '';
    if (state.view === 'users') render();
    try {
      const [userResult, roleResult] = await Promise.all([
        jaliApi('/api/admin/users'),
        jaliApi('/api/admin/access/roles')
      ]);
      if (version !== sessionVersion) return;
      state.adminUsers = userResult?.users || [];
      state.adminRoles = roleResult?.roles || [];
      state.permissionCatalog = roleResult?.permissions || [];
      state.accessLoaded = true;
    } catch (error) {
      if (version !== sessionVersion) return;
      state.accessLoaded = false;
      state.accessError = error.message;
    } finally {
      if (version === sessionVersion) {
        state.accessLoading = false;
        if (state.accessLoaded && state.developerFilters.project) void loadDeveloperProjectMembers();
        if (state.view === 'users') render();
      }
    }
  }

  async function loadUserAccessDetail(userId) {
    const version = sessionVersion;
    const result = await jaliApi(`/api/admin/users/${encodeURIComponent(userId)}`);
    if (version !== sessionVersion) return null;
    state.selectedAccessUser = {user:result.user, memberships:result.memberships || []};
    return state.selectedAccessUser;
  }

  const projectPermissionGroups = [
    {id:'db',title:'Database',description:'Browse Stage database objects and perform permitted database operations.',actions:[['read','Read objects'],['write','Change schema and data'],['execute','Execute Stage queries']]},
    {id:'component',title:'UI Builder',description:'Read and edit Page and Component source folders.',actions:[['read','View pages and components'],['write','Edit and commit UI source']]},
    {id:'webservice',title:'Web Services',description:'Manage Easy Web Services, Java Modules and reusable Custom Packages.',actions:[['read','View service definitions'],['write','Edit and commit services']]},
    {id:'vc',title:'Version Control',description:'Review cross-module history, activate Stage versions and resolve dependency alerts.',actions:[['read','Read history and versions'],['commit','Commit versions'],['activate','Change active Stage version'],['acknowledge','Acknowledge dependency changes'],['manage','Manage version-control operations']]},
    {id:'deploy',title:'Stage / Production',description:'Deployment permissions are independent from source editing.',actions:[['read','View deployment history'],['stage','Create and execute Stage deployments'],['production','Promote to Production'],['rollback','Rollback Stage deployments'],['approve','Approve deployment operations']]},
    {id:'config',title:'Project Configuration',description:'View or modify project configuration.',actions:[['read','Read project configuration'],['write','Modify project configuration']]},
    {id:'files',title:'File Explorer',description:'Browse project files and manage content in the writable folder.',actions:[['read','Read project files'],['write','Manage writable files']]},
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
      ['vc','Version Control'],['deploy','Deployments'],['config','Configuration'],['files','File Explorer'],
      ['server','Servers'],['members','Project Access']
    ];
    return visible.filter(([module]) =>
      [...grants].some(code => code.split(':')[2] === module)
    ).map(([,label]) => label);
  }

  function renderUserAccessModal() {
    if (!state.userInfo?.administrator) return;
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
    openModal(`Project access · ${readField(user,'Username')}`,
      `<div class="project-access-intro"><p>Choose the modules and actions this developer needs in each project.</p><div class="project-access-legend"><span><i class="access-dot active"></i> Active membership</span><span><i class="access-dot inactive"></i> No access / inactive</span></div></div><div class="table-scroll project-access-table-wrap"><table class="data-table project-access-table"><thead><tr><th>PROJECT</th><th>ALLOWED MODULES</th><th>STATUS</th><th></th></tr></thead><tbody>${table||'<tr><td colspan="4">No active projects are available.</td></tr>'}</tbody></table></div>`,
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
    const target = `data-user-id="${esc(userId)}" data-project="${esc(projectCode)}"`;
    openModal(`Configure ${projectCode} access`,body,
      `${membership ? `<button type="button" class="secondary danger" data-remove-project-access ${target}>Remove access</button>` : ''}${btn('Back to projects','back-to-project-access','secondary')}<button class="primary" data-action="save-user-project-access" ${target} ${groups ? '' : 'disabled'}>Save project permissions</button>`);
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
      <label>Initial password<input id="dev-password" ${newPasswordAttributes} aria-describedby="dev-password-help"></label>
      <p class="muted-note" id="dev-password-help">${esc(newPasswordHelp())}</p>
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
      <label>New password<input id="reset-dev-password" ${newPasswordAttributes} aria-describedby="reset-password-help"></label>
      <p class="muted-note" id="reset-password-help">${esc(newPasswordHelp())}</p>
      <label class="permission-toggle"><input id="reset-dev-must-change" type="checkbox" checked><span>Require password change at next sign-in</span></label>
    `, `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="save-dev-password" data-user-id="${esc(userId)}">Reset password</button>`);
  }

  function ownPasswordFields() {
    return `<label for="own-current-password">${esc(adminCopy('Current password','گذرواژهٔ فعلی'))}</label><input id="own-current-password" type="password" dir="ltr" autocomplete="current-password" required>
      <label for="own-new-password">${esc(adminCopy('New password','گذرواژهٔ جدید'))}</label><input id="own-new-password" ${newPasswordAttributes} dir="ltr" aria-describedby="own-password-help" required>
      <p class="muted-note" id="own-password-help">${esc(newPasswordHelp())}</p>
      <label for="own-confirm-password">${esc(adminCopy('Confirm new password','تأیید گذرواژهٔ جدید'))}</label><input id="own-confirm-password" ${newPasswordAttributes} dir="ltr" required>`;
  }

  function renderRequiredPasswordChange() {
    return `<main class="jali-sign-in"><div class="jali-sign-in-card">
      ${renderSignInBrand()}
      <h1>${esc(adminCopy('Change your password','گذرواژه‌تان را تغییر دهید'))}</h1>
      <p>${esc(adminCopy('Your administrator requires a password change before you can open the Workbench.','برای باز کردن محیط کار، ابتدا باید گذرواژه را تغییر دهید.'))}</p>
      <form id="jali-password-change-form" method="post" action="/api/auth/change-password">
        ${ownPasswordFields()}
        <p class="jali-sign-in-error" role="alert" hidden></p>
        <button class="primary" type="submit">${esc(adminCopy('Change password and sign in again','تغییر گذرواژه و ورود دوباره'))}</button>
      </form>
      <div class="jali-sign-in-footer"><button type="button" data-action="logout">${esc(adminCopy('Sign out','خروج'))}</button></div>
    </div></main>`;
  }

  function openOwnPasswordDialog() {
    const title = esc(adminCopy('Change password','تغییر گذرواژه'));
    openModal(title,ownPasswordFields(),`${btn(esc(adminCopy('Cancel','انصراف')),'close-modal','secondary')}<button class="primary" data-action="save-own-password">${title}</button>`);
  }

  async function saveUserProjectAccess(action) {
    const userId=action.dataset.userId;
    const projectCode=action.dataset.project;
    const url=`/api/admin/projects/${encodeURIComponent(projectCode)}/members/${encodeURIComponent(userId)}`;
    const selected=[...new Set($$('[data-project-permission]:checked').map(input=>input.dataset.projectPermission))];
    const permissionCodes=projectPermissionCodesForSelection(selected);
    const active=$('#member-access-active')?.checked ?? true;

    if (!permissionCodes.length) { toast('Select at least one permission, or use Remove access.','warning'); return; }
    await jaliApi(url,{method:'PUT',body:JSON.stringify({permissionCodes,isActive:active})});

    await loadUserAccessDetail(userId);
    await loadAdminAccess(true);
    renderUserAccessModal();
    toast(`Project permissions saved for ${projectCode}.`,'success');
  }

  document.addEventListener('click', async event => {
    const action = event.target.closest('[data-remove-project-access], [data-confirm-remove-project-access]');
    if (!action || !state.userInfo?.administrator || !$('#modal-root')?.contains(action)) return;
    const {userId,project} = action.dataset;
    if (action.hasAttribute('data-remove-project-access')) {
      const username = readField(state.selectedAccessUser?.user,'Username');
      openModal(`Remove access to ${project}?`,
        `<p>${esc(username)} will lose their membership and permissions for this project.</p>`,
        `<button type="button" class="secondary" data-action="edit-project-permissions" data-user-id="${esc(userId)}" data-project="${esc(project)}">Cancel</button><button type="button" class="primary" data-confirm-remove-project-access data-user-id="${esc(userId)}" data-project="${esc(project)}">Remove access</button>`);
      return;
    }
    action.disabled = true;
    try {
      await jaliApi(`/api/admin/projects/${encodeURIComponent(project)}/members/${encodeURIComponent(userId)}`, {method:'DELETE'});
      await loadUserAccessDetail(userId);
      await loadAdminAccess(true);
      renderUserAccessModal();
      toast(`Access removed for ${project}.`, 'success');
    } catch (error) {
      toast(error.message, 'error');
    } finally {
      action.disabled = false;
    }
  });

  async function submitDeveloperAccount() {
    const username=$('#dev-username')?.value?.trim()||'';
    const displayName=$('#dev-display-name')?.value?.trim()||'';
    const passwordInput = $('#dev-password');
    if (!validateNewPassword(passwordInput)) return;
    const password = passwordInput.value;
    const mustChangePassword=$('#dev-must-change')?.checked ?? true;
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
    const passwordInput = $('#reset-dev-password');
    if (!validateNewPassword(passwordInput)) return;
    const password = passwordInput.value;
    const mustChangePassword=$('#reset-dev-must-change')?.checked ?? true;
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
    const version = sessionVersion;
    const currentPassword=$('#own-current-password')?.value||'';
    const passwordInput = $('#own-new-password');
    if (!validateNewPassword(passwordInput)) return;
    const newPassword = passwordInput.value;
    const confirmPassword=$('#own-confirm-password')?.value||'';
    if(newPassword!==confirmPassword) { toast('Password confirmation does not match.','warning'); return; }
    const result=await jaliApi('/api/auth/change-password',{method:'POST',body:JSON.stringify({currentPassword,newPassword,confirmPassword})});
    if (version !== sessionVersion) return;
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

  async function enterWorkspace(user) {
    setSessionUser(user);
    state.view = 'dashboard';
    if (user.mustChangePassword) {
      render();
      $('#own-current-password')?.focus();
      return;
    }
    const version = sessionVersion;
    try {
      await refreshWorkspace();
      if (version === sessionVersion && !(await openWorkbenchLocation())) render();
    } catch (error) {
      if (version !== sessionVersion) return;
      render();
      toast(adminCopy('Signed in, but the project list could not be loaded. Open Projects to refresh it.', 'وارد شدید، اما بارگیری فهرست پروژه‌ها ممکن نبود. برای تازه‌سازی، بخش پروژه‌ها را باز کنید.'), 'warning');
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
          await enterWorkspace(auth.user);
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
    } finally {
      workbenchBooting = false;
      const submit = $('#jali-login-form [type=submit]');
      if (submit) submit.disabled = false;
    }
  }

  async function signInFromForm() {
    if (workbenchBooting || signInPending || state.signingOut) return;
    const username = $('#login-user')?.value?.trim() || '';
    const passwordInput = $('#login-pass');
    const password = passwordInput?.value || '';
    if (!username || !password) return;
    const mfaSection = $('#jali-login-mfa');
    const mfaInput = $('#login-mfa-code');
    const mfaCode = mfaSection?.hidden ? '' : mfaInput?.value.trim();
    const form = $('#jali-login-form');
    const submit = form?.querySelector('[type=submit]');
    const errorMessage = $('#jali-login-error');
    const version = sessionVersion;
    signInPending = true;
    signInError = '';
    if (submit) submit.disabled = true;
    if (errorMessage) errorMessage.hidden = true;
    form?.setAttribute('aria-busy','true');
    try {
      const result = await jaliApi('/api/auth/login',{method:'POST',body:JSON.stringify({username,password,mfaCode:mfaCode || undefined})});
      if (!result?.success) throw new Error('Authentication was not successful.');
      const user = result.user || (await jaliApi('/api/auth/me'))?.user;
      if (version !== sessionVersion) return;
      if (!user?.username) throw new Error('The server did not confirm the signed-in account.');
      if (passwordInput?.isConnected) {
        passwordInput.value = '';
        passwordInput.type = 'password';
      }
      if (mfaInput) mfaInput.value = '';
      await enterWorkspace(user);
    } catch (error) {
      if (state.view !== 'login') return;
      if (error.payload?.error === 'mfa_required' && mfaSection?.isConnected) {
        mfaSection.hidden = false;
        mfaInput.required = true;
        mfaInput.focus();
        return;
      }
      signInError = error.message || adminCopy('Sign in failed.','ورود ناموفق بود.');
      if (errorMessage) {
        errorMessage.textContent = signInError;
        errorMessage.hidden = false;
      }
      if (mfaInput?.isConnected && !mfaSection.hidden) {
        mfaInput.value = '';
        mfaInput.focus();
      } else if (passwordInput?.isConnected) {
        passwordInput.value = '';
        passwordInput.focus();
      }
    } finally {
      signInPending = false;
      if (submit) submit.disabled = false;
      form?.removeAttribute('aria-busy');
    }
  }

  document.addEventListener('submit', async event => {
    if (event.target.id === 'jali-password-change-form') {
      event.preventDefault();
      const form = event.target;
      if (form.getAttribute('aria-busy') === 'true') return;
      const submit = $('button[type=submit]',form);
      const errorArea = $('[role=alert]',form);
      submit.disabled = true;
      errorArea.hidden = true;
      form.setAttribute('aria-busy','true');
      try {
        await saveOwnPassword();
      } catch (error) {
        errorArea.textContent = error.message;
        errorArea.hidden = false;
      } finally {
        submit.disabled = false;
        form.removeAttribute('aria-busy');
      }
      return;
    }
    if (event.target.id === 'database-backup-form') {
      event.preventDefault();
      if (databaseBackup.pending && databaseBackup.pending !== 'status') return;
      const action = event.submitter?.value === 'run' ? 'run' : 'save';
      if (action === 'run' && $('#database-backup-run').disabled) return;
      const data = new FormData(event.target);
      void requestDatabaseBackup(action, {
        enabled: data.has('enabled'), folder: String(data.get('folder')).trim(),
        intervalHours: Number(data.get('intervalHours')), retentionDays: Number(data.get('retentionDays'))
      });
      return;
    }
    if (event.target.id !== 'jali-login-form') return;
    event.preventDefault();
    void signInFromForm();
  });

  document.addEventListener('input', event => {
    const form = event.target.form;
    if (form?.id === 'jali-login-form' && ['login-user','login-pass'].includes(event.target.id)) {
      const mfaSection = $('#jali-login-mfa');
      const mfaInput = $('#login-mfa-code');
      mfaSection.hidden = true;
      mfaInput.required = false;
      mfaInput.value = '';
      return;
    }
    if (form?.id !== 'database-backup-form') return;
    const values = new FormData(form);
    const draft = {
      enabled: values.has('enabled'), folder: String(values.get('folder')),
      intervalHours: String(values.get('intervalHours')), retentionDays: String(values.get('retentionDays'))
    };
    const config = databaseBackup.config;
    databaseBackup.draft = Object.entries(draft).some(([key, value]) => String(value) !== String(config[key])) ? draft : null;
    $('#database-backup-folder').required = draft.enabled;
    const run = $('#database-backup-run');
    run.disabled = !config.folder || Boolean(databaseBackup.draft || config.running);
    run.setAttribute('aria-disabled', String(run.disabled || Boolean(databaseBackup.pending && databaseBackup.pending !== 'status')));
  });

  document.addEventListener('click', event => {
    const toggle = event.target.closest('[data-sign-in-password-toggle]');
    const password = $('#login-pass');
    if (!toggle || !password) return;
    const show = password.type === 'password';
    password.type = show ? 'text' : 'password';
    toggle.setAttribute('aria-pressed',String(show));
    toggle.setAttribute('aria-label',show ? adminCopy('Hide password','پنهان کردن گذرواژه') : adminCopy('Show password','نمایش گذرواژه'));
  });

  async function signOutFromWorkbench() {
    if (state.signingOut) return;
    state.signingOut = true;
    signInError = '';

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
    const request = ++artifactSourceRequest;
    const project = state.project;
    const session = sessionVersion;
    const view = state.view;
    const requestCurrent = () => request === artifactSourceRequest && project === state.project && session === sessionVersion && view === state.view;
    const superseded = () => new DOMException('Source request was superseded.', 'AbortError');
    const artifact = artifacts.find(a=>a.kind===kind && a.name===name) || {kind,name,activeVersion:version};
    const ver = version || artifact.activeVersion;
    if (!ver) throw new Error('This artifact does not have an active version.');
    const base = `/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions/${encodeURIComponent(ver)}`;
    const contents = Object.create(null);
    let paths, detail;
    try {
      const listing = await jaliApi(`${base}/files`);
      paths = listing?.files || [];
      await Promise.all(paths.map(async path=>{
        const response = await fetch(`${base}/file?path=${encodeURIComponent(path)}`,{credentials:'same-origin',headers:{Accept:'text/plain'}});
        const content = await response.text();
        if (!response.ok) throw new Error(content || `Could not read ${path}`);
        contents[path]=content;
      }));
      detail = await jaliApi(base);
    } catch (error) {
      throw requestCurrent() ? error : superseded();
    }
    if (!requestCurrent()) throw superseded();
    const activeVersion = kind === 'ws.java' && !detail?.version?.active ? artifact.activeVersion : ver;
    state.activeArtifact = {kind,name,activeVersion,version:detail?.version?.version || ver,dependencies:detail?.version?.dependencies || []};
    state.activeFiles = contents;
    state.activeFilePaths = paths;
    state.activeFilePath = paths.find(p=>p.toLowerCase().endsWith('.html')) || paths[0] || null;
    state.dependencies = (detail?.version?.dependencies || []).map(d=>({kind:String(d.kind).toLowerCase().replace('easy_webservice','ws.easy').replace('java_module','ws.java').replace('java_package','ws.package'),name:d.name,version:d.version}));
    state.editorTab = name;
    state.editorDirty = false;
    state.pendingArtifactPurpose = '';
    state.sourceLoaded = true;
    setLocalDraftContext(state.activeArtifact, ver, String(detail?.version?.createdAt || ''));
    return contents;
  }

  async function loadVersionHistory(kind,name) {
    const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions?limit=200`);
    state.vcVersions = result?.versions || [];
    return state.vcVersions;
  }

  async function openArtifactInBuilder(kind,name) {
    if (!canOpenView('ui')) return;
    state.builderKind = kind;
    state.vcArtifact = name;
    state.editorEditable = false;
    if (state.view !== 'ui') writeWorkbenchLocation('ui');
    state.view = 'ui';
    state.showDeps = false;
    render();
    try {
      await loadArtifactSource(kind,name);
      render();
    } catch (error) {
      if (error.name === 'AbortError') return;
      state.activeArtifact = artifacts.find(a=>a.kind===kind&&a.name===name) || null;
      state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null;
      render();
      toast('Could not load artifact source: '+error.message,'error');
    }
  }

  async function openSharedArtifact(kind, name) {
    if (!canOpenView('libraries') || !permissionAllows(artifactReadPermission(kind))) return;
    state.libraryTab = kind === 'ws.package' ? 'java' : kind === 'shared.js' ? 'js' : 'css';
    state.libraryEditable = false;
    state.serviceEditable = false;
    state.editorEditable = false;
    if (state.view !== 'libraries') writeWorkbenchLocation('libraries');
    state.view = 'libraries';
    state.showDeps = false;
    state.sourceLoaded = false;
    render();
    try {
      await loadArtifactSource(kind, name);
      if (kind === 'ws.package') state.activeFilePath = state.activeFilePaths.find(path => path.toLowerCase().endsWith('.java')) || 'package.json';
      else {
        const ext = kind === 'shared.js' ? '.js' : '.css';
        state.activeFilePath = state.activeFilePaths.find(path => path.toLowerCase().endsWith(ext)) || 'library.json';
      }
      render();
    } catch (error) {
      if (error.name === 'AbortError') return;
      state.activeArtifact = artifacts.find(item => item.kind === kind && item.name === name) || null;
      state.activeFiles = {}; state.activeFilePaths = []; state.activeFilePath = null;
      render();
      toast('Could not load shared library: ' + error.message, 'error');
    }
  }

  function createSharedArtifact() {
    const tab = state.libraryTab;
    const kind = tab === 'java' ? 'ws.package' : tab === 'js' ? 'shared.js' : 'shared.css';
    const name = ($('#new-shared-name')?.value || '').trim();
    const purpose = ($('#new-shared-purpose')?.value || '').trim();
    const packageName = ($('#new-shared-package')?.value || '').trim();
    if (!/^[A-Za-z][A-Za-z0-9_-]{1,63}$/.test(name)) { toast('Use a name beginning with a letter and containing only letters, numbers, underscores or hyphens.','warning'); return; }
    if (!purpose) { toast('Describe what this shared library provides.','warning'); return; }
    if (artifacts.some(item => item.kind === kind && item.name.toLowerCase() === name.toLowerCase())) { toast('A library with this name already exists.','warning'); return; }
    let files, firstPath;
    if (tab === 'java') {
      if (!/^[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*$/.test(packageName)) { toast('Enter a valid Java package namespace, such as com.myapp.shared.','warning'); return; }
      firstPath = `src/${packageName.replaceAll('.','/')}/Example.java`;
      files = {
        'package.json': JSON.stringify({name,purpose,packageName},null,2)+'\n',
        [firstPath]: `package ${packageName};\n\nimport io.jali.utils.JaliUtils;\n\n/** Shared classes for ${name}. */\npublic final class Example {\n    private Example() { }\n\n    public static String hello() {\n        return "Hello from ${name}";\n    }\n}\n`
      };
    } else if (tab === 'js') {
      firstPath = 'src/index.js';
      files = {
        'library.json': JSON.stringify({name,purpose,type:'javascript',entryFile:firstPath},null,2)+'\n',
        [firstPath]: `/** ${purpose.replace(/[\r\n]/g,' ')} */\nexport function hello() {\n  return "Hello from ${name}";\n}\n`
      };
    } else {
      firstPath = 'src/main.css';
      files = {
        'library.json': JSON.stringify({name,purpose,type:'css',entryFile:firstPath},null,2)+'\n',
        [firstPath]: `/* ${purpose.replace(/[\r\n*]/g,' ')} */\n.${name.replace(/[^A-Za-z0-9_-]/g,'-').toLowerCase()} {\n  box-sizing: border-box;\n}\n`
      };
    }
    state.activeArtifact = {kind,name,activeVersion:null,dependencies:[]};
    state.activeFiles = files;
    state.activeFilePaths = Object.keys(files);
    state.activeFilePath = firstPath;
    state.dependencies = [];
    state.editorDirty = true;
    state.libraryEditable = true;
    state.serviceEditable = tab === 'java';
    state.editorEditable = false;
    state.sourceLoaded = true;
    state.pendingArtifactPurpose = purpose;
    closeModal(true);
    void newLocalDraft();
    render();
    toast('Shared library created locally. Commit it to create its first immutable version.','success');
  }

  function syncSharedLibraryManifestFromForm() {
    const art = state.activeArtifact;
    if (!art || !['shared.js','shared.css'].includes(art.kind)) return;
    let manifest = {};
    try { manifest = JSON.parse(state.activeFiles['library.json'] || '{}'); } catch (_) { throw new Error('library.json is invalid.'); }
    manifest.name = art.name;
    manifest.type = art.kind === 'shared.js' ? 'javascript' : 'css';
    manifest.purpose = $('#shared-library-purpose')?.value?.trim() || manifest.purpose || state.pendingArtifactPurpose || '';
    manifest.entryFile = $('#shared-library-entry')?.value || manifest.entryFile || '';
    state.activeFiles['library.json'] = JSON.stringify(manifest,null,2)+'\n';
    if (!state.activeFilePaths.includes('library.json')) state.activeFilePaths.unshift('library.json');
  }

  function addSharedLibraryFile() {
    const art = state.activeArtifact;
    if (!art || !['shared.js','shared.css'].includes(art.kind) || !state.libraryEditable) return;
    const base = ($('#new-shared-file-name')?.value || '').trim();
    if (!base || base.includes('/') || base.includes('\\') || base.includes('..')) { toast('Enter a simple file name without path separators.','warning'); return; }
    const ext = art.kind === 'shared.js' ? 'js' : 'css';
    const name = base.toLowerCase().endsWith('.'+ext) ? base : `${base}.${ext}`;
    const path = `src/${name}`;
    if (state.activeFiles[path]) { toast('That file already exists.','warning'); return; }
    state.activeFiles[path] = ext === 'js' ? `// ${name}\nexport function run() {\n  return null;\n}\n` : `/* ${name} */\n`;
    state.activeFilePaths = Object.keys(state.activeFiles);
    state.activeFilePath = path;
    rememberLocalDraft();
    closeModal(true);
    render();
  }

  function removeSharedLibraryFile(path) {
    const art = state.activeArtifact;
    if (!art || !['shared.js','shared.css'].includes(art.kind) || !state.libraryEditable) return;
    const manifest = (() => { try { return JSON.parse(state.activeFiles['library.json'] || '{}'); } catch (_) { return {}; } })();
    if (manifest.entryFile === path) { toast('Choose another entry file before removing the current library entry point.','warning'); return; }
    const ext = art.kind === 'shared.js' ? '.js' : '.css';
    const files = Object.keys(state.activeFiles).filter(item => item.toLowerCase().endsWith(ext));
    if (files.length <= 1) { toast('A shared library must keep at least one source file.','warning'); return; }
    if (!window.confirm(`Remove ${path} from the next library version?`)) return;
    delete state.activeFiles[path];
    state.activeFilePaths = Object.keys(state.activeFiles);
    state.activeFilePath = state.activeFilePaths.find(item => item.toLowerCase().endsWith(ext)) || 'library.json';
    rememberLocalDraft();
    render();
  }

  async function fetchVersionFiles(kind,name,version) {
    const base = `/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions/${encodeURIComponent(version)}`;
    const listing = await jaliApi(`${base}/files`);
    const files = {};
    await Promise.all((listing?.files || []).map(async path => {
      const response = await fetch(`${base}/file?path=${encodeURIComponent(path)}`,{credentials:'same-origin',headers:{Accept:'text/plain'}});
      const body = await response.text();
      if (!response.ok) throw new Error(body || `Could not read ${path}`);
      files[path] = body;
    }));
    return files;
  }

  async function openSharedImportSuggestion() {
    const art = state.activeArtifact;
    const path = state.activeFilePath || '';
    const lower = path.toLowerCase();
    const canEdit = state.view === 'ui' ? state.editorEditable && permissionAllows('component:write')
      : state.view === 'libraries' ? state.libraryEditable && permissionAllows(art?.kind === 'ws.package' ? 'webservice:write' : 'component:write') : false;
    if (!canEdit) { toast('Enter edit mode before inserting a library import.','warning'); return; }
    let targetKind = lower.endsWith('.js') ? 'shared.js' : (lower.endsWith('.css') || lower.endsWith('.html') || lower.endsWith('.htm')) ? 'shared.css' : '';
    if (!art || !targetKind) { toast('Select a JavaScript, CSS or HTML file before suggesting a library import.','warning'); return; }
    if (art.kind === 'ws.java' && lower.endsWith('.java')) { toast('Use the Java package import suggestion in the module configuration.','info'); return; }
    const available = artifacts.filter(item => item.kind === targetKind && item.activeVersion);
    if (!available.length) { toast(`Create and commit a ${targetKind==='shared.js'?'JavaScript':'CSS'} library first.`,'warning'); return; }
    state.sharedImportTarget = lower.endsWith('.html') || lower.endsWith('.htm') ? 'html' : lower.endsWith('.css') ? 'css' : 'js';
    state.sharedImportKind = targetKind;
    state.sharedImportCandidates = available;
    const options = available.map(item=>`<option value="${esc(item.name)}">${esc(item.name)} · ${esc(item.activeVersion)}</option>`).join('');
    openModal('Suggest shared library import',`<p class="muted-note">Choose a library. Jali will insert the import statement and pin its exact version into the artifact dependency graph.</p><label>Library<select id="shared-import-library">${options}</select></label><label>Version<select id="shared-import-version"><option>Loading versions…</option></select></label><label>Entry file<select id="shared-import-file"><option>Loading files…</option></select></label>${state.sharedImportTarget==='js'?'<label>JavaScript namespace / alias<input id="shared-import-alias" placeholder="DateTools"></label>':''}<div class="notice-line">${state.sharedImportTarget==='js'?'Inserts a native ES module import into this JavaScript file.':state.sharedImportTarget==='css'?'Inserts an @import statement into this CSS file.':'Inserts a stylesheet link into the HTML head.'}</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="confirm-shared-import">Insert import</button>`);
    await refreshSharedImportVersions();
  }

  async function refreshSharedImportVersions() {
    const name = $('#shared-import-library')?.value;
    const versionSelect = $('#shared-import-version');
    const fileSelect = $('#shared-import-file');
    if (!name || !versionSelect || !fileSelect) return;
    const kind = state.sharedImportKind;
    try {
      const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions?limit=200`);
      const versions = result?.versions || [];
      const artifact = state.sharedImportCandidates.find(item=>item.name===name);
      const active = artifact?.activeVersion;
      versions.sort((a,b)=>String(b.version||'').localeCompare(String(a.version||''),undefined,{numeric:true}));
      if (versionSelect) versionSelect.innerHTML = versions.map(item=>`<option value="${esc(item.version)}" ${item.version===active?'selected':''}>${esc(item.version)}${item.active?' · ACTIVE':''}</option>`).join('') || '<option value="">No versions</option>';
      await refreshSharedImportFiles();
    } catch (error) { toast('Could not load library versions: '+error.message,'error'); }
  }

  async function refreshSharedImportFiles() {
    const name = $('#shared-import-library')?.value;
    const version = $('#shared-import-version')?.value;
    const fileSelect = $('#shared-import-file');
    if (!name || !version || !fileSelect) return;
    try {
      const files = await fetchVersionFiles(state.sharedImportKind,name,version);
      let manifest = {};
      try { manifest = JSON.parse(files['library.json'] || '{}'); } catch (_) { }
      const extension = state.sharedImportKind === 'shared.js' ? '.js' : '.css';
      const paths = Object.keys(files).filter(path=>path.toLowerCase().endsWith(extension));
      fileSelect.innerHTML = paths.map(path=>`<option value="${esc(path)}" ${path===manifest.entryFile?'selected':''}>${esc(path)}</option>`).join('') || '<option value="">No source files</option>';
      const alias = $('#shared-import-alias');
      if (alias) alias.value = name.replace(/[^A-Za-z0-9_$]/g,'_').replace(/^[^A-Za-z_$]/,'_');
    } catch (error) { toast('Could not load library files: '+error.message,'error'); }
  }

  async function confirmSharedImport() {
    const name = $('#shared-import-library')?.value;
    const version = $('#shared-import-version')?.value;
    const path = $('#shared-import-file')?.value;
    const kind = state.sharedImportKind;
    if (!name || !version || !path || !kind) { toast('Choose a committed library version and entry file.','warning'); return; }
    const url = `/stage/${encodeURIComponent(state.project)}/file?kind=${encodeURIComponent(kind)}&name=${encodeURIComponent(name)}&version=${encodeURIComponent(version)}&path=${encodeURIComponent(path)}`;
    const metadata = {kind,name,version,path};
    let code = '';
    if (state.sharedImportTarget === 'js') {
      const alias = ($('#shared-import-alias')?.value || name).trim();
      if (!/^[A-Za-z_$][A-Za-z0-9_$]*$/.test(alias)) { toast('Enter a valid JavaScript import alias.','warning'); return; }
      metadata.alias = alias;
      code = `import * as ${alias} from ${JSON.stringify(url)}; // JALI:IMPORT ${JSON.stringify(metadata)}\n`;
    } else if (state.sharedImportTarget === 'css') {
      code = `@import url(${JSON.stringify(url)}); /* JALI:IMPORT ${JSON.stringify(metadata)} */\n`;
    } else {
      code = `  <link rel="stylesheet" href="${url}">\n  <!-- JALI:IMPORT ${JSON.stringify(metadata)} -->\n`;
    }
    const targetPath = state.activeFilePath;
    let source = String(state.activeFiles[targetPath] || '');
    const marker = `JALI:IMPORT ${JSON.stringify(metadata)}`;
    if (source.includes(`JALI:IMPORT` ) && source.includes(`"name":"${name}"`) && source.includes(`"version":"${version}"`)) {
      toast('This exact library version is already imported in this file.','info'); return;
    }
    if (state.sharedImportTarget === 'html') {
      if (source.toLowerCase().includes('</head>')) source = source.replace(/<\/head>/i,`${code}</head>`);
      else if (/<head\b[^>]*>/i.test(source)) source = source.replace(/<head\b[^>]*>/i,match=>`${match}\n${code}`);
      else if (/<body\b/i.test(source)) source = source.replace(/<body\b/i,`${code}\n<body`);
      else source = `${code}${source}`;
    } else source = `${code}${source}`;
    state.activeFiles[targetPath] = source;
    state.dependencies = (state.dependencies || []).filter(dep=>!(dep.kind===kind && dep.name===name));
    state.dependencies.push({kind,name,version});
    rememberLocalDraft();
    closeModal(true);
    render();
    const input = $('#code-input');
    if (input) { input.focus(); input.dispatchEvent(new Event('input',{bubbles:true})); }
    toast('Import statement inserted and exact version pinned.','success');
  }

  async function suggestJavaPackageImports() {
    const art = state.activeArtifact;
    if (!art || art.kind !== 'ws.java' || !state.serviceEditable) { toast('Edit a Java Module first.','warning'); return; }
    const selected = $$('[data-java-package]:checked').map(input=>({
      name:input.dataset.javaPackage,
      version:input.closest('.java-package-option')?.querySelector('[data-java-package-version]')?.value || ''
    })).filter(item=>item.name && item.version);
    if (!selected.length) { toast('Select one or more Java packages first.','warning'); return; }
    const sourcePath = state.activeFilePath && state.activeFilePath.endsWith('.java') ? state.activeFilePath : Object.keys(state.activeFiles).find(path=>path.endsWith('.java'));
    if (!sourcePath) { toast('No Java source file is open.','warning'); return; }
    const imports = [];
    try {
      for (const item of selected) {
        const files = await fetchVersionFiles('ws.package',item.name,item.version);
        let meta = {};
        try { meta = JSON.parse(files['package.json'] || '{}'); } catch (_) { }
        const pkg = meta.packageName || '';
        if (!pkg) continue;
        for (const [filePath, body] of Object.entries(files)) {
          if (!filePath.endsWith('.java')) continue;
          const source = String(body);
          const match = source.match(/\bpublic\s+(?:(?:abstract|final|sealed|non-sealed)\s+)*(?:class|interface|enum|record)\s+([A-Za-z_$][A-Za-z0-9_$]*)/);
          if (match) {
            const declared = source.match(/^\s*package\s+([A-Za-z_][A-Za-z0-9_.]*)\s*;/m)?.[1] || pkg;
            imports.push(`import ${declared}.${match[1]};`);
          }
        }
      }
      const unique = [...new Set(imports)];
      let source = String(state.activeFiles[sourcePath] || '');
      const missing = unique.filter(line=>!source.includes(line));
      if (!missing.length) { toast('All public classes from the selected packages are already imported.','info'); return; }
      const packageMatch = source.match(/^\s*package\s+[^;]+;\s*/m);
      if (packageMatch) source = source.slice(0,packageMatch.index+packageMatch[0].length)+'\n'+missing.join('\n')+'\n'+source.slice(packageMatch.index+packageMatch[0].length);
      else source = missing.join('\n')+'\n\n'+source;
      state.activeFiles[sourcePath]=source;
      rememberLocalDraft();
      render();
      toast(`${missing.length} Java import(s) inserted. Commit the module to save the package dependencies.`, 'success');
    } catch (error) { toast('Could not suggest Java imports: '+error.message,'error'); }
  }

  async function openServiceInEditor(kind,name,version) {
    if (kind === 'ws.package') return openSharedArtifact(kind, name);
    if (!canOpenView('services')) return;
    state.serviceTab = kind === 'ws.easy' ? 'easy' : 'java';
    state.serviceEditable = false;
    if (state.view !== 'services') writeWorkbenchLocation('services');
    state.view='services';
    state.sourceLoaded = false;
    render();
    const project = state.project;
    const session = sessionVersion;
    let request = ++artifactSourceRequest;
    const current = () => request === artifactSourceRequest && project === state.project && session === sessionVersion && state.view === 'services';
    try {
      if (kind === 'ws.java' && !version) {
        const base = `/api/projects/${encodeURIComponent(project)}/vc/artifacts/ws.java/${encodeURIComponent(name)}/versions`;
        const history = await jaliApi(base + '?limit=1');
        if (!current()) return;
        version = history?.versions?.[0]?.version;
      }
      const source = loadArtifactSource(kind,name,version);
      request = artifactSourceRequest;
      await source;
      const opened = state.activeArtifact;
      if (kind === 'ws.java') await refreshJavaPackageVersions();
      if (!current() || opened !== state.activeArtifact) return;
      state.activeFilePath = kind === 'ws.easy' ? 'service.json' : kind === 'ws.package' ? (state.activeFilePaths.find(path=>path.toLowerCase().endsWith('.java')) || 'package.json') : `src/${name}.java`;
      render();
    } catch (error) {
      if (error.name === 'AbortError' || !current()) return;
      state.activeArtifact = artifacts.find(a=>a.kind===kind&&a.name===name) || null;
      state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null;
      render();
      toast('Could not load service source: '+error.message,'error');
    }
  }

  async function createArtifactFolder() {
    if (!permissionAllows('component:write')) { toast('Your project access profile does not allow UI source changes.','error'); return; }
    const kind = state.builderKind || 'page';
    const name = $('#new-artifact-name')?.value?.trim() || '';
    const purpose = $('#new-artifact-purpose')?.value?.trim() || '';
    if (!/^[A-Za-z][A-Za-z0-9_-]{1,63}$/.test(name)) { toast('Use a name beginning with a letter, followed by letters, numbers, underscores or hyphens.','warning'); return; }
    if (!purpose) { toast('Describe the purpose of this Page or Component.','warning'); return; }
    let html;
    const files = {
      'css/main.css':'/* Styles for '+name+' */\n',
      'js/main.js':'// Behavior for '+name+'\n// JaliUtils is injected globally by the Jali runtime before project scripts.\n'
    };
    if (kind === 'page') {
      const fallbackContext = '/' + name.replace(/[^A-Za-z0-9_-]/g,'-').toLowerCase();
      const context = $('#new-page-context')?.value?.trim() || fallbackContext;
      if (!(context === '/' || /^\/[A-Za-z0-9][A-Za-z0-9_-]{0,79}$/.test(context))) {
        toast('Page context must be / or one simple path such as /about.','warning'); return;
      }
      files['page.json'] = JSON.stringify({
        context,
        requiredAuthentication: $('#new-page-required-authentication')?.checked !== false,
        requiredAuthorization: $('#new-page-required-authorization')?.checked !== false
      }, null, 2) + '\n';
      html = `<!doctype html>\n<html lang="en">\n<head>\n  <meta charset="utf-8">\n  <meta name="viewport" content="width=device-width, initial-scale=1">\n  <title>${esc(name)}</title>\n  <link rel="stylesheet" href="css/main.css">\n  <!-- JaliUtils is injected automatically by the Jali runtime. -->\n  <script src="js/main.js" defer></script>\n</head>\n<body>\n  <main>\n    <h1>${esc(name)}</h1>\n  </main>\n</body>\n</html>\n`;
    } else {
      const defaultTag = name.toLowerCase().replace(/_/g,'-');
      const tagName = ($('#new-component-tag-name')?.value?.trim() || defaultTag).toLowerCase();
      const attributes = ($('#new-component-attributes')?.value || '').split(',').map(value=>value.trim()).filter(Boolean);
      const rawCode = $('#new-component-access-code')?.value?.trim() || '';
      const accessCode = rawCode === '' ? null : Number(rawCode);
      if (!/^[a-z][a-z0-9-]{0,63}$/.test(tagName)) { toast('Component tag must be lowercase, such as card or user-card.','warning'); return; }
      if (attributes.some(value=>! /^[A-Za-z][A-Za-z0-9_-]{0,63}$/.test(value) || value.toLowerCase()==='access-code')
          || new Set(attributes.map(value=>value.toLowerCase())).size!==attributes.length) {
        toast('Component attributes must be unique valid names and cannot include access-code.','warning'); return;
      }
      if (accessCode !== null && (!Number.isSafeInteger(accessCode) || accessCode < 0)) { toast('Access code must be a non-negative integer, or left empty.','warning'); return; }
      files['component.json'] = JSON.stringify({tagName, attributes, accessCode}, null, 2) + '\n';
      const templateText = attributes.length ? attributes.map(value=>`<p>#attribute-${value}#</p>`).join('\n  ') : '<div class="component-content">Component content</div>';
      html = `<!-- Reusable project component: <${tagName}/> -->\n<div class="${esc(name.toLowerCase())}">\n  ${templateText}\n</div>\n`;
    }
    files['index.html'] = html;
    state.activeArtifact={kind,name,activeVersion:null,dependencies:[]};
    state.activeFiles=files;
    state.activeFilePaths=Object.keys(state.activeFiles);
    state.activeFilePath='index.html';
    state.dependencies=[];
    state.editorDirty=true;
    state.editorEditable=true;
    state.view='ui';
    state.sourceLoaded=true;
    state.pendingArtifactPurpose=purpose;
    closeModal(true);
    void newLocalDraft();
    render();
    toast('Source folder created locally. Commit it to create the first immutable version.','success');
  }

  function createServiceFolder() {
    if (!permissionAllows('webservice:write')) { toast('Your project access profile does not allow Web Service changes.','error'); return; }
    const packageMode = state.serviceTab === 'packages';
    const easy = state.serviceTab === 'easy';
    const kind = easy ? 'ws.easy' : packageMode ? 'ws.package' : 'ws.java';
    const name = packageMode ? ($('#new-package-name')?.value?.trim() || '') : ($('#new-service-name')?.value?.trim() || '');
    const purpose = packageMode ? ($('#new-package-purpose')?.value?.trim() || '') : ($('#new-service-purpose')?.value?.trim() || '');
    const route = $('#new-service-route')?.value?.trim() || `/api/${name}`;
    const method = $('#new-service-method')?.value || 'GET';
    const packageName = $('#new-package-package')?.value?.trim() || '';
    if (!/^[A-Za-z][A-Za-z0-9_-]{1,63}$/.test(name) || (!easy && !packageMode && !/^[A-Za-z][A-Za-z0-9_]{0,63}$/.test(name))) {
      toast(easy || packageMode ? 'Use a name beginning with a letter, followed by letters, numbers, underscores or hyphens.' : 'Java Module names must be valid class names: letters, numbers and underscores only.','warning'); return;
    }
    if (!purpose) { toast('Describe the purpose of this service, module or package.','warning'); return; }
    if (packageMode && !/^[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*$/.test(packageName)) {
      toast('Enter a valid Java package name, for example com.myapp.shared.','warning'); return;
    }
    if (!packageMode && !/^\/api\/[A-Za-z][A-Za-z0-9._~-]{0,79}$/.test(route)) {
      toast('Use a single endpoint path such as /api/getCustomers.','warning'); return;
    }
    if (artifacts.some(a=>a.kind===kind && a.name.toLowerCase()===name.toLowerCase())) {
      toast('A source folder with this name already exists.','warning'); return;
    }
    let files;
    let firstPath;
    if (packageMode) {
      firstPath = `src/${packageName.replaceAll('.','/')}/Example.java`;
      files = {
        'package.json': JSON.stringify({name, purpose, packageName}, null, 2) + '\n',
        [firstPath]: `package ${packageName};\n\nimport io.jali.utils.JaliUtils;\n\n/** Reusable classes for ${name}. */\npublic final class Example {\n    private Example() { }\n\n    public static String hello() {\n        return "Hello from ${name}";\n    }\n}\n`
      };
    } else if (easy) {
      const procedureKey = $('#new-service-procedure')?.value || '';
      const procedure = state.serviceProcedures.find(item=>item.artifactName===procedureKey);
      if (!procedure || !procedure.versioned || !procedure.activeVersion) {
        toast('Choose a committed stored procedure from the Stage database catalogue first.','warning'); return;
      }
      const defaultSource = ['GET','DELETE'].includes(method) ? 'URL' : 'BODY';
      const inputs = procedure.parameters.filter(parameter=>!parameter.output).map(parameter=>({
        parameter: parameter.name,
        name: parameter.name.replace(/^@/,''),
        type: parameter.type,
        source: defaultSource,
        required: true
      }));
      firstPath = 'service.json';
      files = { [firstPath]: JSON.stringify({
        name, purpose, method, path: route, enabled: false, authenticationRequired: true,
        procedure: { schema: procedure.schema, name: procedure.name, artifactName: procedure.artifactName, version: procedure.activeVersion },
        inputs
      }, null, 2) + '\n' };
    } else {
      firstPath = `src/${name}.java`;
      const module = {
        name, purpose, type: 'endpoint', method, path: route, enabled: false,
        authenticationRequired: true, query: 'SELECT 1 AS ready', inputs: [], packages: []
      };
      files = {
        'module.json': JSON.stringify(module, null, 2) + '\n',
        [firstPath]: `package io.jali.project.modules;\n\nimport io.jali.utils.JaliContext;\nimport io.jali.utils.JaliModule;\nimport io.jali.utils.JaliUtils;\n\n/**\n * ${purpose.replace(/\*\//g, '* /').replace(/[\r\n]+/g, ' ')}\n * Add inputs in the Web Services panel, then read them through context.input("name").\n * Request tokens are provided as the inherited REQUEST_TOKEN field.\n */\npublic final class ${name} extends JaliModule {\n\n    // >>> JALI:GENERATED QUERY - DO NOT EDIT\n    public static final String Query = "SELECT 1 AS ready";\n    // <<< JALI:GENERATED QUERY\n\n    public ${name}(JaliContext context) {\n        super(context);\n    }\n\n    @Override\n    public Object execute(JaliContext context) throws Exception {\n        return JaliUtils.runQuery(Query);\n    }\n}\n`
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
    state.sourceLoaded = true;
    state.pendingArtifactPurpose = purpose;
    closeModal(true);
    void newLocalDraft();
    render();
    toast('Service source folder created locally. Commit it to create its first immutable version.','success');
  }

  function javaStringLiteral(value) {
    let output = '"';
    for (const character of String(value ?? '')) {
      const code = character.charCodeAt(0);
      switch (character) {
        case '"': output += '\\"'; break;
        case '\\': output += '\\\\'; break;
        case '\n': output += '\\n'; break;
        case '\r': output += '\\r'; break;
        case '\t': output += '\\t'; break;
        case '\b': output += '\\b'; break;
        case '\f': output += '\\f'; break;
        default: output += code < 32 || code === 127 ? `\\${code.toString(8).padStart(3,'0')}` : character;
      }
    }
    return output + '"';
  }

  function replaceGeneratedQueryBlock(source, query) {
    const start = '    // >>> JALI:GENERATED QUERY - DO NOT EDIT';
    const end = '    // <<< JALI:GENERATED QUERY';
    const first = source.indexOf(start);
    const last = first < 0 ? -1 : source.indexOf(end, first + start.length);
    if (first < 0 || last < 0) throw new Error('The generated Query block is missing from the Java module. Restore the Jali-generated block before committing.');
    const block = `${start}\n    public static final String Query = ${javaStringLiteral(query)};\n${end}`;
    return source.slice(0, first) + block + source.slice(last + end.length);
  }

  function syncServiceFileFromForm() {
    const art = state.activeArtifact;
    if (!art || !['ws.easy','ws.java','ws.package'].includes(art.kind)) return;
    const packageMode = art.kind === 'ws.package';
    const easy = art.kind === 'ws.easy';
    const file = easy ? 'service.json' : packageMode ? 'package.json' : 'module.json';
    const definition = serviceDefinition(art.kind);
    if (packageMode) {
      if (!definition.name) definition.name = art.name;
      definition.packageName = $('#package-name')?.value?.trim() || definition.packageName || '';
      definition.purpose = $('#package-purpose')?.value?.trim() || definition.purpose || state.pendingArtifactPurpose || '';
      state.activeFiles[file] = JSON.stringify(definition, null, 2) + '\n';
      if (!state.activeFilePaths.includes(file)) state.activeFilePaths.unshift(file);
      return;
    }
    if (!definition.name) definition.name = art.name;
    if (!definition.purpose) definition.purpose = state.pendingArtifactPurpose || '';
    const method = $('#service-method');
    const path = $('#service-path');
    const enabled = $('#service-enabled');
    const auth = $('#service-auth-required');
    if (method) definition.method = method.value;
    if (path) definition.path = path.value.trim();
    if (enabled) definition.enabled = enabled.checked;
    if (auth) definition.authenticationRequired = auth.checked;
    if (easy) {
      const selectedArtifact = $('#service-procedure')?.value || definition.procedure?.artifactName || '';
      const procedure = state.serviceProcedures.find(item=>item.artifactName===selectedArtifact);
      if (!procedure) throw new Error('Choose a stored procedure from the Stage catalogue.');
      definition.procedure = { schema: procedure.schema, name: procedure.name, artifactName: procedure.artifactName, version: procedure.activeVersion };
      definition.inputs = $$('[data-ws-input-row]').map(row=>({
        parameter: row.dataset.parameter,
        type: row.dataset.type,
        name: row.querySelector('[data-ws-name]')?.value?.trim() || '',
        source: row.querySelector('[data-ws-source]')?.value || 'BODY',
        defaultValue: row.querySelector('[data-ws-default]')?.value ?? '',
        required: row.querySelector('[data-ws-required]')?.checked !== false
      })).map(input=>{
        if (input.source !== 'DEFAULT') delete input.defaultValue;
        return input;
      });
    } else if (definition.type === 'endpoint') {
      definition.query = $('#service-query')?.value ?? definition.query ?? 'SELECT 1 AS ready';
      definition.inputs = $$('[data-java-input-row]').map(row=>({
        name: row.querySelector('[data-java-name]')?.value?.trim() || '',
        type: row.querySelector('[data-java-type]')?.value || row.dataset.type || 'string',
        source: row.querySelector('[data-java-source]')?.value || 'BODY',
        defaultValue: row.querySelector('[data-java-default]')?.value ?? '',
        required: row.querySelector('[data-java-required]')?.checked !== false
      })).map(input=>{
        if (input.source !== 'DEFAULT') delete input.defaultValue;
        return input;
      });
      const sourcePath = `src/${art.name}.java`;
      if (state.activeFiles[sourcePath]) {
        state.activeFiles[sourcePath] = replaceGeneratedQueryBlock(state.activeFiles[sourcePath], definition.query);
      }
    }
    if (!easy && art.kind === 'ws.java') {
      definition.packages = $$('[data-java-package]:checked').map(input=>({
        name: input.dataset.javaPackage,
        version: input.closest('.java-package-option')?.querySelector('[data-java-package-version]')?.value || ''
      })).filter(item=>item.name && item.version);
    }
    state.activeFiles[file] = JSON.stringify(definition, null, 2) + '\n';
    if (!state.activeFilePaths.includes(file)) state.activeFilePaths.unshift(file);
  }

  function applySelectedProcedure() {
    const artifact = state.activeArtifact;
    const selectedKey = $('#service-procedure')?.value || '';
    const procedure = state.serviceProcedures.find(item=>item.artifactName===selectedKey);
    if (!artifact || artifact.kind !== 'ws.easy' || !procedure) return;
    const definition = serviceDefinition('ws.easy');
    const old = new Map((definition.inputs || []).map(input=>[String(input.parameter||'').toLowerCase(),input]));
    const sourceDefault = ['GET','DELETE'].includes(String($('#service-method')?.value || definition.method || 'GET').toUpperCase()) ? 'URL' : 'BODY';
    definition.procedure = {schema:procedure.schema,name:procedure.name,artifactName:procedure.artifactName,version:procedure.activeVersion};
    definition.inputs = procedure.parameters.filter(p=>!p.output).map(parameter=>{
      const prior=old.get(parameter.name.toLowerCase());
      return prior ? {...prior,type:parameter.type} : {
        parameter:parameter.name, name:parameter.name.replace(/^@/,''), type:parameter.type,
        source:sourceDefault, required:true
      };
    });
    state.activeFiles['service.json'] = JSON.stringify(definition,null,2)+'\n';
    rememberLocalDraft();
    render();
  }

  function addJavaInput() {
    if (!state.activeArtifact || state.activeArtifact.kind!=='ws.java') return;
    const definition = serviceDefinition('ws.java');
    const index = (definition.inputs || []).length + 1;
    definition.inputs = [...(definition.inputs || []), {name:`input${index}`,type:'string',source:'BODY',required:true}];
    state.activeFiles['module.json'] = JSON.stringify(definition,null,2)+'\n';
    rememberLocalDraft();
    render();
  }

  function removeJavaInput(index) {
    const definition = serviceDefinition('ws.java');
    definition.inputs = (definition.inputs || []).filter((_,i)=>i!==Number(index));
    state.activeFiles['module.json'] = JSON.stringify(definition,null,2)+'\n';
    rememberLocalDraft();
    render();
  }

  function createJavaPackageClass() {
    if (!state.activeArtifact || state.activeArtifact.kind !== 'ws.package' || !(state.serviceEditable || state.libraryEditable)) return;
    const className = $('#new-package-class-name')?.value?.trim() || '';
    const definition = serviceDefinition('ws.package');
    const packageName = definition.packageName || '';
    const subpackage = $('#new-package-subpackage')?.value?.trim() || '';
    if (!/^[A-Z][A-Za-z0-9_]{0,63}$/.test(className)) { toast('Use a Java class name beginning with a capital letter.','warning'); return; }
    if (!/^[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*$/.test(packageName)) { toast('Set a valid Java package name before adding classes.','warning'); return; }
    if (subpackage && !/^[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*$/.test(subpackage)) { toast('Subpackage must contain Java package segments separated by dots.','warning'); return; }
    const declaredPackage = subpackage ? `${packageName}.${subpackage}` : packageName;
    const path = `src/${declaredPackage.replaceAll('.','/')}/${className}.java`;
    if (state.activeFiles[path]) { toast('That Java class file already exists.','warning'); return; }
    state.activeFiles[path] = `package ${declaredPackage};\n\nimport io.jali.utils.JaliUtils;\n\npublic final class ${className} {\n    public ${className}() { }\n}\n`;
    state.activeFilePaths = [...Object.keys(state.activeFiles)];
    state.activeFilePath = path;
    rememberLocalDraft();
    closeModal(true);
    render();
  }

  function removeJavaPackageFile(path) {
    if (!state.activeArtifact || state.activeArtifact.kind !== 'ws.package' || !(state.serviceEditable || state.libraryEditable)) return;
    const files = Object.keys(state.activeFiles).filter(item=>item.toLowerCase().endsWith('.java'));
    if (files.length <= 1) { toast('A custom package must keep at least one Java source file.','warning'); return; }
    if (!window.confirm(`Remove ${path} from the next package version?`)) return;
    delete state.activeFiles[path];
    state.activeFilePaths = Object.keys(state.activeFiles);
    if (state.activeFilePath === path) state.activeFilePath = state.activeFilePaths.find(item=>item.toLowerCase().endsWith('.java')) || 'package.json';
    rememberLocalDraft();
    render();
  }

  function openServiceTestDialog() {
    const art = state.activeArtifact;
    if (!art || !art.activeVersion) { toast('Commit the service before testing its active Stage version.','warning'); return; }
    const definition = serviceDefinition(art.kind);
    const inputs = Array.isArray(definition.inputs) ? definition.inputs : [];
    const body = `<p class="muted-note">This test executes the active Stage version only. It does not publish or modify Production.</p>
      ${inputs.filter(i=>String(i.source).toUpperCase()!=='DEFAULT').map(input=>`<label>${esc(input.name)} <small>(${esc(input.type||'string')} · ${esc(input.source)})</small><input data-test-input="${esc(input.name)}" placeholder="${esc(input.required===false?'Optional':'Required')}"></label>`).join('') || '<div class="notice-line">This endpoint has no request-supplied inputs.</div>'}
      <label>Request token<input id="service-test-token" type="password" autocomplete="off" placeholder="Optional request token"></label>
      <label class="service-toggle"><input type="checkbox" id="service-test-auth" ${definition.authenticationRequired===false?'':'checked'}> Enforce token requirement for this test</label>
      <pre class="service-test-output" id="service-test-output">Test response will appear here.</pre>`;
    openModal(`Test ${art.name}`,body,`${btn('Close','close-modal','secondary')}<button class="primary" data-action="run-service-test">Run Stage test</button>`);
  }

  async function runServiceTest() {
    const art = state.activeArtifact;
    if (!art || !art.activeVersion) return;
    const parameters = {};
    $$('[data-test-input]').forEach(input=>{
      if (input.value !== '') parameters[input.dataset.testInput] = input.value;
    });
    const payload = {
      parameters,
      requestToken: $('#service-test-token')?.value || '',
      authenticationRequired: $('#service-test-auth')?.checked === true
    };
    const output = $('#service-test-output');
    if (output) output.textContent = 'Running against Stage…';
    try {
      const result = await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/webservices/${encodeURIComponent(art.kind)}/${encodeURIComponent(art.name)}/test`,{method:'POST',body:JSON.stringify(payload)});
      if (output) output.textContent = JSON.stringify(result,null,2);
      state.serviceTestResult = result;
      toast(`Stage test succeeded in ${result.elapsedMs || 0} ms.`,'success');
    } catch (error) {
      const report = {success:false,status:error.status||500,...(error.payload||{message:error.message})};
      if (output) output.textContent = JSON.stringify(report,null,2);
      state.serviceTestResult = report;
      toast('Stage test failed: '+(error.message||'request failed'),'error');
    }
  }

  function syncUiArtifactDefinitionFromForm() {
    const art = state.activeArtifact;
    if (!art || !['page','component'].includes(art.kind)) return;
    if (art.kind === 'page') {
      const context = $('#page-context')?.value?.trim() || '';
      if (!(context === '/' || /^\/[A-Za-z0-9][A-Za-z0-9_-]{0,79}$/.test(context))) {
        throw new Error('Page context must be / or one simple path such as /about.');
      }
      state.activeFiles['page.json'] = JSON.stringify({
        context,
        requiredAuthentication: $('#page-authentication-required')?.checked === true,
        requiredAuthorization: $('#page-authorization-required')?.checked === true
      }, null, 2) + '\n';
      return;
    }
    const tagName = ($('#component-tag-name')?.value?.trim() || art.name.toLowerCase().replace(/_/g,'-')).toLowerCase();
    const attributes = ($('#component-attributes')?.value || '').split(',').map(value=>value.trim()).filter(Boolean);
    const rawCode = $('#component-access-code')?.value?.trim() || '';
    const accessCode = rawCode === '' ? null : Number(rawCode);
    if (!/^[a-z][a-z0-9-]{0,63}$/.test(tagName)) throw new Error('Component tag must be lowercase, such as card or user-card.');
    if (attributes.some(value=>! /^[A-Za-z][A-Za-z0-9_-]{0,63}$/.test(value) || value.toLowerCase()==='access-code')
        || new Set(attributes.map(value=>value.toLowerCase())).size!==attributes.length) {
      throw new Error('Component attributes must be unique valid names and cannot include access-code.');
    }
    if (accessCode !== null && (!Number.isSafeInteger(accessCode) || accessCode < 0)) throw new Error('Access code must be a non-negative integer, or left empty.');
    state.activeFiles['component.json'] = JSON.stringify({tagName, attributes, accessCode}, null, 2) + '\n';
  }

  async function setProjectRootPage() {
    const art = state.activeArtifact;
    if (!art || art.kind !== 'page' || !art.activeVersion) { toast('Commit the Page before selecting it as the project root.','warning'); return; }
    await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/root-page`, {
      method: 'PATCH', body: JSON.stringify({rootPage: art.name})
    });
    await refreshProjects(true);
    render();
    toast(`${art.name} is now the project root Page.`,'success');
  }

  function ensureJaliUtilsJavaImport(source) {
    const text = String(source || '');
    if (/\bimport\s+io\.jali\.utils\.JaliUtils\s*;/.test(text)) return text;
    const packageLine = /^(\s*package\s+[^;]+;)/m;
    if (packageLine.test(text)) return text.replace(packageLine, '$1\n\nimport io.jali.utils.JaliUtils;');
    return `import io.jali.utils.JaliUtils;\n\n${text}`;
  }

  async function commitCurrentArtifact() {
    const art = state.activeArtifact;
    const draft = draftMatchesEditor(localDraftContext) ? localDraftContext : null;
    const project = state.project;
    const session = sessionVersion;
    if (!art) { toast('Select a Page, Component or Web Service first.','warning'); return; }
    const requiredWrite = ['page','component','shared.js','shared.css'].includes(art.kind) ? 'component:write' : ['ws.easy','ws.java','ws.package'].includes(art.kind) ? 'webservice:write' : null;
    if (!requiredWrite || !permissionAllows(requiredWrite)) { toast('Your project access profile does not allow committing this source type.','error'); return; }
    if (['page','component'].includes(art.kind)) {
      try { syncUiArtifactDefinitionFromForm(); }
      catch (error) { toast(error.message,'warning'); return; }
      const htmlPaths = Object.keys(state.activeFiles).filter(p=>p.toLowerCase().endsWith('.html') || p.toLowerCase().endsWith('.htm'));
      if (htmlPaths.length !== 1) { toast('A Page or Component folder must contain exactly one HTML entry point.','error'); return; }
      // Keep references synchronized with every CSS and JS file in the source folder.
      const htmlPath = htmlPaths[0];
      let html = state.activeFiles[htmlPath] || '';
      const insertIntoHtml = (source, closeTag, openTag, markup, mode) => {
        const closePattern = new RegExp(`</${closeTag}\\s*>`, 'i');
        if (closePattern.test(source)) return source.replace(closePattern, `${markup}\n</${closeTag}>`);
        const openPattern = new RegExp(`<${openTag}\\b[^>]*>`, 'i');
        if (openPattern.test(source)) {
          return mode === 'after-open'
            ? source.replace(openPattern, match => `${match}\n${markup}`)
            : source.replace(openPattern, `${markup}\n$&`);
        }
        return mode === 'append' ? `${source}\n${markup}\n` : `${markup}\n${source}`;
      };
      for (const path of Object.keys(state.activeFiles)) {
        if (path.toLowerCase().endsWith('.css')) {
          const href = path.replace(/\\/g,'/');
          if (!html.includes(`href="${href}"`) && !html.includes(`href='${href}'`)) {
            html = insertIntoHtml(html, 'head', 'head', `  <link rel="stylesheet" href="${href}">`, 'before-open');
          }
        }
        if (path.toLowerCase().endsWith('.js') || path.toLowerCase().endsWith('.mjs')) {
          const src = path.replace(/\\/g,'/');
          if (!html.includes(`src="${src}"`) && !html.includes(`src='${src}'`)) {
            html = insertIntoHtml(html, 'body', 'body', `  <script src="${src}" defer></script>`, 'after-open');
          }
        }
      }
      state.activeFiles[htmlPath] = html;
    }
    if (['ws.easy','ws.java','ws.package'].includes(art.kind)) {
      try { syncServiceFileFromForm(); }
      catch (error) { toast(error.message,'warning'); return; }
      if (['ws.java','ws.package'].includes(art.kind)) {
        for (const path of Object.keys(state.activeFiles)) {
          if (path.toLowerCase().endsWith('.java')) {
            state.activeFiles[path] = ensureJaliUtilsJavaImport(state.activeFiles[path]);
          }
        }
      }
    }
    if (['shared.js','shared.css'].includes(art.kind)) {
      try { syncSharedLibraryManifestFromForm(); }
      catch (error) { toast(error.message,'warning'); return; }
    }
    const message = $('#commit-message')?.value?.trim() || '';
    const purpose = $('#commit-purpose')?.value?.trim() || state.pendingArtifactPurpose || 'Project Page or Component source';
    if (!message) { toast('Enter a commit message.','warning'); return; }
    rememberLocalDraft();
    const payload={message,purpose,files:state.activeFiles,dependencies:state.dependencies.map(d=>({kind:d.kind,name:d.name,version:d.version}))};
    if (art.kind === 'ws.java' && art.version) payload.parentVersion = art.version;
    let result;
    try {
      result=await jaliApi(`/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(art.kind)}/${encodeURIComponent(art.name)}/commit`,{method:'POST',body:JSON.stringify(payload)});
    } catch (error) {
      toast('Commit failed: '+error.message,'error');
      return;
    }
    await clearLocalDraft(draft);
    if (session !== sessionVersion || project !== state.project || art !== state.activeArtifact) return;
    try {
      closeModal(true);
      state.editorEditable=false; state.serviceEditable=false; state.libraryEditable=false; state.editorDirty=false; state.pendingArtifactPurpose='';
      await refreshArtifacts(); await refreshDependencyGraph();
      if (['ws.easy','ws.java'].includes(art.kind)) await refreshServiceMetadata();
      await loadArtifactSource(art.kind,art.name,result?.version?.version);
      if (['ws.easy','ws.java','ws.package'].includes(art.kind)) state.activeFilePath = art.kind==='ws.easy'?'service.json':art.kind==='ws.package'?(state.activeFilePaths.find(path=>path.toLowerCase().endsWith('.java')) || 'package.json'):`src/${art.name}.java`;
      if (['shared.js','shared.css'].includes(art.kind)) state.activeFilePath = state.activeFilePaths.find(path=>path.toLowerCase().endsWith(art.kind==='shared.js'?'.js':'.css')) || 'library.json';
      render();
      const committed = `Committed ${art.name} ${result?.version?.version || ''}`.trim();
      toast(art.kind === 'ws.java' && result?.stageUpdatedAutomatically === false
        ? `${committed}. The local owner can review it in Version Control for Stage activation.`
        : committed, 'success');
    } catch (error) {
      if (error.name !== 'AbortError') toast('Committed, but the updated source could not be loaded. Reopen the artifact to refresh it.','warning');
    }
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
    const normalized = base.replace(/\\/g, '/').replace(/^\/+|\/+$/g, '');
    const segments = normalized.split('/');
    if (!normalized || normalized.length > 300 || segments.some(part=>!part || part==='.' || part==='..' || !/^[A-Za-z0-9._ -]+$/.test(part))) {
      toast('Enter a safe relative file path such as forms/profile or layout/main.','warning'); return;
    }
    const fileName = normalized.toLowerCase().endsWith('.'+ext) ? normalized : `${normalized}.${ext}`;
    const path = `${ext === 'css' ? 'css' : 'js'}/${fileName}`;
    if (Object.keys(state.activeFiles).some(existing=>existing.toLowerCase()===path.toLowerCase())) { toast('That file already exists.','warning'); return; }
    state.activeFiles[path] = ext === 'css' ? `/* ${fileName.split('/').pop()} */\n` : `// JaliUtils is injected globally by the Jali runtime.\n// ${fileName.split('/').pop()}\n`;
    state.activeFilePaths = Object.keys(state.activeFiles);
    state.activeFilePath = path;
    rememberLocalDraft();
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
          await refreshDependencyGraph();
          await refreshServiceMetadata();
          const changedServices = (state.serviceCompatibility || []).filter(item => item.status === 'warning' || item.status === 'error');
          if (changedServices.length) {
            const errors = changedServices.filter(item=>item.status==='error').length;
            toast(`${changedServices.length} Easy Web Service(s) need review after this procedure change (${errors} mapping error(s)).`, errors?'error':'warning');
          }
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

  function canFormatSqlEditor(input) {
    return Boolean(input?.dataset.editorLanguage === 'sql' && !input.readOnly && !input.disabled && activeSqlEditorMode());
  }

  function formatActiveSqlEditor() {
    const input = $('#code-input');
    if (!canFormatSqlEditor(input)) {
      toast(adminCopy('Open an editable SQL editor to format a query.', 'برای قالب‌بندی، ویرایشگر قابل تغییر SQL را باز کنید.'), 'info');
      return;
    }
    const { text, edits } = formatSqlText(input.value);
    if (!edits.length) return;

    const movePosition = position => {
      let offset = 0;
      for (const edit of edits) {
        if (position <= edit.start) break;
        if (position < edit.end) return edit.start + offset + Math.min(position - edit.start, edit.text.length);
        offset += edit.text.length - (edit.end - edit.start);
      }
      return position + offset;
    };
    const selectionStart = movePosition(input.selectionStart);
    const selectionEnd = movePosition(input.selectionEnd);
    hideSuggestions();
    applyEditorTextEdit(input, text, 0, input.value.length, selectionStart, selectionEnd, input.selectionDirection);
  }

  function formatSqlText(sql) {
    const clause = /(?:SELECT|FROM|WHERE|GROUP[ \t]+BY|ORDER[ \t]+BY|HAVING|UNION|EXCEPT|INTERSECT|OFFSET|FETCH[ \t]+NEXT)\b/iy;
    const batchHead = /[ \t]*GO\b/iy;
    const lineBreak = sql.match(/\r\n|[\n\r]/)?.[0] || '\n';
    const edits = [];
    let depth = 0;
    let lineStart = 0;
    let lineHasText = false;
    let cursor = 0;
    while (cursor < sql.length) {
      const character = sql[cursor];
      const next = sql[cursor + 1];
      if (character === ' ' || character === '\t') {
        const start = cursor++;
        while (sql[cursor] === ' ' || sql[cursor] === '\t') cursor++;
        clause.lastIndex = cursor;
        batchHead.lastIndex = lineStart;
        // Avoid turning a leading GO identifier into a standalone batch separator.
        if (depth === 0 && lineHasText && clause.test(sql) && !batchHead.test(sql)) {
          edits.push({ start, end:cursor, text:lineBreak });
          lineHasText = false;
        }
        continue;
      }
      if (character === '\n' || character === '\r') {
        lineHasText = false;
        lineStart = ++cursor;
        continue;
      }

      lineHasText = true;
      const start = cursor;
      if (character === '-' && next === '-') {
        cursor += 2;
        while (cursor < sql.length && sql[cursor] !== '\r' && sql[cursor] !== '\n') cursor++;
      } else if (character === '/' && next === '*') {
        cursor = sqlBlockCommentEnd(sql, cursor + 2);
      } else if (character === "'" || character === '"' || character === '[') {
        cursor = sqlQuotedTextEnd(sql, cursor + 1, character === '[' ? ']' : character);
      } else {
        if (character === '(') depth++;
        if (character === ')') depth = Math.max(0, depth - 1);
        cursor++;
      }
      if (cursor - start > 1) {
        let last = cursor - 1;
        while (last >= start && sql[last] !== '\r' && sql[last] !== '\n') last--;
        if (last >= start) lineStart = last + 1;
      }
    }

    const parts = [];
    let start = 0;
    for (const edit of edits) {
      parts.push(sql.slice(start, edit.start), edit.text);
      start = edit.end;
    }
    parts.push(sql.slice(start));
    return { text:parts.join(''), edits };
  }

  function sqlBlockCommentEnd(sql, cursor) {
    let nesting = 1;
    while (cursor < sql.length && nesting > 0) {
      const pair = sql.slice(cursor, cursor + 2);
      if (pair === '/*' || pair === '*/') {
        nesting += pair === '/*' ? 1 : -1;
        cursor += 2;
      } else cursor++;
    }
    return cursor;
  }

  function sqlQuotedTextEnd(sql, cursor, delimiter) {
    while (cursor < sql.length) {
      const end = sql.indexOf(delimiter, cursor);
      if (end === -1) return sql.length;
      if (sql[end + 1] !== delimiter) return end + 1;
      cursor = end + 2;
    }
    return cursor;
  }

  async function selectVcArtifact(kind,name) {
    vcJavaReview = null;
    state.vcArtifact=name;
    state.activeArtifact=artifacts.find(a=>a.kind===kind&&a.name===name)||null;
    const key=`${kind}|${name}`;
    state.vcOpenTabs=state.vcOpenTabs.filter(tab=>tab!==key).concat(key);
    state.vcDetailTab='versions'; state.vcCodeVersion=null; state.vcCodeFiles={}; state.vcCodePath=null;
    try { await Promise.all([loadVersionHistory(kind,name),refreshDependencyGraph()]); }
    catch(error) { state.vcVersions=[]; toast(error.message,'error'); }
    render();
  }

  async function fetchVcVersionFiles(project,kind,name,version) {
    const base=`/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions/${encodeURIComponent(version)}`;
    const listing=await jaliApi(base+'/files');
    const paths=Array.isArray(listing.files)?listing.files:[];
    const files=Object.create(null);
    await Promise.all(paths.map(async path=>{
      const response=await fetch(base+'/file?path='+encodeURIComponent(path),{credentials:'same-origin',headers:{Accept:'text/plain'}});
      const text=await response.text();
      if(!response.ok) throw new Error(text||`Could not load ${path}`);
      files[path]=text;
    }));
    return files;
  }

  async function loadVcVersionCode(version) {
    if(!state.activeArtifact) return;
    vcJavaReview = null;
    const artifact = state.activeArtifact;
    const project = state.project;
    const session = sessionVersion;
    const files = await fetchVcVersionFiles(project, artifact.kind, artifact.name, version);
    if (artifact !== state.activeArtifact || project !== state.project || session !== sessionVersion || vcJavaReview || state.view !== 'vc') return;
    state.vcCodeVersion=version; state.vcCodeFiles=files; state.vcCodePath=Object.keys(files)[0]||null; state.vcDetailTab='code'; render();
  }

  function currentVcJavaReview() {
    if (!vcJavaReview || !state.userInfo?.administrator || state.view !== 'vc'
        || state.project !== vcJavaReview.project || sessionVersion !== vcJavaReview.session
        || state.activeArtifact?.kind !== 'ws.java' || state.activeArtifact.name !== vcJavaReview.name) return null;
    return vcJavaReview;
  }

  function javaTrustUrl(review, environment) {
    const query = new URLSearchParams({ name:review.name, version:review.version, environment });
    return `/api/admin/projects/${encodeURIComponent(review.project)}/java-trust?${query}`;
  }

  async function reviewJavaVersion(version) {
    const artifact = state.activeArtifact;
    if (!state.userInfo?.administrator || artifact?.kind !== 'ws.java' || !version) return;
    const review = {project:state.project, name:artifact.name, version, session:sessionVersion, packageIndex:-1};
    vcJavaReview = review;
    state.vcCodeVersion=version; state.vcCodeFiles={}; state.vcCodePath=null; state.vcDetailTab='code';
    render();
    try {
      const [files, stage, production] = await Promise.all([
        fetchVcVersionFiles(review.project, 'ws.java', review.name, version),
        jaliApi(javaTrustUrl(review, 'STAGE')),
        jaliApi(javaTrustUrl(review, 'PRODUCTION'))
      ]);
      if (currentVcJavaReview() !== review) return;
      const valid = (status, environment) => status?.success && status.environment === environment
        && status.name === review.name && status.version === version && /^[a-f0-9]{64}$/i.test(status.digest)
        && typeof status.approved === 'boolean' && Array.isArray(status.dependencies);
      if (!valid(stage, 'STAGE') || !valid(production, 'PRODUCTION') || stage.digest !== production.digest) {
        throw new Error('Java version details changed while loading. Reopen the review.');
      }
      if (!Object.keys(files).length) throw new Error('The exact Java module source is unavailable.');
      state.vcCodeFiles = files;
      state.vcCodePath = Object.keys(files)[0];
      review.statuses = [stage, production];
      review.dependencies = stage.dependencies;
    } catch (error) {
      if (currentVcJavaReview() !== review) return;
      review.error = error.message || 'Could not load the Java execution review.';
    }
    render();
  }

  async function inspectJavaReviewSource(field) {
    const review = currentVcJavaReview();
    if (!review?.statuses) return;
    const index = Number(field.value);
    if (index === -1) {
      review.packageFiles = null;
      review.packageIndex = -1;
      state.vcCodePath = Object.keys(state.vcCodeFiles)[0];
      render();
      $('#vc-review-source')?.focus();
      return;
    }
    const dependency = review.dependencies[index];
    if (!dependency) return;
    field.disabled = true;
    try {
      const files = await fetchVcVersionFiles(review.project, 'ws.package', dependency.name, dependency.version);
      if (currentVcJavaReview() !== review || !field.isConnected) return;
      if (!Object.keys(files).length) throw new Error('The exact pinned package source is unavailable.');
      review.packageFiles = files;
      review.packageIndex = index;
      state.vcCodePath = Object.keys(files)[0];
    } catch (error) {
      if (currentVcJavaReview() !== review || !field.isConnected) return;
      toast(error.message || 'Could not read the pinned package.', 'error');
    }
    render();
    $('#vc-review-source')?.focus();
  }

  async function saveJavaTrust(environment) {
    const review = currentVcJavaReview();
    const status = review?.statuses?.find(item => item.environment === environment);
    if (!status || status.builtIn || review.pending || (!status.approved && !review.confirmed)) return;
    const approved = !status.approved;
    review.pending = true;
    review.confirmed = false;
    render();
    try {
      await jaliApi(javaTrustUrl(review, environment), {method:'PUT', body:JSON.stringify({digest:status.digest, approved})});
      if (currentVcJavaReview() !== review) return;
      status.approved = approved;
      const label = environment === 'STAGE' ? 'Stage' : 'Production';
      toast(approved ? `Java execution approved for ${label}.` : `Java execution approval revoked for ${label}.`, 'success');
    } catch (error) {
      if (currentVcJavaReview() !== review) return;
      if (error.status === 409) {
        review.error = error.message || 'The Java version needs a fresh review.';
      } else {
        toast(error.message || 'Could not update Java execution approval.', 'error');
      }
    } finally {
      if (currentVcJavaReview() === review) {
        review.pending = false;
        render();
      }
    }
  }

  async function refreshEnvironmentArtifacts() {
    if(!state.project) { state.productionArtifacts=[]; return []; }
    try {
      const result=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/deployments/environment/artifacts?environment=PRODUCTION`);
      state.productionArtifacts=Array.isArray(result.artifacts)?result.artifacts:[];
    } catch(error) {
      state.productionArtifacts=[];
      if(error.status!==403) console.warn('Production artifact inventory unavailable:',error);
    }
    return state.productionArtifacts;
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
        const passwordInput = $('#install-admin-pass');
        if (!validateNewPassword(passwordInput)) return true;
        const password = passwordInput.value;
        const confirmPassword=$('#install-admin-confirm')?.value||'';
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
    if (backdrop && target === backdrop && modalRoot?.contains(backdrop)) {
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
      if (state.view === 'login' && signInPending) return;
      if ($('#jali-password-change-form[aria-busy=true]')) return;
      const username = state.view === 'login' ? $('#login-user')?.value : undefined;
      state.locale = state.locale === 'en' ? 'fa' : 'en';
      localStorage.setItem('jali-locale', state.locale);
      render();
      if (username !== undefined) {
        $('#login-user').value = username;
        $('.jali-sign-in-language')?.focus();
      }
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
    if (activeAuthenticationDialog?.open) return;
    if (e.key === 'Tab') {
      const dialog = $('#modal-root [role=dialog]');
      if (!dialog) return;
      const items = $$('button:not(:disabled), input:not(:disabled):not([type=hidden]), select:not(:disabled), textarea:not(:disabled), a[href], [tabindex="0"]', dialog)
        .filter(item => item.getClientRects().length > 0);
      if (!items.length) return;
      const first = items[0];
      const last = items[items.length-1];
      const focus = document.activeElement;
      if (!dialog.contains(focus) || (e.shiftKey ? focus === first : focus === last)) {
        e.preventDefault();
        (e.shiftKey ? last : first).focus();
      }
      return;
    }
    if (e.key !== 'Escape') return;
    const modalRoot = $('#modal-root');
    if (modalRoot?.querySelector('.modal-backdrop')) {
      e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
      closeModal(true);
    }
  }, true);

  // Capture these actions before the legacy visual-prototype handlers run.
  document.addEventListener('click', async e => {
    const action=e.target.closest('[data-action]');
    if (!action) return;
    const a=action.dataset.action;
    const intercept=new Set(['execute-command','command-search-open-result','set-accent','save-settings','refresh-settings','setting-section','refresh-docs','docs-mode','docs-section','docs-search-open','clear-docs-search','refresh-project-docs','search-filter','search-open-result','refresh-workspace-search','save-preferences','open-db-definition-in-query','commit-sql-script','login','logout','installation','profile','change-password','save-own-password','load-admin-access','refresh-admin-access','access-tab','clear-developer-filters','new-dev-user','create-dev-user','edit-dev-user','save-dev-user','manage-user-access','edit-project-permissions','back-to-project-access','save-user-project-access','reset-dev-password','save-dev-password','new-custom-role','edit-custom-role','create-custom-role','save-custom-role','ack-log','new-service','create-service-folder','edit-service','new-shared-artifact','create-shared-artifact','open-shared-artifact','edit-shared-artifact','commit-shared-artifact','discard-shared-artifact','add-shared-file','create-shared-file','remove-shared-file','select-shared-file','suggest-shared-import','confirm-shared-import','suggest-java-package-imports','test-service','run-service-test','refresh-service-metadata','add-java-input','remove-java-input','select-package-file','add-java-class','create-java-package-class','remove-package-file','create-artifact-folder','create-source-file','confirm-source-commit','archive-project','select-project','project-workspace','refresh-projects','db-refresh','db-env','builder-refresh','open-artifact','edit-artifact','open-service-artifact','select-source-file','new-artifact','new-source-file','set-root-page','commit-artifact','commit-service','choose-dep','pin-dep','select-vc-artifact','select-vc-category','select-vc-detail-tab','select-vc-code-file','close-vc-tab','vc-view-code','toggle-vc-folder','refresh-artifacts','activate-stage-version','stage-plan','select-deploy-environment','select-deploy-category','select-deploy-artifact','promote-production-artifact','promote-production-all','refresh-environments','execute-stage-deployment','refresh-deployments','verify-deployment','open-vc-source','open-vc-service','open-vc-library','open-db-object','new-project','new-project-confirm','template-import','template-export','template-browse','refresh-server-logs','builder-kind','install-back','install-connect-db','install-check-status','install-check-migrations','install-apply-migrations','install-next-admin','install-create-admin','install-complete','install-finish-login','discard-artifact','discard-service','show-dependency-graph','acknowledge-dependency','db-object-tab','db-browse-data','db-page-prev','db-page-next','run-query','show-suggestions','insert-suggestion','validate-sql','new-query-tab','select-query-tab','close-query-tab','undo-query','redo-query','undo-db-code','redo-db-code','format-sql','add-db-schema','db-open-query','insert-db-row','save-db-insert','save-db-row','delete-db-row','db-object-history','inspect-db-version','refresh-database-history','inspect-database-history','open-stage','open-prod','file-select','file-open-selected','file-back','file-forward','file-up','file-breadcrumb','file-refresh','file-mode','file-open-writable','file-upload','file-new-folder','file-create-folder','file-rename-selected','file-rename-selected-confirm','file-delete-selected','file-download-selected']);
    if (!intercept.has(a) && !['open-deps','close-deps','remove-dep','review-java-execution','save-java-trust','open-active-java-module'].includes(a)) return;
    e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
    const pending = pendingAdminActions.has(a);
    if (pending && action.disabled) return;
    if (pending) action.disabled = true;
    try {
      switch(a) {
        case 'execute-command': await executeWorkbenchCommand(action.dataset.command); break;
        case 'command-search-open-result': await openWorkspaceSearchResult(state.workspaceResults[Number(action.dataset.index)]); hideCommandResults(); break;
        case 'save-preferences':
          updateAppearancePreference('theme',state.theme);
          updateAppearancePreference('accent',state.accent);
          updateAppearancePreference('fontScale',$('#setting-font-scale')?.value ?? state.fontScale);
          updateAppearancePreference('navbarSide',$('#setting-navbar-side')?.value ?? state.navbarSide);
          updateAppearancePreference('locale',$('#settings-language')?.value ?? state.locale);
          render(); toast('Appearance preferences saved in this browser.','success'); break;
        case 'save-settings': await saveServerSettings(); break;
        case 'refresh-settings':
          if (state.view === 'settings' && state.settingsSection === databaseBackupSection) {
            await requestDatabaseBackup();
          } else {
            try { await loadSettings(); render(); toast('Server settings reloaded.','success'); } catch(error) { render(); toast(error.message,'error'); }
          }
          break;
        case 'set-accent': updateAppearancePreference('accent',action.dataset.accent); render(); break;
        case 'setting-section':
          await setView('settings', { settingsSection: action.dataset.name });
          if (document.activeElement === document.body) $('.settings-nav button[aria-current="true"]')?.focus();
          break;
        case 'refresh-docs': await refreshDocumentation(); break;
        case 'refresh-project-docs': try { await loadProjectDocumentation(true); state.projectDocsError=''; render(); toast('Project documentation regenerated from Stage metadata.','success'); } catch(error) { state.projectDocsError=error.message; render(); toast(error.message,'error'); } break;
        case 'docs-mode': state.docsMode=action.dataset.mode==='project'?'project':'ecosystem'; if(state.docsMode==='project' && (!state.projectDocs || state.projectDocsProject!==state.project)) { try { await loadProjectDocumentation(); } catch(error) { state.projectDocsError=error.message; } } render(); break;
        case 'docs-section': { const id=action.dataset.id==='database'?'project-doc-database':action.dataset.id==='artifacts'?'project-doc-artifacts':action.dataset.id==='relations'?'project-doc-relations':'project-doc-overview'; document.getElementById(id)?.scrollIntoView({behavior:'smooth',block:'start'}); break; }
        case 'docs-search-open': { const item=searchDocumentation(state.docsSearch)[Number(action.dataset.index)]; await openWorkspaceSearchResult(item); break; }
        case 'clear-docs-search': state.docsSearch=''; render(); break;
        case 'search-filter': state.searchFilter=action.dataset.filter||'All'; render(); break;
        case 'search-open-result': { const visible=(state.workspaceResults||[]).filter(result=>state.searchFilter==='All'||result.category===state.searchFilter); await openWorkspaceSearchResult(visible[Number(action.dataset.index)]); break; }
        case 'refresh-workspace-search': await runWorkspaceSearch(state.workspaceSearch); break;
        case 'commit-sql-script': await executeVersionedSqlScript(); break;
        case 'open-db-definition-in-query': openDbDefinitionInQuery(); break;
        case 'install-back': case 'install-check-status': case 'install-connect-db': case 'install-check-migrations': case 'install-apply-migrations': case 'install-next-admin': case 'install-create-admin': case 'install-complete': await handleInstallerAction(a); break;
        case 'login': await signInFromForm(); break;
        case 'logout': await signOutFromWorkbench(); break;
        case 'profile':
          openModal(adminCopy('Jali account','حساب جالی'),`<div class="profile-card"><span class="avatar-mini" aria-hidden="true">${esc(userInitials())}</span><div><b>${esc(state.userInfo?.displayName||state.userInfo?.username||'')}</b><small>${esc(state.userInfo?.administrator ? adminCopy('Local owner','مالک محلی') : adminCopy('Developer account','حساب توسعه‌دهنده'))}</small></div></div><div class="profile-actions"><button type="button" data-open-account-security>${esc(adminCopy('Account security','امنیت حساب'))}</button><button type="button" data-action="change-password">${esc(adminCopy('Change password','تغییر گذرواژه'))}</button><button type="button" data-action="logout">${esc(adminCopy('Sign out','خروج'))}</button></div>`,btn(esc(adminCopy('Close','بستن')),'close-modal','secondary'));
          break;
        case 'change-password': openOwnPasswordDialog(); break;
        case 'save-own-password': await saveOwnPassword(); break;
        case 'load-admin-access': await loadAdminAccess(true); break;
        case 'refresh-admin-access': await loadAdminAccess(true); break;
        case 'access-tab': state.accessTab=action.dataset.tab==='roles'?'roles':'users'; render(); break;
        case 'clear-developer-filters': clearDeveloperFilters(); break;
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
          await refreshWorkspace();render();toast(`Project ${code} archived. Its SQL databases were not deleted.`,'success');break;
        }
        case 'select-project':
          if (await switchWorkspaceProject(action.dataset.code)) toast(`Project context changed to ${state.project}`,'success');
          break;
        case 'project-workspace': {
          await refreshProjectPermissions();
          const workspace = ['ui', 'services', 'database', 'vc', 'libraries', 'deploy', 'files', 'docs'].find(canOpenView);
          await setView(workspace || 'dashboard');
          break;
        }
        case 'refresh-projects': await refreshProjects(true); render(); toast('Project list refreshed.','success'); break;
        case 'db-refresh': await refreshDatabaseMetadata(); render(); toast('Database metadata refreshed.','success'); break;
        case 'db-env': saveActiveQueryDraft(); state.dbEnvironment=action.dataset.env; state.dbEnv=state.dbEnvironment; state.dbActualName=''; state.dbSelectedObject=null; state.dbSelectedDeleted=false; state.dbSelectedColumns=[]; state.dbSelectedRows=null; state.dbSelectedDefinition=null; state.dbObjectDefinitionText='';state.dbCodeEditable=false;await refreshDatabaseMetadata(); state.dbObjectTab='objects'; state.dbQueryTabs=null;ensureQueryTabs(); render(); break;
        case 'builder-refresh': await refreshArtifacts(); render(); break;
        case 'builder-kind': { state.builderKind=action.dataset.kind; state.activeArtifact=null; state.activeFiles={}; state.activeFilePaths=[]; state.activeFilePath=null; state.sourceLoaded=false; state.editorEditable=false; await refreshArtifacts(); const first=artifacts.find(a=>a.kind===state.builderKind && a.activeVersion); if(first) await openArtifactInBuilder(first.kind,first.name); else render(); break; }
        case 'open-artifact': await openArtifactInBuilder(action.dataset.kind,action.dataset.name); break;
        case 'edit-artifact': {
          if (!state.activeArtifact || !['page','component'].includes(state.activeArtifact.kind)) {
            toast('Open a Page or Component before editing its source.','warning');
            break;
          }
          if (!permissionAllows('component:write')) {
            toast('Your project access profile does not allow UI source changes.','error');
            break;
          }
          if (!state.sourceLoaded) {
            toast('Source files are still loading. Refresh the artifact and try again.','warning');
            break;
          }
          await beginArtifactEdit();
          break;
        }
        case 'open-service-artifact': await openServiceInEditor(action.dataset.kind,action.dataset.name); break;
        case 'open-active-java-module': {
          const selected = state.activeArtifact;
          if (selected?.kind === 'ws.java' && selected.activeVersion) await openServiceInEditor(selected.kind, selected.name, selected.activeVersion);
          break;
        }
        case 'edit-service': await beginArtifactEdit(); break;
        case 'test-service': openServiceTestDialog(); break;
        case 'run-service-test': await runServiceTest(); break;
        case 'refresh-service-metadata': await refreshServiceMetadata(); await refreshDependencyGraph(); render(); break;
        case 'add-java-input': addJavaInput(); break;
        case 'review-procedure-change': applySelectedProcedure(); toast('Procedure mappings refreshed. Review the new defaults, then commit a new Web Service version.','success'); break;
        case 'remove-java-input': removeJavaInput(action.dataset.index); break;
        case 'select-source-file': state.activeFilePath=action.dataset.path; render(); break;
        case 'select-package-file': state.activeFilePath=action.dataset.path; render(); break;
        case 'select-shared-file': state.activeFilePath=action.dataset.path; render(); break;
        case 'open-shared-artifact': await openSharedArtifact(action.dataset.kind,action.dataset.name); break;
        case 'edit-shared-artifact': await beginArtifactEdit(); break;
        case 'new-shared-artifact': { const tab=state.libraryTab; if(!permissionAllows(tab==='java'?'webservice:write':'component:write')){toast('Your project access profile does not allow library changes.','error');break;} const isJava=tab==='java'; const isJs=tab==='js'; openModal(isJava?'Create Java Package':isJs?'Create JavaScript Library':'Create CSS Library',`<label>Name<input id="new-shared-name" placeholder="${isJava?'SharedUtilities':isJs?'DateTools':'ThemeTokens'}"></label>${isJava?'<label>Java namespace<input id="new-shared-package" placeholder="com.myapp.shared"></label>':''}<label>Purpose<textarea id="new-shared-purpose" rows="3" placeholder="Reusable code shared across this project"></textarea></label><div class="notice-line">Jali will create the initial source file and manifest. Commit to save the first immutable version in the shared Stage folder.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-shared-artifact">Create library</button>`); break; }
        case 'create-shared-artifact': createSharedArtifact(); break;
        case 'discard-shared-artifact': await discardCurrentDraft(); break;
        case 'commit-shared-artifact': if(!state.activeArtifact || !permissionAllows(state.activeArtifact.kind==='ws.package'?'webservice:write':'component:write')){toast('Your project access profile does not allow committing this library.','error');break;} openModal('Commit shared library',`<label>Commit message<input id="commit-message" placeholder="Describe what changed"></label><label>Purpose<textarea id="commit-purpose" rows="3" placeholder="Why this library change is needed"></textarea></label><div class="notice-line">This creates a new immutable Stage version and updates dependency compatibility checks.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="confirm-source-commit">Commit version</button>`); break;
        case 'add-shared-file': openModal(state.activeArtifact?.kind==='shared.js'?'Add JavaScript file':'Add CSS file',`<label>File name<input id="new-shared-file-name" placeholder="${state.activeArtifact?.kind==='shared.js'?'formatters':'tokens'}"></label><div class="notice-line">The new file is added under src/ and can be selected as the library entry file or imported from another source file.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-shared-file">Add file</button>`); break;
        case 'create-shared-file': addSharedLibraryFile(); break;
        case 'remove-shared-file': removeSharedLibraryFile(action.dataset.path); break;
        case 'suggest-shared-import': await openSharedImportSuggestion(); break;
        case 'confirm-shared-import': await confirmSharedImport(); break;
        case 'suggest-java-package-imports': await suggestJavaPackageImports(); break;
        case 'add-java-class': if(!state.activeArtifact || state.activeArtifact.kind!=='ws.package'){toast('Open a custom package first.','warning');break;} openModal('Add Java class',`<label>Class name<input id="new-package-class-name" placeholder="UserManager"></label><label>Optional subpackage<input id="new-package-subpackage" placeholder="models or services.internal"></label><div class="notice-line">Leave subpackage empty to use the root namespace. Nested subpackages are created automatically.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-java-package-class">Add class</button>`); break;
        case 'create-java-package-class': createJavaPackageClass(); break;
        case 'remove-package-file': removeJavaPackageFile(action.dataset.path); break;
        case 'new-artifact':
          if (!permissionAllows('component:write')) { toast('Your project access profile does not allow UI source changes.','error'); break; }
          if (state.builderKind==='component') {
            openModal('Create Component',`<label>Name<input id="new-artifact-name" placeholder="SiteCard"></label><label>Purpose<input id="new-artifact-purpose" placeholder="Reusable card for product summaries"></label><label>Custom tag<input id="new-component-tag-name" placeholder="card (defaults from name)"></label><label>Custom attributes<input id="new-component-attributes" placeholder="title, image, price"></label><label>Optional access code<input id="new-component-access-code" inputmode="numeric" placeholder="Leave empty to allow always"></label><div class="notice-line">Jali will create component.json, one index.html template, css/main.css and js/main.js. Component attributes are used as #attribute-name# tokens. access-code is controlled by the Component definition.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-artifact-folder">Create Component</button>`);
          } else {
            openModal('Create Page',`<label>Name<input id="new-artifact-name" placeholder="Dashboard"></label><label>Purpose<input id="new-artifact-purpose" placeholder="Describe the responsibility of this Page"></label><label>Page context<input id="new-page-context" placeholder="/dashboard (defaults from name)"></label><label class="service-toggle"><input type="checkbox" id="new-page-required-authentication" checked> Required to be authenticated</label><label class="service-toggle"><input type="checkbox" id="new-page-required-authorization" checked> Required to be authorized</label><div class="notice-line">Jali creates one index.html, page.json, css/main.css and js/main.js. Turn both access checkboxes off for a public Page.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-artifact-folder">Create Page</button>`);
          }
          break;
        case 'new-source-file':
          if (!permissionAllows('component:write')) { toast('Your project access profile does not allow UI source changes.','error'); break; }
          openModal('Add source file',`<label>File type<select id="new-source-ext"><option value="css" ${action.dataset.ext!=='js'?'selected':''}>CSS</option><option value="js" ${action.dataset.ext==='js'?'selected':''}>JavaScript</option></select></label><label>Relative file path<input id="new-source-name" placeholder="layout or forms/profile"></label><div class="notice-line">The file is placed under css/ or js/. Subfolders are supported. Jali adds a reference to the single HTML entry point when committed.</div>`, `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-source-file">Add file</button>`); break;
        case 'commit-artifact': case 'commit-service':
          if (!permissionAllows(state.activeArtifact && ['page','component','shared.js','shared.css'].includes(state.activeArtifact.kind) ? 'component:write' : 'webservice:write')) { toast('Your project access profile does not allow committing this source.','error'); break; }
          openModal('Commit source changes',`<label>Commit message<input id="commit-message" placeholder="Describe what changed"></label><label>Purpose<textarea id="commit-purpose" rows="3" placeholder="Why this change is needed"></textarea></label><div class="notice-line">Files and UI-selected dependency versions will be serialized into Jali's versioned commit request. No JSON is required from the user.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="confirm-source-commit">Commit version</button>`); break;
        case 'discard-artifact': case 'discard-service': await discardCurrentDraft(); break;
        case 'show-dependency-graph': case 'ack-log': await showDependencyGuidance(); break;
        case 'acknowledge-dependency': await acknowledgeDependency(action); break;
        case 'create-artifact-folder': await createArtifactFolder(); break;
        case 'set-root-page': await setProjectRootPage(); break;
        case 'create-source-file': addNewSourceFile(); break;
        case 'new-service': {
          if (!permissionAllows('webservice:write')) { toast('Your project access profile does not allow Web Service changes.','error'); break; }
          if (state.serviceTab==='packages') {
            openModal('Create Custom Java Package',`<label>Package artifact name<input id="new-package-name" placeholder="SharedUtilities"></label><label>Java package namespace<input id="new-package-package" placeholder="com.myapp.shared"></label><label>Purpose<textarea id="new-package-purpose" rows="3" placeholder="Reusable business logic, models or utilities"></textarea></label><div class="notice-line">Jali creates a versioned Java library with an initial Example class. Java modules can pin a package version for the owner to review before execution.</div>`,`${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-service-folder">Create package</button>`);
            break;
          }
          await refreshServiceMetadata();
          const easy=state.serviceTab==='easy';
          const procedureChoices=state.serviceProcedures.map(proc=>`<option value="${esc(proc.artifactName)}" ${(!proc.versioned||!proc.activeVersion)?'disabled':''}>${esc(proc.schema+'.'+proc.name)}${proc.versioned?'':' · commit in Database first'}</option>`).join('');
          openModal(easy?'Create Easy Web Service':'Create Java Module',
            `<label>Name<input id="new-service-name" placeholder="${easy?'GetCustomerSummary':'CustomerSummary'}"></label><label>Purpose<input id="new-service-purpose" placeholder="Describe what this service/module does"></label><label>HTTP method<select id="new-service-method"><option>GET</option><option>POST</option><option>PUT</option><option>PATCH</option><option>DELETE</option></select></label><label>Endpoint path<input id="new-service-route" value="/api/${easy?'getCustomerSummary':'customerSummary'}"></label>${easy?`<label>Stage stored procedure<select id="new-service-procedure"><option value="">Select a committed procedure…</option>${procedureChoices}</select></label><div class="notice-line">Select an existing, committed Stage stored procedure. Jali will generate one input mapping for every procedure parameter. Map each input to BODY, URL or a default value after creation.</div>`:`<div class="notice-line">A Java module is created with the mandatory JaliUtils imports, a JaliModule class skeleton, and an editable declaration panel for its inputs.</div>`}`,
            `${btn('Cancel','close-modal','secondary')}<button class="primary" data-action="create-service-folder">Create source</button>`);
          break;
        }
        case 'create-service-folder': createServiceFolder(); break;
        case 'confirm-source-commit': await commitCurrentArtifact(); break;
        case 'open-deps': state.showDeps=true; render(); $('[data-action="close-deps"]')?.focus(); break;
        case 'close-deps': state.showDeps=false; render(); $('[data-action="open-deps"]')?.focus(); break;
        case 'remove-dep': {
          const index = Number(action.dataset.index);
          if (!Number.isInteger(index) || index < 0 || index >= state.dependencies.length
              || !draftMatchesEditor(localDraftContext) || !isArtifactEditing()) break;
          state.dependencies.splice(index, 1);
          rememberLocalDraft();
          render();
          break;
        }
        case 'choose-dep': if(!permissionAllows('component:write')){toast('Your project access profile is read-only for UI Builder.','warning');break;} await loadDependencyCandidate(action.dataset.name,action.dataset.kind); break;
        case 'pin-dep': {
          if (!draftMatchesEditor(localDraftContext) || !isArtifactEditing()) break;
          const version = $('#dep-version')?.value;
          const candidate = state.depCandidate;
          if (!candidate || !version) break;
          state.dependencies = state.dependencies.filter(item => item.kind !== candidate.kind || item.name !== candidate.name);
          state.dependencies.push({ kind:candidate.kind, name:candidate.name, version });
          state.depCandidate = null;
          state.depSearch = '';
          rememberLocalDraft();
          render();
          toast('Dependency pinned to '+version,'success');
          break;
        }
        case 'select-vc-category': state.vcCategory=selectVcCategory(action.dataset.category); render(); break;
        case 'select-vc-detail-tab': state.vcDetailTab=['versions','dependencies','code'].includes(action.dataset.tab)?action.dataset.tab:'versions'; render(); break;
        case 'select-vc-code-file': state.vcCodePath=action.dataset.path; render(); break;
        case 'vc-view-code': await loadVcVersionCode(action.dataset.version); break;
        case 'review-java-execution': await reviewJavaVersion(action.dataset.version); break;
        case 'save-java-trust': await saveJavaTrust(action.dataset.environment); break;
        case 'close-vc-tab': {
          const key=`${action.dataset.kind}|${action.dataset.name}`;
          state.vcOpenTabs=state.vcOpenTabs.filter(tab=>tab!==key);
          if(state.activeArtifact?.kind===action.dataset.kind&&state.activeArtifact?.name===action.dataset.name){
            const next=state.vcOpenTabs[state.vcOpenTabs.length-1];
            if(next){const [kind,name]=next.split('|');await selectVcArtifact(kind,name);break;}
            state.activeArtifact=null;state.vcVersions=[];state.vcCodeFiles={};state.vcCodeVersion=null;
          }
          render(); break;
        }
        case 'toggle-vc-folder': action.closest('.vc-tree-group')?.classList.toggle('collapsed'); break;
        case 'select-vc-artifact': await selectVcArtifact(action.dataset.kind || (artifacts.find(x=>x.name===action.dataset.name)?.kind || 'page'),action.dataset.name); break;
        case 'refresh-artifacts': await refreshArtifacts(); await refreshDependencyGraph(); render(); break;
        case 'activate-stage-version': {
          const version=action.dataset.version || action.closest('.version-row')?.querySelector('.version-info b')?.textContent?.split(' ')[0];
          const kind=state.activeArtifact?.kind, name=state.activeArtifact?.name;
          if(!kind||!name||!version) break;
          await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/activate`,{method:'POST',body:JSON.stringify({version})});
          await refreshArtifacts(); await loadVersionHistory(kind,name); await refreshDependencyGraph(); render(); toast('Stage active version changed.','success'); break;
        }
        case 'select-deploy-environment': state.deployEnvironment=action.dataset.environment==='PRODUCTION'?'PRODUCTION':'STAGE';state.deploySelected=null;await refreshEnvironmentArtifacts();render();break;
        case 'select-deploy-category': state.deployCategory=selectVcCategory(action.dataset.category);render();break;
        case 'select-deploy-artifact': state.deploySelected={kind:action.dataset.kind,name:action.dataset.name};render();break;
        case 'refresh-environments': await refreshArtifacts();await refreshEnvironmentArtifacts();await refreshDependencyGraph();render();break;
        case 'promote-production-artifact': {
          const kind=action.dataset.kind,name=action.dataset.name,version=action.dataset.version;
          if(!kind||!name||!version)break;
          if(!window.confirm(`Promote ${kind}/${name} ${version} to Production? Database artifacts apply schema definitions only; table rows are not copied.`))break;
          const result=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/deployments/production/promote`,{method:'POST',body:JSON.stringify({kind,name,version})});
          await refreshEnvironmentArtifacts();render();toast(`Promoted ${name} ${version} to Production (${result.databaseObjectsApplied||0} database batches).`,'success');break;
        }
        case 'promote-production-all': {
          if(!window.confirm(`Promote the entire active Stage artifact set for ${state.project} to Production? This applies schema changes only and never copies table rows.`))break;
          const result=await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/deployments/production/promote-all`,{method:'POST',body:JSON.stringify({confirmProjectCode:state.project})});
          await refreshEnvironmentArtifacts();render();toast(`Promoted ${result.artifactCount} artifacts to Production.`,'success');break;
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
        case 'open-vc-source':
          if (!canOpenView('ui') || !state.activeArtifact) await setView('ui');
          else await openArtifactInBuilder(state.activeArtifact.kind, state.activeArtifact.name);
          break;
        case 'open-vc-service': if(state.activeArtifact) await openServiceInEditor(state.activeArtifact.kind,state.activeArtifact.name); break;
        case 'open-vc-library': if(state.activeArtifact) await openSharedArtifact(state.activeArtifact.kind,state.activeArtifact.name); break;
        case 'open-db-object': await openDatabaseObject(action.dataset.kind,action.dataset.name,action.dataset.schema || 'dbo'); break;
        case 'db-object-tab': state.dbDetailTab=action.dataset.tab||'columns'; if(state.dbDetailTab==='data') await loadDatabaseRows(0); if(state.dbDetailTab==='history') await loadDbObjectVersions(); render(); break;
        case 'db-browse-data': state.dbDetailTab='data'; await loadDatabaseRows(0); break;
        case 'db-page-prev': await loadDatabaseRows(Math.max(0,(state.dbRowsOffset||0)-(state.dbRowsLimit||50))); break;
        case 'db-page-next': await loadDatabaseRows((state.dbRowsOffset||0)+(state.dbRowsLimit||50)); break;
        case 'run-query': await runDatabaseQuery(); break;
        case 'show-suggestions': {
          const editor = $('#code-input');
          if (canCompleteIn(editor)) { editor.focus(); showSuggestions(editor, true); }
          break;
        }
        case 'insert-suggestion': insertSuggestion(action.dataset.value||''); break;
        case 'validate-sql': await validateSqlEditorNow(); break;
        case 'new-query-tab': newQueryTab(); break;
        case 'select-query-tab': selectQueryTab(action.dataset.id); break;
        case 'close-query-tab': closeQueryTab(action.dataset.id); break;
        case 'undo-query': restoreQueryHistory('undo'); break;
        case 'redo-query': restoreQueryHistory('redo'); break;
        case 'undo-db-code': restoreDbCodeHistory('undo'); break;
        case 'redo-db-code': restoreDbCodeHistory('redo'); break;
        case 'format-sql': formatActiveSqlEditor(); break;
        case 'add-db-schema': openSchemaSqlDraft(); break;
        case 'db-open-query': await switchDatabaseWorkspaceTab('query'); break;
        case 'open-stage': openStageInNewTab(); break;
        case 'open-prod': openProductionInNewTab(); break;
        case 'file-select': updateFileSelection(action.dataset.path); break;
        case 'file-open-selected': {
          const item=state.fileEntries.find(entry=>entry.path===state.selectedFile);
          if(item) await openFileItem(item);
          break;
        }
        case 'file-back':
          if(state.fileHistory.length){state.fileFuture.push([...state.filePath]);state.filePath=state.fileHistory.pop();state.selectedFile=null;await loadFileDirectory();render();}
          break;
        case 'file-forward':
          if(state.fileFuture.length){state.fileHistory.push([...state.filePath]);state.filePath=state.fileFuture.pop();state.selectedFile=null;await loadFileDirectory();render();}
          break;
        case 'file-up':
          if(state.filePath.length){state.fileHistory.push([...state.filePath]);state.fileFuture=[];state.filePath.pop();state.selectedFile=null;await loadFileDirectory();render();}
          break;
        case 'file-breadcrumb': {
          const idx=Number(action.dataset.index);
          if(idx===-1){state.fileHistory.push([...state.filePath]);state.fileFuture=[];state.filePath=[];state.selectedFile=null;await loadFileDirectory();render();}
          else if(Number.isInteger(idx)&&idx>=0&&idx<state.filePath.length-1){state.fileHistory.push([...state.filePath]);state.fileFuture=[];state.filePath=state.filePath.slice(0,idx+1);state.selectedFile=null;await loadFileDirectory();render();}
          break;
        }
        case 'file-refresh': await loadFileDirectory(); render(); break;
        case 'file-mode': state.fileMode=action.dataset.mode==='list'?'list':'grid';render();break;
        case 'file-open-writable': state.filePath=['writable'];state.selectedFile=null;state.fileHistory=[];state.fileFuture=[];await loadFileDirectory();render();break;
        case 'file-upload': $('#file-upload-input')?.click(); break;
        case 'file-new-folder': openNewProjectFolderDialog(); break;
        case 'file-create-folder': {
          const name=$('#file-new-folder-name')?.value?.trim()||'';
          if(!name) { toast('Enter a folder name.','warning'); break; }
          await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/files/folders`,{method:'POST',body:JSON.stringify({path:currentFilePath(),name})});
          closeModal(true);await loadFileDirectory();render();toast('Folder created.','success');break;
        }
        case 'file-rename-selected': openRenameProjectFileDialog(); break;
        case 'file-rename-selected-confirm': {
          const newName=$('#file-rename-name')?.value?.trim()||'';
          await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/files/rename`,{method:'PATCH',body:JSON.stringify({path:action.dataset.path,newName})});
          closeModal(true);state.selectedFile=null;await loadFileDirectory();render();toast('File renamed.','success');break;
        }
        case 'file-delete-selected': {
          const selected=state.fileEntries.find(entry=>entry.path===state.selectedFile);
          if(!selected) break;
          if(!window.confirm(`Delete ${selected.name}? Folders must be empty.`)) break;
          await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/files?path=${encodeURIComponent(selected.path)}`,{method:'DELETE'});
          state.selectedFile=null;await loadFileDirectory();render();toast('Entry deleted.','success');break;
        }
        case 'file-download-selected': {
          const path=action.dataset.path || state.selectedFile;
          if(path) await downloadProjectFile(path);
          break;
        }
        case 'insert-db-row': openInsertRowDialog(); break;
        case 'save-db-insert': {const obj=state.dbSelectedObject;const values={};$$('[data-insert-column]').forEach(input=>{const val=input.value; if(val!=='')values[input.dataset.insertColumn]=val;});await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/tables/${encodeURIComponent(obj.schema)}/${encodeURIComponent(obj.name)}/rows`,{method:'POST',body:JSON.stringify({values})});closeModal(true);await loadDatabaseRows(state.dbRowsOffset);toast('Stage row inserted.','success');break;}
        case 'save-db-row': {const index=Number(action.dataset.rowIndex);const obj=state.dbSelectedObject;const row=state.dbSelectedRows?.rows?.[index];const values={};action.closest('tr')?.querySelectorAll('[data-row-column]').forEach(input=>values[input.dataset.rowColumn]=input.value);const key={};(state.dbSelectedRows?.primaryKey||[]).forEach(col=>key[col]=readField(row,col));await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/tables/${encodeURIComponent(obj.schema)}/${encodeURIComponent(obj.name)}/rows`,{method:'PATCH',body:JSON.stringify({key,values})});await loadDatabaseRows(state.dbRowsOffset);toast('Row updated.','success');break;}
        case 'delete-db-row': {const index=Number(action.dataset.rowIndex);const obj=state.dbSelectedObject;const row=state.dbSelectedRows?.rows?.[index];const key={};(state.dbSelectedRows?.primaryKey||[]).forEach(col=>key[col]=readField(row,col));if(!window.confirm('Delete this Stage row?'))break;await jaliApi(`/api/projects/${encodeURIComponent(state.project)}/database/STAGE/tables/${encodeURIComponent(obj.schema)}/${encodeURIComponent(obj.name)}/rows`,{method:'DELETE',body:JSON.stringify({key})});await loadDatabaseRows(state.dbRowsOffset);toast('Row deleted.','success');break;}
        case 'db-object-history': await showDbObjectHistory();break;
        case 'inspect-db-version': await showDbVersionSource(action.dataset.version);break;
        case 'refresh-database-history': await refreshDatabaseHistory(); render(); break;
        case 'inspect-database-history': await inspectDatabaseHistory(action.dataset.kind, action.dataset.artifactName, action.dataset.version); break;
        case 'new-project':
          if (state.userInfo?.administrator && !state.userInfo.mustChangePassword) projectModal();
          break;
        case 'new-project-confirm': {
          if (!state.userInfo?.administrator || state.userInfo.mustChangePassword) break;
          const code=$('#new-project-code')?.value?.trim()||'';
          const name=$('#new-project-name')?.value?.trim()||'';
          const stagePort=Number($('#new-project-stage-port')?.value||0);
          const prodPort=Number($('#new-project-prod-port')?.value||0);
          const stageContext=$('#new-project-stage-context')?.value?.trim()||'';
          const prodContext=$('#new-project-prod-context')?.value?.trim()||'';
          const projectError = $('#new-project-error');
          if (!projectError) break;
          if (!code || !name || !stageContext || !prodContext || ![stagePort,prodPort].every(port => Number.isInteger(port) && port >= 1 && port <= 65535)) {
            projectError.textContent = adminCopy('Complete the required fields and use port numbers from 1 to 65,535.', 'فیلدهای الزامی را کامل کنید و شمارهٔ درگاه را بین ۱ تا ۶۵۵۳۵ وارد کنید.');
            break;
          }
          projectError.textContent = '';
          let result;
          try {
            result = await jaliApi('/api/projects', { method:'POST', body:JSON.stringify({code,name,stagePort,prodPort,stageContext,prodContext,rootPage:'Home'}) });
          } catch (error) {
            projectError.textContent = error.payload?.error === 'project_database_permission_required'
              ? adminCopy('The SQL Server administrator needs to authorize creation of the Stage and Production databases. Your project details are still here.', 'مدیر SQL Server باید اجازهٔ ساخت پایگاه‌های دادهٔ مرحله و پروداکشن را بدهد. اطلاعات واردشدهٔ پروژه حفظ شده است.')
              : error.message;
            break;
          }
          const createdCode = result.project?.code || code;
          closeModal(true);
          await switchWorkspaceProject(createdCode);
          toast(`Project ${createdCode} created.`,'success');
          break;
        }
        case 'template-export': await exportProjectTemplate(); break;
        case 'template-import': await importProjectTemplate(); break;
        case 'template-browse': $('#template-file-input')?.click(); break;
        case 'refresh-server-logs': await loadServerLogs(false); break;
      }
    } catch(error) {
      console.error('Workbench action failed:',error);
      toast(error.message || 'The operation failed.','error');
    } finally {
      if (pending) action.disabled = false;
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
      await setView(view, { settingsSection: trigger.dataset.settingsSection });
      if (document.activeElement === document.body) $('#workspace-view')?.focus({ preventScroll: true });
    } catch (error) {
      console.error('Workbench navigation failed:', error);
      toast(error.message || `Could not open ${view}.`, 'error');
    }
  }, true);


  document.addEventListener('click', async e => {
    const libraryTab = e.target?.closest('[data-library-tab]');
    if (libraryTab && $('#app')?.contains(libraryTab)) {
      e.preventDefault();
      const next = ['java','js','css'].includes(libraryTab.dataset.libraryTab) ? libraryTab.dataset.libraryTab : 'java';
      state.libraryTab = next;
      state.libraryEditable = false;
      state.serviceEditable = false;
      state.activeArtifact = null; state.activeFiles = {}; state.activeFilePaths = []; state.activeFilePath = null; state.sourceLoaded = false;
      try {
        await refreshArtifacts();
        const kind = next==='java'?'ws.package':next==='js'?'shared.js':'shared.css';
        const first = artifacts.find(item=>item.kind===kind && item.activeVersion) || artifacts.find(item=>item.kind===kind);
        if (first) await openSharedArtifact(kind,first.name); else render();
      } catch(error) { render(); toast('Could not load shared libraries: '+error.message,'error'); }
      return;
    }
    const tab = e.target?.closest('[data-service-tab]');
    if (!tab || !$('#app')?.contains(tab)) return;
    e.preventDefault();
    const next = tab.dataset.serviceTab === 'java' ? 'java' : 'easy';
    if (state.serviceTab === next) return;
    state.serviceTab = next;
    state.serviceEditable = false;
    state.activeArtifact = null;
    state.activeFiles = {};
    state.activeFilePaths = [];
    state.activeFilePath = null;
    state.sourceLoaded = false;
    try {
      await refreshServiceMetadata();
      if (next === 'java') await refreshJavaPackageVersions();
      const kind = next === 'easy' ? 'ws.easy' : next === 'packages' ? 'ws.package' : 'ws.java';
      const first = artifacts.find(a=>a.kind===kind&&a.activeVersion) || artifacts.find(a=>a.kind===kind);
      if (first) await openServiceInEditor(kind,first.name);
      else render();
    } catch (error) {
      render();
      toast('Could not switch Web Services tab: '+error.message,'error');
    }
  }, true);

  document.addEventListener('change', async e => {
    if (e.target.id === 'vc-review-source') {
      await inspectJavaReviewSource(e.target);
      return;
    }
    if (e.target.id === 'vc-java-reviewed') {
      const review = currentVcJavaReview();
      if (review && !review.pending) {
        review.confirmed = e.target.checked;
        $$('[data-action="save-java-trust"][data-review-required]').forEach(button => { button.disabled = !review.confirmed; });
      }
      return;
    }
    if(e.target.id==='project-select') {
      try { await switchWorkspaceProject(e.target.value); }
      catch (error) { toast(error.message || 'Could not open the selected project.', 'error'); }
    }
    if(e.target.id==='service-procedure') applySelectedProcedure();
  }, true);

  document.addEventListener('input', e => {
    if(e.target.id==='vc-search') { state.vcSearch=e.target.value; const q=state.vcSearch.trim().toLowerCase(); $$('.vc-tree-item').forEach(el=>el.hidden=!el.textContent.toLowerCase().includes(q)); $$('.vc-tree-group').forEach(group=>group.hidden=!group.querySelector('.vc-tree-item:not([hidden])')); }
    if(e.target.id==='deploy-search') { state.deploySearch=e.target.value; const q=state.deploySearch.trim().toLowerCase(); $$('.deploy-workspace .vc-tree-item').forEach(el=>el.hidden=!el.textContent.toLowerCase().includes(q)); $$('.deploy-workspace .vc-tree-group').forEach(group=>group.hidden=!group.querySelector('.vc-tree-item:not([hidden])')); }
    if(e.target.id==='service-search') {
      const q=e.target.value.toLowerCase();
      $$('.service-entry').forEach(el=>el.hidden=!el.textContent.toLowerCase().includes(q));
    }
    if(e.target.id==='builder-search') {
      state.builderSearch = e.target.value;
      const q=state.builderSearch.trim().toLowerCase();
      $$('.builder-folder-entry').forEach(el=>el.hidden=!el.textContent.toLowerCase().includes(q));
      $$('.builder-file').forEach(el=>el.hidden=!el.textContent.toLowerCase().includes(q));
    }
    if(e.target.id==='project-search') {
      const q=e.target.value.toLowerCase();
      $$('.data-table tbody tr').forEach(el=>el.hidden=!el.textContent.toLowerCase().includes(q));
    }
    if (e.target.id === 'users-search') {
      state.developerFilters.search = e.target.value;
      updateDeveloperDirectory();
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

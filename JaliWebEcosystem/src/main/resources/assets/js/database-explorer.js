/*
 * Jali Web Ecosystem — Database Explorer
 * FILE 027
 *
 * Client-side behavior for database-explorer.html.
 *
 * Security model:
 * - Projects are loaded only from GET /api/projects.
 * - Every database request is project-scoped and environment-scoped.
 * - The browser never supplies a JDBC URL, database name, or SQL statement.
 * - This page is a read-only metadata browser; it does not execute SQL.
 * - Production remains unavailable until the server enforces a separate
 *   production-read permission.
 */
(function () {
  'use strict';

  const API = Object.freeze({
    projects: '/api/projects',
    schemas: (projectCode, environment) =>
      `/api/projects/${encodeURIComponent(projectCode)}/database/${encodeURIComponent(environment)}/schemas`,
    objects: (projectCode, environment, schema, type) => {
      const query = new URLSearchParams({ schema, type });
      return `/api/projects/${encodeURIComponent(projectCode)}/database/${encodeURIComponent(environment)}/objects?${query}`;
    },
    columns: (projectCode, environment, schema, objectName) =>
      `/api/projects/${encodeURIComponent(projectCode)}/database/${encodeURIComponent(environment)}/objects/${encodeURIComponent(schema)}/${encodeURIComponent(objectName)}/columns`
  });

  const TEXT = {
    en: {
      skipToContent: 'Skip to content', ecosystem: 'Web Ecosystem', workspace: 'WORKSPACE',
      databaseExplorer: 'Database Explorer', projectScopeOnly: 'Project scope only',
      projectScopeDescription: 'Only databases belonging to projects you can access are available here.',
      readOnlyMetadata: 'Read-only metadata', dataManagement: 'DATA MANAGEMENT',
      pageDescription: 'Inspect schemas, tables, views, procedures, functions, and column definitions in your project databases.',
      refresh: 'Refresh', project: 'Project', loadingProjects: 'Loading available projects…',
      environment: 'Environment', stage: 'Stage', production: 'Production',
      selectedDatabase: 'Selected database', selectProjectFirst: 'Select a project',
      schemas: 'Schemas', visibleProjectSchemas: 'Visible project schemas', objects: 'Objects',
      inSelectedSchema: 'In selected schema', columns: 'Columns', inSelectedObject: 'In selected object',
      currentContext: 'Current context', projectDatabaseOnly: 'Project database only',
      schemaListSubtitle: 'Database namespaces', chooseProjectForSchemas: 'Choose a project to load its schemas.',
      filterSchemas: 'Filter schemas…', databaseObjects: 'Database objects',
      selectSchemaToBrowse: 'Select a schema to browse its objects', objectType: 'Object type',
      allTypes: 'All types', tables: 'Tables', views: 'Views', procedures: 'Procedures',
      functions: 'Functions', name: 'NAME', type: 'TYPE', modified: 'MODIFIED',
      noObjectSelected: 'No schema selected',
      selectSchemaToShowObjects: 'Select a schema to see its tables, views, procedures, and functions.',
      filterObjects: 'Filter objects…', objectDetails: 'Object details',
      columnsAndDefinition: 'Columns and definitions', created: 'Created', lastModified: 'Last modified',
      columnDefinition: 'Column definition', columnDefinitionSubtitle: 'Data types and nullability',
      ordinal: '#', columnName: 'COLUMN', dataType: 'DATA TYPE', nullable: 'NULLABLE',
      identity: 'IDENTITY', selectTableOrView: 'Select a table or view to inspect its columns.',
      defaultDefinition: 'Default definition', nothingSelected: 'Nothing selected',
      selectObjectForDetails: 'Choose a table or view to inspect its column metadata.',
      footerReadOnly: 'Read-only metadata explorer', footerProjectScope: 'Project-scoped access',
      footerSystemHidden: 'Jali control-plane schemas are not exposed here',
      noProjects: 'No projects are available to this account.',
      projectsLoadFailed: 'Could not load your accessible projects.',
      schemasLoadFailed: 'Could not load schemas for this project.',
      objectsLoadFailed: 'Could not load objects for this schema.',
      columnsLoadFailed: 'Could not load column metadata for this object.',
      chooseProject: 'Choose a project', chooseSchema: 'Choose a schema',
      noSchemas: 'This project database has no visible user schemas.',
      noSchemasMatch: 'No schemas match your search.', noObjects: 'This schema contains no visible objects of this type.',
      noObjectsMatch: 'No objects match your search.',
      chooseProjectForObjects: 'Choose a project and schema to browse database objects.',
      chooseObject: 'Choose a table or view to inspect column metadata.',
      noColumns: 'No columns were returned for this object.',
      columnsOnlyForTablesViews: 'Column metadata is available for tables and views. Procedure and function definitions are not exposed by this explorer.',
      loading: 'Loading…', retry: 'Retry', dismiss: 'Dismiss message',
      sessionRequired: 'Your session is no longer valid. Sign in again, then return to the Database Explorer.',
      forbidden: 'You do not have permission to inspect this project database.',
      notFound: 'The requested project or database object was not found.',
      serverUnavailable: 'The project database is unavailable. Check its connection and try again.',
      requestFailed: 'The request failed. Please try again.',
      selectProjectToContinue: 'Select a project to continue.',
      selectedProject: 'Selected project', selectedSchema: 'Selected schema',
      nullableYes: 'Yes', nullableNo: 'No', identityYes: 'Yes', identityNo: 'No',
      objectTypeTable: 'Table', objectTypeView: 'View', objectTypeProcedure: 'Procedure',
      objectTypeScalarFunction: 'Scalar function', objectTypeTableFunction: 'Table function',
      objectTypeOther: 'Other', stageOnly: 'Production browsing is not enabled until a separate server-side production-read permission is enforced.',
      languageSwitch: 'Switch language to Persian', english: 'English', persian: 'فارسی',
      dbContext: 'Stage database', emptyDefault: 'No default definition',
      schemaCountLabel: 'schemas', objectCountLabel: 'objects', columnCountLabel: 'columns'
    },
    fa: {
      skipToContent: 'رفتن به محتوای اصلی', ecosystem: 'زیست‌بوم وب', workspace: 'محیط کاری',
      databaseExplorer: 'کاوشگر پایگاه داده', projectScopeOnly: 'فقط محدوده پروژه',
      projectScopeDescription: 'فقط پایگاه‌های داده متعلق به پروژه‌هایی که به آن‌ها دسترسی دارید در اینجا نمایش داده می‌شوند.',
      readOnlyMetadata: 'فراداده فقط‌خواندنی', dataManagement: 'مدیریت داده',
      pageDescription: 'طرح‌واره‌ها، جدول‌ها، نماها، رویه‌ها، توابع و تعریف ستون‌ها را در پایگاه‌های داده پروژه بررسی کنید.',
      refresh: 'بازخوانی', project: 'پروژه', loadingProjects: 'در حال بارگذاری پروژه‌های در دسترس…',
      environment: 'محیط', stage: 'مرحله آزمایشی', production: 'عملیاتی',
      selectedDatabase: 'پایگاه داده انتخاب‌شده', selectProjectFirst: 'یک پروژه انتخاب کنید',
      schemas: 'طرح‌واره‌ها', visibleProjectSchemas: 'طرح‌واره‌های قابل مشاهده پروژه', objects: 'اشیا',
      inSelectedSchema: 'در طرح‌واره انتخاب‌شده', columns: 'ستون‌ها', inSelectedObject: 'در شیء انتخاب‌شده',
      currentContext: 'بافت فعلی', projectDatabaseOnly: 'فقط پایگاه داده پروژه',
      schemaListSubtitle: 'فضاهای نام پایگاه داده', chooseProjectForSchemas: 'برای بارگذاری طرح‌واره‌ها یک پروژه انتخاب کنید.',
      filterSchemas: 'فیلتر طرح‌واره‌ها…', databaseObjects: 'اشیای پایگاه داده',
      selectSchemaToBrowse: 'برای مشاهده اشیا یک طرح‌واره انتخاب کنید', objectType: 'نوع شیء',
      allTypes: 'همه انواع', tables: 'جدول‌ها', views: 'نماها', procedures: 'رویه‌ها',
      functions: 'توابع', name: 'نام', type: 'نوع', modified: 'آخرین تغییر',
      noObjectSelected: 'طرح‌واره‌ای انتخاب نشده است',
      selectSchemaToShowObjects: 'برای مشاهده جدول‌ها، نماها، رویه‌ها و توابع، یک طرح‌واره انتخاب کنید.',
      filterObjects: 'فیلتر اشیا…', objectDetails: 'جزئیات شیء',
      columnsAndDefinition: 'ستون‌ها و تعریف‌ها', created: 'ایجاد شده', lastModified: 'آخرین تغییر',
      columnDefinition: 'تعریف ستون', columnDefinitionSubtitle: 'نوع داده و امکان تهی بودن',
      ordinal: 'ردیف', columnName: 'ستون', dataType: 'نوع داده', nullable: 'تهی‌پذیر',
      identity: 'خودافزا', selectTableOrView: 'برای بررسی ستون‌ها یک جدول یا نما انتخاب کنید.',
      defaultDefinition: 'تعریف پیش‌فرض', nothingSelected: 'چیزی انتخاب نشده است',
      selectObjectForDetails: 'برای بررسی فراداده ستون‌ها یک جدول یا نما انتخاب کنید.',
      footerReadOnly: 'کاوشگر فراداده فقط‌خواندنی', footerProjectScope: 'دسترسی محدود به پروژه',
      footerSystemHidden: 'طرح‌واره‌های کنترلی جالی در اینجا نمایش داده نمی‌شوند',
      noProjects: 'هیچ پروژه‌ای برای این حساب در دسترس نیست.',
      projectsLoadFailed: 'بارگذاری پروژه‌های قابل دسترس انجام نشد.',
      schemasLoadFailed: 'بارگذاری طرح‌واره‌های این پروژه انجام نشد.',
      objectsLoadFailed: 'بارگذاری اشیای این طرح‌واره انجام نشد.',
      columnsLoadFailed: 'بارگذاری فراداده ستون‌های این شیء انجام نشد.',
      chooseProject: 'یک پروژه انتخاب کنید', chooseSchema: 'یک طرح‌واره انتخاب کنید',
      noSchemas: 'این پایگاه داده پروژه طرح‌واره کاربری قابل نمایشی ندارد.',
      noSchemasMatch: 'طرح‌واره‌ای با جستجوی شما مطابقت ندارد.',
      noObjects: 'در این طرح‌واره شیء قابل نمایشی از این نوع وجود ندارد.',
      noObjectsMatch: 'شیئی با جستجوی شما مطابقت ندارد.',
      chooseProjectForObjects: 'برای مشاهده اشیای پایگاه داده، پروژه و طرح‌واره انتخاب کنید.',
      chooseObject: 'برای بررسی فراداده ستون‌ها یک جدول یا نما انتخاب کنید.',
      noColumns: 'هیچ ستونی برای این شیء بازگردانده نشد.',
      columnsOnlyForTablesViews: 'فراداده ستون‌ها برای جدول‌ها و نماها در دسترس است. تعریف رویه‌ها و توابع در این کاوشگر نمایش داده نمی‌شود.',
      loading: 'در حال بارگذاری…', retry: 'تلاش دوباره', dismiss: 'بستن پیام',
      sessionRequired: 'نشست شما معتبر نیست. دوباره وارد شوید و سپس به کاوشگر پایگاه داده بازگردید.',
      forbidden: 'اجازه بررسی پایگاه داده این پروژه را ندارید.',
      notFound: 'پروژه یا شیء پایگاه داده درخواستی پیدا نشد.',
      serverUnavailable: 'پایگاه داده پروژه در دسترس نیست. اتصال آن را بررسی و دوباره تلاش کنید.',
      requestFailed: 'درخواست ناموفق بود. دوباره تلاش کنید.',
      selectProjectToContinue: 'برای ادامه یک پروژه انتخاب کنید.',
      selectedProject: 'پروژه انتخاب‌شده', selectedSchema: 'طرح‌واره انتخاب‌شده',
      nullableYes: 'بله', nullableNo: 'خیر', identityYes: 'بله', identityNo: 'خیر',
      objectTypeTable: 'جدول', objectTypeView: 'نما', objectTypeProcedure: 'رویه',
      objectTypeScalarFunction: 'تابع اسکالر', objectTypeTableFunction: 'تابع جدولی',
      objectTypeOther: 'سایر',
      stageOnly: 'مشاهده محیط عملیاتی تا زمان اعمال مجوز جداگانه در سمت سرور فعال نمی‌شود.',
      languageSwitch: 'تغییر زبان به انگلیسی', english: 'English', persian: 'فارسی',
      dbContext: 'پایگاه داده آزمایشی', emptyDefault: 'تعریف پیش‌فرضی وجود ندارد',
      schemaCountLabel: 'طرح‌واره', objectCountLabel: 'شیء', columnCountLabel: 'ستون'
    }
  };

  const state = {
    language: 'en',
    projects: [],
    selectedProject: null,
    schemas: [],
    selectedSchema: null,
    objects: [],
    selectedObject: null,
    columns: [],
    requestSequence: { schemas: 0, objects: 0, columns: 0 },
    statusTimer: null
  };

  const el = {};
  const byId = (id) => document.getElementById(id);

  function cacheElements() {
    [
      'sidebar', 'menuButton', 'languageToggle', 'refreshButton', 'projectSelect',
      'environmentSelect', 'selectedDatabaseLabel', 'statusBanner', 'statusMessage',
      'dismissStatus', 'schemaCount', 'objectCount', 'columnCount', 'currentContext',
      'schemaListCount', 'schemaSearch', 'schemaList', 'schemaEmptyState',
      'selectedSchemaSubtitle', 'objectTypeFilter', 'objectSearch', 'objectList',
      'objectEmptyState', 'selectedObjectType', 'objectIdentity', 'objectIdentityIcon',
      'selectedObjectName', 'selectedObjectSchema', 'objectMetadata', 'objectCreatedAt',
      'objectModifiedAt', 'columnListCount', 'columnsTableBody', 'columnExtraDetails',
      'columnDefaultDefinition', 'detailsEmptyState'
    ].forEach((id) => { el[id] = byId(id); });
  }

  function t(key) {
    return TEXT[state.language][key] || TEXT.en[key] || key;
  }

  function applyLanguage(language) {
    state.language = language === 'fa' ? 'fa' : 'en';
    const rtl = state.language === 'fa';
    document.documentElement.lang = state.language;
    document.documentElement.dir = rtl ? 'rtl' : 'ltr';
    document.title = `${t('databaseExplorer')} · Jali`;

    document.querySelectorAll('[data-i18n]').forEach((node) => {
      const key = node.getAttribute('data-i18n');
      if (TEXT[state.language][key]) node.textContent = t(key);
    });
    document.querySelectorAll('[data-i18n-placeholder]').forEach((node) => {
      const key = node.getAttribute('data-i18n-placeholder');
      if (TEXT[state.language][key]) node.setAttribute('placeholder', t(key));
    });
    el.languageToggle.textContent = rtl ? t('english') : t('persian');
    el.languageToggle.setAttribute('aria-label', rtl ? t('languageSwitch') : t('languageSwitch'));
    el.menuButton.setAttribute('aria-label', rtl ? 'باز و بسته کردن پیمایش' : 'Toggle navigation');
    el.dismissStatus.setAttribute('aria-label', t('dismiss'));

    try { localStorage.setItem('jali.databaseExplorer.language', state.language); } catch (_) { /* storage may be disabled */ }

    renderSchemas();
    renderObjects();
    renderColumns();
    renderSelectionSummary();
  }

  function loadSavedLanguage() {
    try {
      return localStorage.getItem('jali.databaseExplorer.language') === 'fa' ? 'fa' : 'en';
    } catch (_) {
      return 'en';
    }
  }

  class ApiError extends Error {
    constructor(status, payload) {
      super(payload?.message || payload?.error || t('requestFailed'));
      this.status = status;
      this.code = payload?.error || '';
      this.payload = payload;
    }
  }

  async function requestJson(url, options = {}) {
    const response = await fetch(url, {
      method: 'GET',
      credentials: 'same-origin',
      cache: 'no-store',
      headers: { Accept: 'application/json' },
      ...options
    });

    let payload;
    try {
      payload = await response.json();
    } catch (_) {
      payload = {};
    }

    if (!response.ok || payload.success === false) {
      throw new ApiError(response.status, payload);
    }
    return payload;
  }

  function messageForError(error, fallbackKey) {
    if (error instanceof ApiError) {
      if (error.status === 401 || error.code === 'authentication_required') return t('sessionRequired');
      if (error.status === 403 || error.code === 'project_database_read_forbidden') return t('forbidden');
      if (error.status === 404) return t('notFound');
      if (error.status === 503) return t('serverUnavailable');
      if (error.payload?.message) return error.payload.message;
    }
    return t(fallbackKey || 'requestFailed');
  }

  function showStatus(message, kind = 'info', persistent = false) {
    clearTimeout(state.statusTimer);
    el.statusBanner.hidden = false;
    el.statusBanner.dataset.kind = kind;
    el.statusMessage.textContent = message;
    if (!persistent) {
      state.statusTimer = setTimeout(() => { el.statusBanner.hidden = true; }, 9000);
    }
  }

  function hideStatus() {
    clearTimeout(state.statusTimer);
    el.statusBanner.hidden = true;
    el.statusMessage.textContent = '';
  }

  function setBusy(node, busy) {
    if (!node) return;
    node.setAttribute('aria-busy', busy ? 'true' : 'false');
  }

  function getValue(object, ...keys) {
    if (!object) return undefined;
    for (const key of keys) {
      if (Object.prototype.hasOwnProperty.call(object, key)) return object[key];
      const found = Object.keys(object).find((candidate) => candidate.toLowerCase() === key.toLowerCase());
      if (found) return object[found];
    }
    return undefined;
  }

  function asNumber(value) {
    const number = Number(value);
    return Number.isFinite(number) ? number : 0;
  }

  function asBoolean(value) {
    if (typeof value === 'boolean') return value;
    if (typeof value === 'number') return value !== 0;
    if (typeof value === 'string') {
      const normalized = value.trim().toLowerCase();
      return normalized === 'true' || normalized === '1' || normalized === 'yes';
    }
    return false;
  }

  function normalizeProject(project) {
    return {
      projectId: getValue(project, 'projectId', 'ProjectId'),
      code: String(getValue(project, 'code', 'Code') ?? '').trim(),
      name: String(getValue(project, 'name', 'Name') ?? '').trim(),
      prodPort: getValue(project, 'prodPort', 'ProdPort'),
      stagePort: getValue(project, 'stagePort', 'StagePort'),
      prodContext: getValue(project, 'prodContext', 'ProdContext'),
      stageContext: getValue(project, 'stageContext', 'StageContext'),
      rootPage: getValue(project, 'rootPage', 'RootPage'),
      databaseName: getValue(project, 'databaseName', 'DbName', 'DatabaseName'),
      active: getValue(project, 'active', 'IsActive')
    };
  }

  function countOfSchema(schema) {
    return asNumber(getValue(schema, 'TableCount'))
      + asNumber(getValue(schema, 'ViewCount'))
      + asNumber(getValue(schema, 'ProcedureCount'))
      + asNumber(getValue(schema, 'FunctionCount'));
  }

  function formatDate(value) {
    if (!value) return '—';
    const date = new Date(value);
    if (Number.isNaN(date.getTime())) return String(value);
    return new Intl.DateTimeFormat(state.language === 'fa' ? 'fa-IR' : 'en-GB', {
      dateStyle: 'medium', timeStyle: 'short'
    }).format(date);
  }

  function setEmptyState(container, emptyNode, visible, messageKey) {
    if (!container || !emptyNode) return;
    if (visible) {
      const paragraph = emptyNode.querySelector('p');
      if (paragraph && messageKey) paragraph.textContent = t(messageKey);
      container.replaceChildren(emptyNode);
      emptyNode.hidden = false;
    } else if (emptyNode.parentElement === container) {
      emptyNode.remove();
    }
  }

  async function loadProjects() {
    el.projectSelect.disabled = true;
    el.refreshButton.disabled = true;
    el.projectSelect.replaceChildren(new Option(t('loadingProjects'), ''));

    try {
      const payload = await requestJson(API.projects);
      const projects = Array.isArray(payload.projects) ? payload.projects : [];
      state.projects = projects.map(normalizeProject).filter((project) => project.code && project.active !== false);
      el.projectSelect.replaceChildren();

      if (!state.projects.length) {
        el.projectSelect.add(new Option(t('noProjects'), ''));
        clearExplorer(t('noProjects'));
        showStatus(t('noProjects'), 'info', true);
        return;
      }

      el.projectSelect.add(new Option(t('chooseProject'), ''));
      state.projects.forEach((project) => {
        el.projectSelect.add(new Option(`${project.name || project.code} (${project.code})`, project.code));
      });
      el.projectSelect.disabled = false;
      el.refreshButton.disabled = false;
      el.environmentSelect.disabled = false;

      const preferred = new URLSearchParams(window.location.search).get('project');
      if (preferred && state.projects.some((project) => project.code === preferred.toUpperCase())) {
        el.projectSelect.value = preferred.toUpperCase();
        await selectProject(preferred.toUpperCase());
      } else {
        clearExplorer(t('selectProjectToContinue'));
      }
    } catch (error) {
      el.projectSelect.replaceChildren(new Option(t('projectsLoadFailed'), ''));
      clearExplorer(t('projectsLoadFailed'));
      showStatus(messageForError(error, 'projectsLoadFailed'), 'error', true);
    }
  }

  function clearExplorer(message) {
    state.requestSequence.schemas++;
    state.requestSequence.objects++;
    state.requestSequence.columns++;
    state.selectedProject = null;
    state.schemas = [];
    state.selectedSchema = null;
    state.objects = [];
    state.selectedObject = null;
    state.columns = [];
    el.selectedDatabaseLabel.textContent = message || t('selectProjectFirst');
    el.currentContext.textContent = '—';
    el.schemaCount.textContent = '—';
    el.objectCount.textContent = '—';
    el.columnCount.textContent = '—';
    el.schemaListCount.textContent = '0';
    el.objectTypeFilter.disabled = true;
    el.objectSearch.disabled = true;
    el.objectSearch.value = '';
    el.schemaSearch.value = '';
    el.schemaList.replaceChildren();
    el.schemaEmptyState.querySelector('p').textContent = t('chooseProjectForSchemas');
    el.schemaList.append(el.schemaEmptyState);
    el.objectList.replaceChildren();
    el.objectEmptyState.querySelector('strong').textContent = t('noObjectSelected');
    el.objectEmptyState.querySelector('p').textContent = t('chooseProjectForObjects');
    el.objectList.append(el.objectEmptyState);
    el.selectedSchemaSubtitle.textContent = t('selectSchemaToBrowse');
    clearObjectDetails();
    renderSelectionSummary();
  }

  async function selectProject(projectCode) {
    const project = state.projects.find((item) => item.code === projectCode);
    if (!project) {
      clearExplorer(t('selectProjectFirst'));
      return;
    }

    state.requestSequence.objects++;
    state.requestSequence.columns++;
    state.selectedProject = project;
    state.selectedSchema = null;
    state.selectedObject = null;
    state.objects = [];
    state.columns = [];
    el.schemaSearch.value = '';
    el.objectSearch.value = '';
    el.objectTypeFilter.value = 'ALL';
    el.objectTypeFilter.disabled = true;
    el.objectSearch.disabled = true;
    renderSelectionSummary();
    clearObjectDetails();
    await loadSchemas();
  }

  async function loadSchemas() {
    if (!state.selectedProject) return;
    const requestId = ++state.requestSequence.schemas;
    setBusy(el.schemaList, true);
    el.schemaList.replaceChildren();
    const loading = document.createElement('div');
    loading.className = 'empty-state compact-empty';
    loading.textContent = t('loading');
    el.schemaList.append(loading);

    try {
      const payload = await requestJson(API.schemas(state.selectedProject.code, 'STAGE'));
      if (requestId !== state.requestSequence.schemas) return;
      state.schemas = Array.isArray(payload.schemas) ? payload.schemas : [];
      el.schemaCount.textContent = String(state.schemas.length);
      el.schemaListCount.textContent = String(state.schemas.length);
      renderSchemas();
      hideStatus();
      if (!state.schemas.length) {
        showStatus(t('noSchemas'), 'info');
      }
    } catch (error) {
      if (requestId !== state.requestSequence.schemas) return;
      state.schemas = [];
      el.schemaCount.textContent = '0';
      renderSchemas(t('schemasLoadFailed'));
      showStatus(messageForError(error, 'schemasLoadFailed'), 'error', true);
    } finally {
      if (requestId === state.requestSequence.schemas) setBusy(el.schemaList, false);
    }
  }

  function renderSchemas(errorMessage) {
    if (!el.schemaList) return;
    const search = el.schemaSearch.value.trim().toLocaleLowerCase();
    const filtered = state.schemas.filter((schema) => {
      const name = String(getValue(schema, 'SchemaName') ?? '');
      return name.toLocaleLowerCase().includes(search);
    });

    if (!state.selectedProject || !state.schemas.length || errorMessage) {
      const node = el.schemaEmptyState;
      node.querySelector('p').textContent = errorMessage || (state.selectedProject ? t('noSchemas') : t('chooseProjectForSchemas'));
      el.schemaList.replaceChildren(node);
      el.schemaListCount.textContent = '0';
      return;
    }

    if (!filtered.length) {
      const empty = makeEmpty(t('noSchemasMatch'));
      el.schemaList.replaceChildren(empty);
      el.schemaListCount.textContent = '0';
      return;
    }

    const fragment = document.createDocumentFragment();
    filtered.forEach((schema) => {
      const name = String(getValue(schema, 'SchemaName') ?? '');
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'schema-item';
      button.setAttribute('role', 'option');
      button.setAttribute('aria-selected', String(state.selectedSchema === name));
      button.dataset.schema = name;

      const nameNode = document.createElement('span');
      nameNode.className = 'schema-name';
      nameNode.textContent = name;
      const countNode = document.createElement('span');
      countNode.className = 'schema-count';
      countNode.textContent = String(countOfSchema(schema));
      countNode.title = `${asNumber(getValue(schema, 'TableCount'))} tables · ${asNumber(getValue(schema, 'ViewCount'))} views · ${asNumber(getValue(schema, 'ProcedureCount'))} procedures · ${asNumber(getValue(schema, 'FunctionCount'))} functions`;
      button.append(nameNode, countNode);
      button.addEventListener('click', () => selectSchema(name));
      fragment.append(button);
    });
    el.schemaList.replaceChildren(fragment);
    el.schemaListCount.textContent = String(filtered.length);
  }

  function makeEmpty(message) {
    const wrapper = document.createElement('div');
    wrapper.className = 'empty-state compact-empty';
    const text = document.createElement('p');
    text.textContent = message;
    wrapper.append(text);
    return wrapper;
  }

  async function selectSchema(schemaName) {
    state.requestSequence.columns++;
    state.selectedSchema = schemaName;
    state.selectedObject = null;
    state.columns = [];
    state.objects = [];
    el.objectSearch.value = '';
    el.objectTypeFilter.value = 'ALL';
    el.objectTypeFilter.disabled = false;
    el.objectSearch.disabled = false;
    el.selectedSchemaSubtitle.textContent = schemaName;
    el.objectCount.textContent = '—';
    renderSchemas();
    clearObjectDetails();
    await loadObjects();
    renderSelectionSummary();
  }

  async function loadObjects() {
    if (!state.selectedProject || !state.selectedSchema) return;
    const requestId = ++state.requestSequence.objects;
    const type = el.objectTypeFilter.value || 'ALL';
    setBusy(el.objectList, true);
    el.objectList.replaceChildren(makeEmpty(t('loading')));

    try {
      const payload = await requestJson(API.objects(
        state.selectedProject.code, 'STAGE', state.selectedSchema, type
      ));
      if (requestId !== state.requestSequence.objects) return;
      state.objects = Array.isArray(payload.objects) ? payload.objects : [];
      el.objectCount.textContent = String(state.objects.length);
      renderObjects();
      hideStatus();
    } catch (error) {
      if (requestId !== state.requestSequence.objects) return;
      state.objects = [];
      el.objectCount.textContent = '0';
      renderObjects(t('objectsLoadFailed'));
      showStatus(messageForError(error, 'objectsLoadFailed'), 'error', true);
    } finally {
      if (requestId === state.requestSequence.objects) setBusy(el.objectList, false);
    }
  }

  function renderObjects(errorMessage) {
    if (!el.objectList) return;
    const search = el.objectSearch.value.trim().toLocaleLowerCase();
    const filtered = state.objects.filter((object) => {
      const name = String(getValue(object, 'ObjectName') ?? '');
      return name.toLocaleLowerCase().includes(search);
    });

    if (!state.selectedSchema || errorMessage) {
      el.objectEmptyState.querySelector('strong').textContent = t('noObjectSelected');
      el.objectEmptyState.querySelector('p').textContent = errorMessage || t('chooseProjectForObjects');
      el.objectList.replaceChildren(el.objectEmptyState);
      return;
    }
    if (!filtered.length) {
      el.objectList.replaceChildren(makeEmpty(state.objects.length ? t('noObjectsMatch') : t('noObjects')));
      return;
    }

    const fragment = document.createDocumentFragment();
    filtered.forEach((object) => {
      const name = String(getValue(object, 'ObjectName') ?? '');
      const type = String(getValue(object, 'ObjectType') ?? 'OTHER').toUpperCase();
      const modified = formatDate(getValue(object, 'ModifiedAt'));
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'object-item';
      button.setAttribute('role', 'option');
      button.setAttribute('aria-selected', String(
        state.selectedObject?.name === name && state.selectedObject?.type === type
      ));
      button.dataset.objectName = name;
      button.dataset.objectType = type;
      const nameNode = document.createElement('span');
      nameNode.textContent = name;
      const typeNode = document.createElement('span');
      typeNode.textContent = objectTypeLabel(type);
      const modifiedNode = document.createElement('span');
      modifiedNode.textContent = modified;
      button.append(nameNode, typeNode, modifiedNode);
      button.addEventListener('click', () => selectObject(object));
      fragment.append(button);
    });
    el.objectList.replaceChildren(fragment);
  }

  function objectTypeLabel(type) {
    const keyByType = {
      TABLE: 'objectTypeTable', VIEW: 'objectTypeView', PROCEDURE: 'objectTypeProcedure',
      SCALAR_FUNCTION: 'objectTypeScalarFunction', TABLE_FUNCTION: 'objectTypeTableFunction'
    };
    return t(keyByType[type] || 'objectTypeOther');
  }

  async function selectObject(object) {
    state.requestSequence.columns++;
    state.selectedObject = {
      name: String(getValue(object, 'ObjectName') ?? ''),
      type: String(getValue(object, 'ObjectType') ?? 'OTHER').toUpperCase(),
      createdAt: getValue(object, 'CreatedAt'),
      modifiedAt: getValue(object, 'ModifiedAt')
    };
    state.columns = [];
    renderObjects();
    renderObjectIdentity();
    el.columnCount.textContent = '—';
    el.columnListCount.textContent = '0';
    el.columnsTableBody.replaceChildren();
    el.columnExtraDetails.hidden = true;

    if (state.selectedObject.type !== 'TABLE' && state.selectedObject.type !== 'VIEW') {
      renderColumnsMessage(t('columnsOnlyForTablesViews'));
      return;
    }

    await loadColumns();
  }

  function renderObjectIdentity() {
    if (!state.selectedObject) {
      clearObjectDetails();
      return;
    }
    const object = state.selectedObject;
    el.detailsEmptyState.hidden = true;
    el.objectIdentity.hidden = false;
    el.objectMetadata.hidden = false;
    el.selectedObjectType.hidden = false;
    el.selectedObjectType.textContent = objectTypeLabel(object.type);
    el.objectIdentityIcon.textContent = object.type === 'VIEW' ? '◫' : object.type === 'TABLE' ? '▤' : 'ƒ';
    el.selectedObjectName.textContent = object.name;
    el.selectedObjectSchema.textContent = state.selectedSchema || '';
    el.objectCreatedAt.textContent = formatDate(object.createdAt);
    el.objectModifiedAt.textContent = formatDate(object.modifiedAt);
  }

  async function loadColumns() {
    if (!state.selectedProject || !state.selectedSchema || !state.selectedObject) return;
    const requestId = ++state.requestSequence.columns;
    setBusy(el.columnsTableBody, true);
    renderColumnsMessage(t('loading'));

    try {
      const payload = await requestJson(API.columns(
        state.selectedProject.code, 'STAGE', state.selectedSchema, state.selectedObject.name
      ));
      if (requestId !== state.requestSequence.columns) return;
      state.columns = Array.isArray(payload.columns) ? payload.columns : [];
      el.columnCount.textContent = String(state.columns.length);
      el.columnListCount.textContent = String(state.columns.length);
      renderColumns();
      hideStatus();
    } catch (error) {
      if (requestId !== state.requestSequence.columns) return;
      state.columns = [];
      el.columnCount.textContent = '0';
      renderColumnsMessage(messageForError(error, 'columnsLoadFailed'));
      showStatus(messageForError(error, 'columnsLoadFailed'), 'error', true);
    } finally {
      if (requestId === state.requestSequence.columns) setBusy(el.columnsTableBody, false);
    }
  }

  function renderColumns() {
    if (!el.columnsTableBody) return;
    if (!state.selectedObject) {
      renderColumnsMessage(t('selectTableOrView'));
      return;
    }
    if (state.selectedObject.type !== 'TABLE' && state.selectedObject.type !== 'VIEW') {
      renderColumnsMessage(t('columnsOnlyForTablesViews'));
      return;
    }
    if (!state.columns.length) {
      renderColumnsMessage(t('noColumns'));
      return;
    }

    const fragment = document.createDocumentFragment();
    state.columns.forEach((column) => {
      const row = document.createElement('tr');
      row.tabIndex = 0;
      row.setAttribute('aria-label', String(getValue(column, 'ColumnName') ?? ''));
      row.className = 'column-row';
      const ordinal = getValue(column, 'OrdinalPosition');
      const name = String(getValue(column, 'ColumnName') ?? '');
      const type = formatDataType(column);
      const nullable = asBoolean(getValue(column, 'IsNullable'));
      const identity = asBoolean(getValue(column, 'IsIdentity'));
      [ordinal, name, type, nullable ? t('nullableYes') : t('nullableNo'), identity ? t('identityYes') : t('identityNo')]
        .forEach((value) => {
          const cell = document.createElement('td');
          cell.textContent = value == null ? '—' : String(value);
          row.append(cell);
        });
      const showDefault = () => {
        const definition = getValue(column, 'DefaultDefinition');
        el.columnExtraDetails.hidden = definition == null || String(definition).trim() === '';
        el.columnDefaultDefinition.textContent = definition == null || String(definition).trim() === ''
          ? t('emptyDefault') : String(definition);
      };
      row.addEventListener('click', showDefault);
      row.addEventListener('keydown', (event) => {
        if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault();
          showDefault();
        }
      });
      fragment.append(row);
    });
    el.columnsTableBody.replaceChildren(fragment);
  }

  function renderColumnsMessage(message) {
    const row = document.createElement('tr');
    row.className = 'table-empty-row';
    const cell = document.createElement('td');
    cell.colSpan = 5;
    cell.textContent = message;
    row.append(cell);
    el.columnsTableBody.replaceChildren(row);
    el.columnListCount.textContent = '0';
    el.columnExtraDetails.hidden = true;
  }

  function formatDataType(column) {
    const name = String(getValue(column, 'DataType') ?? 'unknown');
    const maxLength = Number(getValue(column, 'MaxLengthBytes'));
    const precision = getValue(column, 'NumericPrecision');
    const scale = getValue(column, 'NumericScale');
    const lower = name.toLowerCase();

    if (['varchar', 'char', 'varbinary', 'binary'].includes(lower) && Number.isFinite(maxLength) && maxLength !== 0) {
      return `${name}(${maxLength === -1 ? 'MAX' : maxLength})`;
    }
    if (['nvarchar', 'nchar'].includes(lower) && Number.isFinite(maxLength) && maxLength !== 0) {
      return `${name}(${maxLength === -1 ? 'MAX' : Math.floor(maxLength / 2)})`;
    }
    if (['decimal', 'numeric'].includes(lower) && precision != null) {
      return `${name}(${precision}, ${scale ?? 0})`;
    }
    if (['datetime2', 'datetimeoffset', 'time'].includes(lower) && scale != null) {
      return `${name}(${scale})`;
    }
    return name;
  }

  function clearObjectDetails() {
    state.selectedObject = null;
    state.columns = [];
    el.selectedObjectType.hidden = true;
    el.objectIdentity.hidden = true;
    el.objectMetadata.hidden = true;
    el.detailsEmptyState.hidden = false;
    el.detailsEmptyState.querySelector('strong').textContent = t('nothingSelected');
    el.detailsEmptyState.querySelector('p').textContent = t('selectObjectForDetails');
    el.columnCount.textContent = '—';
    el.columnListCount.textContent = '0';
    el.columnsTableBody.replaceChildren();
    renderColumnsMessage(t('selectTableOrView'));
    el.columnExtraDetails.hidden = true;
  }

  function renderSelectionSummary() {
    if (!state.selectedProject) return;
    const project = state.selectedProject;
    const dbName = project.databaseName ? `stage_${project.databaseName}` : `${project.code} · STAGE`;
    el.selectedDatabaseLabel.textContent = `${project.name || project.code} · ${dbName}`;
    const context = project.stageContext || '/stage/';
    const port = project.stagePort ? `:${project.stagePort}` : '';
    el.currentContext.textContent = `${context}${port}`;
    if (state.selectedSchema) {
      el.selectedSchemaSubtitle.textContent = state.selectedSchema;
    } else {
      el.selectedSchemaSubtitle.textContent = t('selectSchemaToBrowse');
    }
  }

  async function refreshCurrentView() {
    if (!state.selectedProject) {
      await loadProjects();
      return;
    }
    const projectCode = state.selectedProject.code;
    const schema = state.selectedSchema;
    const object = state.selectedObject ? { ...state.selectedObject } : null;
    await loadSchemas();
    if (schema && state.schemas.some((item) => String(getValue(item, 'SchemaName')) === schema)) {
      await selectSchema(schema);
      if (object && state.objects.some((item) =>
        String(getValue(item, 'ObjectName')) === object.name
        && String(getValue(item, 'ObjectType')).toUpperCase() === object.type
      )) {
        const match = state.objects.find((item) =>
          String(getValue(item, 'ObjectName')) === object.name
          && String(getValue(item, 'ObjectType')).toUpperCase() === object.type
        );
        await selectObject(match);
      }
    } else if (projectCode !== state.selectedProject.code) {
      await selectProject(projectCode);
    }
  }

  function closeMobileMenu() {
    document.body.classList.remove('sidebar-open');
    el.menuButton.setAttribute('aria-expanded', 'false');
  }

  function bindEvents() {
    el.projectSelect.addEventListener('change', () => {
      hideStatus();
      if (el.projectSelect.value) selectProject(el.projectSelect.value);
      else clearExplorer(t('selectProjectFirst'));
    });

    el.environmentSelect.addEventListener('change', () => {
      // Production intentionally remains disabled until server-side
      // production-read authorization is implemented.
      el.environmentSelect.value = 'STAGE';
      showStatus(t('stageOnly'), 'info');
    });

    el.refreshButton.addEventListener('click', refreshCurrentView);
    el.schemaSearch.addEventListener('input', renderSchemas);
    el.objectSearch.addEventListener('input', renderObjects);
    el.objectTypeFilter.addEventListener('change', loadObjects);
    el.languageToggle.addEventListener('click', () => applyLanguage(state.language === 'en' ? 'fa' : 'en'));
    el.dismissStatus.addEventListener('click', hideStatus);

    el.menuButton.addEventListener('click', () => {
      const open = !document.body.classList.contains('sidebar-open');
      document.body.classList.toggle('sidebar-open', open);
      el.menuButton.setAttribute('aria-expanded', String(open));
    });

    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape') closeMobileMenu();
    });
    document.addEventListener('click', (event) => {
      if (!document.body.classList.contains('sidebar-open')) return;
      if (el.sidebar.contains(event.target) || el.menuButton.contains(event.target)) return;
      closeMobileMenu();
    });
  }

  async function initialize() {
    cacheElements();
    applyLanguage(loadSavedLanguage());
    bindEvents();
    await loadProjects();
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', initialize, { once: true });
  } else {
    initialize();
  }
})();
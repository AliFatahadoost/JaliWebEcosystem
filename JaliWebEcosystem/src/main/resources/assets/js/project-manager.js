/*
 * Jali Web Ecosystem — Project Manager
 * FILE 031
 *
 * API:
 * GET    /api/auth/me
 * GET    /api/projects
 * POST   /api/projects
 * DELETE /api/projects/{projectCode}
 *
 * Security:
 * - Same-origin requests with HttpOnly session cookie.
 * - No client-supplied SQL, JDBC URL, database name or filesystem path.
 * - API-provided values are inserted using textContent, never innerHTML.
 * - Administrator-only controls are hidden for developers.
 * - Server-side authorization remains authoritative.
 * - Archiving does not drop SQL Server databases.
 */

(function () {
    'use strict';

    const API = {
        session: '/api/auth/me',
        projects: '/api/projects',

        project: code =>
            `/api/projects/${encodeURIComponent(code)}`,

        database: code =>
            `/database?project=${encodeURIComponent(code)}`
    };

    // ============================================================
    // TRANSLATIONS
    // ============================================================

    const TEXT = {
        en: {
            skipToContent: 'Skip to content',
            ecosystem: 'Web Ecosystem',
            workspace: 'WORKSPACE',
            projectManager: 'Project Manager',
            databaseExplorer: 'Database Explorer',
            isolatedWorkspaces: 'Isolated workspaces',
            projectScopeDescription:
                'Each project has its own Stage and Production resources.',
            localAdministration: 'Local administration',
            workspaceManagement: 'WORKSPACE MANAGEMENT',

            pageDescription:
                'Create and manage isolated project workspaces, their Stage and Production environments, and their database resources.',

            refresh: 'Refresh',
            createProject: 'Create project',

            totalProjects: 'Total projects',
            visibleProjects: 'Projects visible to this account',
            activeProjects: 'Active projects',
            registeredWorkspaces: 'Registered workspaces',
            stageDatabases: 'Stage databases',
            stagePerProject: 'One Stage database per active project',
            productionDatabases: 'Production databases',
            productionPerProject: 'One Production database per active project',

            yourProjects: 'Your projects',
            projectsDescription:
                'Select a project to inspect its environments or open its Database Explorer.',

            searchProjects: 'Search projects…',

            project: 'PROJECT',
            projectCode: 'CODE',
            stage: 'STAGE',
            production: 'PRODUCTION',
            database: 'DATABASE',
            status: 'STATUS',
            actions: 'ACTIONS',

            loadingProjects: 'Loading projects…',
            noProjects: 'No projects found',
            noProjectsDescription:
                'Create your first project to start building with Jali.',

            stageEnvironment: 'Stage environment',
            stageDescription:
                'Development and testing resources are isolated from Production.',

            productionEnvironment: 'Production environment',
            productionDescription:
                'Production resources are separate and are not modified by project creation.',

            controlPlaneIsolation: 'Control-plane isolation',
            controlPlaneDescription:
                'JaliSystemDB is internal and is never listed as a project database here.',

            projectManagerFooter: 'Jali project management',
            projectScopedResources: 'Project-scoped resources',
            systemDatabaseHidden:
                'System database is hidden from project views',

            newWorkspace: 'NEW WORKSPACE',
            createProjectDescription:
                'Jali creates the project directories and its Stage and Production databases.',

            projectName: 'Project name',
            productionPort: 'Production port',
            stagePort: 'Stage port',
            productionContext: 'Production context',
            stageContext: 'Stage context',
            rootPage: 'Root page',

            projectCodePlaceholder: 'MYPROJECT',
            projectNamePlaceholder: 'My Project',

            projectCodeHint:
                '3–31 characters; start with a letter; use letters, numbers, and underscores.',

            rootPageHint:
                'The default project entry page. Letters, numbers, underscores, and hyphens only.',

            databaseCreationNotice:
                'Project creation creates two SQL Server databases. Ensure the configured SQL Server login has permission to create databases.',

            cancel: 'Cancel',
            archiveWorkspace: 'ARCHIVE WORKSPACE',
            archiveProject: 'Archive project',

            archiveProjectDescription:
                'The project will be removed from active project listings. Its SQL Server databases will not be dropped.',

            openDatabase: 'Open Database Explorer',
            archive: 'Archive',
            active: 'Active',
            archived: 'Archived',
            noDatabaseName: 'Database name unavailable',

            noProjectsAvailable:
                'No projects are available to this account.',

            projectsLoadFailed: 'Could not load projects.',

            sessionRequired:
                'Your session has expired. Sign in again and reload this page.',

            administratorRequired:
                'Only the local administrator can create or archive projects.',

            projectCreated: 'Project {code} was created successfully.',

            projectArchived:
                'Project {code} was archived. Its SQL Server databases were retained.',

            projectCreateFailed: 'Project creation failed.',
            projectArchiveFailed: 'Project archiving failed.',

            projectCodeInvalid:
                'Enter a valid project code: 3–31 characters, beginning with a letter.',

            projectNameRequired: 'Enter a project name.',

            invalidPort:
                'Ports must be integers between 1 and 65535.',

            invalidContext:
                'Contexts must begin with / and must not contain query strings or fragments.',

            invalidRootPage: 'Enter a valid root page name.',

            projectCodeExists:
                'A project with this code or route already exists.',

            projectNotFound:
                'The project no longer exists or has already been archived.',

            forbidden:
                'You are not permitted to perform this operation.',

            serverUnavailable:
                'The project service or SQL Server is unavailable.',

            requestFailed: 'The request failed. Please try again.',

            creating: 'Creating…',
            archiving: 'Archiving…',

            confirmArchive:
                'Archive {code}? Its SQL Server databases will remain intact, but the project will be removed from active listings.',

            searchNoMatch: 'No projects match your search.',

            noProjectsForAccount:
                'No projects are currently assigned to this account.',

            port: 'Port',
            languageSwitch: 'Switch language to Persian',
            english: 'English',
            persian: 'فارسی',
            closeDialog: 'Close dialog'
        },

        fa: {
            skipToContent: 'رفتن به محتوای اصلی',
            ecosystem: 'زیست‌بوم وب',
            workspace: 'محیط کاری',
            projectManager: 'مدیریت پروژه',
            databaseExplorer: 'کاوشگر پایگاه داده',

            isolatedWorkspaces: 'فضاهای کاری مجزا',

            projectScopeDescription:
                'هر پروژه منابع آزمایشی و عملیاتی مستقل خود را دارد.',

            localAdministration: 'مدیریت محلی',
            workspaceManagement: 'مدیریت فضاهای کاری',

            pageDescription:
                'فضاهای کاری مستقل پروژه، محیط‌های آزمایشی و عملیاتی و منابع پایگاه داده آن‌ها را ایجاد و مدیریت کنید.',

            refresh: 'بازخوانی',
            createProject: 'ایجاد پروژه',

            totalProjects: 'مجموع پروژه‌ها',
            visibleProjects: 'پروژه‌های قابل مشاهده برای این حساب',
            activeProjects: 'پروژه‌های فعال',
            registeredWorkspaces: 'فضاهای کاری ثبت‌شده',
            stageDatabases: 'پایگاه‌های داده آزمایشی',
            stagePerProject:
                'یک پایگاه داده آزمایشی برای هر پروژه فعال',

            productionDatabases: 'پایگاه‌های داده عملیاتی',
            productionPerProject:
                'یک پایگاه داده عملیاتی برای هر پروژه فعال',

            yourProjects: 'پروژه‌های شما',

            projectsDescription:
                'برای بررسی محیط‌ها یا باز کردن کاوشگر پایگاه داده، یک پروژه انتخاب کنید.',

            searchProjects: 'جستجوی پروژه‌ها…',

            project: 'پروژه',
            projectCode: 'کد',
            stage: 'آزمایشی',
            production: 'عملیاتی',
            database: 'پایگاه داده',
            status: 'وضعیت',
            actions: 'عملیات',

            loadingProjects: 'در حال بارگذاری پروژه‌ها…',
            noProjects: 'پروژه‌ای یافت نشد',

            noProjectsDescription:
                'برای شروع کار با جالی، نخستین پروژه خود را ایجاد کنید.',

            stageEnvironment: 'محیط آزمایشی',
            stageDescription:
                'منابع توسعه و آزمایش از محیط عملیاتی جدا هستند.',

            productionEnvironment: 'محیط عملیاتی',
            productionDescription:
                'منابع عملیاتی جدا هستند و با ایجاد پروژه تغییر نمی‌کنند.',

            controlPlaneIsolation: 'جداسازی صفحه کنترل',

            controlPlaneDescription:
                'پایگاه داده JaliSystemDB داخلی است و هرگز به‌عنوان پایگاه داده پروژه نمایش داده نمی‌شود.',

            projectManagerFooter: 'مدیریت پروژه جالی',
            projectScopedResources: 'منابع محدود به پروژه',
            systemDatabaseHidden:
                'پایگاه داده سیستمی در نمای پروژه پنهان است',

            newWorkspace: 'فضای کاری جدید',

            createProjectDescription:
                'جالی پوشه‌های پروژه و پایگاه‌های داده آزمایشی و عملیاتی آن را ایجاد می‌کند.',

            projectName: 'نام پروژه',
            productionPort: 'درگاه عملیاتی',
            stagePort: 'درگاه آزمایشی',
            productionContext: 'مسیر عملیاتی',
            stageContext: 'مسیر آزمایشی',
            rootPage: 'صفحه ورودی',

            projectCodePlaceholder: 'MYPROJECT',
            projectNamePlaceholder: 'پروژه من',

            projectCodeHint:
                '۳ تا ۳۱ نویسه؛ شروع با حرف؛ فقط حروف، اعداد و زیرخط.',

            rootPageHint:
                'صفحه ورودی پیش‌فرض پروژه. فقط حروف، اعداد، زیرخط و خط تیره.',

            databaseCreationNotice:
                'ایجاد پروژه دو پایگاه داده SQL Server ایجاد می‌کند. حساب SQL Server باید مجوز ایجاد پایگاه داده داشته باشد.',

            cancel: 'انصراف',
            archiveWorkspace: 'بایگانی فضای کاری',
            archiveProject: 'بایگانی پروژه',

            archiveProjectDescription:
                'پروژه از فهرست پروژه‌های فعال حذف می‌شود. پایگاه‌های داده SQL Server آن حذف نخواهند شد.',

            openDatabase: 'باز کردن کاوشگر پایگاه داده',
            archive: 'بایگانی',
            active: 'فعال',
            archived: 'بایگانی‌شده',
            noDatabaseName: 'نام پایگاه داده در دسترس نیست',

            noProjectsAvailable:
                'هیچ پروژه‌ای برای این حساب در دسترس نیست.',

            projectsLoadFailed:
                'بارگذاری پروژه‌ها انجام نشد.',

            sessionRequired:
                'نشست شما منقضی شده است. دوباره وارد شوید و صفحه را بارگذاری کنید.',

            administratorRequired:
                'فقط مدیر اصلی محلی می‌تواند پروژه ایجاد یا بایگانی کند.',

            projectCreated:
                'پروژه {code} با موفقیت ایجاد شد.',

            projectArchived:
                'پروژه {code} بایگانی شد. پایگاه‌های داده SQL Server آن حفظ شدند.',

            projectCreateFailed:
                'ایجاد پروژه ناموفق بود.',

            projectArchiveFailed:
                'بایگانی پروژه ناموفق بود.',

            projectCodeInvalid:
                'کد معتبر وارد کنید: ۳ تا ۳۱ نویسه و شروع با حرف.',

            projectNameRequired:
                'نام پروژه را وارد کنید.',

            invalidPort:
                'درگاه‌ها باید عدد صحیح بین ۱ تا ۶۵۵۳۵ باشند.',

            invalidContext:
                'مسیر باید با / شروع شود و شامل query string یا fragment نباشد.',

            invalidRootPage:
                'نام صفحه ورودی معتبر وارد کنید.',

            projectCodeExists:
                'پروژه‌ای با این کد یا مسیر از قبل وجود دارد.',

            projectNotFound:
                'پروژه دیگر وجود ندارد یا قبلاً بایگانی شده است.',

            forbidden:
                'اجازه انجام این عملیات را ندارید.',

            serverUnavailable:
                'سرویس پروژه یا SQL Server در دسترس نیست.',

            requestFailed:
                'درخواست ناموفق بود. دوباره تلاش کنید.',

            creating: 'در حال ایجاد…',
            archiving: 'در حال بایگانی…',

            confirmArchive:
                'پروژه {code} بایگانی شود؟ پایگاه‌های داده SQL Server آن باقی می‌مانند، اما پروژه از فهرست فعال حذف می‌شود.',

            searchNoMatch:
                'پروژه‌ای با جستجوی شما مطابقت ندارد.',

            noProjectsForAccount:
                'در حال حاضر پروژه‌ای به این حساب اختصاص داده نشده است.',

            port: 'درگاه',
            languageSwitch: 'تغییر زبان به انگلیسی',
            english: 'English',
            persian: 'فارسی',
            closeDialog: 'بستن پنجره'
        }
    };

    // ============================================================
    // STATE
    // ============================================================

    const state = {
        language: 'en',
        user: null,
        isAdministrator: false,
        projects: [],
        filteredProjects: [],
        pendingArchiveCode: null,
        loading: false,
        saving: false,
        archiving: false,
        statusTimer: null,
        productionContextTouched: false,
        stageContextTouched: false
    };

    const el = {};

    // ============================================================
    // ELEMENT CACHE
    // ============================================================

    function cacheElements() {
        const ids = [
            'sidebar',
            'menuButton',
            'languageToggle',
            'refreshButton',
            'openCreateDialog',
            'emptyCreateButton',

            'createProjectDialog',
            'createProjectForm',
            'closeCreateDialog',
            'cancelCreateProject',
            'submitCreateProject',

            'projectCode',
            'projectName',
            'productionPort',
            'stagePort',
            'productionContext',
            'stageContext',
            'rootPage',

            'archiveProjectDialog',
            'closeArchiveDialog',
            'cancelArchiveProject',
            'confirmArchiveProject',
            'archiveProjectMessage',

            'projectSearch',
            'projectTableBody',
            'projectsEmptyState',

            'statusBanner',
            'statusMessage',
            'dismissStatus',

            'totalProjectCount',
            'activeProjectCount',
            'stageDatabaseCount',
            'productionDatabaseCount',
            'projectListCount'
        ];

        ids.forEach(id => {
            el[id] = document.getElementById(id);
        });

        el.projectTableWrap =
            document.querySelector('.project-table-wrap');
    }

    // ============================================================
    // LANGUAGE
    // ============================================================

    function t(key) {
        return TEXT[state.language][key] || TEXT.en[key] || key;
    }

    function format(key, values = {}) {
        let message = t(key);

        Object.entries(values).forEach(([name, value]) => {
            message = message.replaceAll(
                `{${name}}`,
                String(value)
            );
        });

        return message;
    }

    function loadLanguage() {
        try {
            return localStorage.getItem(
                'jali.projectManager.language'
            ) === 'fa' ? 'fa' : 'en';
        } catch (_) {
            return 'en';
        }
    }

    function applyLanguage(language) {
        state.language = language === 'fa' ? 'fa' : 'en';

        const rtl = state.language === 'fa';

        document.documentElement.lang = state.language;
        document.documentElement.dir = rtl ? 'rtl' : 'ltr';

        document.title = `${t('projectManager')} · Jali`;

        document.querySelectorAll('[data-i18n]').forEach(node => {
            const key = node.dataset.i18n;

            if (TEXT[state.language][key]) {
                node.textContent = t(key);
            }
        });

        document.querySelectorAll(
            '[data-i18n-placeholder]'
        ).forEach(node => {
            const key = node.dataset.i18nPlaceholder;

            if (TEXT[state.language][key]) {
                node.setAttribute('placeholder', t(key));
            }
        });

        el.languageToggle.textContent =
            rtl ? t('english') : t('persian');

        el.languageToggle.setAttribute(
            'aria-label',
            t('languageSwitch')
        );

        el.menuButton.setAttribute(
            'aria-label',
            rtl ? 'باز و بسته کردن پیمایش' : 'Toggle navigation'
        );

        el.dismissStatus.setAttribute(
            'aria-label',
            rtl ? 'بستن پیام' : 'Dismiss message'
        );

        el.closeCreateDialog.setAttribute(
            'aria-label',
            t('closeDialog')
        );

        el.closeArchiveDialog.setAttribute(
            'aria-label',
            t('closeDialog')
        );

        try {
            localStorage.setItem(
                'jali.projectManager.language',
                state.language
            );
        } catch (_) {
            // Language preference storage is optional.
        }

        renderProjects();
    }

    // ============================================================
    // API CLIENT
    // ============================================================

    class ApiError extends Error {
        constructor(status, payload) {
            super(
                payload?.message ||
                payload?.error ||
                t('requestFailed')
            );

            this.status = status;
            this.code = payload?.error || '';
            this.payload = payload;
        }
    }

    async function requestJson(url, options = {}) {
        const {
            headers: extraHeaders = {},
            ...fetchOptions
        } = options;

        const response = await fetch(url, {
            credentials: 'same-origin',
            cache: 'no-store',
            ...fetchOptions,

            headers: {
                Accept: 'application/json',

                ...(fetchOptions.body
                    ? { 'Content-Type': 'application/json' }
                    : {}),

                ...extraHeaders
            }
        });

        let payload = {};

        try {
            payload = await response.json();
        } catch (_) {
            // Non-JSON response.
        }

        if (!response.ok || payload.success === false) {
            throw new ApiError(response.status, payload);
        }

        return payload;
    }

    function errorMessage(error, fallbackKey) {
        if (error instanceof ApiError) {
            if (error.status === 401) {
                return t('sessionRequired');
            }

            if (error.status === 403) {
                return t('forbidden');
            }

            if (error.status === 404) {
                return t('projectNotFound');
            }

            if (error.status === 409) {
                return t('projectCodeExists');
            }

            if (error.status === 503) {
                return t('serverUnavailable');
            }

            switch (error.code) {
                case 'project_not_found':
                    return t('projectNotFound');

                case 'invalid_project_definition':
                    return error.payload.message || t('requestFailed');

                case 'system_database_unavailable':
                case 'project_listing_failed':
                case 'project_unavailable':
                    return t('serverUnavailable');

                default:
                    if (error.payload.message) {
                        return error.payload.message;
                    }
            }
        }

        return t(fallbackKey || 'requestFailed');
    }

    // ============================================================
    // STATUS MESSAGES
    // ============================================================

    function showStatus(
        message,
        kind = 'info',
        persistent = false
    ) {
        clearTimeout(state.statusTimer);

        el.statusBanner.hidden = false;
        el.statusBanner.dataset.kind = kind;

        // Never interpret API messages as HTML.
        el.statusMessage.textContent = message;

        if (!persistent) {
            state.statusTimer = setTimeout(() => {
                el.statusBanner.hidden = true;
            }, 8500);
        }
    }

    function hideStatus() {
        clearTimeout(state.statusTimer);

        el.statusBanner.hidden = true;
        el.statusMessage.textContent = '';
    }

    // ============================================================
    // PROJECT NORMALIZATION
    // ============================================================

    function normalizeProject(value) {
        const read = (...names) => {
            for (const name of names) {
                if (
                    Object.prototype.hasOwnProperty.call(
                        value,
                        name
                    )
                ) {
                    return value[name];
                }

                const key = Object.keys(value).find(
                    candidate =>
                        candidate.toLowerCase() === name.toLowerCase()
                );

                if (key) {
                    return value[key];
                }
            }

            return undefined;
        };

        return {
            projectId: read('projectId'),

            code: String(
                read('code') ?? ''
            ).trim().toUpperCase(),

            name: String(
                read('name') ?? ''
            ).trim(),

            prodPort: Number(read('prodPort')),
            stagePort: Number(read('stagePort')),

            prodContext: String(
                read('prodContext') ?? ''
            ),

            stageContext: String(
                read('stageContext') ?? ''
            ),

            rootPage: String(
                read('rootPage') ?? 'Home'
            ),

            databaseName: String(
                read('databaseName') ?? ''
            ),

            active: read('active') !== false,

            createdAt: read('createdAt') ?? null
        };
    }

    // ============================================================
    // CURRENT USER
    // ============================================================

    async function loadCurrentUser() {
        const payload = await requestJson(API.session);

        state.user = payload.user || null;

        state.isAdministrator = Boolean(
            state.user?.administrator
        );

        // UX only. Server-side authorization is authoritative.
        el.openCreateDialog.hidden = !state.isAdministrator;
        el.emptyCreateButton.hidden = !state.isAdministrator;

        return state.user;
    }

    // ============================================================
    // PROJECT LOADING
    // ============================================================

    async function loadProjects() {
        if (state.loading) {
            return;
        }

        state.loading = true;

        el.refreshButton.disabled = true;

        el.refreshButton.setAttribute(
            'aria-busy',
            'true'
        );

        el.projectTableBody.replaceChildren(
            makeMessageRow(t('loadingProjects'))
        );

        el.projectsEmptyState.hidden = true;

        try {
            if (!state.user) {
                await loadCurrentUser();
            }

            const payload = await requestJson(API.projects);

            const projects = Array.isArray(payload.projects)
                ? payload.projects
                : [];

            state.projects = projects
                .map(normalizeProject)
                .filter(project =>
                    project.code && project.active
                );

            hideStatus();
            renderProjects();

        } catch (error) {
            state.projects = [];

            renderProjects();

            showStatus(
                errorMessage(error, 'projectsLoadFailed'),
                'error',
                true
            );

            if (
                error instanceof ApiError &&
                error.status === 401
            ) {
                state.isAdministrator = false;
                el.openCreateDialog.hidden = true;
                el.emptyCreateButton.hidden = true;
            }

        } finally {
            state.loading = false;

            el.refreshButton.disabled = false;
            el.refreshButton.removeAttribute('aria-busy');
        }
    }

    // ============================================================
    // TABLE ELEMENT HELPERS
    // ============================================================

    function makeMessageRow(message) {
        const row = document.createElement('tr');
        row.className = 'table-empty-row';

        const cell = document.createElement('td');
        cell.colSpan = 7;
        cell.textContent = message;

        row.append(cell);

        return row;
    }

    function makeCell(className, text) {
        const cell = document.createElement('td');

        if (className) {
            cell.className = className;
        }

        cell.textContent =
            text == null ? '—' : String(text);

        return cell;
    }

    function makeEnvironmentCell(context, port) {
        const cell = document.createElement('td');

        const contextNode = document.createElement('span');
        contextNode.className = 'project-context';
        contextNode.textContent = context || '—';
        contextNode.title = context || '';

        const portNode = document.createElement('div');
        portNode.className = 'project-name-copy';

        const detail = document.createElement('span');

        detail.textContent =
            Number.isFinite(port) && port > 0
                ? `${t('port')}: ${port}`
                : '';

        portNode.append(detail);
        cell.append(contextNode, portNode);

        return cell;
    }

    function makeDatabaseCell(project) {
        const cell = document.createElement('td');

        const wrapper = document.createElement('div');
        wrapper.className = 'project-name-copy';

        const production = document.createElement('strong');
        production.className = 'project-database';

        production.textContent =
            project.databaseName || t('noDatabaseName');

        const stage = document.createElement('span');
        stage.className = 'project-database';

        stage.textContent = project.databaseName
            ? `stage_${project.databaseName}`
            : '';

        wrapper.append(production, stage);
        cell.append(wrapper);

        return cell;
    }

    function makeProjectCell(project) {
        const cell = document.createElement('td');

        const wrapper = document.createElement('div');
        wrapper.className = 'project-name-cell';

        const avatar = document.createElement('span');
        avatar.className = 'project-avatar';
        avatar.setAttribute('aria-hidden', 'true');

        avatar.textContent =
            (project.name || project.code)
                .slice(0, 1)
                .toUpperCase();

        const copy = document.createElement('span');
        copy.className = 'project-name-copy';

        const name = document.createElement('strong');
        name.textContent = project.name || project.code;

        const created = document.createElement('span');

        created.textContent = project.createdAt
            ? formatDate(project.createdAt)
            : '';

        copy.append(name, created);
        wrapper.append(avatar, copy);
        cell.append(wrapper);

        return cell;
    }

    function makeActionsCell(project) {
        const cell = document.createElement('td');

        const wrapper = document.createElement('div');
        wrapper.className = 'row-actions';

        const open = document.createElement('a');

        open.className = 'row-action';
        open.href = API.database(project.code);
        open.textContent = t('openDatabase');

        open.setAttribute(
            'aria-label',
            `${t('openDatabase')}: ${project.code}`
        );

        wrapper.append(open);

        if (state.isAdministrator) {
            const archive = document.createElement('button');

            archive.type = 'button';
            archive.className = 'row-action is-danger';
            archive.textContent = t('archive');

            archive.dataset.action = 'archive';
            archive.dataset.projectCode = project.code;

            archive.setAttribute(
                'aria-label',
                `${t('archive')}: ${project.code}`
            );

            wrapper.append(archive);
        }

        cell.append(wrapper);

        return cell;
    }

    // ============================================================
    // PROJECT TABLE RENDERING
    // ============================================================

    function renderProjects() {
        const query = el.projectSearch.value
            .trim()
            .toLocaleLowerCase();

        state.filteredProjects = state.projects.filter(project => {
            const searchable = [
                project.code,
                project.name,
                project.databaseName,
                project.prodContext,
                project.stageContext
            ].join(' ').toLocaleLowerCase();

            return searchable.includes(query);
        });

        const total = state.projects.length;

        const active = state.projects.filter(
            project => project.active
        ).length;

        const withStage = state.projects.filter(
            project => project.databaseName
        ).length;

        const withProduction = withStage;

        el.totalProjectCount.textContent = String(total);
        el.activeProjectCount.textContent = String(active);

        el.stageDatabaseCount.textContent =
            String(withStage);

        el.productionDatabaseCount.textContent =
            String(withProduction);

        el.projectListCount.textContent =
            String(state.filteredProjects.length);

        el.projectTableBody.replaceChildren();

        if (state.filteredProjects.length) {
            const fragment = document.createDocumentFragment();

            state.filteredProjects.forEach(project => {
                const row = document.createElement('tr');

                row.dataset.projectCode = project.code;

                row.append(
                    makeProjectCell(project),
                    makeCell('project-code', project.code),
                    makeEnvironmentCell(
                        project.stageContext,
                        project.stagePort
                    ),
                    makeEnvironmentCell(
                        project.prodContext,
                        project.prodPort
                    ),
                    makeDatabaseCell(project)
                );

                const statusCell = document.createElement('td');

                const status = document.createElement('span');
                status.className = 'status-chip';

                status.textContent =
                    project.active ? t('active') : t('archived');

                statusCell.append(status);

                row.append(
                    statusCell,
                    makeActionsCell(project)
                );

                fragment.append(row);
            });

            el.projectTableBody.append(fragment);

            el.projectTableWrap.hidden = false;
            el.projectsEmptyState.hidden = true;

        } else {
            el.projectTableWrap.hidden = true;
            el.projectsEmptyState.hidden = false;

            const title =
                el.projectsEmptyState.querySelector('strong');

            const description =
                el.projectsEmptyState.querySelector('p');

            title.textContent = t('noProjects');

            description.textContent = query
                ? t('searchNoMatch')
                : (
                    state.projects.length
                        ? t('noProjectsForAccount')
                        : t('noProjectsDescription')
                );

            el.emptyCreateButton.hidden =
                !state.isAdministrator;
        }
    }

    function formatDate(value) {
        if (!value) {
            return '';
        }

        let normalized = String(value);

        // SQL DATETIME2 strings may not contain a timezone.
        if (
            /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}/.test(normalized)
        ) {
            normalized = normalized.replace(' ', 'T');
        }

        const date = new Date(normalized);

        if (Number.isNaN(date.getTime())) {
            return '';
        }

        return new Intl.DateTimeFormat(
            state.language === 'fa' ? 'fa-IR' : 'en-GB',
            { dateStyle: 'medium' }
        ).format(date);
    }

    // ============================================================
    // CREATE PROJECT DIALOG
    // ============================================================

    function openCreateDialog() {
        if (!state.isAdministrator) {
            showStatus(
                t('administratorRequired'),
                'warning'
            );
            return;
        }

        resetCreateForm();

        if (
            typeof el.createProjectDialog.showModal === 'function'
        ) {
            el.createProjectDialog.showModal();
        } else {
            el.createProjectDialog.setAttribute('open', '');
        }

        el.projectCode.focus();
    }

    function closeDialog(dialog) {
        if (typeof dialog.close === 'function') {
            dialog.close();
        } else {
            dialog.removeAttribute('open');
        }
    }

    function resetCreateForm() {
        el.createProjectForm.reset();

        state.productionContextTouched = false;
        state.stageContextTouched = false;

        el.productionContext.value = '/myproject/';
        el.stageContext.value = '/stage/myproject/';

        el.submitCreateProject.disabled = false;

        const label = el.submitCreateProject.querySelector(
            '[data-i18n="createProject"]'
        );

        if (label) {
            label.textContent = t('createProject');
        }
    }

    function updateSuggestedContexts() {
        const code = el.projectCode.value
            .trim()
            .toLowerCase();

        const slug =
            code.replace(/[^a-z0-9_-]/g, '') || 'myproject';

        if (!state.productionContextTouched) {
            el.productionContext.value = `/${slug}/`;
        }

        if (!state.stageContextTouched) {
            el.stageContext.value = `/stage/${slug}/`;
        }
    }

    // ============================================================
    // PROJECT FORM VALIDATION
    // ============================================================

    function validateProjectForm() {
        const code = el.projectCode.value
            .trim()
            .toUpperCase();

        const name = el.projectName.value.trim();

        const prodPort = Number(el.productionPort.value);
        const stagePort = Number(el.stagePort.value);

        const prodContext =
            el.productionContext.value.trim();

        const stageContext =
            el.stageContext.value.trim();

        const rootPage = el.rootPage.value.trim();

        const codePattern = /^[A-Z][A-Z0-9_]{2,30}$/;

        const rootPagePattern =
            /^[A-Za-z][A-Za-z0-9_-]{0,79}$/;

        const contextPattern =
            /^\/(?:[A-Za-z0-9._~_-]+\/)*$/;

        if (!codePattern.test(code)) {
            return {
                valid: false,
                key: 'projectCodeInvalid',
                field: el.projectCode
            };
        }

        if (!name) {
            return {
                valid: false,
                key: 'projectNameRequired',
                field: el.projectName
            };
        }

        if (
            !Number.isInteger(prodPort) ||
            !Number.isInteger(stagePort) ||
            prodPort < 1 ||
            prodPort > 65535 ||
            stagePort < 1 ||
            stagePort > 65535
        ) {
            return {
                valid: false,
                key: 'invalidPort',
                field: el.productionPort
            };
        }

        if (
            !contextPattern.test(prodContext) ||
            !contextPattern.test(stageContext) ||
            prodContext.includes('//') ||
            stageContext.includes('//')
        ) {
            return {
                valid: false,
                key: 'invalidContext',
                field: el.productionContext
            };
        }

        if (!stageContext.toLowerCase().startsWith('/stage/')) {
            return {
                valid: false,
                key: 'invalidContext',
                field: el.stageContext
            };
        }

        if (!rootPagePattern.test(rootPage)) {
            return {
                valid: false,
                key: 'invalidRootPage',
                field: el.rootPage
            };
        }

        return {
            valid: true,

            data: {
                code,
                name,
                prodPort,
                stagePort,
                prodContext,
                stageContext,
                rootPage
            }
        };
    }

    // ============================================================
    // CREATE PROJECT API
    // ============================================================

    async function submitCreateProject(event) {
        event.preventDefault();

        hideStatus();

        if (!state.isAdministrator) {
            showStatus(
                t('administratorRequired'),
                'warning'
            );
            return;
        }

        const validation = validateProjectForm();

        if (!validation.valid) {
            showStatus(
                t(validation.key),
                'warning'
            );

            validation.field?.focus();
            return;
        }

        state.saving = true;

        el.submitCreateProject.disabled = true;

        const label = el.submitCreateProject.querySelector(
            '[data-i18n="createProject"]'
        );

        if (label) {
            label.textContent = t('creating');
        }

        try {
            const payload = await requestJson(
                API.projects,
                {
                    method: 'POST',

                    body: JSON.stringify(
                        validation.data
                    ),

                    headers: {
                        'X-Requested-With': 'XMLHttpRequest'
                    }
                }
            );

            const project = payload.project
                ? normalizeProject(payload.project)
                : null;

            closeDialog(el.createProjectDialog);

            if (project?.code) {
                const existing = state.projects.findIndex(
                    item => item.code === project.code
                );

                if (existing >= 0) {
                    state.projects[existing] = project;
                } else {
                    state.projects.push(project);
                }
            }

            el.projectSearch.value = '';

            renderProjects();

            showStatus(
                format('projectCreated', {
                    code: validation.data.code
                }),
                'success',
                true
            );

            // Reload the authoritative project registry.
            await loadProjects();

            showStatus(
                format('projectCreated', {
                    code: validation.data.code
                }),
                'success',
                true
            );

        } catch (error) {
            showStatus(
                errorMessage(error, 'projectCreateFailed'),
                'error',
                true
            );

        } finally {
            state.saving = false;

            el.submitCreateProject.disabled = false;

            if (label) {
                label.textContent = t('createProject');
            }
        }
    }

    // ============================================================
    // ARCHIVE PROJECT DIALOG
    // ============================================================

    function openArchiveDialog(projectCode) {
        if (!state.isAdministrator) {
            showStatus(
                t('administratorRequired'),
                'warning'
            );
            return;
        }

        const project = state.projects.find(
            item => item.code === projectCode
        );

        if (!project) {
            return;
        }

        state.pendingArchiveCode = project.code;

        el.archiveProjectMessage.textContent =
            format('confirmArchive', {
                code: project.code
            });

        el.confirmArchiveProject.disabled = false;

        el.confirmArchiveProject.textContent =
            t('archiveProject');

        if (
            typeof el.archiveProjectDialog.showModal === 'function'
        ) {
            el.archiveProjectDialog.showModal();
        } else {
            el.archiveProjectDialog.setAttribute('open', '');
        }
    }

    // ============================================================
    // ARCHIVE PROJECT API
    // ============================================================

    async function confirmArchive() {
        const code = state.pendingArchiveCode;

        if (!code || state.archiving) {
            return;
        }

        if (!state.isAdministrator) {
            showStatus(
                t('administratorRequired'),
                'warning'
            );
            return;
        }

        state.archiving = true;

        el.confirmArchiveProject.disabled = true;

        el.confirmArchiveProject.textContent =
            t('archiving');

        try {
            await requestJson(
                API.project(code),
                {
                    method: 'DELETE',

                    headers: {
                        'X-Requested-With': 'XMLHttpRequest'
                    }
                }
            );

            closeDialog(el.archiveProjectDialog);

            state.pendingArchiveCode = null;

            state.projects = state.projects.filter(
                project => project.code !== code
            );

            renderProjects();

            showStatus(
                format('projectArchived', { code }),
                'success',
                true
            );

            await loadProjects();

            showStatus(
                format('projectArchived', { code }),
                'success',
                true
            );

        } catch (error) {
            showStatus(
                errorMessage(error, 'projectArchiveFailed'),
                'error',
                true
            );

        } finally {
            state.archiving = false;

            el.confirmArchiveProject.disabled = false;

            el.confirmArchiveProject.textContent =
                t('archiveProject');
        }
    }

    // ============================================================
    // MOBILE NAVIGATION
    // ============================================================

    function closeMobileMenu() {
        document.body.classList.remove('sidebar-open');

        el.menuButton.setAttribute(
            'aria-expanded',
            'false'
        );
    }

    // ============================================================
    // EVENT BINDING
    // ============================================================

    function bindEvents() {
        el.refreshButton.addEventListener(
            'click',
            loadProjects
        );

        el.openCreateDialog.addEventListener(
            'click',
            openCreateDialog
        );

        el.emptyCreateButton.addEventListener(
            'click',
            openCreateDialog
        );

        el.createProjectForm.addEventListener(
            'submit',
            submitCreateProject
        );

        el.closeCreateDialog.addEventListener(
            'click',
            () => closeDialog(el.createProjectDialog)
        );

        el.cancelCreateProject.addEventListener(
            'click',
            () => closeDialog(el.createProjectDialog)
        );

        el.closeArchiveDialog.addEventListener(
            'click',
            () => closeDialog(el.archiveProjectDialog)
        );

        el.cancelArchiveProject.addEventListener(
            'click',
            () => {
                state.pendingArchiveCode = null;
                closeDialog(el.archiveProjectDialog);
            }
        );

        el.confirmArchiveProject.addEventListener(
            'click',
            confirmArchive
        );

        el.dismissStatus.addEventListener(
            'click',
            hideStatus
        );

        el.projectSearch.addEventListener(
            'input',
            renderProjects
        );

        // Event delegation for dynamically generated archive buttons.
        el.projectTableBody.addEventListener(
            'click',
            event => {
                const button = event.target.closest(
                    'button[data-action="archive"]'
                );

                if (
                    !button ||
                    !el.projectTableBody.contains(button)
                ) {
                    return;
                }

                openArchiveDialog(
                    button.dataset.projectCode
                );
            }
        );

        el.languageToggle.addEventListener(
            'click',
            () => {
                applyLanguage(
                    state.language === 'en' ? 'fa' : 'en'
                );
            }
        );

        el.menuButton.addEventListener(
            'click',
            () => {
                const open =
                    !document.body.classList.contains(
                        'sidebar-open'
                    );

                document.body.classList.toggle(
                    'sidebar-open',
                    open
                );

                el.menuButton.setAttribute(
                    'aria-expanded',
                    String(open)
                );
            }
        );

        document.addEventListener(
            'keydown',
            event => {
                if (event.key === 'Escape') {
                    closeMobileMenu();
                }
            }
        );

        document.addEventListener(
            'click',
            event => {
                if (
                    !document.body.classList.contains(
                        'sidebar-open'
                    )
                ) {
                    return;
                }

                if (
                    el.sidebar.contains(event.target) ||
                    el.menuButton.contains(event.target)
                ) {
                    return;
                }

                closeMobileMenu();
            }
        );

        // Automatically suggest route contexts from the project code.
        el.projectCode.addEventListener(
            'input',
            updateSuggestedContexts
        );

        el.productionContext.addEventListener(
            'input',
            () => {
                state.productionContextTouched = true;
            }
        );

        el.stageContext.addEventListener(
            'input',
            () => {
                state.stageContextTouched = true;
            }
        );

        // Clicking the dialog backdrop closes the dialog.
        el.createProjectDialog.addEventListener(
            'click',
            event => {
                if (event.target === el.createProjectDialog) {
                    closeDialog(el.createProjectDialog);
                }
            }
        );

        el.archiveProjectDialog.addEventListener(
            'click',
            event => {
                if (event.target === el.archiveProjectDialog) {
                    state.pendingArchiveCode = null;
                    closeDialog(el.archiveProjectDialog);
                }
            }
        );
    }

    // ============================================================
    // INITIALIZATION
    // ============================================================

    async function initialize() {
        cacheElements();

        applyLanguage(loadLanguage());

        bindEvents();

        await loadProjects();
    }

    if (document.readyState === 'loading') {
        document.addEventListener(
            'DOMContentLoaded',
            initialize,
            { once: true }
        );
    } else {
        initialize();
    }

})();
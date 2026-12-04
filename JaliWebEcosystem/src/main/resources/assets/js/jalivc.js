/*
 * Jali Web Ecosystem — JaliVC frontend
 * FILE 037
 *
 * Connects jalivc.html to the existing VersionControl and DependencyGraph APIs.
 *
 * Security:
 * - Same-origin requests with the HttpOnly session cookie.
 * - No SQL, JDBC URL, database name, or filesystem path is accepted from UI.
 * - Server remains authoritative for authentication and project permissions.
 * - All API-provided strings are rendered with textContent / DOM nodes.
 * - Source files are displayed as text, never interpreted as HTML.
 */
(function () {
    'use strict';

    const API = Object.freeze({
        projects: '/api/projects',
        artifacts: (project) =>
            `/api/projects/${encodeURIComponent(project)}/vc/artifacts`,
        versions: (project, kind, name) =>
            `/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions`,
        version: (project, kind, name, version) =>
            `/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions/${encodeURIComponent(version)}`,
        files: (project, kind, name, version) =>
            `/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions/${encodeURIComponent(version)}/files`,
        file: (project, kind, name, version, path) =>
            `/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/versions/${encodeURIComponent(version)}/file?path=${encodeURIComponent(path)}`,
        commit: (project, kind, name) =>
            `/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/commit`,
        activate: (project, kind, name) =>
            `/api/projects/${encodeURIComponent(project)}/vc/artifacts/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/activate`,
        dependencies: (project) =>
            `/api/projects/${encodeURIComponent(project)}/dependencies`,
        acknowledge: (project) =>
            `/api/projects/${encodeURIComponent(project)}/dependencies/acknowledge`
    });

    const KIND_LABELS = {
        page: 'pages',
        component: 'components',
        table: 'tables',
        procedure: 'procedures',
        view: 'views',
        'ws.easy': 'easyWebServices',
        'ws.java': 'javaModules'
    };

    const KIND_ICONS = {
        page: '▤',
        component: '◇',
        table: '▦',
        procedure: 'ƒ',
        view: '◫',
        'ws.easy': '⇄',
        'ws.java': 'J'
    };

    const TEXT = {
        en: {
            skipToContent: 'Skip to content',
            ecosystem: 'Web Ecosystem',
            workspace: 'WORKSPACE',
            projectManager: 'Project Manager',
            databaseExplorer: 'Database Explorer',
            versionControl: 'JaliVC',
            immutableHistory: 'Immutable artifact history',
            filesystemSourceOfTruth: 'Version files are stored in the project filesystem.',
            projectScopedVersionControl: 'Project-scoped version control',
            artifactManagement: 'ARTIFACT MANAGEMENT',
            pageDescription: 'Browse project artifacts, inspect immutable versions, review dependencies and activate a selected Stage version.',
            refresh: 'Refresh',
            newCommit: 'New commit',
            project: 'Project',
            artifactType: 'Artifact type',
            allTypes: 'All types',
            pages: 'Pages',
            components: 'Components',
            tables: 'Tables',
            procedures: 'Procedures',
            views: 'Views',
            easyWebServices: 'Easy Web Services',
            javaModules: 'Java Modules',
            searchArtifacts: 'Search artifacts…',
            artifacts: 'Artifacts',
            inSelectedProject: 'In selected project',
            versions: 'Versions',
            selectedArtifactHistory: 'Selected artifact history',
            activeVersion: 'Active version',
            stagePointer: 'Stage ACTIVE pointer',
            dependencies: 'Dependencies',
            dependencyHealth: 'Current dependency health',
            projectArtifacts: 'Project artifacts',
            artifactRepository: 'Artifact repository',
            noArtifacts: 'No artifacts loaded',
            selectProjectToBrowseArtifacts: 'Select a project to browse its artifacts.',
            versionHistory: 'Version history',
            selectArtifact: 'Select an artifact',
            noVersionSelected: 'No version selected',
            selectArtifactForHistory: 'Select an artifact to view its immutable version history.',
            versionInspector: 'Version inspector',
            sourceAndMetadata: 'Source files and metadata',
            nothingSelected: 'Nothing selected',
            selectVersionToInspect: 'Choose a version to inspect its metadata and files.',
            selectedVersion: 'SELECTED VERSION',
            activateStageVersion: 'Activate in Stage',
            author: 'Author',
            created: 'Created',
            commitMessage: 'Commit message',
            purpose: 'Purpose',
            parentVersion: 'Parent version',
            declaredDependencies: 'Declared dependencies',
            versionFiles: 'Version files',
            noFiles: 'No files in this version.',
            closeSource: 'Close',
            dependencyOverview: 'Dependency overview',
            dependencyOverviewDescription: 'Version-pinned artifact relationships for the selected project.',
            refreshDependencies: 'Refresh dependencies',
            dependenciesNotLoaded: 'Dependencies not loaded',
            selectProjectForDependencies: 'Select a project to inspect artifact dependencies.',
            dependencyConflicts: 'Dependency conflicts',
            versionControlCommit: 'VERSION CONTROL',
            commitDialogDescription: 'Create a new immutable artifact version. Existing versions are never overwritten.',
            artifactName: 'Artifact name',
            artifactNamePlaceholder: 'Home',
            commitMessagePlaceholder: 'Describe what changed',
            purposePlaceholder: 'Explain why this artifact version exists',
            sourceFilePath: 'Source file path',
            sourceFilePathPlaceholder: 'index.html',
            sourcePathHint: 'Use a relative path inside the artifact. Parent-directory traversal is not allowed.',
            sourceContent: 'Source content',
            sourceContentPlaceholder: 'Paste UTF-8 source content here',
            dependenciesJson: 'Dependencies (JSON)',
            dependenciesJsonPlaceholder: '[]',
            dependenciesJsonHint: 'Optional array of {"kind":"page","name":"Header","version":"v.0.0.0.0.1"} objects.',
            immutableCommitNotice: 'Stage activation behavior',
            immutableCommitDescription: 'In the current ArtifactStore implementation, a successful commit creates a new immutable version and updates the Stage ACTIVE pointer. Production is not modified.',
            cancel: 'Cancel',
            createVersion: 'Create version',
            stageOnlyAction: 'STAGE ONLY',
            activateDialogDescription: 'This changes the artifact Stage ACTIVE pointer. Production is not modified.',
            confirmActivation: 'Confirm activation',
            loadingProjects: 'Loading projects…',
            chooseProject: 'Choose a project',
            noProjects: 'No projects available',
            loading: 'Loading…',
            retry: 'Retry',
            noArtifactsForFilter: 'No artifacts match the selected filters.',
            noVersions: 'No versions found for this artifact.',
            noDependencies: 'This project has no declared artifact dependencies.',
            noConflicts: 'No unresolved dependency conflicts.',
            selectArtifactToContinue: 'Select an artifact to continue.',
            selectVersionToContinue: 'Select a version to inspect.',
            artifactCount: 'artifact(s)',
            active: 'ACTIVE',
            historical: 'HISTORICAL',
            clean: 'CLEAN',
            dirty: 'DIRTY',
            blocked: 'BLOCKED',
            acknowledged: 'ACKNOWLEDGED',
            sourceKind: 'Source',
            targetKind: 'Dependency',
            pinnedVersion: 'Pinned version',
            observedVersion: 'Observed active version',
            reason: 'Reason',
            acknowledge: 'Acknowledge',
            acknowledgePrompt: 'Enter a justification of at least 10 characters for acknowledging this dependency change:',
            acknowledgeSuccess: 'Dependency mismatch acknowledged.',
            acknowledgeFailed: 'Could not acknowledge this dependency.',
            commitSuccess: 'New version {version} committed. The Stage ACTIVE pointer now references it.',
            activateSuccess: 'Version {version} is now active in Stage.',
            projectLoadFailed: 'Could not load accessible projects.',
            artifactLoadFailed: 'Could not load project artifacts.',
            versionLoadFailed: 'Could not load artifact version history.',
            versionDetailFailed: 'Could not load version metadata.',
            fileListFailed: 'Could not load version files.',
            fileReadFailed: 'Could not read the selected source file.',
            dependencyLoadFailed: 'Could not load the dependency graph.',
            commitFailed: 'Commit failed.',
            activationFailed: 'Activation failed.',
            sessionExpired: 'Your session has expired. Sign in again and reload JaliVC.',
            forbidden: 'You do not have permission to perform this operation.',
            notFound: 'The requested artifact, version, or file was not found.',
            conflict: 'The operation conflicts with the current artifact state.',
            requestFailed: 'The request failed. Please try again.',
            invalidCommit: 'Check the artifact name, message, purpose, source path, and dependency JSON.',
            invalidDependencies: 'Dependencies must be a valid JSON array of dependency objects.',
            fileTooLarge: 'The combined UTF-8 source content exceeds the 850 KiB API limit.',
            pathInvalid: 'Use a relative file path without empty, dot, or parent-directory segments.',
            nameInvalid: 'Artifact names must start with a letter and contain only letters, numbers, underscores, or hyphens.',
            version: 'Version',
            sourceFile: 'Source file',
            selectedProject: 'Selected project',
            dependencyCounts: 'Dependency health',
            totalDependencies: 'Dependencies',
            cleanCount: 'Clean',
            dirtyCount: 'Dirty',
            blockedCount: 'Blocked',
            acknowledgedCount: 'Acknowledged',
            noProject: 'Select a project',
            sourceFileUnavailable: 'Source file is unavailable.',
            currentActive: 'Current Stage version',
            confirmActivateText: 'Activate {version} for {name} in Stage? Production will not change.',
            acknowledgeUnavailable: 'Acknowledgement requires the server permission vc:acknowledge.',
            closeDialog: 'Close dialog',
            dismiss: 'Dismiss message',
            commitTooManyFiles: 'This form creates one source file per commit. The API supports up to 64 files.',
            commitFileRequired: 'A source file path and content are required.',
            unknownKind: 'Unknown artifact type',
            jalivcFooter: 'Jali Version Control',
            immutableFilesystemVersions: 'Immutable filesystem versions',
            stageActivationOnly: 'Stage activation only'
        },

        fa: {
            skipToContent: 'رفتن به محتوای اصلی',
            ecosystem: 'زیست‌بوم وب',
            workspace: 'محیط کاری',
            projectManager: 'مدیریت پروژه',
            databaseExplorer: 'کاوشگر پایگاه داده',
            versionControl: 'جالی وی‌سی',
            immutableHistory: 'تاریخچه تغییرناپذیر آثار',
            filesystemSourceOfTruth: 'فایل‌های نسخه در فایل‌سیستم پروژه ذخیره می‌شوند.',
            projectScopedVersionControl: 'کنترل نسخه در محدوده پروژه',
            artifactManagement: 'مدیریت آثار',
            pageDescription: 'آثار پروژه را مرور کنید، نسخه‌های تغییرناپذیر را بررسی کنید، وابستگی‌ها را ببینید و نسخه‌ای را در محیط آزمایشی فعال کنید.',
            refresh: 'بازخوانی',
            newCommit: 'ثبت نسخه جدید',
            project: 'پروژه',
            artifactType: 'نوع اثر',
            allTypes: 'همه انواع',
            pages: 'صفحه‌ها',
            components: 'اجزا',
            tables: 'جدول‌ها',
            procedures: 'رویه‌ها',
            views: 'نماها',
            easyWebServices: 'وب‌سرویس آسان',
            javaModules: 'ماژول‌های جاوا',
            searchArtifacts: 'جستجوی آثار…',
            artifacts: 'آثار',
            inSelectedProject: 'در پروژه انتخاب‌شده',
            versions: 'نسخه‌ها',
            selectedArtifactHistory: 'تاریخچه اثر انتخاب‌شده',
            activeVersion: 'نسخه فعال',
            stagePointer: 'اشاره‌گر فعال آزمایشی',
            dependencies: 'وابستگی‌ها',
            dependencyHealth: 'سلامت فعلی وابستگی‌ها',
            projectArtifacts: 'آثار پروژه',
            artifactRepository: 'مخزن آثار',
            noArtifacts: 'اثری بارگذاری نشده است',
            selectProjectToBrowseArtifacts: 'برای مرور آثار یک پروژه انتخاب کنید.',
            versionHistory: 'تاریخچه نسخه‌ها',
            selectArtifact: 'یک اثر انتخاب کنید',
            noVersionSelected: 'نسخه‌ای انتخاب نشده است',
            selectArtifactForHistory: 'برای مشاهده تاریخچه تغییرناپذیر، یک اثر انتخاب کنید.',
            versionInspector: 'بررسی نسخه',
            sourceAndMetadata: 'فایل‌های منبع و فراداده',
            nothingSelected: 'چیزی انتخاب نشده است',
            selectVersionToInspect: 'برای بررسی فراداده و فایل‌ها یک نسخه انتخاب کنید.',
            selectedVersion: 'نسخه انتخاب‌شده',
            activateStageVersion: 'فعال‌سازی در آزمایشی',
            author: 'نویسنده',
            created: 'زمان ایجاد',
            commitMessage: 'پیام ثبت نسخه',
            purpose: 'هدف',
            parentVersion: 'نسخه والد',
            declaredDependencies: 'وابستگی‌های اعلام‌شده',
            versionFiles: 'فایل‌های نسخه',
            noFiles: 'فایلی در این نسخه وجود ندارد.',
            closeSource: 'بستن',
            dependencyOverview: 'نمای کلی وابستگی‌ها',
            dependencyOverviewDescription: 'روابط نسخه‌محور آثار در پروژه انتخاب‌شده.',
            refreshDependencies: 'بازخوانی وابستگی‌ها',
            dependenciesNotLoaded: 'وابستگی‌ها بارگذاری نشده‌اند',
            selectProjectForDependencies: 'برای بررسی وابستگی‌ها یک پروژه انتخاب کنید.',
            dependencyConflicts: 'ناسازگاری‌های وابستگی',
            versionControlCommit: 'کنترل نسخه',
            commitDialogDescription: 'یک نسخه تغییرناپذیر جدید بسازید. نسخه‌های قبلی بازنویسی نمی‌شوند.',
            artifactName: 'نام اثر',
            artifactNamePlaceholder: 'Home',
            commitMessagePlaceholder: 'تغییرات را توضیح دهید',
            purposePlaceholder: 'توضیح دهید چرا این نسخه از اثر ایجاد شده است',
            sourceFilePath: 'مسیر فایل منبع',
            sourceFilePathPlaceholder: 'index.html',
            sourcePathHint: 'از مسیر نسبی درون اثر استفاده کنید. پیمایش به پوشه والد مجاز نیست.',
            sourceContent: 'محتوای منبع',
            sourceContentPlaceholder: 'محتوای UTF-8 را اینجا قرار دهید',
            dependenciesJson: 'وابستگی‌ها (JSON)',
            dependenciesJsonPlaceholder: '[]',
            dependenciesJsonHint: 'آرایه اختیاری از اشیای وابستگی شامل kind، name و version.',
            immutableCommitNotice: 'رفتار فعال‌سازی محیط آزمایشی',
            immutableCommitDescription: 'در پیاده‌سازی فعلی ArtifactStore، ثبت موفق نسخه جدید ایجاد کرده و اشاره‌گر ACTIVE محیط آزمایشی را به آن منتقل می‌کند. محیط عملیاتی تغییر نمی‌کند.',
            cancel: 'انصراف',
            createVersion: 'ایجاد نسخه',
            stageOnlyAction: 'فقط محیط آزمایشی',
            activateDialogDescription: 'این عملیات اشاره‌گر ACTIVE اثر در محیط آزمایشی را تغییر می‌دهد. محیط عملیاتی تغییر نمی‌کند.',
            confirmActivation: 'تأیید فعال‌سازی',
            loadingProjects: 'در حال بارگذاری پروژه‌ها…',
            chooseProject: 'انتخاب پروژه',
            noProjects: 'پروژه‌ای در دسترس نیست',
            loading: 'در حال بارگذاری…',
            retry: 'تلاش دوباره',
            noArtifactsForFilter: 'اثری با فیلترهای انتخاب‌شده مطابقت ندارد.',
            noVersions: 'نسخه‌ای برای این اثر پیدا نشد.',
            noDependencies: 'این پروژه وابستگی ثبت‌شده‌ای ندارد.',
            noConflicts: 'ناسازگاری حل‌نشده‌ای وجود ندارد.',
            selectArtifactToContinue: 'برای ادامه یک اثر انتخاب کنید.',
            selectVersionToContinue: 'برای بررسی یک نسخه انتخاب کنید.',
            artifactCount: 'اثر',
            active: 'فعال',
            historical: 'تاریخی',
            clean: 'سالم',
            dirty: 'تغییرکرده',
            blocked: 'مسدود',
            acknowledged: 'تأییدشده',
            sourceKind: 'اثر مبدأ',
            targetKind: 'وابستگی',
            pinnedVersion: 'نسخه ثبت‌شده',
            observedVersion: 'نسخه فعال مشاهده‌شده',
            reason: 'علت',
            acknowledge: 'تأیید بررسی',
            acknowledgePrompt: 'برای تأیید این تغییر وابستگی، دلیلی با حداقل ۱۰ نویسه وارد کنید:',
            acknowledgeSuccess: 'ناسازگاری وابستگی تأیید شد.',
            acknowledgeFailed: 'تأیید این وابستگی انجام نشد.',
            commitSuccess: 'نسخه {version} ثبت شد و اکنون اشاره‌گر ACTIVE آزمایشی به آن اشاره می‌کند.',
            activateSuccess: 'نسخه {version} در محیط آزمایشی فعال شد.',
            projectLoadFailed: 'بارگذاری پروژه‌های قابل دسترس انجام نشد.',
            artifactLoadFailed: 'بارگذاری آثار پروژه انجام نشد.',
            versionLoadFailed: 'بارگذاری تاریخچه نسخه انجام نشد.',
            versionDetailFailed: 'بارگذاری فراداده نسخه انجام نشد.',
            fileListFailed: 'بارگذاری فهرست فایل‌های نسخه انجام نشد.',
            fileReadFailed: 'خواندن فایل منبع انتخاب‌شده انجام نشد.',
            dependencyLoadFailed: 'بارگذاری گراف وابستگی انجام نشد.',
            commitFailed: 'ثبت نسخه ناموفق بود.',
            activationFailed: 'فعال‌سازی ناموفق بود.',
            sessionExpired: 'نشست شما منقضی شده است. دوباره وارد شوید و جالی‌وی‌سی را بازخوانی کنید.',
            forbidden: 'اجازه انجام این عملیات را ندارید.',
            notFound: 'اثر، نسخه یا فایل درخواستی پیدا نشد.',
            conflict: 'این عملیات با وضعیت فعلی اثر تعارض دارد.',
            requestFailed: 'درخواست ناموفق بود. دوباره تلاش کنید.',
            invalidCommit: 'نام اثر، پیام، هدف، مسیر منبع و JSON وابستگی‌ها را بررسی کنید.',
            invalidDependencies: 'وابستگی‌ها باید یک آرایه JSON معتبر از اشیای وابستگی باشند.',
            fileTooLarge: 'مجموع محتوای UTF-8 از محدودیت ۸۵۰ کیبی‌بایت API بیشتر است.',
            pathInvalid: 'از مسیر نسبی بدون بخش خالی، نقطه یا پوشه والد استفاده کنید.',
            nameInvalid: 'نام اثر باید با حرف شروع شود و فقط شامل حروف، اعداد، زیرخط یا خط تیره باشد.',
            version: 'نسخه',
            sourceFile: 'فایل منبع',
            selectedProject: 'پروژه انتخاب‌شده',
            dependencyCounts: 'سلامت وابستگی‌ها',
            totalDependencies: 'وابستگی‌ها',
            cleanCount: 'سالم',
            dirtyCount: 'تغییرکرده',
            blockedCount: 'مسدود',
            acknowledgedCount: 'تأییدشده',
            noProject: 'یک پروژه انتخاب کنید',
            sourceFileUnavailable: 'فایل منبع در دسترس نیست.',
            currentActive: 'نسخه فعال آزمایشی',
            confirmActivateText: 'نسخه {version} برای {name} در محیط آزمایشی فعال شود؟ محیط عملیاتی تغییر نمی‌کند.',
            acknowledgeUnavailable: 'تأیید نیازمند مجوز سمت سرور vc:acknowledge است.',
            closeDialog: 'بستن پنجره',
            dismiss: 'بستن پیام',
            commitTooManyFiles: 'این فرم در هر ثبت یک فایل منبع ایجاد می‌کند. API حداکثر ۶۴ فایل را پشتیبانی می‌کند.',
            commitFileRequired: 'مسیر و محتوای فایل منبع الزامی است.',
            unknownKind: 'نوع اثر ناشناخته',
            jalivcFooter: 'کنترل نسخه جالی',
            immutableFilesystemVersions: 'نسخه‌های تغییرناپذیر فایل‌سیستم',
            stageActivationOnly: 'فقط فعال‌سازی آزمایشی'
        }
    };

    const state = {
        language: 'en',
        projects: [],
        projectCode: null,
        artifacts: [],
        selectedArtifact: null,
        versions: [],
        selectedVersion: null,
        files: [],
        selectedFile: null,
        graph: null,
        pendingActivation: null,
        loading: false,
        saving: false,
        requestIds: {
            artifacts: 0,
            versions: 0,
            version: 0,
            files: 0,
            source: 0,
            graph: 0
        },
        searchTimer: null,
        statusTimer: null
    };

    const el = {};
    const $ = (id) => document.getElementById(id);

    function cacheElements() {
        const ids = [
            'sidebar', 'menuButton', 'languageToggle', 'refreshButton', 'openCommitDialog',
            'statusBanner', 'statusMessage', 'dismissStatus', 'projectSelect', 'artifactKindFilter',
            'artifactSearch', 'artifactCount', 'artifactTotal', 'versionTotal', 'activeVersionValue',
            'dependencyStatusValue', 'artifactPanelCount', 'artifactList', 'artifactEmptyState',
            'selectedArtifactSubtitle', 'versionCount', 'versionList', 'versionEmptyState',
            'selectedVersionStatus', 'inspectorEmptyState', 'versionInspector', 'inspectorVersion',
            'activateVersionButton', 'inspectorAuthor', 'inspectorCreated', 'inspectorMessage',
            'inspectorPurpose', 'inspectorParent', 'inspectorDependencies', 'fileCount',
            'versionFileList', 'fileEmptyState', 'sourceViewer', 'sourceFileName', 'sourceCode',
            'closeSourceViewer', 'refreshDependencies', 'dependencyStatusValue', 'dependencySummary',
            'dependencyEmptyState', 'dependencyConflicts', 'dependencyConflictList',
            'commitDialog', 'commitForm', 'closeCommitDialog', 'cancelCommit', 'submitCommit',
            'commitArtifactKind', 'commitArtifactName', 'commitMessage', 'commitPurpose',
            'commitFilePath', 'commitFileContent', 'commitDependencies', 'activateDialog',
            'activateForm', 'activateDialogMessage', 'closeActivateDialog', 'cancelActivate',
            'confirmActivate'
        ];

        ids.forEach(id => {
            el[id] = $(id);
        });
    }

    function t(key) {
        return TEXT[state.language][key] || TEXT.en[key] || key;
    }

    function textFormat(key, values = {}) {
        let output = t(key);

        Object.entries(values).forEach(([name, value]) => {
            output = output.replaceAll(`{${name}}`, String(value));
        });

        return output;
    }

    function savedLanguage() {
        try {
            return localStorage.getItem('jali.jalivc.language') === 'fa'
                ? 'fa'
                : 'en';
        } catch (_) {
            return 'en';
        }
    }

    function applyLanguage(language) {
        state.language = language === 'fa' ? 'fa' : 'en';

        const rtl = state.language === 'fa';

        document.documentElement.lang = state.language;
        document.documentElement.dir = rtl ? 'rtl' : 'ltr';
        document.title = 'JaliVC · Jali';

        document.querySelectorAll('[data-i18n]').forEach(node => {
            const key = node.dataset.i18n;

            if (TEXT[state.language][key]) {
                node.textContent = t(key);
            }
        });

        document.querySelectorAll('[data-i18n-placeholder]').forEach(node => {
            const key = node.dataset.i18nPlaceholder;

            if (TEXT[state.language][key]) {
                node.setAttribute('placeholder', t(key));
            }
        });

        el.languageToggle.textContent = rtl ? 'English' : 'فارسی';

        el.languageToggle.setAttribute(
            'aria-label',
            rtl ? 'Switch language to English' : 'Switch language to Persian'
        );

        el.dismissStatus.setAttribute('aria-label', t('dismiss'));

        el.menuButton.setAttribute(
            'aria-label',
            rtl ? 'باز و بسته کردن پیمایش' : 'Toggle navigation'
        );

        // The current ArtifactStore writes the ACTIVE pointer during commit.
        const commitNotice = document.querySelector('.dialog-notice p');

        if (commitNotice) {
            commitNotice.textContent = t('immutableCommitDescription');
        }

        try {
            localStorage.setItem('jali.jalivc.language', state.language);
        } catch (_) {
            // Language preference storage is optional.
        }

        renderArtifacts();
        renderVersions();
        renderInspector();
        renderDependencies();
    }

    class ApiError extends Error {
        constructor(status, payload, message) {
            super(message || payload?.message || payload?.error || t('requestFailed'));

            this.status = status;
            this.payload = payload || {};
            this.code = this.payload.error || '';
        }
    }

    async function requestJson(url, options = {}) {
        const headers = {
            Accept: 'application/json',
            ...(options.headers || {})
        };

        if (options.body && !headers['Content-Type']) {
            headers['Content-Type'] = 'application/json';
        }

        const response = await fetch(url, {
            credentials: 'same-origin',
            cache: 'no-store',
            ...options,
            headers
        });

        let payload = {};

        try {
            payload = await response.json();
        } catch (_) {
            // Response may not be JSON.
        }

        if (!response.ok || payload.success === false) {
            throw new ApiError(response.status, payload);
        }

        return payload;
    }

    async function requestText(url) {
        const response = await fetch(url, {
            method: 'GET',
            credentials: 'same-origin',
            cache: 'no-store',
            headers: {
                Accept: 'text/plain'
            }
        });

        if (!response.ok) {
            let payload = {};

            try {
                payload = await response.json();
            } catch (_) {
                // Ignore non-JSON errors.
            }

            throw new ApiError(response.status, payload);
        }

        return response.text();
    }

    function errorText(error, fallbackKey) {
        if (error instanceof ApiError) {
            if (error.status === 401) return t('sessionExpired');
            if (error.status === 403) return t('forbidden');
            if (error.status === 404) return t('notFound');
            if (error.status === 409) return t('conflict');

            if (error.payload?.message) {
                return error.payload.message;
            }
        }

        return t(fallbackKey || 'requestFailed');
    }

    function showStatus(message, kind = 'info', persistent = false) {
        clearTimeout(state.statusTimer);

        el.statusBanner.hidden = false;
        el.statusBanner.dataset.kind = kind;
        el.statusMessage.textContent = message;

        if (!persistent) {
            state.statusTimer = setTimeout(() => {
                el.statusBanner.hidden = true;
            }, 9000);
        }
    }

    function hideStatus() {
        clearTimeout(state.statusTimer);

        el.statusBanner.hidden = true;
        el.statusMessage.textContent = '';
    }

    function value(object, ...keys) {
        if (!object) return undefined;

        for (const key of keys) {
            if (Object.prototype.hasOwnProperty.call(object, key)) {
                return object[key];
            }

            const actual = Object.keys(object).find(
                item => item.toLowerCase() === key.toLowerCase()
            );

            if (actual) return object[actual];
        }

        return undefined;
    }

    function normalizeProject(project) {
        return {
            code: String(value(project, 'code', 'Code') || '').toUpperCase(),
            name: String(
                value(project, 'name', 'Name') ||
                value(project, 'code', 'Code') ||
                ''
            )
        };
    }

    function normalizeKind(kind) {
        const raw = String(kind || '').trim();
        const lower = raw.toLowerCase();

        if (KIND_LABELS[lower]) return lower;

        const enumNames = {
            PAGE: 'page',
            COMPONENT: 'component',
            TABLE: 'table',
            PROCEDURE: 'procedure',
            VIEW: 'view',
            EASY_WEBSERVICE: 'ws.easy',
            JAVA_MODULE: 'ws.java'
        };

        return enumNames[raw.toUpperCase()] || lower;
    }

    function kindLabel(kind) {
        const key = KIND_LABELS[normalizeKind(kind)];

        return key ? t(key) : t('unknownKind');
    }

    function formatDate(input) {
        if (!input) return '—';

        const text = String(input);

        const date = new Date(
            text.includes(' ') && !text.includes('T')
                ? text.replace(' ', 'T') + 'Z'
                : text
        );

        if (Number.isNaN(date.getTime())) return text;

        return new Intl.DateTimeFormat(
            state.language === 'fa' ? 'fa-IR' : 'en-GB',
            {
                dateStyle: 'medium',
                timeStyle: 'short'
            }
        ).format(date);
    }

    function makeEmpty(message, strongText = '') {
        const box = document.createElement('div');
        box.className = 'empty-state compact-empty';

        const icon = document.createElement('span');
        icon.className = 'empty-state-icon';
        icon.setAttribute('aria-hidden', 'true');
        icon.textContent = '◇';

        box.append(icon);

        if (strongText) {
            const strong = document.createElement('strong');
            strong.textContent = strongText;
            box.append(strong);
        }

        const paragraph = document.createElement('p');
        paragraph.textContent = message;

        box.append(paragraph);

        return box;
    }

    function setBusy(node, busy) {
        if (node) {
            node.setAttribute('aria-busy', busy ? 'true' : 'false');
        }
    }

    // ============================================================
    // PROJECTS AND ARTIFACT REPOSITORY
    // ============================================================

    async function loadProjects() {
        el.projectSelect.disabled = true;

        el.projectSelect.replaceChildren(
            new Option(t('loadingProjects'), '')
        );

        try {
            const payload = await requestJson(API.projects);

            state.projects = (
                Array.isArray(payload.projects)
                    ? payload.projects
                    : []
            )
                .map(normalizeProject)
                .filter(project => project.code);

            el.projectSelect.replaceChildren(
                new Option(t('chooseProject'), '')
            );

            state.projects.forEach(project => {
                el.projectSelect.add(
                    new Option(
                        `${project.name} (${project.code})`,
                        project.code
                    )
                );
            });

            el.projectSelect.disabled = false;

            const preferred = new URLSearchParams(location.search)
                .get('project');

            if (
                preferred &&
                state.projects.some(
                    project => project.code === preferred.toUpperCase()
                )
            ) {
                el.projectSelect.value = preferred.toUpperCase();
                await selectProject(preferred.toUpperCase());

            } else if (state.projects.length === 1) {
                el.projectSelect.value = state.projects[0].code;
                await selectProject(state.projects[0].code);

            } else {
                clearWorkspace(t('noProject'));
            }

        } catch (error) {
            clearWorkspace(errorText(error, 'projectLoadFailed'));

            showStatus(
                errorText(error, 'projectLoadFailed'),
                'error',
                true
            );
        }
    }

    function clearWorkspace(message) {
        state.requestIds.artifacts++;
        state.requestIds.versions++;
        state.requestIds.version++;
        state.requestIds.files++;
        state.requestIds.source++;
        state.requestIds.graph++;

        state.projectCode = null;
        state.artifacts = [];
        state.selectedArtifact = null;
        state.versions = [];
        state.selectedVersion = null;
        state.files = [];
        state.selectedFile = null;
        state.graph = null;

        el.openCommitDialog.disabled = true;
        el.artifactSearch.disabled = true;
        el.artifactKindFilter.disabled = true;
        el.refreshDependencies.disabled = true;

        el.artifactTotal.textContent = '—';
        el.versionTotal.textContent = '—';
        el.activeVersionValue.textContent = '—';
        el.dependencyStatusValue.textContent = '—';

        el.artifactCount.textContent = '0';
        el.artifactPanelCount.textContent = '0';
        el.versionCount.textContent = '0';

        el.artifactList.replaceChildren(
            makeEmpty(message || t('selectProjectToBrowseArtifacts'), t('noArtifacts'))
        );

        el.versionList.replaceChildren(
            makeEmpty(t('selectArtifactForHistory'), t('noVersionSelected'))
        );

        clearInspector();
        clearDependencies();
    }

    async function selectProject(projectCode) {
        state.projectCode = projectCode;

        state.selectedArtifact = null;
        state.selectedVersion = null;
        state.versions = [];
        state.files = [];
        state.selectedFile = null;
        state.graph = null;

        el.openCommitDialog.disabled = false;
        el.artifactSearch.disabled = false;
        el.artifactKindFilter.disabled = false;
        el.refreshDependencies.disabled = false;

        hideStatus();

        await Promise.all([
            loadArtifacts(),
            loadDependencies()
        ]);
    }

    function artifactQuery() {
        const params = new URLSearchParams({
            limit: '200',
            offset: '0'
        });

        const kind = el.artifactKindFilter.value;

        if (kind && kind !== 'all') {
            params.set('kind', kind);
        }

        const search = el.artifactSearch.value.trim();

        if (search) {
            params.set('search', search);
        }

        return params.toString();
    }

    async function loadArtifacts() {
        if (!state.projectCode) return;

        const requestId = ++state.requestIds.artifacts;

        setBusy(el.artifactList, true);

        el.artifactList.replaceChildren(
            makeEmpty(t('loading'))
        );

        try {
            const payload = await requestJson(
                `${API.artifacts(state.projectCode)}?${artifactQuery()}`
            );

            if (requestId !== state.requestIds.artifacts) return;

            state.artifacts = Array.isArray(payload.artifacts)
                ? payload.artifacts
                : [];

            if (
                state.selectedArtifact &&
                !state.artifacts.some(artifact =>
                    normalizeKind(artifact.kind) === state.selectedArtifact.kind &&
                    artifact.name === state.selectedArtifact.name
                )
            ) {
                state.selectedArtifact = null;
                state.selectedVersion = null;
                state.versions = [];
                state.files = [];

                el.selectedArtifactSubtitle.textContent = t('selectArtifact');
                el.versionList.replaceChildren(
                    makeEmpty(t('selectArtifactForHistory'), t('noVersionSelected'))
                );

                el.versionTotal.textContent = '—';
                el.activeVersionValue.textContent = '—';

                clearInspector();
            }

            renderArtifacts();

            el.artifactTotal.textContent = String(
                payload.total ?? state.artifacts.length
            );

            hideStatus();

            if (!state.artifacts.length) {
                el.artifactList.replaceChildren(
                    makeEmpty(t('noArtifactsForFilter'), t('noArtifacts'))
                );

                el.artifactCount.textContent = '0';
                el.artifactPanelCount.textContent = '0';
            }

        } catch (error) {
            if (requestId !== state.requestIds.artifacts) return;

            state.artifacts = [];

            renderArtifacts(errorText(error, 'artifactLoadFailed'));

            showStatus(
                errorText(error, 'artifactLoadFailed'),
                'error',
                true
            );

        } finally {
            if (requestId === state.requestIds.artifacts) {
                setBusy(el.artifactList, false);
            }
        }
    }

    function renderArtifacts(errorMessage) {
        const artifacts = state.artifacts;

        el.artifactCount.textContent = String(artifacts.length);
        el.artifactPanelCount.textContent = String(artifacts.length);

        if (errorMessage) {
            el.artifactList.replaceChildren(
                makeEmpty(errorMessage, t('noArtifacts'))
            );
            return;
        }

        if (!artifacts.length) {
            el.artifactList.replaceChildren(
                makeEmpty(
                    state.projectCode
                        ? t('noArtifactsForFilter')
                        : t('selectProjectToBrowseArtifacts'),
                    t('noArtifacts')
                )
            );

            return;
        }

        const fragment = document.createDocumentFragment();

        artifacts.forEach(artifact => {
            const kind = normalizeKind(artifact.kind);
            const name = String(artifact.name || '');

            const button = document.createElement('button');
            button.type = 'button';
            button.className = 'artifact-item';
            button.setAttribute('role', 'option');

            const selected = state.selectedArtifact &&
                state.selectedArtifact.kind === kind &&
                state.selectedArtifact.name === name;

            button.setAttribute(
                'aria-selected',
                String(Boolean(selected))
            );

            const icon = document.createElement('span');
            icon.className = 'artifact-item-icon';
            icon.setAttribute('aria-hidden', 'true');
            icon.textContent = KIND_ICONS[kind] || '◇';

            const copy = document.createElement('span');
            copy.className = 'artifact-item-copy';

            const title = document.createElement('span');
            title.className = 'artifact-item-name';
            title.textContent = name;

            const subtitle = document.createElement('span');
            subtitle.className = 'artifact-item-kind';
            subtitle.textContent = kindLabel(kind);

            copy.append(title, subtitle);

            const version = document.createElement('span');
            version.className = 'artifact-item-version';
            version.textContent = artifact.activeVersion || '—';

            button.append(icon, copy, version);

            button.addEventListener('click', () => {
                selectArtifact({ kind, name });
            });

            fragment.append(button);
        });

        el.artifactList.replaceChildren(fragment);
    }

    async function selectArtifact(identity) {
        state.selectedArtifact = identity;

        state.selectedVersion = null;
        state.versions = [];
        state.files = [];
        state.selectedFile = null;

        renderArtifacts();

        el.selectedArtifactSubtitle.textContent =
            `${identity.name} · ${kindLabel(identity.kind)}`;

        el.versionList.replaceChildren(
            makeEmpty(t('loading'))
        );

        el.versionTotal.textContent = '—';
        el.activeVersionValue.textContent = '—';

        clearInspector();

        await loadVersions();
    }

    // ============================================================
    // VERSION TIMELINE AND METADATA INSPECTOR
    // ============================================================

    async function loadVersions() {
        if (!state.projectCode || !state.selectedArtifact) return;

        const requestId = ++state.requestIds.versions;
        const artifact = state.selectedArtifact;

        setBusy(el.versionList, true);

        try {
            const payload = await requestJson(
                `${API.versions(
                    state.projectCode,
                    artifact.kind,
                    artifact.name
                )}?limit=200&offset=0`
            );

            if (requestId !== state.requestIds.versions) return;

            state.versions = Array.isArray(payload.versions)
                ? payload.versions
                : [];

            renderVersions();

            el.versionTotal.textContent = String(
                payload.total ?? state.versions.length
            );

            const active = state.versions.find(
                version => Boolean(value(version, 'active'))
            );

            el.activeVersionValue.textContent =
                active?.version || '—';

            if (!state.versions.length) {
                el.versionList.replaceChildren(
                    makeEmpty(t('noVersions'), t('noVersionSelected'))
                );
            } else {
                const target = active || state.versions[0];

                await selectVersion(String(target.version));
            }

        } catch (error) {
            if (requestId !== state.requestIds.versions) return;

            state.versions = [];

            renderVersions(errorText(error, 'versionLoadFailed'));

            showStatus(
                errorText(error, 'versionLoadFailed'),
                'error',
                true
            );

        } finally {
            if (requestId === state.requestIds.versions) {
                setBusy(el.versionList, false);
            }
        }
    }

    function renderVersions(errorMessage) {
        if (errorMessage) {
            el.versionList.replaceChildren(
                makeEmpty(errorMessage, t('noVersionSelected'))
            );

            el.versionCount.textContent = '0';
            return;
        }

        el.versionCount.textContent = String(state.versions.length);

        if (!state.versions.length) {
            el.versionList.replaceChildren(
                makeEmpty(t('noVersions'), t('noVersionSelected'))
            );
            return;
        }

        const fragment = document.createDocumentFragment();

        state.versions.forEach(version => {
            const versionId = String(version.version || '');
            const active = Boolean(version.active);

            const button = document.createElement('button');
            button.type = 'button';
            button.className = `version-item${active ? ' is-active' : ''}`;
            button.setAttribute('role', 'option');

            const selected =
                state.selectedVersion?.version === versionId;

            button.setAttribute(
                'aria-selected',
                String(Boolean(selected))
            );

            const dot = document.createElement('span');
            dot.className = 'version-timeline-dot';
            dot.setAttribute('aria-hidden', 'true');

            const copy = document.createElement('span');
            copy.className = 'version-item-copy';

            const heading = document.createElement('span');
            heading.className = 'version-item-heading';

            const number = document.createElement('span');
            number.className = 'version-item-number';
            number.textContent = versionId;

            heading.append(number);

            if (active) {
                const chip = document.createElement('span');
                chip.className = 'status-chip is-active';
                chip.textContent = t('active');
                heading.append(chip);
            }

            const message = document.createElement('span');
            message.className = 'version-item-message';
            message.textContent = String(version.message || '');

            const meta = document.createElement('span');
            meta.className = 'version-item-meta';

            const author = document.createElement('span');
            author.className = 'version-item-author';
            author.textContent = String(version.authorName || '—');

            const date = document.createElement('span');
            date.textContent = formatDate(version.createdAt);

            meta.append(author, date);
            copy.append(heading, message, meta);
            button.append(dot, copy);

            button.addEventListener('click', () => {
                selectVersion(versionId);
            });

            fragment.append(button);
        });

        el.versionList.replaceChildren(fragment);
    }

    async function selectVersion(versionId) {
        if (!state.selectedArtifact || !state.projectCode) return;

        const requestId = ++state.requestIds.version;
        const identity = state.selectedArtifact;

        state.selectedVersion = { version: versionId };
        state.selectedFile = null;

        el.sourceViewer.hidden = true;

        renderVersions();

        setBusy(el.versionInspector, true);

        try {
            const [detailPayload, filesPayload] = await Promise.all([
                requestJson(
                    API.version(
                        state.projectCode,
                        identity.kind,
                        identity.name,
                        versionId
                    )
                ),

                requestJson(
                    API.files(
                        state.projectCode,
                        identity.kind,
                        identity.name,
                        versionId
                    )
                )
            ]);

            if (requestId !== state.requestIds.version) return;

            state.selectedVersion = detailPayload.version;

            state.files = Array.isArray(filesPayload.files)
                ? filesPayload.files
                : [];

            state.selectedVersion.files = state.files;

            renderVersions();
            renderInspector();

        } catch (error) {
            if (requestId !== state.requestIds.version) return;

            clearInspector();

            showStatus(
                errorText(error, 'versionDetailFailed'),
                'error',
                true
            );

        } finally {
            if (requestId === state.requestIds.version) {
                setBusy(el.versionInspector, false);
            }
        }
    }

    function clearInspector() {
        state.selectedVersion = null;
        state.files = [];
        state.selectedFile = null;

        el.inspectorEmptyState.hidden = false;
        el.versionInspector.hidden = true;
        el.selectedVersionStatus.hidden = true;

        el.activateVersionButton.disabled = true;
        el.sourceViewer.hidden = true;

        el.fileCount.textContent = '0';

        el.versionFileList.replaceChildren(
            makeEmpty(t('selectVersionToContinue'))
        );

        el.inspectorVersion.textContent = '—';
        el.inspectorAuthor.textContent = '—';
        el.inspectorCreated.textContent = '—';
        el.inspectorMessage.textContent = '—';
        el.inspectorPurpose.textContent = '—';
        el.inspectorParent.textContent = '—';
        el.inspectorDependencies.textContent = '—';
    }

    function renderInspector() {
        const version = state.selectedVersion;

        if (!version) {
            clearInspector();
            return;
        }

        el.inspectorEmptyState.hidden = true;
        el.versionInspector.hidden = false;

        const active = Boolean(value(version, 'active'));

        el.selectedVersionStatus.hidden = false;
        el.selectedVersionStatus.textContent =
            active ? t('active') : t('historical');

        el.selectedVersionStatus.dataset.status =
            active ? 'CLEAN' : 'ACKNOWLEDGED';

        el.inspectorVersion.textContent =
            String(version.version || '—');

        el.inspectorAuthor.textContent =
            String(version.authorName || version.authorId || '—');

        el.inspectorCreated.textContent =
            formatDate(version.createdAt);

        el.inspectorMessage.textContent =
            String(version.message || '—');

        el.inspectorPurpose.textContent =
            String(version.purpose || '—');

        el.inspectorParent.textContent =
            String(version.parentVersion || '—');

        const dependencies = Array.isArray(version.dependencies)
            ? version.dependencies
            : [];

        el.inspectorDependencies.textContent =
            dependencies.length
                ? dependencies.map(dependency =>
                    `${kindLabel(dependency.kind)} · ${dependency.name} · ${dependency.version}`
                ).join('\n')
                : '—';

        el.activateVersionButton.disabled = active;

        el.fileCount.textContent =
            String(state.files.length);

        renderFiles();
    }

    // ============================================================
    // IMMUTABLE VERSION FILES AND SOURCE VIEWER
    // ============================================================

    function renderFiles() {
        if (!state.files.length) {
            el.versionFileList.replaceChildren(
                makeEmpty(t('noFiles'))
            );

            return;
        }

        const fragment = document.createDocumentFragment();

        state.files.forEach(path => {
            const button = document.createElement('button');
            button.type = 'button';
            button.className = 'version-file-item';
            button.setAttribute('role', 'option');

            button.setAttribute(
                'aria-selected',
                String(state.selectedFile === path)
            );

            const icon = document.createElement('span');
            icon.className = 'version-file-icon';
            icon.setAttribute('aria-hidden', 'true');
            icon.textContent = '▧';

            const label = document.createElement('span');
            label.className = 'version-file-path';
            label.textContent = path;

            button.append(icon, label);

            button.addEventListener('click', () => {
                loadSourceFile(path);
            });

            fragment.append(button);
        });

        el.versionFileList.replaceChildren(fragment);
    }

    async function loadSourceFile(path) {
        if (
            !state.projectCode ||
            !state.selectedArtifact ||
            !state.selectedVersion
        ) {
            return;
        }

        const requestId = ++state.requestIds.source;

        const artifact = state.selectedArtifact;
        const version = state.selectedVersion.version;

        state.selectedFile = path;

        renderFiles();

        el.sourceViewer.hidden = false;
        el.sourceFileName.textContent = path;
        el.sourceCode.textContent = t('loading');

        try {
            const source = await requestText(
                API.file(
                    state.projectCode,
                    artifact.kind,
                    artifact.name,
                    version,
                    path
                )
            );

            if (requestId !== state.requestIds.source) return;

            // textContent prevents source code from being interpreted as markup or script.
            el.sourceCode.textContent = source;
            el.sourceFileName.textContent = path;

            el.sourceViewer.scrollIntoView({
                block: 'nearest',
                behavior: 'smooth'
            });

        } catch (error) {
            if (requestId !== state.requestIds.source) return;

            el.sourceCode.textContent = t('sourceFileUnavailable');

            showStatus(
                errorText(error, 'fileReadFailed'),
                'error',
                true
            );
        }
    }

    // ============================================================
    // DEPENDENCY GRAPH AND CONFLICTS
    // ============================================================

    async function loadDependencies() {
        if (!state.projectCode) return;

        const requestId = ++state.requestIds.graph;

        setBusy(el.dependencySummary, true);

        el.dependencySummary.replaceChildren(
            makeEmpty(t('loading'))
        );

        el.dependencyConflicts.hidden = true;

        try {
            const payload = await requestJson(
                API.dependencies(state.projectCode)
            );

            if (requestId !== state.requestIds.graph) return;

            state.graph = payload.graph || null;

            renderDependencies();
            hideStatus();

        } catch (error) {
            if (requestId !== state.requestIds.graph) return;

            state.graph = null;

            clearDependencies(
                errorText(error, 'dependencyLoadFailed')
            );

            showStatus(
                errorText(error, 'dependencyLoadFailed'),
                'error',
                true
            );

        } finally {
            if (requestId === state.requestIds.graph) {
                setBusy(el.dependencySummary, false);
            }
        }
    }

    function clearDependencies(message) {
        el.dependencyStatusValue.textContent = '—';

        el.dependencySummary.replaceChildren(
            makeEmpty(
                message || t('selectProjectForDependencies'),
                t('dependenciesNotLoaded')
            )
        );

        el.dependencyConflicts.hidden = true;
        el.dependencyConflictList.replaceChildren();
    }

    function makeDependencyStat(label, count, status) {
        const card = document.createElement('div');
        card.className = 'dependency-stat';

        if (status) {
            card.dataset.status = status;
        }

        const title = document.createElement('span');
        title.className = 'dependency-stat-label';
        title.textContent = label;

        const number = document.createElement('strong');
        number.className = 'dependency-stat-value';
        number.textContent = String(count ?? 0);

        card.append(title, number);

        return card;
    }

    function renderDependencies() {
        const graph = state.graph;

        if (!graph) {
            clearDependencies();
            return;
        }

        const counts = {
            artifacts: Number(graph.artifactCount || 0),
            dependencies: Number(graph.dependencyCount || 0),
            dirty: Number(graph.dirtyCount || 0),
            blocked: Number(graph.blockedCount || 0),
            acknowledged: Number(graph.acknowledgedCount || 0)
        };

        const fragment = document.createDocumentFragment();

        fragment.append(
            makeDependencyStat(t('artifacts'), counts.artifacts, ''),
            makeDependencyStat(t('totalDependencies'), counts.dependencies, ''),
            makeDependencyStat(t('dirtyCount'), counts.dirty, 'DIRTY'),
            makeDependencyStat(t('blockedCount'), counts.blocked, 'BLOCKED')
        );

        if (counts.acknowledged > 0) {
            fragment.append(
                makeDependencyStat(
                    t('acknowledgedCount'),
                    counts.acknowledged,
                    'CLEAN'
                )
            );
        }

        el.dependencySummary.replaceChildren(fragment);

        el.dependencyStatusValue.textContent =
            counts.blocked > 0
                ? `${counts.blocked} ${t('blocked').toLowerCase()}`
                : counts.dirty > 0
                    ? `${counts.dirty} ${t('dirty').toLowerCase()}`
                    : t('clean');

        const conflicts = Array.isArray(graph.conflicts)
            ? graph.conflicts
            : [];

        if (!conflicts.length) {
            el.dependencyConflicts.hidden = false;

            el.dependencyConflictList.replaceChildren(
                makeEmpty(t('noConflicts'))
            );

            return;
        }

        el.dependencyConflicts.hidden = false;

        const conflictFragment = document.createDocumentFragment();

        conflicts.forEach(edge => {
            conflictFragment.append(renderConflict(edge));
        });

        el.dependencyConflictList.replaceChildren(conflictFragment);
    }

    function renderConflict(edge) {
        const item = document.createElement('div');
        item.className = 'dependency-conflict-item';

        const copy = document.createElement('div');
        copy.className = 'dependency-conflict-copy';

        const heading = document.createElement('strong');

        heading.textContent =
            `${edge.sourceName} (${edge.sourceVersion}) → ${edge.targetName}`;

        const detail = document.createElement('p');

        detail.textContent =
            `${t('sourceKind')}: ${kindLabel(edge.sourceKind)} · ` +
            `${t('targetKind')}: ${kindLabel(edge.targetKind)} · ` +
            `${t('pinnedVersion')}: ${edge.pinnedVersion || '—'} · ` +
            `${t('observedVersion')}: ${edge.observedActiveVersion || '—'}` +
            (
                edge.reason
                    ? ` · ${t('reason')}: ${edge.reason}`
                    : ''
            );

        copy.append(heading, detail);

        const actions = document.createElement('div');
        actions.className = 'dependency-conflict-status';

        const chip = document.createElement('span');
        chip.className = 'status-chip';

        const status = String(edge.status || 'DIRTY').toUpperCase();

        chip.dataset.status = status;
        chip.textContent = t(status.toLowerCase());

        actions.append(chip);

        // BLOCKED dependencies cannot be acknowledged by DependencyGraph.
        if (status === 'DIRTY') {
            const acknowledge = document.createElement('button');

            acknowledge.type = 'button';
            acknowledge.className = 'button button-secondary button-small';
            acknowledge.textContent = t('acknowledge');

            acknowledge.addEventListener('click', () => {
                acknowledgeConflict(edge);
            });

            actions.append(acknowledge);
        }

        item.append(copy, actions);

        return item;
    }

    function toKindId(kind) {
        const normalized = normalizeKind(kind);

        return KIND_LABELS[normalized]
            ? normalized
            : normalized;
    }

    async function acknowledgeConflict(edge) {
        const justification = window.prompt(t('acknowledgePrompt'));

        if (justification == null) return;

        if (
            justification.trim().length < 10 ||
            justification.trim().length > 2000
        ) {
            showStatus(t('acknowledgePrompt'), 'warning');
            return;
        }

        const body = {
            sourceKind: toKindId(edge.sourceKind),
            sourceName: edge.sourceName,
            sourceVersion: edge.sourceVersion,
            targetKind: toKindId(edge.targetKind),
            targetName: edge.targetName,
            pinnedVersion: edge.pinnedVersion,
            justification: justification.trim()
        };

        try {
            await requestJson(API.acknowledge(state.projectCode), {
                method: 'POST',
                body: JSON.stringify(body)
            });

            showStatus(t('acknowledgeSuccess'), 'success');

            await loadDependencies();

        } catch (error) {
            showStatus(
                errorText(error, 'acknowledgeFailed'),
                'error',
                true
            );
        }
    }

    // ============================================================
    // COMMIT WORKFLOW
    // ============================================================

    function safeArtifactName(name) {
        return /^[A-Za-z][A-Za-z0-9_-]{0,79}$/.test(name);
    }

    function safeRelativePath(path) {
        if (
            !path ||
            path.length > 240 ||
            path.startsWith('/') ||
            path.includes('\\')
        ) {
            return false;
        }

        const segments = path.split('/');

        return segments.every(segment =>
            segment &&
            segment !== '.' &&
            segment !== '..'
        );
    }

    function parseDependencies(text) {
        if (!text.trim()) return [];

        let data;

        try {
            data = JSON.parse(text);
        } catch (_) {
            throw new Error(t('invalidDependencies'));
        }

        if (!Array.isArray(data) || data.length > 128) {
            throw new Error(t('invalidDependencies'));
        }

        return data.map(item => {
            if (
                !item ||
                typeof item !== 'object' ||
                typeof item.kind !== 'string' ||
                typeof item.name !== 'string' ||
                typeof item.version !== 'string'
            ) {
                throw new Error(t('invalidDependencies'));
            }

            return {
                kind: toKindId(item.kind),
                name: item.name,
                version: item.version
            };
        });
    }

    function openCommitDialog() {
        if (!state.projectCode) return;

        el.commitForm.reset();
        el.commitDependencies.value = '[]';

        el.commitArtifactKind.value =
            state.selectedArtifact?.kind || 'page';

        el.commitArtifactName.value =
            state.selectedArtifact?.name || '';

        el.commitFilePath.value = 'index.html';
        el.submitCommit.disabled = false;

        if (typeof el.commitDialog.showModal === 'function') {
            el.commitDialog.showModal();
        } else {
            el.commitDialog.setAttribute('open', '');
        }

        el.commitArtifactName.focus();
    }

    async function submitCommit(event) {
        event.preventDefault();

        if (!state.projectCode || state.saving) return;

        const kind = el.commitArtifactKind.value;
        const name = el.commitArtifactName.value.trim();
        const message = el.commitMessage.value.trim();
        const purpose = el.commitPurpose.value.trim();
        const path = el.commitFilePath.value.trim();
        const content = el.commitFileContent.value;

        if (!safeArtifactName(name)) {
            showStatus(t('nameInvalid'), 'warning');
            el.commitArtifactName.focus();
            return;
        }

        if (
            !message ||
            message.length > 500 ||
            !purpose ||
            purpose.length > 16000
        ) {
            showStatus(t('invalidCommit'), 'warning');
            return;
        }

        if (!safeRelativePath(path)) {
            showStatus(t('pathInvalid'), 'warning');
            el.commitFilePath.focus();
            return;
        }

        if (!path || content == null) {
            showStatus(t('commitFileRequired'), 'warning');
            return;
        }

        let dependencies;

        try {
            dependencies = parseDependencies(
                el.commitDependencies.value
            );
        } catch (error) {
            showStatus(error.message, 'warning');
            return;
        }

        const bytes = new TextEncoder().encode(content).length;

        if (bytes > 850 * 1024) {
            showStatus(t('fileTooLarge'), 'warning');
            return;
        }

        state.saving = true;

        el.submitCommit.disabled = true;
        el.submitCommit.textContent = t('loading');

        try {
            const payload = await requestJson(
                API.commit(state.projectCode, kind, name),
                {
                    method: 'POST',
                    body: JSON.stringify({
                        message,
                        purpose,
                        files: {
                            [path]: content
                        },
                        dependencies
                    })
                }
            );

            const committed = payload.version || {};
            const version = String(committed.version || '');

            closeDialog(el.commitDialog);

            showStatus(
                textFormat('commitSuccess', { version }),
                'success',
                true
            );

            await Promise.all([
                loadArtifacts(),
                loadDependencies()
            ]);

            await selectArtifact({ kind, name });

            if (version) {
                await selectVersion(version);
            }

        } catch (error) {
            showStatus(
                errorText(error, 'commitFailed'),
                'error',
                true
            );

        } finally {
            state.saving = false;

            el.submitCommit.disabled = false;
            el.submitCommit.textContent = t('createVersion');
        }
    }

    // ============================================================
    // STAGE ACTIVATION
    // ============================================================

    function openActivationDialog() {
        if (!state.selectedArtifact || !state.selectedVersion) return;

        const version = String(state.selectedVersion.version || '');

        state.pendingActivation = version;

        el.activateDialogMessage.textContent =
            textFormat('confirmActivateText', {
                version,
                name: state.selectedArtifact.name
            });

        if (typeof el.activateDialog.showModal === 'function') {
            el.activateDialog.showModal();
        } else {
            el.activateDialog.setAttribute('open', '');
        }
    }

    async function confirmActivation(event) {
        event.preventDefault();

        if (
            !state.projectCode ||
            !state.selectedArtifact ||
            !state.pendingActivation
        ) {
            return;
        }

        const { kind, name } = state.selectedArtifact;
        const version = state.pendingActivation;

        el.confirmActivate.disabled = true;
        el.confirmActivate.textContent = t('loading');

        try {
            await requestJson(
                API.activate(state.projectCode, kind, name),
                {
                    method: 'POST',
                    body: JSON.stringify({ version })
                }
            );

            closeDialog(el.activateDialog);

            showStatus(
                textFormat('activateSuccess', { version }),
                'success',
                true
            );

            await Promise.all([
                loadArtifacts(),
                loadDependencies(),
                loadVersions()
            ]);

            await selectVersion(version);

        } catch (error) {
            showStatus(
                errorText(error, 'activationFailed'),
                'error',
                true
            );

        } finally {
            state.pendingActivation = null;

            el.confirmActivate.disabled = false;
            el.confirmActivate.textContent = t('confirmActivation');
        }
    }

    function closeDialog(dialog) {
        if (typeof dialog.close === 'function') {
            dialog.close();
        } else {
            dialog.removeAttribute('open');
        }
    }

    // ============================================================
    // REFRESH AND RESPONSIVE NAVIGATION
    // ============================================================

    async function refreshAll() {
        if (!state.projectCode) {
            return loadProjects();
        }

        const selected = state.selectedArtifact
            ? { ...state.selectedArtifact }
            : null;

        const version = state.selectedVersion?.version || null;

        await Promise.all([
            loadArtifacts(),
            loadDependencies()
        ]);

        if (
            selected &&
            state.artifacts.some(artifact =>
                normalizeKind(artifact.kind) === selected.kind &&
                artifact.name === selected.name
            )
        ) {
            await selectArtifact(selected);

            if (
                version &&
                state.versions.some(item => item.version === version)
            ) {
                await selectVersion(version);
            }
        }
    }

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
        el.projectSelect.addEventListener('change', () => {
            if (el.projectSelect.value) {
                selectProject(el.projectSelect.value);
            } else {
                clearWorkspace(t('noProject'));
            }
        });

        el.artifactKindFilter.addEventListener(
            'change',
            loadArtifacts
        );

        el.artifactSearch.addEventListener('input', () => {
            clearTimeout(state.searchTimer);

            state.searchTimer = setTimeout(
                loadArtifacts,
                220
            );
        });

        el.refreshButton.addEventListener(
            'click',
            refreshAll
        );

        el.refreshDependencies.addEventListener(
            'click',
            loadDependencies
        );

        el.openCommitDialog.addEventListener(
            'click',
            openCommitDialog
        );

        el.commitForm.addEventListener(
            'submit',
            submitCommit
        );

        el.closeCommitDialog.addEventListener(
            'click',
            () => closeDialog(el.commitDialog)
        );

        el.cancelCommit.addEventListener(
            'click',
            () => closeDialog(el.commitDialog)
        );

        el.activateVersionButton.addEventListener(
            'click',
            openActivationDialog
        );

        el.activateForm.addEventListener(
            'submit',
            confirmActivation
        );

        el.closeActivateDialog.addEventListener(
            'click',
            () => closeDialog(el.activateDialog)
        );

        el.cancelActivate.addEventListener('click', () => {
            state.pendingActivation = null;
            closeDialog(el.activateDialog);
        });

        el.closeSourceViewer.addEventListener('click', () => {
            el.sourceViewer.hidden = true;
            state.selectedFile = null;
            renderFiles();
        });

        el.dismissStatus.addEventListener(
            'click',
            hideStatus
        );

        el.languageToggle.addEventListener('click', () => {
            applyLanguage(
                state.language === 'en' ? 'fa' : 'en'
            );
        });

        el.menuButton.addEventListener('click', () => {
            const open =
                !document.body.classList.contains('sidebar-open');

            document.body.classList.toggle(
                'sidebar-open',
                open
            );

            el.menuButton.setAttribute(
                'aria-expanded',
                String(open)
            );
        });

        document.addEventListener('keydown', event => {
            if (event.key === 'Escape') {
                closeMobileMenu();
            }
        });

        document.addEventListener('click', event => {
            if (!document.body.classList.contains('sidebar-open')) {
                return;
            }

            if (
                el.sidebar.contains(event.target) ||
                el.menuButton.contains(event.target)
            ) {
                return;
            }

            closeMobileMenu();
        });

        el.commitDialog.addEventListener('click', event => {
            if (event.target === el.commitDialog) {
                closeDialog(el.commitDialog);
            }
        });

        el.activateDialog.addEventListener('click', event => {
            if (event.target === el.activateDialog) {
                state.pendingActivation = null;
                closeDialog(el.activateDialog);
            }
        });
    }

    // ============================================================
    // INITIALIZATION
    // ============================================================

    async function initialize() {
        cacheElements();
        applyLanguage(savedLanguage());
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
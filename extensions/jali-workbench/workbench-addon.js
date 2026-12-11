(() => {
  'use strict';

  const app = document.getElementById('app');
  if (!app) return;

  const narrow = matchMedia('(max-width: 680px)');
  const collapsedGroups = new Set();
  let drawerOpen = false;
  let pendingHeading = null;
  let requestedDocs = false;
  let previousHandbookLanguage = null;

  const label = (english, persian) => document.documentElement.lang === 'fa' ? persian : english;

  function button(text, className) {
    const control = document.createElement('button');
    control.type = 'button';
    control.className = className;
    control.textContent = text;
    return control;
  }

  function setDrawer(shell, open, returnFocus = false) {
    drawerOpen = open && narrow.matches;
    shell.toggleAttribute('data-jali-drawer-open', drawerOpen);
    const toggle = shell.querySelector('[data-jali-explorer-toggle]');
    toggle?.setAttribute('aria-expanded', String(drawerOpen));
    const main = shell.querySelector('.editor-group');
    if (main) main.inert = drawerOpen;
    if (returnFocus) toggle?.focus();
  }

  function groupKey(group) {
    return Array.from(group.querySelectorAll('.nav-link[data-view]'), link => link.dataset.view).join(' ');
  }

  function syncGroups(sidebar) {
    sidebar.querySelectorAll('.nav-group').forEach(group => {
      const toggle = group.querySelector('[data-action="nav-group"]');
      if (!toggle) return;
      const collapsed = collapsedGroups.has(groupKey(group));
      const title = group.querySelector('.nav-group-title > span')?.textContent.trim() || label('section', 'بخش');
      group.toggleAttribute('data-jali-group-collapsed', collapsed);
      toggle.setAttribute('aria-expanded', String(!collapsed));
      toggle.setAttribute('aria-label', `${collapsed ? label('Expand', 'باز کردن') : label('Collapse', 'بستن')} ${title}`);
    });
  }

  function dismissMenu(returnFocus = false) {
    const menu = app.querySelector('.jali-addon-sidebar-menu');
    if (!menu) return;
    const trigger = menu.previousElementSibling;
    trigger?.setAttribute('aria-expanded', 'false');
    menu.remove();
    if (returnFocus) trigger?.focus();
  }

  function toggleSidebarMenu(trigger) {
    if (trigger.getAttribute('aria-expanded') === 'true') {
      dismissMenu(true);
      return;
    }

    const sidebar = trigger.closest('.side-panel');
    const menu = document.createElement('div');
    menu.className = 'jali-addon-sidebar-menu';
    menu.id = 'jali-addon-sidebar-menu';
    menu.setAttribute('role', 'group');
    menu.setAttribute('aria-label', label('Explorer actions', 'عملیات کاوشگر'));
    function addAction(text, run) {
      const action = button(text, 'tool-btn');
      action.addEventListener('click', () => {
        dismissMenu(true);
        run();
      });
      menu.append(action);
    }
    function setGroups(collapse) {
      for (const group of sidebar.querySelectorAll('.nav-group')) {
        if (collapse) collapsedGroups.add(groupKey(group));
        else collapsedGroups.delete(groupKey(group));
      }
      syncGroups(sidebar);
    }
    addAction(label('Expand all', 'باز کردن همه'), () => setGroups(false));
    addAction(label('Collapse all', 'بستن همه'), () => setGroups(true));
    const docs = sidebar.querySelector('button[data-view="docs"]');
    if (docs) addAction(label('Open Documentation', 'باز کردن مستندات'), () => docs.click());
    trigger.setAttribute('aria-controls', menu.id);
    trigger.setAttribute('aria-expanded', 'true');
    trigger.after(menu);
    menu.querySelector('button')?.focus();
  }

  function headingFrom(hash) {
    if (!hash.startsWith('#doc-') || hash.length > 1200) return null;
    try {
      return decodeURIComponent(hash.slice(1));
    } catch {
      return null;
    }
  }

  function finishHeading(shell) {
    if (!pendingHeading) return;
    const article = shell.querySelector('.docs-article');
    const heading = document.getElementById(pendingHeading.id);
    if (heading && article?.contains(heading)) {
      if (location.hash !== pendingHeading.hash) history.replaceState(history.state, '', pendingHeading.hash);
      const focus = pendingHeading.focus;
      pendingHeading = null;
      heading.scrollIntoView({ block: 'start' });
      if (focus) {
        heading.tabIndex = -1;
        heading.focus({ preventScroll: true });
      }
      return;
    }
    if (requestedDocs) return;
    const handbookTab = shell.querySelector('[data-action="docs-mode"][data-mode="ecosystem"]');
    if (handbookTab) {
      if (!handbookTab.classList.contains('active')) {
        requestedDocs = true;
        handbookTab.click();
      }
      return;
    }
    const openDocs = shell.querySelector('.side-panel button[data-view="docs"], .activity-bar button[data-view="docs"]');
    if (!openDocs) return;
    requestedDocs = true;
    openDocs.click();
    const openedTab = app.querySelector('[data-action="docs-mode"][data-mode="ecosystem"]');
    if (openedTab && !openedTab.classList.contains('active')) openedTab.click();
  }

  function queueHeading(hash, focus) {
    const id = headingFrom(hash);
    if (!id) return false;
    pendingHeading = { id, hash, focus };
    requestedDocs = false;
    const shell = app.querySelector('.workbench');
    if (shell) finishHeading(shell);
    return true;
  }

  function enhance() {
    const shell = app.querySelector('.workbench');
    const sidebar = shell?.querySelector('.side-panel');
    if (!sidebar) {
      drawerOpen = false;
      collapsedGroups.clear();
      return;
    }
    syncGroups(sidebar);
    const more = sidebar.querySelector('[data-action="side-more"]');
    if (more && !more.hasAttribute('aria-expanded')) {
      more.setAttribute('aria-label', label('Explorer actions', 'عملیات کاوشگر'));
      more.setAttribute('aria-expanded', 'false');
    }

    if (!shell.querySelector('[data-workbench-sidebar-toggle]')) {
      shell.setAttribute('data-jali-addon-layout', '');
      sidebar.id ||= 'jali-addon-explorer';
      if (!shell.querySelector('[data-jali-explorer-toggle]')) {
        const toggle = button('☰', 'icon-btn jali-addon-explorer-toggle');
        toggle.dataset.jaliExplorerToggle = '';
        toggle.setAttribute('aria-label', label('Workspace explorer', 'کاوشگر فضای کاری'));
        toggle.setAttribute('aria-controls', sidebar.id);
        shell.querySelector('.titlebar-left')?.prepend(toggle);
        const backdrop = document.createElement('div');
        backdrop.className = 'jali-addon-drawer-backdrop';
        backdrop.setAttribute('aria-hidden', 'true');
        sidebar.after(backdrop);
      }
      setDrawer(shell, drawerOpen);
    }

    finishHeading(shell);
  }

  window.addEventListener('click', event => {
    const target = event.target instanceof Element ? event.target : null;
    if (!target || !app.contains(target)) return;
    const shell = target.closest('.workbench');
    const sidebar = target.closest('.side-panel');
    if (target.closest('[data-action="language"]') && app.querySelector('.docs-workspace')) {
      previousHandbookLanguage = document.documentElement.lang;
    }
    const anchor = target.closest('.docs-workspace a[href^="#doc-"]');
    if (anchor && event.button === 0 && !event.altKey && !event.ctrlKey && !event.metaKey && !event.shiftKey) {
      const hash = anchor.getAttribute('href');
      if (!headingFrom(hash)) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      if (headingFrom(location.hash) !== headingFrom(hash)) history.pushState(history.state, '', hash);
      queueHeading(location.hash, true);
      return;
    }

    if (target.closest('[data-jali-explorer-toggle]') && shell) {
      setDrawer(shell, !drawerOpen, drawerOpen);
      if (drawerOpen) shell.querySelector('.side-panel select, .side-panel .nav-link')?.focus();
      return;
    }
    if (target.closest('.jali-addon-drawer-backdrop') && shell) setDrawer(shell, false, true);
    if (!target.closest('.jali-addon-sidebar-menu,[data-action="side-more"]')) dismissMenu();
    const fold = sidebar && target.closest('[data-action="nav-group"]');
    if (fold) {
      const key = groupKey(fold.closest('.nav-group'));
      if (collapsedGroups.has(key)) collapsedGroups.delete(key);
      else collapsedGroups.add(key);
      syncGroups(sidebar);
    }
    const more = sidebar && target.closest('[data-action="side-more"]');
    if (more) toggleSidebarMenu(more);
    if (target.closest('[data-view]')) {
      if (event.isTrusted) pendingHeading = null;
      if (shell && drawerOpen) setDrawer(shell, false);
    }
  }, true);

  window.addEventListener('keydown', event => {
    if (event.key !== 'Escape') return;
    if (app.querySelector('.jali-addon-sidebar-menu')) dismissMenu(true);
    else if (drawerOpen && !document.querySelector('dialog[open], .modal-backdrop')) {
      const shell = app.querySelector('.workbench');
      if (shell) setDrawer(shell, false, true);
    } else return;
    event.preventDefault();
    event.stopImmediatePropagation();
  }, true);

  window.addEventListener('hashchange', event => {
    if (queueHeading(location.hash, false)) event.stopImmediatePropagation();
    else pendingHeading = null;
  }, true);
  new MutationObserver(() => {
    if (previousHandbookLanguage === null || previousHandbookLanguage === document.documentElement.lang) return;
    previousHandbookLanguage = null;
    if (!app.querySelector('.docs-workspace')) return;
    pendingHeading = null;
    if (headingFrom(location.hash)) history.replaceState(history.state, '', '#view=docs');
    app.querySelector('[data-action="refresh-docs"]')?.click();
  }).observe(document.documentElement, { attributes: true, attributeFilter: ['lang'] });
  narrow.addEventListener('change', enhance);
  new MutationObserver(enhance).observe(app, { childList: true, subtree: true });
  queueHeading(location.hash, false);
  enhance();
})();

/* JaliUtils browser runtime. This file is served per project/environment by StageRuntime. */
(function (global) {
  'use strict';

  const CONFIG = __JALI_CONFIG_JSON__;
  const SERVICES = Array.isArray(CONFIG.services) ? CONFIG.services : [];
  const basePath = normalizeBase(CONFIG.basePath || '/');
  const project = String(CONFIG.project || '');
  const environment = String(CONFIG.environment || 'STAGE').toUpperCase();
  const STORE_PREFIX = `jali:${project}:${environment}:local-store:`;

  function normalizeBase(value) {
    let path = String(value || '/');
    if (!path.startsWith('/')) path = `/${path}`;
    if (!path.endsWith('/')) path += '/';
    return path;
  }

  function safeRelativePath(value) {
    const path = String(value || '').replace(/\\/g, '/').replace(/^\/+/, '');
    const parts = path.split('/');
    if (!path || path.length > 1024 || parts.some(part => !part || part === '.' || part === '..')) {
      throw new TypeError('A safe writable relative path is required.');
    }
    return parts;
  }

  function encodePath(value) {
    return safeRelativePath(value).map(encodeURIComponent).join('/');
  }

  class JaliApiError extends Error {
    constructor(message, status, payload) {
      super(message);
      this.name = 'JaliApiError';
      this.status = status;
      this.payload = payload;
    }
  }

  async function parseResponse(response) {
    const text = await response.text();
    let payload = text;
    try { payload = text ? JSON.parse(text) : null; } catch (_) { }
    if (!response.ok) {
      const message = payload && typeof payload === 'object'
        ? (payload.message || payload.error || `HTTP ${response.status}`)
        : (text || `HTTP ${response.status}`);
      throw new JaliApiError(String(message), response.status, payload);
    }
    return payload;
  }

  function resolveProjectUrl(address) {
    const value = String(address || '');
    if (/^[A-Za-z][A-Za-z0-9+.-]*:\/\//.test(value)) return value;
    if (value.startsWith(basePath)) return value;
    return `${basePath}${value.replace(/^\/+/, '')}`;
  }

  async function request(url, options) {
    const response = await fetch(resolveProjectUrl(url), {
      credentials: 'same-origin',
      ...options,
      headers: { Accept: 'application/json', ...(options && options.headers ? options.headers : {}) }
    });
    return parseResponse(response);
  }

  function toInputString(value) {
    if (value == null) return '';
    if (typeof value === 'string') return value;
    if (typeof value === 'object') return JSON.stringify(value);
    return String(value);
  }

  function makeServiceCaller(service) {
    const method = String(service.method || 'GET').toUpperCase();
    const endpoint = `${basePath}${String(service.path || '').replace(/^\/+/, '')}`;
    const declaredInputs = Array.isArray(service.inputs) ? service.inputs : [];

    return async function callWebService(values = {}) {
      if (!values || typeof values !== 'object' || Array.isArray(values)) {
        throw new TypeError('Web Service inputs must be supplied as an object.');
      }
      const query = new URLSearchParams();
      const body = {};
      for (const input of declaredInputs) {
        const source = String(input.source || 'BODY').toUpperCase();
        if (source === 'DEFAULT') continue;
        const name = String(input.name || '').trim();
        if (!name) continue;
        const present = Object.prototype.hasOwnProperty.call(values, name)
          && values[name] !== undefined && values[name] !== null && values[name] !== '';
        if (!present && input.required !== false) {
          throw new TypeError(`Required Web Service input is missing: ${name}`);
        }
        if (!present) continue;
        if (source === 'URL' || method === 'GET' || method === 'DELETE') {
          if (source === 'BODY' && (method === 'GET' || method === 'DELETE')) {
            throw new TypeError(`Input ${name} is configured as BODY, but ${method} requests cannot send a JSON body. Change it to URL in the Web Services panel.`);
          }
          query.set(name, toInputString(values[name]));
        } else {
          body[name] = values[name];
        }
      }
      const queryString = query.toString();
      const url = `${endpoint}${queryString ? `?${queryString}` : ''}`;
      const options = { method, headers: { Accept: 'application/json' } };
      if (Object.keys(body).length) {
        options.headers['Content-Type'] = 'application/json';
        options.body = JSON.stringify(body);
      }
      return request(url, options);
    };
  }

  function clone(value) {
    if (value === undefined) return undefined;
    return JSON.parse(JSON.stringify(value));
  }

  function tableKey(name) {
    const table = String(name || '').trim();
    if (!/^[A-Za-z][A-Za-z0-9_-]{0,63}$/.test(table)) {
      throw new TypeError('Table names must begin with a letter and contain only letters, numbers, _ or -.');
    }
    return STORE_PREFIX + table.toLowerCase();
  }

  function readTable(name, mustExist = true) {
    const key = tableKey(name);
    const raw = global.localStorage.getItem(key);
    if (raw == null) {
      if (mustExist) throw new Error(`Local table does not exist: ${name}`);
      return [];
    }
    try {
      const rows = JSON.parse(raw);
      if (!Array.isArray(rows)) throw new Error('Stored table is not an array.');
      return rows;
    } catch (error) {
      throw new Error(`Could not read local table ${name}: ${error.message}`);
    }
  }

  function writeTable(name, rows) {
    try { global.localStorage.setItem(tableKey(name), JSON.stringify(rows)); }
    catch (error) {
      if (error && (error.name === 'QuotaExceededError' || error.name === 'NS_ERROR_DOM_QUOTA_REACHED')) {
        throw new Error('Jali local storage is full. Remove old rows or store large files on the server.');
      }
      throw error;
    }
  }

  function matches(row, where) {
    if (typeof where === 'function') return !!where(clone(row));
    if (where == null) return true;
    if (typeof where !== 'object' || Array.isArray(where)) return row && row.id === where;
    return Object.entries(where).every(([key, value]) => row && row[key] === value);
  }

  const dataStore = Object.freeze({
    createTable(name) {
      const key = tableKey(name);
      if (global.localStorage.getItem(key) != null) return false;
      writeTable(name, []);
      return true;
    },
    tables() {
      const names = [];
      for (let index = 0; index < global.localStorage.length; index++) {
        const key = global.localStorage.key(index);
        if (key && key.startsWith(STORE_PREFIX)) names.push(key.slice(STORE_PREFIX.length));
      }
      return names.sort();
    },
    insert(name, value) {
      const rows = readTable(name);
      const items = Array.isArray(value) ? value : [value];
      const inserted = items.map(item => {
        if (!item || typeof item !== 'object' || Array.isArray(item)) {
          throw new TypeError('Each inserted row must be an object.');
        }
        const row = clone(item);
        if (row.id == null) row.id = rows.reduce((max, current) => Math.max(max, Number(current.id) || 0), 0) + 1;
        rows.push(row);
        return clone(row);
      });
      writeTable(name, rows);
      return Array.isArray(value) ? inserted : inserted[0];
    },
    select(name, where = null) {
      return readTable(name).filter(row => matches(row, where)).map(clone);
    },
    update(name, where, changes) {
      if (!changes || typeof changes !== 'object' || Array.isArray(changes)) {
        throw new TypeError('Update values must be an object.');
      }
      const rows = readTable(name);
      let count = 0;
      for (let index = 0; index < rows.length; index++) {
        if (matches(rows[index], where)) {
          rows[index] = { ...rows[index], ...clone(changes) };
          count++;
        }
      }
      if (count) writeTable(name, rows);
      return count;
    },
    delete(name, where) {
      const rows = readTable(name);
      const kept = rows.filter(row => !matches(row, where));
      const removed = rows.length - kept.length;
      if (removed) writeTable(name, kept);
      return removed;
    },
    first(name, where = null) {
      const row = readTable(name).find(item => matches(item, where));
      return row === undefined ? null : clone(row);
    },
    count(name, where = null) {
      return readTable(name).filter(row => matches(row, where)).length;
    },
    clearTable(name) {
      const count = readTable(name).length;
      writeTable(name, []);
      return count;
    },
    dropTable(name) {
      const key = tableKey(name);
      if (global.localStorage.getItem(key) == null) return false;
      global.localStorage.removeItem(key);
      return true;
    }
  });

  function getFileUrl(path) {
    return `${basePath}writable/${encodePath(path)}`;
  }

  function getDownloadUrl(path) {
    return `${getFileUrl(path)}?download=1`;
  }

  async function uploadFile(file, relativePath, options = {}) {
    if (!(file instanceof Blob)) throw new TypeError('uploadFile expects a File or Blob.');
    const target = relativePath || (typeof File !== 'undefined' && file instanceof File ? file.name : 'upload.bin');
    const url = `${basePath}__jali/upload?path=${encodeURIComponent(safeRelativePath(target).join('/'))}`
      + (options.overwrite ? '&overwrite=true' : '');
    const response = await fetch(url, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': file.type || 'application/octet-stream', 'Accept': 'application/json' },
      body: file
    });
    return parseResponse(response);
  }

  async function downloadFile(path, fileName) {
    const response = await fetch(getFileUrl(path), { credentials: 'same-origin' });
    if (!response.ok) return parseResponse(response);
    const blob = await response.blob();
    const link = document.createElement('a');
    const objectUrl = URL.createObjectURL(blob);
    link.href = objectUrl;
    link.download = fileName || safeRelativePath(path).at(-1);
    link.style.display = 'none';
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(objectUrl), 1000);
    return { success: true, fileName: link.download, size: blob.size };
  }

  async function retrieveFileByAddress(address) {
    const value = String(address || '');
    const url = /^[A-Za-z][A-Za-z0-9+.-]*:\/\//.test(value)
      ? value
      : value.startsWith(`${basePath}writable/`) ? value
      : value.startsWith('/writable/') ? `${basePath}${value.replace(/^\/+/, '')}`
      : getFileUrl(value);
    const response = await fetch(url, { credentials: 'same-origin' });
    if (!response.ok) return parseResponse(response);
    return response.blob();
  }

  const webServices = Object.create(null);
  for (const service of SERVICES) {
    const fn = makeServiceCaller(service);
    webServices[service.name] = fn;
    if (service.functionName && !Object.prototype.hasOwnProperty.call(global, service.functionName)) {
      global[service.functionName] = fn;
    }
  }

  const api = Object.freeze({
    getInfoFromApi: request,
    callService(name, inputs) {
      if (!Object.prototype.hasOwnProperty.call(webServices, name)) throw new Error(`No active Web Service named ${name} is available in this ${environment} release.`);
      return webServices[name](inputs || {});
    }
  });

  const existing = global.JaliUtils && typeof global.JaliUtils === 'object' ? global.JaliUtils : {};
  global.JaliUtils = Object.freeze({
    ...existing,
    projectCode: project,
    environment,
    basePath,
    webServices: Object.freeze(webServices),
    webServiceDefinitions: Object.freeze(SERVICES.map(service => Object.freeze({
      ...service,
      inputs: Object.freeze((service.inputs || []).map(input => Object.freeze({ ...input })))
    }))),
    dataStore,
    getInfoFromApi: api.getInfoFromApi,
    callService: api.callService,
    getFileUrl,
    fileUrl: getFileUrl,
    imageUrl: getFileUrl,
    downloadUrl: getDownloadUrl,
    localDB: dataStore,
    dataStorage: dataStore,
    retrieveFileByAddress,
    uploadFile,
    downloadFile,
    JaliApiError
  });
})(globalThis);

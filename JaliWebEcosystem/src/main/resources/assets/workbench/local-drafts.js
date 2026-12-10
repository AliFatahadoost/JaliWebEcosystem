(() => {
  'use strict';

  const storeName = 'artifacts';
  let connection = null;
  let status = 'checking';

  function setStatus(next) {
    if (status === next) return;
    status = next;
    document.dispatchEvent(new Event('jali:draft-storage'));
  }

  function open() {
    if (connection) return connection;
    connection = new Promise((resolve, reject) => {
      const request = indexedDB.open('jali-workbench-drafts', 1);
      let blocked = false;
      request.onupgradeneeded = () => {
        const store = request.result.createObjectStore(storeName, { keyPath: 'key' });
        store.createIndex('workspace', 'workspace');
      };
      request.onblocked = () => {
        blocked = true;
        reject(new Error('Browser draft store is busy.'));
      };
      request.onerror = () => reject(request.error);
      request.onsuccess = () => {
        const database = request.result;
        if (blocked) {
          database.close();
          return;
        }
        database.onversionchange = database.onclose = () => {
          database.close();
          connection = null;
          setStatus('unavailable');
        };
        setStatus('ready');
        resolve(database);
      };
    }).catch(error => {
      connection = null;
      setStatus('unavailable');
      throw error;
    });
    return connection;
  }

  async function transaction(mode, requestFor) {
    const database = await open();
    try {
      const result = await new Promise((resolve, reject) => {
        const tx = database.transaction(storeName, mode);
        tx.onabort = () => reject(tx.error || new Error('Draft transaction aborted.'));
        const request = requestFor(tx.objectStore(storeName));
        tx.oncomplete = () => resolve(request.result);
      });
      setStatus('ready');
      return result;
    } catch (error) {
      setStatus('unavailable');
      throw error;
    }
  }

  async function change(key, expectedRevision, nextRecord) {
    const database = await open();
    try {
      const nextRevision = nextRecord ? crypto.randomUUID() : null;
      const revision = await new Promise((resolve, reject) => {
        const tx = database.transaction(storeName, 'readwrite');
        const store = tx.objectStore(storeName);
        const current = store.get(key);
        let conflict = false;
        current.onsuccess = () => {
          const currentRevision = current.result ? (current.result.revision ?? 0) : null;
          if (currentRevision !== expectedRevision) {
            conflict = true;
            return;
          }
          try {
            if (nextRecord) store.put({ ...nextRecord, revision: nextRevision });
            else if (current.result) store.delete(key);
          } catch (error) {
            reject(error);
            tx.abort();
          }
        };
        tx.onabort = () => reject(tx.error || new Error('Draft transaction aborted.'));
        tx.oncomplete = () => {
          if (!conflict) return resolve(nextRevision);
          const error = new Error('The local draft changed in another editor.');
          error.name = 'DraftChangedError';
          reject(error);
        };
      });
      setStatus('ready');
      return revision;
    } catch (error) {
      if (error.name !== 'DraftChangedError') setStatus('unavailable');
      throw error;
    }
  }

  window.JaliDrafts = Object.freeze({
    initialize: () => open().then(() => undefined),
    getStorageStatus: () => status,
    get: key => transaction('readonly', store => store.get(key)),
    list: workspace => transaction('readonly', store => store.index('workspace').getAll(workspace)),
    save: (record, expectedRevision) => change(record.key, expectedRevision, record),
    remove: (key, expectedRevision) => change(key, expectedRevision, null)
  });
})();

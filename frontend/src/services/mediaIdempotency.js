export function createMediaIdempotencyKey(suppliedKey) {
  return suppliedKey || globalThis.crypto?.randomUUID?.()
    || `${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

export function getOrCreateMediaIdempotencyKeys(currentKeys, fileCount) {
  if (currentKeys?.length === fileCount) return currentKeys;
  return Array.from({ length: fileCount }, () => createMediaIdempotencyKey());
}

const uploadOperationStorageKey = userId => `fitflow.media.pending-upload.v1:${userId}`;

function describeFiles(files) {
  return files.map(({ name, size, type, lastModified }) => ({
    name,
    size,
    type,
    lastModified,
  }));
}

export function getOrCreatePersistentMediaUploadKeys(storage, userId, files) {
  if (!files.length) return [];
  const key = uploadOperationStorageKey(userId);
  const descriptors = describeFiles(files);
  const serialized = storage.getItem(key);
  if (serialized !== null) {
    const pending = JSON.parse(serialized);
    if (JSON.stringify(pending.files) === JSON.stringify(descriptors)
        && Array.isArray(pending.keys)
        && pending.keys.length === files.length
        && pending.keys.every(value => typeof value === 'string' && value.length > 0)) {
      return pending.keys;
    }
  }

  const keys = Array.from({ length: files.length }, () => createMediaIdempotencyKey());
  storage.setItem(key, JSON.stringify({ files: descriptors, keys }));
  return keys;
}

export function clearPersistentMediaUploadKeys(storage, userId) {
  storage.removeItem(uploadOperationStorageKey(userId));
}

export async function retryMediaUpload(request) {
  try {
    return await request();
  } catch (error) {
    if (error?.response?.status !== 503) throw error;
    return request();
  }
}

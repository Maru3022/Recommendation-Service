export function createMediaIdempotencyKey(suppliedKey) {
  return suppliedKey || globalThis.crypto?.randomUUID?.()
    || `${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

export function getOrCreateMediaIdempotencyKeys(currentKeys, fileCount) {
  if (currentKeys?.length === fileCount) return currentKeys;
  return Array.from({ length: fileCount }, () => createMediaIdempotencyKey());
}

export async function retryMediaUpload(request) {
  try {
    return await request();
  } catch (error) {
    if (error?.response?.status !== 503) throw error;
    return request();
  }
}

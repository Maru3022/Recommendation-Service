import test from 'node:test';
import assert from 'node:assert/strict';
import {
  createMediaIdempotencyKey,
  clearPersistentMediaUploadKeys,
  getOrCreateMediaIdempotencyKeys,
  getOrCreatePersistentMediaUploadKeys,
  retryMediaUpload,
} from './mediaIdempotency.js';

test('media retries preserve the supplied idempotency key', () => {
  const first = createMediaIdempotencyKey('media-upload-1');
  const retry = createMediaIdempotencyKey('media-upload-1');
  assert.equal(first, 'media-upload-1');
  assert.equal(retry, 'media-upload-1');
});

test('a publication retry reuses its upload keys until the selected files change', () => {
  const first = getOrCreateMediaIdempotencyKeys(null, 2);
  const retry = getOrCreateMediaIdempotencyKeys(first, 2);
  const changedSelection = getOrCreateMediaIdempotencyKeys(first, 1);

  assert.deepEqual(retry, first);
  assert.notDeepEqual(changedSelection, first);
});

test('pending upload keys survive reload and are cleared after successful publication', () => {
  const values = new Map();
  const storage = {
    getItem: key => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
    removeItem: key => values.delete(key),
  };
  const files = [{ name: 'photo.png', size: 12, type: 'image/png', lastModified: 42 }];

  const first = getOrCreatePersistentMediaUploadKeys(storage, 'user-1', files);
  const afterReload = getOrCreatePersistentMediaUploadKeys(storage, 'user-1', files);

  assert.deepEqual(afterReload, first);
  assert.notDeepEqual(
    getOrCreatePersistentMediaUploadKeys(storage, 'user-1', [{ ...files[0], size: 13 }]),
    first,
  );
  clearPersistentMediaUploadKeys(storage, 'user-1');
  assert.equal(values.size, 0);
});

test('a transient retry resends the same request and idempotency key', async () => {
  const keys = [];
  let attempts = 0;
  const request = async () => {
    keys.push('stable-upload-key');
    attempts += 1;
    if (attempts === 1) throw { response: { status: 503 } };
    return { data: { url: '/api/v1/media/object' } };
  };

  const result = await retryMediaUpload(request);

  assert.deepEqual(keys, ['stable-upload-key', 'stable-upload-key']);
  assert.equal(result.data.url, '/api/v1/media/object');
});

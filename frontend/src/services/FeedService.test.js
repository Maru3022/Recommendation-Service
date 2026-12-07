import test from 'node:test';
import assert from 'node:assert/strict';
import { createMediaIdempotencyKey } from './mediaIdempotency.js';

test('media retries preserve the supplied idempotency key', () => {
  const first = createMediaIdempotencyKey('media-upload-1');
  const retry = createMediaIdempotencyKey('media-upload-1');
  assert.equal(first, 'media-upload-1');
  assert.equal(retry, 'media-upload-1');
});

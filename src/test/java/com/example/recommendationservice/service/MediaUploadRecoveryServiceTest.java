package com.example.recommendationservice.service;

import com.example.recommendationservice.repository.MediaUploadReceiptRepository;
import com.example.recommendationservice.storage.ObjectStorageService;
import com.example.recommendationservice.storage.StoredObjectMetadata;
import com.example.recommendationservice.storage.StoredObjectPage;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.Mockito.*;

class MediaUploadRecoveryServiceTest {
    @Test
    void deletesOnlyExpiredIdempotentObjectsWithoutReceipts() {
        ObjectStorageService storage = mock(ObjectStorageService.class);
        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        Instant now = Instant.parse("2026-12-07T12:00:00Z");
        String expired = idempotentObjectKey("a".repeat(64));
        String recent = idempotentObjectKey("b".repeat(64));
        String recorded = idempotentObjectKey("c".repeat(64));
        String nonIdempotent = "u-" + "d".repeat(64) + "-PRIVATE-random.png";
        when(storage.listObjects("u-", null)).thenReturn(new StoredObjectPage(List.of(
                new StoredObjectMetadata(expired, now.minus(Duration.ofHours(25))),
                new StoredObjectMetadata(recent, now.minus(Duration.ofHours(1))),
                new StoredObjectMetadata(recorded, now.minus(Duration.ofHours(25))),
                new StoredObjectMetadata(nonIdempotent, now.minus(Duration.ofDays(10)))), null));
        when(receipts.existsByObjectKey(recorded)).thenReturn(true);
        MediaUploadRecoveryService recovery = new MediaUploadRecoveryService(
                storage, receipts, Duration.ofHours(24),
                Clock.fixed(now, ZoneOffset.UTC));

        recovery.cleanupOrphanedUploads();

        verify(storage).delete(expired);
        verify(storage, never()).delete(recent);
        verify(storage, never()).delete(recorded);
        verify(storage, never()).delete(nonIdempotent);
    }

    private String idempotentObjectKey(String hash) {
        return "u-" + "0".repeat(64) + "-PRIVATE-" + hash + ".png";
    }
}

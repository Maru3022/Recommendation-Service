package com.example.recommendationservice.service;

import com.example.recommendationservice.repository.MediaUploadReceiptRepository;
import com.example.recommendationservice.storage.ObjectStorageService;
import com.example.recommendationservice.storage.StoredObjectMetadata;
import com.example.recommendationservice.storage.StoredObjectPage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

@Service
@ConditionalOnProperty(name = "fitflow.storage.type", havingValue = "s3")
public class MediaUploadRecoveryService {
    private static final Logger log = LoggerFactory.getLogger(MediaUploadRecoveryService.class);
    private static final Pattern IDEMPOTENT_MEDIA_KEY = Pattern.compile(
            "^u-[a-f0-9]{64}-(?:PUBLIC|PRIVATE)-[a-f0-9]{64}\\.(?:jpg|jpeg|png|webp|mp4|webm|pdf|txt|docx|xlsx)$");

    private final ObjectStorageService objectStorage;
    private final MediaUploadReceiptRepository receipts;
    private final Duration orphanGracePeriod;
    private final Clock clock;

    @Autowired
    public MediaUploadRecoveryService(
            ObjectStorageService objectStorage,
            MediaUploadReceiptRepository receipts,
            @Value("${fitflow.media.orphan-grace-period:PT24H}") Duration orphanGracePeriod) {
        this(objectStorage, receipts, orphanGracePeriod, Clock.systemUTC());
    }

    public MediaUploadRecoveryService(
            ObjectStorageService objectStorage,
            MediaUploadReceiptRepository receipts,
            Duration orphanGracePeriod,
            Clock clock) {
        this.objectStorage = objectStorage;
        this.receipts = receipts;
        this.orphanGracePeriod = orphanGracePeriod;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${fitflow.media.orphan-sweep-interval:PT1H}")
    public void cleanupOrphanedUploads() {
        Instant cutoff = clock.instant().minus(orphanGracePeriod);
        String continuationToken = null;
        do {
            StoredObjectPage page = objectStorage.listObjects("u-", continuationToken);
            for (StoredObjectMetadata object : page.objects()) {
                if (!IDEMPOTENT_MEDIA_KEY.matcher(object.key()).matches()
                        || object.lastModified() == null
                        || !object.lastModified().isBefore(cutoff)
                        || receipts.existsByObjectKey(object.key())) {
                    continue;
                }
                objectStorage.delete(object.key());
                log.info("Removed orphaned idempotent media object after grace period");
            }
            continuationToken = page.continuationToken();
        } while (continuationToken != null && !continuationToken.isBlank());
    }
}

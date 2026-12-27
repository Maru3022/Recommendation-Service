package com.example.recommendationservice.repository;

import com.example.recommendationservice.model.MediaUploadReceipt;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface MediaUploadReceiptRepository extends JpaRepository<MediaUploadReceipt, String> {
    Optional<MediaUploadReceipt> findByOwnerHashAndIdempotencyKey(String ownerHash, String idempotencyKey);
    boolean existsByObjectKey(String objectKey);
    long deleteByObjectKey(String objectKey);
}

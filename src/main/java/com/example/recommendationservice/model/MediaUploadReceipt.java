package com.example.recommendationservice.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "media_upload_receipts",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_media_upload_owner_key",
                columnNames = {"owner_hash", "idempotency_key"}))
@Getter
@Setter
@NoArgsConstructor
public class MediaUploadReceipt {
    @Id
    @Column(name = "receipt_id", nullable = false, length = 128)
    private String receiptId;

    @Column(name = "owner_hash", nullable = false, length = 128)
    private String ownerHash;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "payload_hash", nullable = false, length = 64)
    private String payloadHash;

    @Column(name = "object_key", nullable = false, length = 512)
    private String objectKey;

    @Column(name = "visibility", nullable = false, length = 16)
    private String visibility;

    @Column(name = "content_type", nullable = false, length = 128)
    private String contentType;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}

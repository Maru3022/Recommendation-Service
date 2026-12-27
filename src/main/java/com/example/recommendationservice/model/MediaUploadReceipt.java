package com.example.recommendationservice.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;

@Entity
@Table(name = "media_upload_receipts",
        uniqueConstraints = @UniqueConstraint(name = "uk_media_upload_owner_key",
                columnNames = {"owner_hash", "idempotency_key"}))
public class MediaUploadReceipt {
    @Id
    @Column(name = "receipt_id", nullable = false, length = 64)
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
    public String getReceiptId() { return receiptId; }
    public void setReceiptId(String receiptId) { this.receiptId = receiptId; }
    public String getOwnerHash() { return ownerHash; }
    public void setOwnerHash(String ownerHash) { this.ownerHash = ownerHash; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getPayloadHash() { return payloadHash; }
    public void setPayloadHash(String payloadHash) { this.payloadHash = payloadHash; }
    public String getObjectKey() { return objectKey; }
    public void setObjectKey(String objectKey) { this.objectKey = objectKey; }
    public String getVisibility() { return visibility; }
    public void setVisibility(String visibility) { this.visibility = visibility; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}

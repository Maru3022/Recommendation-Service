package com.example.recommendationservice.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.InputStream;
import java.util.Optional;

@Service
@ConditionalOnProperty(name = "fitflow.storage.type", havingValue = "s3")
public class S3ObjectStorageService implements ObjectStorageService {

    private final S3Client s3Client;
    private final String bucket;

    public S3ObjectStorageService(S3Client s3Client,
                                  @Value("${fitflow.storage.s3.bucket}") String bucket) {
        this.s3Client = s3Client;
        this.bucket = bucket;
    }

    @Override
    public void upload(String objectKey, InputStream content, long contentLength, String contentType) {
        try {
            s3Client.putObject(PutObjectRequest.builder()
                            .bucket(bucket).key(objectKey).contentType(contentType).build(),
                    RequestBody.fromInputStream(content, contentLength));
        } catch (SdkException e) {
            throw new IllegalStateException("Object storage upload failed", e);
        }
    }

    @Override
    public Optional<StoredObject> download(String objectKey) {
        try {
            var metadata = s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(bucket).key(objectKey).build());
            return Optional.of(new StoredObject(
                    () -> s3Client.getObject(GetObjectRequest.builder()
                            .bucket(bucket).key(objectKey).build()),
                    metadata.contentType(), metadata.contentLength()));
        } catch (S3Exception e) {
            if (e.statusCode() == 404) return Optional.empty();
            throw new IllegalStateException("Object storage download failed", e);
        } catch (SdkException e) {
            throw new IllegalStateException("Object storage download failed", e);
        }
    }

    @Override
    public void delete(String objectKey) {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
        } catch (SdkException e) {
            throw new IllegalStateException("Object storage delete failed", e);
        }
    }

    @Override
    public StoredObjectPage listObjects(String prefix, String continuationToken) {
        try {
            ListObjectsV2Request.Builder request = ListObjectsV2Request.builder()
                    .bucket(bucket)
                    .prefix(prefix);
            if (continuationToken != null && !continuationToken.isBlank()) request.continuationToken(continuationToken);
            var response = s3Client.listObjectsV2(request.build());
            return new StoredObjectPage(
                    response.contents().stream()
                            .map(object -> new StoredObjectMetadata(object.key(), object.lastModified()))
                            .toList(),
                    Boolean.TRUE.equals(response.isTruncated()) ? response.nextContinuationToken() : null);
        } catch (SdkException e) {
            throw new IllegalStateException("Object storage listing failed", e);
        }
    }
}

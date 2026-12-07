package com.example.recommendationservice.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.BucketLifecycleConfiguration;
import software.amazon.awssdk.services.s3.model.LifecycleRule;
import software.amazon.awssdk.services.s3.model.LifecycleRuleFilter;
import software.amazon.awssdk.services.s3.model.PutBucketLifecycleConfigurationRequest;
import software.amazon.awssdk.services.s3.model.ExpirationStatus;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.io.InputStream;
import java.util.Optional;
import java.time.Duration;
import java.net.URI;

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
            s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(bucket)
                            .key(objectKey)
                            .contentType(contentType)
                            .build(),
                    RequestBody.fromInputStream(content, contentLength));
        } catch (SdkException e) {
            throw new MediaStorageException("Media storage unavailable while uploading: " + objectKey, e);
        }
    }

    @Override
    public Optional<StoredObject> download(String objectKey) {
        try {
            var response = s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build());
            return Optional.of(new StoredObject(
                    () -> s3Client.getObject(GetObjectRequest.builder()
                            .bucket(bucket)
                            .key(objectKey)
                            .build()),
                    response.contentType(),
                    response.contentLength()));
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw new MediaStorageException("Cannot download object: " + objectKey, e);
        } catch (SdkException e) {
            throw new MediaStorageException("Cannot download object: " + objectKey, e);
        }
    }

    @Override
    public void delete(String objectKey) {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build());
        } catch (SdkException e) {
            throw new MediaStorageException("Media storage unavailable while deleting: " + objectKey, e);
        }
    }

    @Override
    public StoredObjectPage listObjects(String prefix, String continuationToken) {
        try {
            var request = ListObjectsV2Request.builder()
                            .bucket(bucket)
                            .prefix(prefix)
                            .continuationToken(continuationToken)
                            .build();
            var response = s3Client.listObjectsV2(request);
            return new StoredObjectPage(
                    response.contents().stream()
                            .map(object -> new StoredObjectMetadata(
                                    object.key(), object.lastModified()))
                            .toList(),
                    response.isTruncated() ? response.nextContinuationToken() : null);
        } catch (SdkException e) {
            throw new MediaStorageException("Cannot list media objects", e);
        }
    }

    public void applyLifecycle(int expireAfterDays) {
        s3Client.putBucketLifecycleConfiguration(
                PutBucketLifecycleConfigurationRequest.builder()
                        .bucket(bucket)
                        .lifecycleConfiguration(BucketLifecycleConfiguration.builder()
                                .rules(LifecycleRule.builder()
                                        .id("fitflow-media-expiration")
                                        .status(ExpirationStatus.ENABLED)
                                        .filter(LifecycleRuleFilter.builder()
                                                .prefix("u-")
                                                .build())
                                        .expiration(expiration -> expiration.days(expireAfterDays))
                                        .build())
                                .build())
                        .build());
    }

    public Optional<String> presignDownload(String objectKey, Duration ttl,
                                             URI endpoint, String accessKey, String secretKey) {
        try (S3Presigner presigner = S3Presigner.builder()
                .endpointOverride(endpoint)
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        .build())
                .build()) {
            PresignedGetObjectRequest presigned = presigner.presignGetObject(
                    GetObjectPresignRequest.builder()
                            .signatureDuration(ttl)
                            .getObjectRequest(GetObjectRequest.builder()
                                    .bucket(bucket)
                                    .key(objectKey)
                                    .build())
                            .build());
            return Optional.of(presigned.url().toString());
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}

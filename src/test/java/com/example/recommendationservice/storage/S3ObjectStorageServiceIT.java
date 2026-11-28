package com.example.recommendationservice.storage;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
class S3ObjectStorageServiceIT {

    private static final String BUCKET = "fitflow-media-integration-test";

    @Container
    private static final LocalStackContainer LOCALSTACK = new LocalStackContainer(
            DockerImageName.parse(
                    "localstack/localstack:4.14.0@sha256:3ebc37595918b8accb852f8048fef2aff047d465167edd655528065b07bc364a")
                    .asCompatibleSubstituteFor("localstack/localstack"))
            .withServices(LocalStackContainer.Service.S3);

    private static S3Client s3Client;
    private static S3ObjectStorageService storage;

    @BeforeAll
    static void createBucket() {
        s3Client = S3Client.builder()
                .endpointOverride(LOCALSTACK.getEndpointOverride(LocalStackContainer.Service.S3))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(
                                LOCALSTACK.getAccessKey(),
                                LOCALSTACK.getSecretKey())))
                .region(Region.of(LOCALSTACK.getRegion()))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        .build())
                .build();
        s3Client.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
        storage = new S3ObjectStorageService(s3Client, BUCKET);
    }

    @AfterAll
    static void closeClient() {
        if (s3Client != null) {
            s3Client.close();
        }
    }

    @Test
    void streamsUploadDownloadAndDeleteAgainstS3CompatibleServer() throws Exception {
        String key = "integration/streamed-media.txt";
        byte[] expected = "FitFlow S3 streaming integration".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        storage.upload(key, new ByteArrayInputStream(expected), expected.length, "text/plain");

        Optional<StoredObject> downloaded = storage.download(key);
        assertTrue(downloaded.isPresent());
        assertEquals("text/plain", downloaded.get().contentType());
        assertEquals(expected.length, downloaded.get().contentLength());
        try (InputStream input = downloaded.get().content().getInputStream()) {
            assertArrayEquals(expected, input.readAllBytes());
        }

        storage.delete(key);
        assertTrue(storage.download(key).isEmpty());
    }
}

package com.example.recommendationservice.storage;

import com.example.recommendationservice.controller.MediaController;
import com.example.recommendationservice.repository.MediaUploadReceiptRepository;
import com.example.recommendationservice.service.MediaUploadRecoveryService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.net.URI;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import software.amazon.awssdk.services.s3.model.GetBucketLifecycleConfigurationRequest;

@Testcontainers
class S3ObjectStorageServiceIT {

    private static final String BUCKET = "fitflow-media-integration-test";
    private static final String ACCESS_KEY = "fitflow-test-access";
    private static final String SECRET_KEY = "fitflow-test-secret";

    @Container
    private static final GenericContainer<?> SEAWEEDFS = new GenericContainer<>(
            DockerImageName.parse(
                    System.getProperty("fitflow.s3.test.image",
                            System.getenv().getOrDefault("FITFLOW_S3_TEST_IMAGE",
                                    "recommendation-seaweedfs:security-test"))))
            .withEnv("AWS_ACCESS_KEY_ID", ACCESS_KEY)
            .withEnv("AWS_SECRET_ACCESS_KEY", SECRET_KEY)
            .withExposedPorts(8333)
            .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(3)));

    private static S3Client s3Client;
    private static S3ObjectStorageService storage;

    @BeforeAll
    static void createBucket() {
        s3Client = S3Client.builder()
                .endpointOverride(URI.create(
                        "http://" + SEAWEEDFS.getHost() + ":" + SEAWEEDFS.getMappedPort(8333)))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY)))
                .region(Region.US_EAST_1)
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
    void streamsUploadDownloadAndDeleteAgainstSeaweedFsS3CompatibleServer() throws Exception {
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

    @Test
    void repeatedPutAndDeleteRequestsAreSafeForTheSameObjectKey() throws Exception {
        String key = "integration/retry-" + UUID.randomUUID() + ".txt";
        byte[] first = "first attempt".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] retry = "retried request".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        storage.upload(key, new ByteArrayInputStream(first), first.length, "text/plain");
        storage.upload(key, new ByteArrayInputStream(retry), retry.length, "text/plain");

        StoredObject downloaded = storage.download(key).orElseThrow();
        try (InputStream input = downloaded.content().getInputStream()) {
            assertArrayEquals(retry, input.readAllBytes());
        }

        storage.delete(key);
        storage.delete(key);
        assertTrue(storage.download(key).isEmpty());
    }

    @Test
    void repeatedUploadWithStableIdempotencyKeyDoesNotCreateAnOrphanObject() throws Exception {
        MediaController media = new MediaController(
                System.getProperty("java.io.tmpdir"),
                Optional.of(storage));
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile("file", "avatar.png", "image/png", png);

        String firstUrl = media.upload("alice", file, "avatar-upload-1")
                .getBody().get("url");
        String retryUrl = media.upload("alice", file, "avatar-upload-1")
                .getBody().get("url");

        assertEquals(firstUrl, retryUrl);
        String key = firstUrl.substring("/api/v1/media/".length());
        assertTrue(storage.download(key).isPresent());
    }

    @Test
    void listsAndDeletesAnExpiredOrphanUpload() {
        String key = "u-" + "0".repeat(64) + "-PRIVATE-" + "e".repeat(64) + ".png";
        byte[] content = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        storage.upload(key, new ByteArrayInputStream(content), content.length, "image/png");

        assertTrue(storage.listObjects("u-", null).objects().stream()
                .anyMatch(object -> object.key().equals(key)));

        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        when(receipts.existsByObjectKey(key)).thenReturn(false);
        MediaUploadRecoveryService recovery = new MediaUploadRecoveryService(
                storage,
                receipts,
                Duration.ZERO,
                Clock.fixed(Instant.now().plus(Duration.ofDays(1)), ZoneOffset.UTC));
        recovery.cleanupOrphanedUploads();

        assertTrue(storage.download(key).isEmpty());
    }

    @Test
    void recoverySweeperRemovesExpiredOrphanFromSeaweedFs() {
        String key = "u-" + "0".repeat(64) + "-PRIVATE-" + "e".repeat(64) + ".png";
        byte[] content = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        storage.upload(key, new ByteArrayInputStream(content), content.length, "image/png");
        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        when(receipts.existsByObjectKey(key)).thenReturn(false);
        MediaUploadRecoveryService recovery = new MediaUploadRecoveryService(
                storage,
                receipts,
                Duration.ZERO,
                Clock.fixed(Instant.now().plus(Duration.ofDays(1)), ZoneOffset.UTC));

        recovery.cleanupOrphanedUploads();

        assertTrue(storage.download(key).isEmpty());
    }

    @Test
    void mediaKeysAreOwnerScopedAndAnotherOwnerCannotDeleteThem() throws Exception {
        MediaController media = new MediaController(
                System.getProperty("java.io.tmpdir"),
                Optional.of(storage));
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile("file", "avatar.png", "image/png", png);

        String aliceKey = media.upload("alice", file).getBody().get("url")
                .substring("/api/v1/media/".length());
        String bobKey = media.upload("bob", file).getBody().get("url")
                .substring("/api/v1/media/".length());

        assertTrue(aliceKey.startsWith("u-"));
        assertTrue(bobKey.startsWith("u-"));
        assertNotEquals(aliceKey, bobKey);
        assertEquals(404, media.delete("bob", aliceKey).getStatusCode().value());
        assertTrue(storage.download(aliceKey).isPresent());
        assertEquals(204, media.delete("alice", aliceKey).getStatusCode().value());
        assertTrue(storage.download(aliceKey).isEmpty());
        assertTrue(storage.download(bobKey).isPresent());
    }

    @Test
    void lifecycleAndPresignedDownloadAreAvailable() {
        String key = "integration/presigned.txt";
        byte[] content = "presigned".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        storage.upload(key, new ByteArrayInputStream(content), content.length, "text/plain");

        storage.applyLifecycle(30);
        var lifecycle = s3Client.getBucketLifecycleConfiguration(
                GetBucketLifecycleConfigurationRequest.builder().bucket(BUCKET).build());
        assertTrue(lifecycle.rules().stream()
                .anyMatch(rule -> rule.id().equals("fitflow-media-expiration")));

        URI endpoint = URI.create(
                "http://" + SEAWEEDFS.getHost() + ":" + SEAWEEDFS.getMappedPort(8333));
        Optional<String> presigned = storage.presignDownload(
                key, Duration.ofMinutes(10), endpoint, ACCESS_KEY, SECRET_KEY);
        assertTrue(presigned.isPresent());
        assertTrue(presigned.orElseThrow().contains(BUCKET));
        assertTrue(presigned.orElseThrow().contains(key));
    }
}

package com.example.recommendationservice.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.nio.file.*;
import java.util.Map;
import java.util.UUID;
import java.util.Locale;
import java.util.Optional;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;
import com.example.recommendationservice.storage.ObjectStorageService;
import com.example.recommendationservice.storage.StoredObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import com.example.recommendationservice.model.MediaUploadReceipt;
import com.example.recommendationservice.repository.MediaUploadReceiptRepository;
import java.util.concurrent.ConcurrentHashMap;
import java.time.Instant;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/v1/media")
public class MediaController {
    private static final Pattern S3_MEDIA_KEY = Pattern.compile(
            "^u-[a-f0-9]{64}-(PUBLIC|PRIVATE)-[0-9a-fA-F-]+\\.(?:jpg|jpeg|png|webp|mp4|webm|pdf|txt|docx|xlsx|bin)$");

    private static final Pattern IDEMPOTENCY_KEY_PATTERN = Pattern.compile("^[A-Za-z0-9._~-]{1,128}$");

    private final Path storage;
    private final Optional<ObjectStorageService> objectStorage;
    private final Optional<MediaUploadReceiptRepository> receiptRepository;
    private final ConcurrentHashMap<String, MediaUploadReceipt> receiptFallback = new ConcurrentHashMap<>();

    public MediaController(@Value("${fitflow.media.storage:/data/uploads}") String storage) throws IOException {
        this(storage, Optional.empty(), Optional.empty(), true);
    }

    @Autowired
    public MediaController(@Value("${fitflow.media.storage:/data/uploads}") String storage,
                           Optional<ObjectStorageService> objectStorage,
                           Optional<MediaUploadReceiptRepository> receiptRepository) throws IOException {
        this(storage, objectStorage, receiptRepository, true);
    }

    public MediaController(String storage, Optional<ObjectStorageService> objectStorage) throws IOException {
        this(storage, objectStorage, Optional.empty(), true);
    }

    public MediaController(String storage, Optional<ObjectStorageService> objectStorage,
                           Optional<MediaUploadReceiptRepository> receiptRepository) throws IOException {
        this(storage, objectStorage, receiptRepository, true);
    }

    private MediaController(String storage, Optional<ObjectStorageService> objectStorage,
                            Optional<MediaUploadReceiptRepository> receiptRepository,
                            boolean initializeStorage) throws IOException {
        this.storage = Paths.get(storage).toAbsolutePath().normalize();
        this.objectStorage = objectStorage;
        this.receiptRepository = receiptRepository;
        if (initializeStorage && objectStorage.isEmpty()) Files.createDirectories(this.storage);
    }

    public ResponseEntity<Map<String, String>> upload(
            MultipartFile file, String ownerId, String visibility) throws IOException {
        return uploadInternal(file, ownerId, visibility, null);
    }

    public ResponseEntity<Map<String, String>> upload(
            MultipartFile file, String ownerId, String visibility, String idempotencyKey) throws IOException {
        validateIdempotencyKey(idempotencyKey);
        return uploadInternal(file, ownerId, visibility, idempotencyKey);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, String>> upload(
            @RequestPart("file") MultipartFile file,
            @RequestHeader("X-User-Id") String ownerId,
            @RequestHeader(value = "X-Media-Visibility", defaultValue = "PRIVATE") String visibility,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) throws IOException {
        validateIdempotencyKey(idempotencyKey);
        return uploadInternal(file, ownerId, visibility, idempotencyKey);
    }

    private ResponseEntity<Map<String, String>> uploadInternal(
            MultipartFile file, String ownerId, String visibility, String idempotencyKey) throws IOException {
        if (ownerId == null || ownerId.isBlank()) throw new IllegalArgumentException("Authenticated user is required");
        if (!"PUBLIC".equalsIgnoreCase(visibility) && !"PRIVATE".equalsIgnoreCase(visibility)) {
            throw new IllegalArgumentException("Media visibility must be PUBLIC or PRIVATE");
        }
        if (file.isEmpty() || file.getSize() > 25L * 1024 * 1024) {
            throw new IllegalArgumentException("File must be non-empty and no larger than 25 MB");
        }

        String owner = ownerPrefix(ownerId);
        String original = safeOriginalFilename(file.getOriginalFilename());
        byte[] content = file.getBytes();
        String verifiedContentType = detectAllowedContentType(original, content);
        String normalizedVisibility = visibility.toUpperCase(Locale.ROOT);
        String payloadHash = payloadHash(idempotencyKey, normalizedVisibility, original, content, verifiedContentType);

        if (idempotencyKey != null) {
            MediaUploadReceipt existing = findReceipt(owner, idempotencyKey);
            if (existing != null) {
                assertSamePayload(existing, payloadHash, normalizedVisibility);
                if (storedObjectExists(existing.getObjectKey())) {
                    return createdResponse(existing.getObjectKey(), original,
                            existing.getContentType(), existing.getVisibility());
                }
                deleteReceiptsForObjectKey(existing.getObjectKey());
            }
        }

        String extension = extensionFor(verifiedContentType);
        String safeName = idempotencyKey != null
                ? buildObjectKey(owner, normalizedVisibility, idempotencyKey, payloadHash, extension)
                : objectStorage.isPresent()
                    ? buildObjectKey(owner, normalizedVisibility, null, payloadHash, extension)
                    : localObjectName(verifiedContentType);

        if (idempotencyKey != null && storedObjectExists(safeName)) {
            return persistUploadReceiptAndRespond(owner, idempotencyKey, payloadHash, safeName,
                    normalizedVisibility, verifiedContentType, original);
        }

        if (objectStorage.isPresent()) {
            objectStorage.get().upload(safeName, new ByteArrayInputStream(content), content.length, verifiedContentType);
        } else {
            Path filePath = storage.resolve(safeName).normalize();
            if (!filePath.startsWith(storage)) throw new IllegalArgumentException("Invalid media storage path");
            Path ownerPath = ownerMetadataPath(filePath);
            Path visibilityPath = visibilityMetadataPath(filePath);
            Files.write(filePath, content, StandardOpenOption.CREATE_NEW);
            try {
                Files.write(ownerPath, ownerId.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
                Files.write(visibilityPath, normalizedVisibility.getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE_NEW);
            } catch (IOException ex) {
                Files.deleteIfExists(filePath);
                Files.deleteIfExists(ownerPath);
                Files.deleteIfExists(visibilityPath);
                throw ex;
            }
        }

        if (idempotencyKey != null) {
            return persistUploadReceiptAndRespond(owner, idempotencyKey, payloadHash, safeName,
                    normalizedVisibility, verifiedContentType, original);
        }
        return createdResponse(safeName, original, verifiedContentType, normalizedVisibility);
    }

    @GetMapping("/{name:.+}")
    public ResponseEntity<Resource> download(
            @PathVariable String name,
            @RequestHeader(value = "X-User-Id", required = false) String requestingUserId,
            @RequestHeader(value = "X-User-Role", required = false) String role) throws IOException {
        String safeName = Paths.get(name).getFileName().toString();
        if (objectStorage.isPresent()) {
            java.util.regex.Matcher keyMatch = S3_MEDIA_KEY.matcher(safeName);
            if (!keyMatch.matches()) return ResponseEntity.notFound().build();
            String visibility = keyMatch.group(1);
            if ("PRIVATE".equals(visibility)) {
                if (requestingUserId == null || requestingUserId.isBlank()) {
                    return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
                }
                if (!"ADMIN".equalsIgnoreCase(role) && !safeName.startsWith(ownerPrefix(requestingUserId))) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
                }
            }
            Optional<StoredObject> stored = objectStorage.get().download(safeName);
            if (stored.isEmpty()) return ResponseEntity.notFound().build();
            StoredObject object = stored.get();
            String type = object.contentType() == null || object.contentType().isBlank()
                    ? MediaType.APPLICATION_OCTET_STREAM_VALUE : object.contentType();
            Resource resource = new InputStreamResource(object.content().getInputStream());
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(type))
                    .contentLength(object.contentLength())
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            ContentDisposition.attachment().filename(safeName, StandardCharsets.UTF_8).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .header("Content-Security-Policy", "default-src 'none'; sandbox")
                    .body(resource);
        }
        if (safeName.endsWith(".owner") || safeName.endsWith(".visibility")) return ResponseEntity.notFound().build();
        Path file = storage.resolve(safeName).normalize();
        if (!file.startsWith(storage) || !Files.exists(file)) return ResponseEntity.notFound().build();

        Path ownerPath = ownerMetadataPath(file);
        Path visibilityPath = visibilityMetadataPath(file);
        if (!Files.exists(ownerPath) && !Files.exists(visibilityPath)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        String visibility = Files.exists(visibilityPath)
                ? Files.readString(visibilityPath, StandardCharsets.UTF_8).trim().toUpperCase(Locale.ROOT)
                : "PRIVATE";
        if (!"PUBLIC".equals(visibility)) {
            if (requestingUserId == null || requestingUserId.isBlank()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
            }
            if (!"ADMIN".equalsIgnoreCase(role) && !ownerIdMatches(ownerPath, requestingUserId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
        }
        String contentType = Files.probeContentType(file);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.getFileName() + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(new UrlResource(file.toUri()));
    }

    @DeleteMapping("/{name:.+}")
    public ResponseEntity<Void> delete(
            @PathVariable String name,
            @RequestHeader("X-User-Id") String requestingUserId,
            @RequestHeader(value = "X-User-Role", required = false) String role) throws IOException {
        String safeName = Paths.get(name).getFileName().toString();
        if (objectStorage.isPresent()) {
            if (!S3_MEDIA_KEY.matcher(safeName).matches()) return ResponseEntity.notFound().build();
            if (requestingUserId == null || requestingUserId.isBlank()
                    || (!"ADMIN".equalsIgnoreCase(role) && !safeName.startsWith(ownerPrefix(requestingUserId)))) {
                return ResponseEntity.notFound().build();
            }
            objectStorage.get().delete(safeName);
            deleteReceiptsForObjectKey(safeName);
            return ResponseEntity.noContent().build();
        }
        if (safeName.endsWith(".owner") || safeName.endsWith(".visibility")) return ResponseEntity.notFound().build();
        Path file = storage.resolve(safeName).normalize();
        if (!file.startsWith(storage) || !Files.exists(file)) return ResponseEntity.notFound().build();

        Path ownerPath = ownerMetadataPath(file);
        if (!Files.exists(ownerPath)) return "ADMIN".equalsIgnoreCase(role)
                ? deleteMedia(file, ownerPath)
                : ResponseEntity.status(HttpStatus.FORBIDDEN).build();

        String ownerId = Files.readString(ownerPath, StandardCharsets.UTF_8).trim();
        if (!ownerId.equals(requestingUserId) && !"ADMIN".equalsIgnoreCase(role)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return deleteMedia(file, ownerPath);
    }

    private ResponseEntity<Void> deleteMedia(Path file, Path ownerPath) throws IOException {
        Files.deleteIfExists(file);
        Files.deleteIfExists(ownerPath);
        Files.deleteIfExists(visibilityMetadataPath(file));
        deleteReceiptsForObjectKey(file.getFileName().toString());
        return ResponseEntity.noContent().build();
    }

    private Path ownerMetadataPath(Path file) {
        return storage.resolve(file.getFileName().toString() + ".owner");
    }

    private Path visibilityMetadataPath(Path file) {
        return storage.resolve(file.getFileName().toString() + ".visibility");
    }

    private boolean ownerIdMatches(Path ownerPath, String requestingUserId) throws IOException {
        if (!Files.exists(ownerPath)) return false;
        return Files.readString(ownerPath, StandardCharsets.UTF_8).trim().equals(requestingUserId);
    }

    private String localObjectName(String contentType) {
        String extension = switch (contentType) {
            case MediaType.IMAGE_JPEG_VALUE -> ".jpg";
            case MediaType.IMAGE_PNG_VALUE -> ".png";
            case "image/webp" -> ".webp";
            case "video/mp4" -> ".mp4";
            case "video/webm" -> ".webm";
            case MediaType.APPLICATION_PDF_VALUE -> ".pdf";
            case MediaType.TEXT_PLAIN_VALUE -> ".txt";
            case MediaType.APPLICATION_OCTET_STREAM_VALUE -> ".bin";
            default -> throw new IllegalStateException("Unsupported validated media type");
        };
        return UUID.randomUUID().toString().replace("-", "") + extension;
    }

    private boolean storedObjectExists(String objectKey) throws IOException {
        if (objectStorage.isPresent()) {
            return objectStorage.get().download(objectKey).isPresent();
        }
        Path candidate = storage.resolve(objectKey).normalize();
        return candidate.startsWith(storage) && Files.isRegularFile(candidate);
    }

    private void deleteReceiptsForObjectKey(String objectKey) {
        if (receiptRepository.isPresent()) {
            receiptRepository.get().deleteByObjectKey(objectKey);
        } else {
            receiptFallback.entrySet().removeIf(entry ->
                    objectKey.equals(entry.getValue().getObjectKey()));
        }
    }

    private void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey != null && !IDEMPOTENCY_KEY_PATTERN.matcher(idempotencyKey).matches()) {
            throw new IllegalArgumentException("Invalid Idempotency-Key");
        }
    }

    private String buildObjectKey(String owner, String visibility,
                                  String idempotencyKey, String payloadHash, String extension) {
        if (idempotencyKey == null) return owner + visibility + "-" + UUID.randomUUID() + extension;
        return owner + visibility + "-" + sha256(idempotencyKey + "\0" + payloadHash) + extension;
    }

    private String payloadHash(String idempotencyKey, String visibility,
                               String originalName, byte[] content, String contentType) {
        MessageDigest digest = newDigest();
        digest.update((idempotencyKey == null ? "" : idempotencyKey).getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(visibility.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(originalName.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(contentType.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(content);
        return HexFormat.of().formatHex(digest.digest());
    }

    private String sha256(String value) {
        return HexFormat.of().formatHex(newDigest().digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private MediaUploadReceipt findReceipt(String owner, String idempotencyKey) {
        if (receiptRepository.isPresent()) {
            return receiptRepository.get().findByOwnerHashAndIdempotencyKey(owner, idempotencyKey).orElse(null);
        }
        return receiptFallback.get(owner + "\0" + idempotencyKey);
    }

    private void assertSamePayload(MediaUploadReceipt receipt, String payloadHash, String visibility) {
        if (!payloadHash.equals(receipt.getPayloadHash()) || !visibility.equals(receipt.getVisibility())) {
            throw new IllegalStateException("Idempotency-Key is already used with a different media payload");
        }
    }

    private ResponseEntity<Map<String, String>> persistUploadReceiptAndRespond(
            String owner, String idempotencyKey, String payloadHash, String objectKey,
            String visibility, String contentType, String originalName) {
        MediaUploadReceipt receipt = new MediaUploadReceipt();
        receipt.setReceiptId(sha256(owner + "\0" + idempotencyKey));
        receipt.setOwnerHash(owner);
        receipt.setIdempotencyKey(idempotencyKey);
        receipt.setPayloadHash(payloadHash);
        receipt.setObjectKey(objectKey);
        receipt.setVisibility(visibility);
        receipt.setContentType(contentType);
        receipt.setCreatedAt(Instant.now());

        if (receiptRepository.isPresent()) {
            try {
                receiptRepository.get().saveAndFlush(receipt);
            } catch (DataIntegrityViolationException duplicate) {
                MediaUploadReceipt existing = findReceipt(owner, idempotencyKey);
                if (existing == null) throw duplicate;
                assertSamePayload(existing, payloadHash, visibility);
                return createdResponse(existing.getObjectKey(), originalName,
                        existing.getContentType(), existing.getVisibility());
            }
        } else {
            receiptFallback.putIfAbsent(owner + "\0" + idempotencyKey, receipt);
        }
        return createdResponse(objectKey, originalName, contentType, visibility);
    }

    private ResponseEntity<Map<String, String>> createdResponse(
            String objectKey, String originalName, String contentType, String visibility) {
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "url", "/api/v1/media/" + objectKey,
                "name", originalName,
                "contentType", contentType,
                "visibility", visibility));
    }

    private String ownerPrefix(String userId) {
        if (userId == null || userId.isBlank()) throw new IllegalArgumentException("Authenticated user is required");
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(userId.getBytes(StandardCharsets.UTF_8));
            return "u-" + HexFormat.of().formatHex(hash) + "-";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private String safeOriginalFilename(String supplied) {
        if (supplied == null || supplied.isBlank()) return "file";
        String safe = supplied.replaceAll("[^a-zA-Z0-9._-]", "_");
        return safe.isBlank() || ".".equals(safe) || "..".equals(safe) ? "file" : safe;
    }

    private String extensionFor(String contentType) {
        return switch (contentType) {
            case MediaType.IMAGE_JPEG_VALUE -> ".jpg";
            case MediaType.IMAGE_PNG_VALUE -> ".png";
            case "image/webp" -> ".webp";
            case "video/mp4" -> ".mp4";
            case "video/webm" -> ".webm";
            case MediaType.APPLICATION_PDF_VALUE -> ".pdf";
            case MediaType.TEXT_PLAIN_VALUE -> ".txt";
            case MediaType.APPLICATION_OCTET_STREAM_VALUE -> ".bin";
            default -> throw new IllegalStateException("Unsupported validated media type");
        };
    }

    private String detectAllowedContentType(String originalName, byte[] content) {
        String name = originalName.toLowerCase(Locale.ROOT);
        if ((name.endsWith(".jpg") || name.endsWith(".jpeg")) && startsWith(content, 0xff, 0xd8, 0xff)) {
            return MediaType.IMAGE_JPEG_VALUE;
        }
        if (name.endsWith(".png") && startsWith(content, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) {
            return MediaType.IMAGE_PNG_VALUE;
        }
        if (name.endsWith(".webp") && asciiAt(content, 0, "RIFF") && asciiAt(content, 8, "WEBP")) {
            return "image/webp";
        }
        if (name.endsWith(".mp4") && asciiAt(content, 4, "ftyp")) {
            return "video/mp4";
        }
        if (name.endsWith(".webm") && startsWith(content, 0x1a, 0x45, 0xdf, 0xa3)) {
            return "video/webm";
        }
        if (name.endsWith(".pdf") && asciiAt(content, 0, "%PDF-")) {
            return MediaType.APPLICATION_PDF_VALUE;
        }
        if (name.endsWith(".txt") && !containsNul(content)) {
            return MediaType.TEXT_PLAIN_VALUE;
        }
        if ((name.endsWith(".docx") || name.endsWith(".xlsx")) && startsWith(content, 0x50, 0x4b, 0x03, 0x04)) {
            return MediaType.APPLICATION_OCTET_STREAM_VALUE;
        }
        throw new IllegalArgumentException("Unsupported or invalid file type");
    }

    private boolean startsWith(byte[] content, int... prefix) {
        if (content.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if ((content[i] & 0xff) != prefix[i]) return false;
        }
        return true;
    }

    private boolean asciiAt(byte[] content, int offset, String expected) {
        if (content.length < offset + expected.length()) return false;
        for (int i = 0; i < expected.length(); i++) {
            if (content[offset + i] != (byte) expected.charAt(i)) return false;
        }
        return true;
    }

    private boolean containsNul(byte[] content) {
        for (byte value : content) if (value == 0) return true;
        return false;
    }
}

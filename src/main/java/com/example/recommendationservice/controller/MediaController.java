package com.example.recommendationservice.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.IOException;
import java.nio.file.*;
import java.util.Map;
import java.util.UUID;
import java.util.Locale;
import java.util.Optional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import com.example.recommendationservice.storage.ObjectStorageService;
import com.example.recommendationservice.storage.StoredObject;
import com.example.recommendationservice.model.MediaUploadReceipt;
import com.example.recommendationservice.repository.MediaUploadReceiptRepository;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/v1/media")
public class MediaController {
    private final Path storage;
    private final Optional<ObjectStorageService> objectStorage;
    private final Optional<MediaUploadReceiptRepository> receiptRepository;
    private final ConcurrentHashMap<String, MediaUploadReceipt> receiptFallback =
            new ConcurrentHashMap<>();

    public MediaController(@Value("${fitflow.media.storage:/data/uploads}") String storage) throws IOException {
        this(storage, Optional.empty(), Optional.empty());
    }

    @Autowired
    public MediaController(@Value("${fitflow.media.storage:/data/uploads}") String storage,
                           Optional<ObjectStorageService> objectStorage,
                           MediaUploadReceiptRepository receiptRepository) throws IOException {
        this.storage = Paths.get(storage).toAbsolutePath().normalize();
        this.objectStorage = objectStorage;
        this.receiptRepository = Optional.of(receiptRepository);
        if (objectStorage.isEmpty()) {
            Files.createDirectories(this.storage);
        }
    }

    public MediaController(String storage,
                           Optional<ObjectStorageService> objectStorage,
                           Optional<MediaUploadReceiptRepository> receiptRepository) throws IOException {
        this.storage = Paths.get(storage).toAbsolutePath().normalize();
        this.objectStorage = objectStorage;
        this.receiptRepository = receiptRepository;
        if (objectStorage.isEmpty()) {
            Files.createDirectories(this.storage);
        }
    }

    public MediaController(String storage,
                           Optional<ObjectStorageService> objectStorage) throws IOException {
        this(storage, objectStorage, Optional.empty());
    }

    public ResponseEntity<Map<String, String>> upload(String userId, MultipartFile file) throws IOException {
        return uploadInternal(userId, file, "PRIVATE", null);
    }

    private ResponseEntity<Map<String, String>> uploadInternal(
            String userId, MultipartFile file, String visibility, String idempotencyKey)
            throws IOException {
        if (file.isEmpty() || file.getSize() > 25L * 1024 * 1024) {
            throw new IllegalArgumentException("File must be non-empty and no larger than 25 MB");
        }
        if (!"PUBLIC".equalsIgnoreCase(visibility) && !"PRIVATE".equalsIgnoreCase(visibility)) {
            throw new IllegalArgumentException("Media visibility must be PUBLIC or PRIVATE");
        }
        String ownerPrefix = ownerPrefix(userId);
        String original = safeOriginalFilename(file.getOriginalFilename());
        byte[] content = file.getBytes();
        String verifiedContentType;
        try (InputStream validationStream = new java.io.ByteArrayInputStream(content)) {
            verifiedContentType = detectAllowedContentType(original, validationStream);
        }
        String normalizedVisibility = visibility.toUpperCase(Locale.ROOT);
        String extension = extensionFor(verifiedContentType, original);
        String payloadHash = payloadHash(
                idempotencyKey, normalizedVisibility, original, content, verifiedContentType);
        if (idempotencyKey != null) {
            MediaUploadReceipt existing = findReceipt(ownerPrefix, idempotencyKey);
            if (existing != null) {
                if (!existing.getPayloadHash().equals(payloadHash)
                        || !existing.getVisibility().equals(normalizedVisibility)) {
                    throw new IllegalStateException(
                            "Idempotency-Key is already used with a different media payload");
                }
                return createdResponse(existing.getObjectKey(), original,
                        existing.getContentType(), existing.getVisibility());
            }
        }
        String safeName = buildObjectKey(
                ownerPrefix, normalizedVisibility, idempotencyKey, payloadHash, extension);
        if (idempotencyKey != null && objectStorage.isPresent()) {
            Optional<StoredObject> alreadyStored =
                    objectStorage.get().download(safeName);
            if (alreadyStored.isPresent()) {
                return persistUploadReceiptAndRespond(
                        ownerPrefix, idempotencyKey, payloadHash, safeName,
                        normalizedVisibility, verifiedContentType, original);
            }
        }
        try (InputStream objectContent = new java.io.ByteArrayInputStream(content)) {
            if (objectStorage.isPresent()) {
                objectStorage.get().upload(safeName, objectContent, content.length, verifiedContentType);
            } else {
                Files.copy(objectContent, storage.resolve(safeName), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        if (idempotencyKey != null) {
            return persistUploadReceiptAndRespond(
                    ownerPrefix, idempotencyKey, payloadHash, safeName,
                    normalizedVisibility, verifiedContentType, original);
        }
        return createdResponse(safeName, original, verifiedContentType, normalizedVisibility);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, String>> upload(@RequestHeader("X-User-Id") String userId,
                                                       @RequestPart("file") MultipartFile file,
                                                       @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey)
            throws IOException {
        validateIdempotencyKey(idempotencyKey);
        return uploadInternal(userId, file, "PRIVATE", idempotencyKey);
    }

    @PostMapping(value = "/public", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, String>> uploadPublic(
            @RequestHeader("X-User-Id") String userId,
            @RequestPart("file") MultipartFile file,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey)
            throws IOException {
        validateIdempotencyKey(idempotencyKey);
        return uploadInternal(userId, file, "PUBLIC", idempotencyKey);
    }

    @GetMapping("/{name:.+}")
    public ResponseEntity<StreamingResponseBody> download(
            @PathVariable String name,
            @RequestHeader(value = "X-User-Id", required = false) String requestingUserId,
            @RequestHeader(value = "X-User-Role", required = false) String role) throws IOException {
        String safeName = Paths.get(name).getFileName().toString();
        if (safeName.endsWith(".owner") || safeName.endsWith(".visibility")) {
            return ResponseEntity.notFound().build();
        }
        String visibility = extractVisibility(safeName);
        if (visibility == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        if ("PRIVATE".equals(visibility)) {
            if (requestingUserId == null || requestingUserId.isBlank()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
            }
            if (!"ADMIN".equalsIgnoreCase(role) && !safeName.startsWith(ownerPrefix(requestingUserId))) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
        }
        if (objectStorage.isPresent()) {
            Optional<StoredObject> stored = objectStorage.get().download(safeName);
            if (stored.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            StoredObject object = stored.get();
            StreamingResponseBody body = output -> {
                try (InputStream input = object.content().getInputStream()) {
                    input.transferTo(output);
                }
            };
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(
                            object.contentType() == null || object.contentType().isBlank()
                                    ? MediaType.APPLICATION_OCTET_STREAM_VALUE
                                    : object.contentType()))
                    .contentLength(object.contentLength())
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .header("Content-Security-Policy", "default-src 'none'; sandbox")
                    .body(body);
        }

        Path file = storage.resolve(safeName).normalize();
        if (!file.startsWith(storage) || !Files.isRegularFile(file)) return ResponseEntity.notFound().build();
        String contentType = Files.probeContentType(file);
        StreamingResponseBody body = output -> {
            try (InputStream input = Files.newInputStream(file)) {
                input.transferTo(output);
            }
        };
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : contentType))
                .contentLength(Files.size(file))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(file.getFileName().toString(), StandardCharsets.UTF_8)
                                .build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(body);
    }

    public ResponseEntity<StreamingResponseBody> download(String name) throws IOException {
        return download(name, null, null);
    }

    @DeleteMapping("/{name:.+}")
    public ResponseEntity<Void> delete(@RequestHeader("X-User-Id") String userId,
                                       @RequestHeader(value = "X-User-Role", required = false) String role,
                                       @PathVariable String name) throws IOException {
        return deleteInternal(userId, role, name);
    }

    public ResponseEntity<Void> delete(String userId, String name) throws IOException {
        return deleteInternal(userId, null, name);
    }

    private ResponseEntity<Void> deleteInternal(
            String userId, String role, String name) throws IOException {
        String safeName = Paths.get(name).getFileName().toString();
        if (!"ADMIN".equalsIgnoreCase(role) && !safeName.startsWith(ownerPrefix(userId))) {
            return ResponseEntity.notFound().build();
        }
        if (objectStorage.isPresent()) {
            objectStorage.get().delete(safeName);
            return ResponseEntity.noContent().build();
        }
        Path file = storage.resolve(safeName).normalize();
        if (!file.startsWith(storage)) {
            return ResponseEntity.badRequest().build();
        }
        Files.deleteIfExists(file);
        return ResponseEntity.noContent().build();
    }

    private String extractVisibility(String safeName) {
        int ownerEnd = safeName.indexOf('-', 2);
        if (ownerEnd < 0) return null;
        int visibilityStart = ownerEnd + 1;
        if (safeName.regionMatches(true, visibilityStart, "PUBLIC-", 0, "PUBLIC-".length())) {
            return "PUBLIC";
        }
        if (safeName.regionMatches(true, visibilityStart, "PRIVATE-", 0, "PRIVATE-".length())) {
            return "PRIVATE";
        }
        return null;
    }

    private String ownerPrefix(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("User identity is required");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(userId.getBytes(StandardCharsets.UTF_8));
            return "u-" + HexFormat.of().formatHex(digest) + "-";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private String buildObjectKey(String ownerPrefix, String visibility,
                                   String idempotencyKey, String payloadHash,
                                   String extension) {
        if (idempotencyKey == null) {
            return ownerPrefix + visibility + "-" + UUID.randomUUID() + extension;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] requestHash = digest.digest(
                    (idempotencyKey + "\0" + payloadHash)
                            .getBytes(StandardCharsets.UTF_8));
            return ownerPrefix + visibility + "-" + HexFormat.of().formatHex(requestHash) + extension;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private String payloadHash(String idempotencyKey, String visibility, String originalName,
                               byte[] content, String contentType) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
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
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private MediaUploadReceipt findReceipt(String ownerPrefix, String idempotencyKey) {
        if (receiptRepository.isPresent()) {
            return receiptRepository.get()
                    .findByOwnerHashAndIdempotencyKey(ownerPrefix, idempotencyKey)
                    .orElse(null);
        }
        return receiptFallback.get(ownerPrefix + "\0" + idempotencyKey);
    }

    private ResponseEntity<Map<String, String>> persistUploadReceiptAndRespond(
            String ownerPrefix, String idempotencyKey, String payloadHash,
            String safeName, String visibility, String contentType, String originalName) {
        MediaUploadReceipt receipt = new MediaUploadReceipt();
        receipt.setReceiptId(receiptId(ownerPrefix, idempotencyKey));
        receipt.setOwnerHash(ownerPrefix);
        receipt.setIdempotencyKey(idempotencyKey);
        receipt.setPayloadHash(payloadHash);
        receipt.setObjectKey(safeName);
        receipt.setVisibility(visibility);
        receipt.setContentType(contentType);
        receipt.setCreatedAt(Instant.now());
        if (receiptRepository.isPresent()) {
            receiptRepository.get().save(receipt);
        } else {
            receiptFallback.putIfAbsent(ownerPrefix + "\0" + idempotencyKey, receipt);
        }
        return createdResponse(safeName, originalName, contentType, visibility);
    }

    private String receiptId(String ownerPrefix, String idempotencyKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] value = digest.digest(
                    (ownerPrefix + "\0" + idempotencyKey).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(value);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private ResponseEntity<Map<String, String>> createdResponse(
            String safeName, String originalName, String contentType, String visibility) {
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "url", "/api/v1/media/" + safeName,
                "name", originalName,
                "contentType", contentType,
                "visibility", visibility));
    }

    private void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey != null
                && (!idempotencyKey.matches("[A-Za-z0-9._~-]{1,128}"))) {
            throw new IllegalArgumentException("Invalid Idempotency-Key");
        }
    }

    private String safeOriginalFilename(String suppliedName) {
        if (suppliedName == null || suppliedName.isBlank()) {
            return "file";
        }
        String normalizedSeparators = suppliedName.replace('\\', '/');
        String leafName = normalizedSeparators.substring(normalizedSeparators.lastIndexOf('/') + 1);
        String safeName = leafName.replaceAll("[^a-zA-Z0-9._-]", "_");
        return safeName.isBlank() || ".".equals(safeName) || "..".equals(safeName)
                ? "file"
                : safeName;
    }

    private String extensionFor(String contentType, String originalName) {
        String name = originalName.toLowerCase(Locale.ROOT);
        return switch (contentType) {
            case MediaType.IMAGE_JPEG_VALUE -> name.endsWith(".jpeg") ? ".jpeg" : ".jpg";
            case MediaType.IMAGE_PNG_VALUE -> ".png";
            case "image/webp" -> ".webp";
            case "video/mp4" -> ".mp4";
            case "video/webm" -> ".webm";
            case MediaType.APPLICATION_PDF_VALUE -> ".pdf";
            case MediaType.TEXT_PLAIN_VALUE -> ".txt";
            case MediaType.APPLICATION_OCTET_STREAM_VALUE ->
                    name.endsWith(".xlsx") ? ".xlsx" : ".docx";
            default -> throw new IllegalStateException("Unsupported validated media type");
        };
    }

    private String detectAllowedContentType(String originalName, InputStream content) throws IOException {
        String name = originalName.toLowerCase(Locale.ROOT);
        byte[] prefix = content.readNBytes(12);
        if ((name.endsWith(".jpg") || name.endsWith(".jpeg")) && startsWith(prefix, 0xff, 0xd8, 0xff)) {
            return MediaType.IMAGE_JPEG_VALUE;
        }
        if (name.endsWith(".png") && startsWith(prefix, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) {
            return MediaType.IMAGE_PNG_VALUE;
        }
        if (name.endsWith(".webp") && asciiAt(prefix, 0, "RIFF") && asciiAt(prefix, 8, "WEBP")) {
            return "image/webp";
        }
        if (name.endsWith(".mp4") && asciiAt(prefix, 4, "ftyp")) {
            return "video/mp4";
        }
        if (name.endsWith(".webm") && startsWith(prefix, 0x1a, 0x45, 0xdf, 0xa3)) {
            return "video/webm";
        }
        if (name.endsWith(".pdf") && asciiAt(prefix, 0, "%PDF-")) {
            return MediaType.APPLICATION_PDF_VALUE;
        }
        if (name.endsWith(".txt") && !containsNul(prefix) && !containsNul(content)) {
            return MediaType.TEXT_PLAIN_VALUE;
        }
        if ((name.endsWith(".docx") || name.endsWith(".xlsx")) && startsWith(prefix, 0x50, 0x4b, 0x03, 0x04)) {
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
        for (byte value : content) {
            if (value == 0) {
                return true;
            }
        }
        return false;
    }

    private boolean containsNul(InputStream content) throws IOException {
        for (int value = content.read(); value != -1; value = content.read()) {
            if (value == 0) {
                return true;
            }
        }
        return false;
    }
}

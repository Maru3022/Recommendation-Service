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
import org.springframework.beans.factory.annotation.Autowired;

@RestController
@RequestMapping("/api/v1/media")
public class MediaController {
    private final Path storage;
    private final Optional<ObjectStorageService> objectStorage;

    public MediaController(@Value("${fitflow.media.storage:/data/uploads}") String storage) throws IOException {
        this(storage, Optional.empty());
    }

    @Autowired
    public MediaController(@Value("${fitflow.media.storage:/data/uploads}") String storage,
                           Optional<ObjectStorageService> objectStorage) throws IOException {
        this.storage = Paths.get(storage).toAbsolutePath().normalize();
        this.objectStorage = objectStorage;
        if (objectStorage.isEmpty()) {
            Files.createDirectories(this.storage);
        }
    }

    public ResponseEntity<Map<String, String>> upload(String userId, MultipartFile file) throws IOException {
        return uploadInternal(userId, file, "PRIVATE");
    }

    private ResponseEntity<Map<String, String>> uploadInternal(String userId, MultipartFile file, String visibility) throws IOException {
        if (file.isEmpty() || file.getSize() > 25L * 1024 * 1024) {
            throw new IllegalArgumentException("File must be non-empty and no larger than 25 MB");
        }
        if (!"PUBLIC".equalsIgnoreCase(visibility) && !"PRIVATE".equalsIgnoreCase(visibility)) {
            throw new IllegalArgumentException("Media visibility must be PUBLIC or PRIVATE");
        }
        String ownerPrefix = ownerPrefix(userId);
        String original = safeOriginalFilename(file.getOriginalFilename());
        String verifiedContentType;
        try (InputStream validationStream = file.getInputStream()) {
            verifiedContentType = detectAllowedContentType(original, validationStream);
        }
        String normalizedVisibility = visibility.toUpperCase(Locale.ROOT);
        String safeName = ownerPrefix + normalizedVisibility + "-" + UUID.randomUUID()
                + extensionFor(verifiedContentType, original);
        try (InputStream content = file.getInputStream()) {
            if (objectStorage.isPresent()) {
                objectStorage.get().upload(safeName, content, file.getSize(), verifiedContentType);
            } else {
                Files.copy(content, storage.resolve(safeName), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "url", "/api/v1/media/" + safeName,
                "name", original,
                "contentType", verifiedContentType,
                "visibility", normalizedVisibility));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, String>> upload(@RequestHeader("X-User-Id") String userId,
                                                       @RequestPart("file") MultipartFile file,
                                                       @RequestHeader(value = "X-Media-Visibility", defaultValue = "PRIVATE") String visibility) throws IOException {
        return uploadInternal(userId, file, visibility);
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
                                       @PathVariable String name) throws IOException {
        String safeName = Paths.get(name).getFileName().toString();
        if (!safeName.startsWith(ownerPrefix(userId))) {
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

package com.example.recommendationservice.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.*;
import java.util.Map;
import java.util.UUID;
import java.util.Locale;

@RestController
@RequestMapping("/api/v1/media")
public class MediaController {
    private final Path storage;

    public MediaController(@Value("${fitflow.media.storage:/data/uploads}") String storage) throws IOException {
        this.storage = Paths.get(storage).toAbsolutePath().normalize();
        Files.createDirectories(this.storage.resolve("public"));
        Files.createDirectories(this.storage.resolve("private"));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, String>> upload(
            @RequestHeader("X-User-Id") String userId,
            @RequestParam(name = "visibility", defaultValue = "PRIVATE") String visibility,
            @RequestPart("file") MultipartFile file) throws IOException {
        String ownerId = canonicalUserId(userId);
        if (file.isEmpty() || file.getSize() > 25L * 1024 * 1024) {
            throw new IllegalArgumentException("File must be non-empty and no larger than 25 MB");
        }
        String original = file.getOriginalFilename() == null
                ? "file"
                : Paths.get(file.getOriginalFilename()).getFileName().toString();
        byte[] content = file.getBytes();
        String verifiedContentType = detectAllowedContentType(original, content);
        String safeName = UUID.randomUUID() + "-" + original.replaceAll("[^a-zA-Z0-9._-]", "_");
        String normalizedVisibility = visibility == null ? "PRIVATE" : visibility.trim().toUpperCase(Locale.ROOT);
        if (!java.util.Set.of("PUBLIC", "PRIVATE", "FOLLOWERS_ONLY", "FOLLOWERS").contains(normalizedVisibility)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported media visibility");
        }
        // Public media is an explicit opt-in. Unknown/default callers get owner-only storage.
        boolean publicAsset = "PUBLIC".equals(normalizedVisibility) && isPublicAssetContentType(verifiedContentType);
        Path directory = publicAsset
                ? storage.resolve("public").normalize()
                : storage.resolve("private").resolve(ownerId).normalize();
        Files.createDirectories(directory);
        Path destination = directory.resolve(safeName).normalize();
        if (!destination.startsWith(directory)) {
            throw new IllegalArgumentException("Invalid file path");
        }
        Files.write(destination, content, StandardOpenOption.CREATE_NEW);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "url", "/api/v1/media/" + safeName,
                "name", original,
                "contentType", verifiedContentType));
    }

    // Keeps direct unit-test and internal callers private by default; HTTP callers use the explicit query parameter.
    public ResponseEntity<Map<String, String>> upload(String userId, MultipartFile file) throws IOException {
        return upload(userId, "PRIVATE", file);
    }

    @GetMapping("/{name:.+}")
    public ResponseEntity<Resource> download(
            @PathVariable String name,
            @RequestHeader(value = "X-User-Id", required = false) String userId) throws IOException {
        String safeName = Paths.get(name).getFileName().toString();
        if (safeName.isBlank() || !safeName.equals(name)) {
            return ResponseEntity.notFound().build();
        }
        if (userId == null || userId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication is required");
        }

        String ownerId;
        try {
            ownerId = canonicalUserId(userId);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid user identity");
        }

        Path privateRoot = storage.resolve("private").normalize();
        Path userDirectory = privateRoot.resolve(ownerId).normalize();
        Path privateFile = userDirectory.resolve(safeName).normalize();
        Path publicDirectory = storage.resolve("public").normalize();
        Path publicFile = publicDirectory.resolve(safeName).normalize();
        if (!userDirectory.startsWith(privateRoot) || !privateFile.startsWith(userDirectory)
                || !publicFile.startsWith(publicDirectory)) {
            return ResponseEntity.notFound().build();
        }

        // Private uploads are owner-only. Public assets are available to authenticated users.
        Path file;
        if (Files.exists(privateFile) && Files.isRegularFile(privateFile)) {
            file = privateFile;
        } else if (Files.exists(publicFile) && Files.isRegularFile(publicFile)) {
            file = publicFile;
        } else {
            return ResponseEntity.notFound().build();
        }

        String contentType = Files.probeContentType(file);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        contentType == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + file.getFileName() + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(new UrlResource(file.toUri()));
    }

    private String canonicalUserId(String userId) {
        try {
            UUID parsed = UUID.fromString(userId);
            if (!parsed.toString().equalsIgnoreCase(userId)) {
                throw new IllegalArgumentException("User identity must be a canonical UUID");
            }
            return parsed.toString();
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid user identity", exception);
        }
    }

    private boolean isPublicAssetContentType(String contentType) {
        return contentType.startsWith("image/") || contentType.startsWith("video/");
    }

    private boolean isPublicAssetName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".png") || lower.endsWith(".webp")
                || lower.endsWith(".mp4") || lower.endsWith(".webm");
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

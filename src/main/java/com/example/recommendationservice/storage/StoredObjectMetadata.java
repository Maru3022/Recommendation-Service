package com.example.recommendationservice.storage;

import java.time.Instant;

public record StoredObjectMetadata(String key, Instant lastModified) {
}

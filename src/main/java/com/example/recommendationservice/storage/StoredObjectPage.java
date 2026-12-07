package com.example.recommendationservice.storage;

import java.util.List;

public record StoredObjectPage(
        List<StoredObjectMetadata> objects,
        String continuationToken) {
}

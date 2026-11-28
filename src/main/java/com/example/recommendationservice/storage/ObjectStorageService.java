package com.example.recommendationservice.storage;

import java.util.Optional;

public interface ObjectStorageService {
    StoredObject upload(String objectKey, byte[] content, String contentType);
    Optional<StoredObject> download(String objectKey);
    void delete(String objectKey);
}

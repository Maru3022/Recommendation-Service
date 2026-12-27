package com.example.recommendationservice.storage;

import java.io.InputStream;
import java.util.Optional;

public interface ObjectStorageService {
    void upload(String objectKey, InputStream content, long contentLength, String contentType);
    Optional<StoredObject> download(String objectKey);
    void delete(String objectKey);
    StoredObjectPage listObjects(String prefix, String continuationToken);
}

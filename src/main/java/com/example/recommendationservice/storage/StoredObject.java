package com.example.recommendationservice.storage;

import org.springframework.core.io.InputStreamSource;

public record StoredObject(InputStreamSource content, String contentType, long contentLength) {
}

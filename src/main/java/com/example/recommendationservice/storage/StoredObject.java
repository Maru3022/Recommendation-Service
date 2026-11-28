package com.example.recommendationservice.storage;

public record StoredObject(byte[] content, String contentType, long contentLength) {
}

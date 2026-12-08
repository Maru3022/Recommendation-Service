package com.example.recommendationservice.kafka;

import com.example.recommendationservice.dto.PostCreatedEvent;
import com.example.recommendationservice.model.PostDoc;
import com.example.recommendationservice.repository.PostSearchRepository;
import com.example.recommendationservice.service.EmbeddingService;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.Acknowledgment;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PostCreatedConsumerTest {

    private final PostSearchRepository repository = mock(PostSearchRepository.class);
    private final EmbeddingService embeddingService = mock(EmbeddingService.class);
    private final PostCreatedConsumer consumer =
            new PostCreatedConsumer(repository, embeddingService);

    @Test
    void successfulIndexAcknowledgesAndDuplicateAcknowledges() {
        Acknowledgment ack = mock(Acknowledgment.class);
        PostCreatedEvent event = new PostCreatedEvent();
        event.setPostId("post-1");

        when(repository.existsById("post-1")).thenReturn(false);
        when(embeddingService.generateEmbeddingForPost(any(PostDoc.class)))
                .thenReturn(Optional.empty());
        when(repository.save(any(PostDoc.class))).thenAnswer(invocation -> invocation.getArgument(0));

        consumer.consume(event, ack);

        verify(repository).save(any(PostDoc.class));
        verify(ack).acknowledge();

        when(repository.existsById("post-1")).thenReturn(true);
        consumer.consume(event, ack);
        verify(repository, times(1)).save(any(PostDoc.class));
        verify(ack, times(2)).acknowledge();
    }

    @Test
    void elasticsearchFailureDoesNotAcknowledge() {
        Acknowledgment ack = mock(Acknowledgment.class);
        PostCreatedEvent event = new PostCreatedEvent();
        event.setPostId("post-failure");

        when(repository.existsById("post-failure")).thenReturn(false);
        when(embeddingService.generateEmbeddingForPost(any(PostDoc.class)))
                .thenReturn(Optional.empty());
        doThrow(new IllegalStateException("elasticsearch unavailable"))
                .when(repository).save(any(PostDoc.class));

        assertThrows(IllegalStateException.class,
                () -> consumer.consume(event, ack));
        verify(ack, never()).acknowledge();
    }
}

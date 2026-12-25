package com.example.recommendationservice.kafka;

import com.example.recommendationservice.dto.PostActionEvent;
import com.example.recommendationservice.model.PostAction;
import com.example.recommendationservice.repository.PostActionRepository;
import com.example.recommendationservice.repository.PostSearchRepository;
import com.example.recommendationservice.service.FeedService;
import com.example.recommendationservice.service.UserProfileService;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.Acknowledgment;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class PostActionConsumerTest {

    private final PostActionRepository actionRepository = mock(PostActionRepository.class);
    private final PostSearchRepository postRepository = mock(PostSearchRepository.class);
    private final UserProfileService profileService = mock(UserProfileService.class);
    private final FeedService feedService = mock(FeedService.class);
    private final PostActionConsumer consumer =
            new PostActionConsumer(actionRepository, postRepository, profileService, feedService);

    @Test
    void duplicateActionAcknowledgesWithoutDuplicateSave() {
        Acknowledgment ack = mock(Acknowledgment.class);
        PostActionEvent event = new PostActionEvent();
        event.setUserId("user-1");
        event.setPostId("post-1");
        event.setActionType(PostAction.ActionType.VIEW);

        when(actionRepository.findByUserIdAndPostIdAndActionType(
                "user-1", "post-1", PostAction.ActionType.VIEW))
                .thenReturn(Optional.of(new PostAction()));

        consumer.consume(event, ack);

        verify(actionRepository, never()).save(any(PostAction.class));
        verify(ack).acknowledge();
    }

    @Test
    void databaseFailureDoesNotAcknowledge() {
        Acknowledgment ack = mock(Acknowledgment.class);
        PostActionEvent event = new PostActionEvent();
        event.setUserId("user-1");
        event.setPostId("post-1");
        event.setActionType(PostAction.ActionType.LIKE);

        when(actionRepository.findByUserIdAndPostIdAndActionType(
                "user-1", "post-1", PostAction.ActionType.LIKE))
                .thenReturn(Optional.empty());
        doThrow(new IllegalStateException("database unavailable"))
                .when(actionRepository).save(any(PostAction.class));

        assertThrows(IllegalStateException.class,
                () -> consumer.consume(event, ack));
        verify(ack, never()).acknowledge();
    }
}

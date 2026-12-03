package com.eventforge.eventforge_api.worker;

import com.eventforge.eventforge_api.event.Event;
import com.eventforge.eventforge_api.event.EventRepository;
import com.eventforge.eventforge_api.event.EventStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityRequest;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventWorkerTest {

    private static final String QUEUE_URL = "http://test/events-queue";
    private static final String DLQ_URL = "http://test/events-dlq";

    @Mock private SqsClient sqsClient;
    @Mock private EventRepository eventRepository;
    @InjectMocks private EventWorker worker;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(worker, "queueUrl", QUEUE_URL);
        ReflectionTestUtils.setField(worker, "dlqUrl", DLQ_URL);
    }

    private Event event(UUID id, String type, EventStatus status, int attempts) {
        Event e = new Event();
        e.setId(id);
        e.setType(type);
        e.setStatus(status);
        e.setAttemptCount(attempts);
        return e;
    }

    private void deliver(UUID id) {
        Message message = Message.builder().body(id.toString()).receiptHandle("handle-" + id).build();
        when(sqsClient.receiveMessage(any(ReceiveMessageRequest.class)))
                .thenReturn(ReceiveMessageResponse.builder().messages(message).build());
    }

    private void claimable(UUID id, Event event) {
        when(eventRepository.claim(eq(id), eq(EventStatus.PROCESSING), anyList())).thenReturn(1);
        when(eventRepository.findById(id)).thenReturn(Optional.of(event));
    }

    @Test
    void successfulEventIsCompletedAndRemovedFromQueue() {
        UUID id = UUID.randomUUID();
        Event event = event(id, "order.created", EventStatus.PROCESSING, 0);
        deliver(id);
        claimable(id, event);

        worker.pollQueue();

        assertEquals(EventStatus.COMPLETED, event.getStatus());
        verify(eventRepository).save(event);
        ArgumentCaptor<DeleteMessageRequest> delete = ArgumentCaptor.forClass(DeleteMessageRequest.class);
        verify(sqsClient).deleteMessage(delete.capture());
        assertEquals(QUEUE_URL, delete.getValue().queueUrl());
        assertEquals("handle-" + id, delete.getValue().receiptHandle());
    }

    @Test
    void failedEventIsMarkedRetryingAndLeftOnQueue() {
        UUID id = UUID.randomUUID();
        Event event = event(id, "test.failure", EventStatus.PROCESSING, 0);
        deliver(id);
        claimable(id, event);

        worker.pollQueue();

        assertEquals(EventStatus.RETRYING, event.getStatus());
        assertEquals(1, event.getAttemptCount());
        verify(eventRepository).save(event);
        verify(sqsClient, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    @ParameterizedTest
    @CsvSource({"0,5", "1,10", "2,20", "9,300"})
    void backoffDoublesPerAttemptAndIsCapped(int previousAttempts, int expectedDelay) {
        UUID id = UUID.randomUUID();
        Event event = event(id, "test.failure", EventStatus.PROCESSING, previousAttempts);
        deliver(id);
        claimable(id, event);

        worker.pollQueue();

        ArgumentCaptor<ChangeMessageVisibilityRequest> change =
                ArgumentCaptor.forClass(ChangeMessageVisibilityRequest.class);
        verify(sqsClient).changeMessageVisibility(change.capture());
        assertEquals(expectedDelay, change.getValue().visibilityTimeout());
        assertEquals(QUEUE_URL, change.getValue().queueUrl());
    }

    @ParameterizedTest
    @EnumSource(value = EventStatus.class, names = {"COMPLETED", "FAILED"})
    void duplicateDeliveryOfFinishedEventIsDiscarded(EventStatus finished) {
        UUID id = UUID.randomUUID();
        deliver(id);
        when(eventRepository.claim(eq(id), eq(EventStatus.PROCESSING), anyList())).thenReturn(0);
        when(eventRepository.findById(id))
                .thenReturn(Optional.of(event(id, "order.created", finished, 0)));

        worker.pollQueue();

        verify(eventRepository, never()).save(any(Event.class));
        ArgumentCaptor<DeleteMessageRequest> delete = ArgumentCaptor.forClass(DeleteMessageRequest.class);
        verify(sqsClient).deleteMessage(delete.capture());
        assertEquals("handle-" + id, delete.getValue().receiptHandle());
    }

    @Test
    void eventBeingProcessedElsewhereIsLeftOnQueue() {
        UUID id = UUID.randomUUID();
        deliver(id);
        when(eventRepository.claim(eq(id), eq(EventStatus.PROCESSING), anyList())).thenReturn(0);
        when(eventRepository.findById(id))
                .thenReturn(Optional.of(event(id, "order.created", EventStatus.PROCESSING, 0)));

        worker.pollQueue();

        verify(eventRepository, never()).save(any(Event.class));
        verify(sqsClient, never()).deleteMessage(any(DeleteMessageRequest.class));
        verify(sqsClient, never()).changeMessageVisibility(any(ChangeMessageVisibilityRequest.class));
    }

    @Test
    void deadLetteredEventIsMarkedFailedAndRemovedFromDlq() {
        UUID id = UUID.randomUUID();
        Event event = event(id, "test.failure", EventStatus.RETRYING, 3);
        deliver(id);
        when(eventRepository.findById(id)).thenReturn(Optional.of(event));

        worker.pollDeadLetterQueue();

        assertEquals(EventStatus.FAILED, event.getStatus());
        verify(eventRepository).save(event);
        ArgumentCaptor<DeleteMessageRequest> delete = ArgumentCaptor.forClass(DeleteMessageRequest.class);
        verify(sqsClient).deleteMessage(delete.capture());
        assertEquals(DLQ_URL, delete.getValue().queueUrl());
    }

    @Test
    void deadLetterMessageForUnknownEventIsStillDeleted() {
        UUID id = UUID.randomUUID();
        deliver(id);
        when(eventRepository.findById(id)).thenReturn(Optional.empty());

        worker.pollDeadLetterQueue();

        verify(eventRepository, never()).save(any(Event.class));
        verify(sqsClient).deleteMessage(any(DeleteMessageRequest.class));
    }
}

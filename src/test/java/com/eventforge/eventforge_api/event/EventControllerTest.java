package com.eventforge.eventforge_api.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventControllerTest {

    private static final String QUEUE_URL = "http://test/events-queue";

    @Mock private EventRepository eventRepository;
    @Mock private SqsClient sqsClient;
    @InjectMocks private EventController controller;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "queueUrl", QUEUE_URL);
    }

    @Test
    void createEventPersistsAsPendingThenEnqueuesItsId() {
        UUID id = UUID.randomUUID();
        when(eventRepository.save(any(Event.class))).thenAnswer(inv -> {
            Event saved = inv.getArgument(0);
            saved.setId(id);
            return saved;
        });
        Event request = new Event();
        request.setType("order.created");
        request.setPayload(Map.of("orderId", "1234"));
        request.setStatus(EventStatus.COMPLETED); // client-supplied status must be ignored

        ResponseEntity<Event> response = controller.createEvent(request);

        assertEquals(201, response.getStatusCode().value());
        assertEquals(EventStatus.PENDING, response.getBody().getStatus());
        ArgumentCaptor<SendMessageRequest> sent = ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(sqsClient).sendMessage(sent.capture());
        assertEquals(id.toString(), sent.getValue().messageBody());
        assertEquals(QUEUE_URL, sent.getValue().queueUrl());
    }

    @Test
    void getUnknownEventReturnsNotFound() {
        UUID id = UUID.randomUUID();
        when(eventRepository.findById(id)).thenReturn(Optional.empty());

        assertEquals(404, controller.getEventById(id).getStatusCode().value());
    }
}

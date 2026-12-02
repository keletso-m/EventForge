package com.eventforge.eventforge_api.event;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/events")
@CrossOrigin(origins = "${eventforge.cors.allowed-origin}")
public class EventController {

    private final EventRepository eventRepository;
    private final SqsClient sqsClient;

    @Value("${eventforge.sqs.queue-url}")
    private String queueUrl;


    public EventController(EventRepository eventRepository, SqsClient sqsClient) {
        this.eventRepository = eventRepository;
        this.sqsClient = sqsClient;
    }

    @PostMapping
    public ResponseEntity<Event> createEvent(@RequestBody Event event) {
        event.setStatus(EventStatus.PENDING);
        Event saved = eventRepository.save(event);

        sqsClient.sendMessage(SendMessageRequest.builder()
                .queueUrl(queueUrl)
                .messageBody(saved.getId().toString())
                .build());

        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @GetMapping
    public List<Event> getAllEvents() {
        return eventRepository.findAll();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Event> getEventById(@PathVariable UUID id) {
        return eventRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
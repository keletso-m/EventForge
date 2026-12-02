package com.eventforge.eventforge_api.worker;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import com.eventforge.eventforge_api.event.Event;
import com.eventforge.eventforge_api.event.EventRepository;
import com.eventforge.eventforge_api.event.EventStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityRequest;
import java.util.List;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "eventforge.worker.enabled", havingValue = "true")
public class EventWorker {

    @Value("${eventforge.sqs.queue-url}")
    private String queueUrl;

    @Value("${eventforge.sqs.dlq-url}")
    private String dlqUrl;


    private final SqsClient sqsClient;
    private final EventRepository eventRepository;

    public EventWorker(SqsClient sqsClient, EventRepository eventRepository) {
        this.sqsClient = sqsClient;
        this.eventRepository = eventRepository;
    }

    // Polls the main queue, normal processing + retries.
    // SQS itself decides when a message has failed too many times and
    // moves it to the DLQ
    @Scheduled(fixedDelay = 5000)
    public void pollQueue() {
        List<Message> messages = sqsClient.receiveMessage(
                ReceiveMessageRequest.builder()
                        .queueUrl(queueUrl)
                        .maxNumberOfMessages(5)
                        .waitTimeSeconds(2)
                        .build()
        ).messages();

        for (Message message : messages) {
            processMessage(message);
        }
    }

    // Polls the dead-letter queue, events that SQS gave up retrying.
    // only failied event
    @Scheduled(fixedDelay = 5000)
    public void pollDeadLetterQueue() {
        List<Message> messages = sqsClient.receiveMessage(
                ReceiveMessageRequest.builder()
                        .queueUrl(dlqUrl)
                        .maxNumberOfMessages(5)
                        .waitTimeSeconds(2)
                        .build()
        ).messages();

        for (Message message : messages) {
            UUID eventId = UUID.fromString(message.body());

            eventRepository.findById(eventId).ifPresent(event -> {
                event.setStatus(EventStatus.FAILED);
                eventRepository.save(event);
                System.out.println("Event " + eventId + " landed in DLQ, marked FAILED");
            });

            sqsClient.deleteMessage(DeleteMessageRequest.builder()
                    .queueUrl(dlqUrl)
                    .receiptHandle(message.receiptHandle())
                    .build());
        }
    }

    private void processMessage(Message message) {
        UUID eventId = UUID.fromString(message.body());

        int claimed = eventRepository.claim(eventId, EventStatus.PROCESSING,
                List.of(EventStatus.PENDING, EventStatus.RETRYING));

        if (claimed == 0) {
            // not claimable: delete only if it's truly finished, otherwise leave it for redelivery
            eventRepository.findById(eventId).ifPresent(ev -> {
                if (ev.getStatus() == EventStatus.COMPLETED || ev.getStatus() == EventStatus.FAILED) {
                    System.out.println("Skipping already-processed event: " + eventId);
                    deleteFromQueue(message);
                }
            });
            return;
        }

        Event event = eventRepository.findById(eventId).orElseThrow();

        try {
            System.out.println("Processing event: " + event.getId() + " (" + event.getType() + ") - attempt " + (event.getAttemptCount() + 1));

            if ("test.failure".equals(event.getType())) {
                throw new RuntimeException("Simulated processing failure");
            }

            event.setStatus(EventStatus.COMPLETED);
            eventRepository.save(event);
            deleteFromQueue(message);

        } catch (Exception e) {
            int attempts = event.getAttemptCount() + 1;
            event.setAttemptCount(attempts);
            event.setStatus(EventStatus.RETRYING);
            eventRepository.save(event);

            applyBackoff(message, attempts);

            System.out.println("Failed to process event " + eventId + " (attempt " + attempts + "): " + e.getMessage());
        }
    }

    private void deleteFromQueue(Message message) {
        sqsClient.deleteMessage(DeleteMessageRequest.builder()
                .queueUrl(queueUrl)
                .receiptHandle(message.receiptHandle())
                .build());
    }

    private void applyBackoff(Message message, int attempts) {
        int delay = (int) Math.min(300, 5 * Math.pow(2, attempts - 1)); // 5s, 10s, 20s...
        sqsClient.changeMessageVisibility(ChangeMessageVisibilityRequest.builder()
                .queueUrl(queueUrl)
                .receiptHandle(message.receiptHandle())
                .visibilityTimeout(delay)
                .build());
    }

}
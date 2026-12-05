package com.ticketera.eventos.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class PublicationTimeoutScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(PublicationTimeoutScheduler.class);

    private final EventPublicationService publicationService;

    public PublicationTimeoutScheduler(EventPublicationService publicationService) {
        this.publicationService = publicationService;
    }

    @Scheduled(fixedDelayString = "${events.outbox.poll-interval:1000}")
    public void processExpiredPublications() {
        int count = publicationService.processExpiredPublications();
        if (count > 0) {
            LOGGER.info("Se procesaron {} timeout(s) de publicación.", count);
        }
    }
}

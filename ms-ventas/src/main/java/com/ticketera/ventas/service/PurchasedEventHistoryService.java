package com.ticketera.ventas.service;

import com.ticketera.ventas.persistence.PurchaseRepository;
import com.ticketera.ventas.persistence.PurchaseRepository.PurchasedEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class PurchasedEventHistoryService {
    private final PurchaseRepository repository;
    private final int pageSize;

    public PurchasedEventHistoryService(PurchaseRepository repository,
            @Value("${sales.history.page-size:20}") int pageSize) {
        if (pageSize <= 0) {
            throw new IllegalArgumentException("sales.history.page-size must be positive");
        }
        this.repository = repository;
        this.pageSize = pageSize;
    }

    @Transactional(readOnly = true)
    public List<String> findEventIds(String clientId, int maxEvents) {
        Set<String> eventIds = new LinkedHashSet<>();
        int pageNumber = 0;
        Slice<PurchasedEvent> page;
        do {
            page = repository.findPurchasedEvents(clientId, PageRequest.of(pageNumber++, pageSize));
            for (PurchasedEvent purchase : page) {
                eventIds.add(purchase.getEventId());
                if (eventIds.size() == maxEvents) {
                    return new ArrayList<>(eventIds);
                }
            }
        } while (page.hasNext());
        return new ArrayList<>(eventIds);
    }
}

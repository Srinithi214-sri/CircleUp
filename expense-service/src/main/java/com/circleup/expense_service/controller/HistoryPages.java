package com.circleup.expense_service.controller;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

// Paging for the group history endpoints: page from 0, size 1-100.
final class HistoryPages {

    static final int MAX_SIZE = 100;

    private HistoryPages() {
    }

    static boolean isValid(int page, int size) {
        return page >= 0 && size >= 1 && size <= MAX_SIZE;
    }

    // Page and size only, for queries that fix their own order (expense history)
    static Pageable unsorted(int page, int size) {
        return PageRequest.of(page, size);
    }

    // Newest first; records created at the same moment are ordered by ID so pages never overlap
    static Pageable newestFirst(int page, int size, String idProperty) {
        return PageRequest.of(
                page,
                size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc(idProperty)));
    }
}

package com.example.circleup.dto;

import java.util.List;

import org.springframework.data.domain.Page;

//One page of a longer list. page counts from 0.
//Spring's own Page object is not sent as it is, because its JSON is not meant to stay the same between versions.
public record PageResponse<T>(
        List<T> items,
        int page,
        int size,
        long totalItems,
        int totalPages) {

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(
                page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}

package com.orderplatform.orderservice.web.dto;

import java.util.List;
import org.springframework.data.domain.Page;

public record OrderPageResponse(
        List<OrderResponse> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public static OrderPageResponse from(Page<OrderResponse> pageData) {
        return new OrderPageResponse(
                pageData.getContent(),
                pageData.getNumber(),
                pageData.getSize(),
                pageData.getTotalElements(),
                pageData.getTotalPages()
        );
    }
}

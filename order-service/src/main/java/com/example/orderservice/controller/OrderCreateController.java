package com.example.orderservice.controller;

import com.example.orderservice.dto.request.OrderRequest;
import com.example.orderservice.dto.response.ApiResponse;
import com.example.orderservice.dto.response.OrderCreateResponse;
import com.example.orderservice.service.OrderCreateService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/")
@RequiredArgsConstructor
public class OrderCreateController {

    private final OrderCreateService orderCreateService;

    @PostMapping("/orders")
    public ApiResponse<OrderCreateResponse> saveOrder(@RequestBody @Valid List<OrderRequest> orderSaveRequest, @RequestHeader("X-User-Id") String userId) {
        // 주문을 저장하고 주문 ID와 결제 기한을 반환
        return ApiResponse.success(orderCreateService.saveOrder(orderSaveRequest, Long.valueOf(userId)));
    }
}

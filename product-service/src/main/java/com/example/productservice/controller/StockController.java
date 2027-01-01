package com.example.productservice.controller;

import com.example.productservice.dto.request.StockDecreaseRequest;
import com.example.productservice.dto.request.StockRequest;
import com.example.productservice.dto.request.StockRestoreRequest;
import com.example.productservice.dto.response.ApiResponse;
import com.example.productservice.service.StockService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 재고 API.
 *
 * 재고 저장·차감·복구는 다른 서비스(order-service)만 호출하는 내부 API라 /internal 아래에 둔다.
 * API Gateway는 /internal 경로를 외부로 라우팅하지 않는다.
 * (예전에는 /{productId}/decrease-stock 등이 게이트웨이로 노출돼, 로그인한 일반 사용자 누구나 재고를 바꿀 수 있었다)
 */
@RestController
@RequestMapping("/")
public class StockController {

    StockService stockService;

    @Autowired
    public StockController(StockService stockService) {
        this.stockService = stockService;
    }

    @GetMapping("/checkCount")
    public Integer checkCount(@RequestParam Long productId) {
        return stockService.getProductStockByProductId(productId);
    }

    @PostMapping("/internal/products/stock")
    public void saveProductStock(@RequestBody StockRequest stockRequest) {
        stockService.saveProductStock(stockRequest);
    }

    /** 한 주문의 상품 전체를 한 번에 차감한다. 하나라도 부족하면 아무것도 차감하지 않는다. */
    @PostMapping("/internal/products/decrease-stock")
    public ApiResponse<String> decreaseStocks(@RequestBody List<StockDecreaseRequest> requests) {
        stockService.decreaseStocks(requests);
        return ApiResponse.success("재고가 감소되었습니다.");
    }

    @PostMapping("/internal/products/{productId}/decrease-stock")
    public ApiResponse<String> decreaseStock(@PathVariable Long productId, @RequestParam Integer quantity) {
        stockService.decreaseStock(productId, quantity);
        return ApiResponse.success("재고가 감소되었습니다.");
    }

    /** 한 주문의 재고를 복구한다. 같은 주문으로 여러 번 호출해도 한 번만 복구된다. */
    @PostMapping("/internal/products/restore-stock")
    public ApiResponse<String> restoreStocks(@RequestBody StockRestoreRequest request) {
        stockService.restoreStocks(request.orderId(), request.items());
        return ApiResponse.success("재고가 복구되었습니다.");
    }

}

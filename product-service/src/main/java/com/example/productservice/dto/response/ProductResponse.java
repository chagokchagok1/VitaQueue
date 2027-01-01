package com.example.productservice.dto.response;

import com.example.productservice.jpa.ProductEntity;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class ProductResponse {

    private Long id;
    private String name;
    private Long sellerId;
    private BigDecimal price;
    private String descript;
    private Integer stock;
    private boolean isFlashSale;
    private Instant startAt;    // 선착순 상품의 오픈 시각 (일반 상품은 null)
    private boolean saleOpen;   // 지금 살 수 있는지
    private Integer purchaseLimit;   // 1인당 구매 제한 (제한이 없는 일반 상품은 null)

    public static ProductResponse fromEntity(ProductEntity product){
        ProductResponse response = new ProductResponse();
        response.id = product.getId();
        response.name = product.getName();
        response.sellerId = product.getUserId();
        response.price = product.getPrice();
        response.descript = product.getDescript();
        response.isFlashSale = product.isFlashSale();
        response.startAt = product.getStartAt();
        response.saleOpen = product.isOpenAt(Instant.now());
        response.purchaseLimit = purchaseLimitOf(product);
        return response;
    }

    public static ProductResponse fromEntity(ProductEntity product, Integer stock){
        return new ProductResponse(
                product.getId(),
                product.getName(),
                product.getUserId(),
                product.getPrice(),
                product.getDescript(),
                stock,
                product.isFlashSale(),
                product.getStartAt(),
                product.isOpenAt(Instant.now()),
                purchaseLimitOf(product)
        );
    }

    private static Integer purchaseLimitOf(ProductEntity product) {
        int limit = product.effectivePurchaseLimit();
        return limit > 0 ? limit : null;
    }
}

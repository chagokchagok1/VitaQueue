package com.example.productservice.service;

import com.example.productservice.cache.StockCacheClient;
import com.example.productservice.dto.request.ProductRequest;
import com.example.productservice.dto.request.ProductUpdateRequest;
import com.example.productservice.exception.ErrorCode;
import com.example.productservice.exception.VitaQueueException;
import com.example.productservice.jpa.ProductEntity;
import com.example.productservice.jpa.ProductRepository;
import com.example.productservice.jpa.ProductStockEntity;
import com.example.productservice.jpa.ProductStockRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class ProductWriteService {

    ProductRepository productRepository;
    ProductStockRepository productStockRepository;
    StockCacheClient stockCacheClient;

    @Autowired
    public ProductWriteService(ProductRepository productRepository,
                              ProductStockRepository productStockRepository,
                              StockCacheClient stockCacheClient
    ) {
        this.productRepository = productRepository;
        this.productStockRepository = productStockRepository;
        this.stockCacheClient = stockCacheClient;
    }

    @Transactional
    public void setProduct(ProductRequest request, Long userId, String role) {
        // 유저 권한 확인
        validateAdminRole(role);
        validateStartAt(request);
        validatePurchaseLimit(request.getPurchaseLimit(), request.isFlashSale());
        // 관리자 권한이면 상품 저장
        ProductEntity productEntity = productRepository.save(new ProductEntity().of(request, userId));
        // 재고 정보 저장
        productStockRepository.save(new ProductStockEntity().of(productEntity.getId(), request.getStock()));

        // 주문은 Redis 재고만 차감하므로 등록 시점에 Redis 재고를 미리 적재한다.
        // (예전에는 누군가 상품을 조회해야 키가 생겨, 조회 없이 들어온 주문은 모두 재고 부족으로 실패했다)
        // DB 커밋이 확정된 뒤에 적재해야 롤백된 상품의 재고가 Redis에 남지 않는다.
        Long productId = productEntity.getId();
        Integer stock = request.getStock();
        int purchaseLimit = productEntity.effectivePurchaseLimit();
        afterCommit(() -> {
            stockCacheClient.initStockIfAbsent(productId, stock);
            stockCacheClient.initPurchaseLimitIfAbsent(productId, purchaseLimit);
        });
    }

    @Transactional
    public void updateProduct(Long productId, ProductUpdateRequest request, Long userId, String role) {
        // 권한 확인
        validateAdminRole(role);
        ProductEntity productEntity = getProductEntity(productId);
        if (!productEntity.getUserId().equals(userId)) throw new VitaQueueException(ErrorCode.INVALID_PERMISSION);
        if (request.getName() != null) productEntity.setName(request.getName());
        if (request.getPrice() != null) productEntity.setPrice(request.getPrice());
        if (request.getDescript() != null) productEntity.setDescript(request.getDescript());
        if (request.getPurchaseLimit() != null) {
            validatePurchaseLimit(request.getPurchaseLimit(), productEntity.isFlashSale());
            productEntity.setPurchaseLimit(request.getPurchaseLimit());
            // 차감은 Redis 값으로 판정한다. 반영에 실패하면 예외가 그대로 전달되어 수정 요청이 오류로 끝난다
            afterCommit(() -> stockCacheClient.updatePurchaseLimit(productId, request.getPurchaseLimit()));
        }
    }

    private static void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private static void validatePurchaseLimit(Integer limit, boolean flashSale) {
        if (limit != null && (!flashSale || limit < 1)) {
            throw new VitaQueueException(ErrorCode.INVALID_PURCHASE_LIMIT);
        }
    }

    // 빠뜨리거나 잘못 넣은 오픈 시각을 조용히 무시하면 판매자는 예약된 줄 알게 되므로 등록을 거절한다
    private static void validateStartAt(ProductRequest request) {
        if (request.isFlashSale() != (request.getStartAt() != null)) {
            throw new VitaQueueException(ErrorCode.INVALID_START_AT);
        }
    }

    // 관리자 권한 확인
    private static void validateAdminRole(String role) {
        if (!"ROLE_ADMIN".equals(role)) throw new VitaQueueException(ErrorCode.INVALID_PERMISSION, "상품에 대한 권한이 없습니다.");
    }

    //상품 확인
    public ProductEntity getProductEntity(Long productId) {
        ProductEntity productEntity = productRepository.findById(productId).orElse(null);
        if (productEntity == null)
            throw new VitaQueueException(ErrorCode.PRODUCT_NOT_FOUND, String.format("%d번 상품은 존재하지 않습니다.", productId));
        return productEntity;
    }
}
